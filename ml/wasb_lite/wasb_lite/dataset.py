"""PyTorch Dataset combining synthetic disc triplets and real Disc Flight School exports.

Real clips are exported directly from Disc Flight School via FlightDatasetExporter
(`wasb_clip_v1` JSON sidecars paired with their `.mp4` throw videos).
"""

from __future__ import annotations

import json
from dataclasses import dataclass
from pathlib import Path

import numpy as np
import torch
from torch.utils.data import Dataset

from .constants import INPUT_HEIGHT, INPUT_WIDTH, SCHEMA_VERSION
from .synthetic_data import (
    build_13ch_tensor_nchw,
    generate_synthetic_triplet,
    make_gaussian_heatmap,
)


@dataclass(frozen=True)
class RealClipSample:
    video_path: Path
    prev_ms: int
    mid_ms: int
    next_ms: int
    cx_norm: float | None
    cy_norm: float | None


def load_real_clip_samples(clips_dir: Path) -> list[RealClipSample]:
    """Scan a directory of `wasb_clip_v1` JSON + MP4 pairs into triplet descriptors."""
    if not clips_dir.is_dir():
        return []

    samples: list[RealClipSample] = []
    for json_path in sorted(clips_dir.glob("*.json")):
        try:
            payload = json.loads(json_path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError):
            continue
        if payload.get("schemaVersion") != SCHEMA_VERSION:
            continue

        video_name = payload.get("videoFileName", "")
        video_path = json_path.parent / video_name
        if not video_path.is_file():
            # Allow stem-matched mp4 fallback if file was renamed cleanly.
            alt = json_path.with_suffix(".mp4")
            if alt.is_file():
                video_path = alt
            else:
                continue

        points = sorted(payload.get("points", []), key=lambda p: p["timestampMs"])
        for i in range(1, len(points) - 1):
            p_prev = points[i - 1]
            p_mid = points[i]
            p_next = points[i + 1]
            visible = int(p_mid.get("visibility", 1)) > 0
            samples.append(
                RealClipSample(
                    video_path=video_path,
                    prev_ms=int(p_prev["timestampMs"]),
                    mid_ms=int(p_mid["timestampMs"]),
                    next_ms=int(p_next["timestampMs"]),
                    cx_norm=float(p_mid["x"]) if visible else None,
                    cy_norm=float(p_mid["y"]) if visible else None,
                )
            )
    return samples


def _read_frame_rgb_resized(video_path: Path, timestamp_ms: int) -> np.ndarray:
    import cv2

    cap = cv2.VideoCapture(str(video_path))
    try:
        cap.set(cv2.CAP_PROP_POS_MSEC, float(max(0, timestamp_ms)))
        ok, bgr = cap.read()
        if not ok or bgr is None:
            return np.zeros((INPUT_HEIGHT, INPUT_WIDTH, 3), dtype=np.float32)
        resized = cv2.resize(bgr, (INPUT_WIDTH, INPUT_HEIGHT), interpolation=cv2.INTER_AREA)
        rgb = cv2.cvtColor(resized, cv2.COLOR_BGR2RGB)
        return (rgb.astype(np.float32) / 255.0).clip(0.0, 1.0)
    finally:
        cap.release()


class DiscTripletDataset(Dataset):
    """Mixed synthetic + real-clip 3-frame temporal dataset for WASB-Lite."""

    def __init__(
        self,
        num_samples: int,
        real_clips_dir: Path | None = None,
        real_sample_prob: float = 0.5,
        seed: int = 42,
        augment: bool = True,
    ) -> None:
        self.num_samples = num_samples
        self.real_samples = load_real_clip_samples(real_clips_dir) if real_clips_dir else []
        self.real_sample_prob = real_sample_prob if self.real_samples else 0.0
        self.base_seed = seed
        self.augment = augment

    def __len__(self) -> int:
        return self.num_samples

    def __getitem__(self, idx: int) -> tuple[torch.Tensor, torch.Tensor]:
        rng = np.random.default_rng(self.base_seed + idx * 1009)
        if self.real_samples and rng.random() < self.real_sample_prob:
            sample = self.real_samples[int(rng.integers(0, len(self.real_samples)))]
            prev_rgb = _read_frame_rgb_resized(sample.video_path, sample.prev_ms)
            mid_rgb = _read_frame_rgb_resized(sample.video_path, sample.mid_ms)
            next_rgb = _read_frame_rgb_resized(sample.video_path, sample.next_ms)
            cx_norm = sample.cx_norm
            cy_norm = sample.cy_norm
        else:
            synth = generate_synthetic_triplet(rng)
            prev_rgb = synth.prev_rgb
            mid_rgb = synth.mid_rgb
            next_rgb = synth.next_rgb
            cx_norm = synth.center_xy[0] if synth.center_xy else None
            cy_norm = synth.center_xy[1] if synth.center_xy else None

        # Video-consistent horizontal flip (doubles LHBH / RHBH coverage!).
        if self.augment and rng.random() < 0.5:
            prev_rgb = np.ascontiguousarray(prev_rgb[:, ::-1, :])
            mid_rgb = np.ascontiguousarray(mid_rgb[:, ::-1, :])
            next_rgb = np.ascontiguousarray(next_rgb[:, ::-1, :])
            if cx_norm is not None:
                cx_norm = 1.0 - cx_norm

        # Video-consistent brightness/contrast jitter.
        if self.augment:
            gain = float(rng.uniform(0.85, 1.15))
            bias = float(rng.uniform(-0.06, 0.06))
            prev_rgb = np.clip(prev_rgb * gain + bias, 0.0, 1.0)
            mid_rgb = np.clip(mid_rgb * gain + bias, 0.0, 1.0)
            next_rgb = np.clip(next_rgb * gain + bias, 0.0, 1.0)

        x_nchw = build_13ch_tensor_nchw(prev_rgb, mid_rgb, next_rgb)
        if cx_norm is not None and cy_norm is not None:
            heatmap = make_gaussian_heatmap(
                INPUT_WIDTH,
                INPUT_HEIGHT,
                cx_norm * INPUT_WIDTH,
                cy_norm * INPUT_HEIGHT,
                sigma=3.0,
            )
        else:
            heatmap = np.zeros((INPUT_HEIGHT, INPUT_WIDTH), dtype=np.float32)

        return (
            torch.from_numpy(x_nchw),
            torch.from_numpy(heatmap[None, :, :]),
        )
