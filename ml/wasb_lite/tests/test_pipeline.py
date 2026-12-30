"""Unit tests for the WASB-Lite synthetic generator, dataset loader, and model contract."""

from __future__ import annotations

import json
from pathlib import Path
import tempfile
import unittest

import numpy as np

from wasb_lite.constants import INPUT_CHANNELS, INPUT_HEIGHT, INPUT_WIDTH, SCHEMA_VERSION
from wasb_lite.synthetic_data import build_13ch_tensor_nchw, generate_synthetic_triplet


class WasbLitePipelineTests(unittest.TestCase):
    def test_synthetic_triplet_shape_and_mdd_channels(self) -> None:
        rng = np.random.default_rng(7)
        triplet = generate_synthetic_triplet(rng, hard_negative_prob=0.0)
        self.assertEqual(triplet.prev_rgb.shape, (INPUT_HEIGHT, INPUT_WIDTH, 3))
        self.assertEqual(triplet.mid_rgb.shape, (INPUT_HEIGHT, INPUT_WIDTH, 3))
        self.assertEqual(triplet.next_rgb.shape, (INPUT_HEIGHT, INPUT_WIDTH, 3))
        self.assertEqual(triplet.target_heatmap.shape, (INPUT_HEIGHT, INPUT_WIDTH))
        self.assertIsNotNone(triplet.center_xy)
        self.assertGreater(float(triplet.target_heatmap.max()), 0.9)

        packed = build_13ch_tensor_nchw(triplet.prev_rgb, triplet.mid_rgb, triplet.next_rgb)
        self.assertEqual(packed.shape, (INPUT_CHANNELS, INPUT_HEIGHT, INPUT_WIDTH))
        # Signed polarity channels (9..12) must be non-negative and non-zero where the disc moved.
        self.assertGreaterEqual(float(packed[9:].min()), 0.0)
        self.assertGreater(float(packed[9:].max()), 0.01)

    def test_hard_negative_triplet_has_zero_heatmap(self) -> None:
        rng = np.random.default_rng(99)
        triplet = generate_synthetic_triplet(rng, hard_negative_prob=1.0)
        self.assertIsNone(triplet.center_xy)
        self.assertEqual(float(triplet.target_heatmap.max()), 0.0)

    def test_model_forward_and_nhwc_wrapper_if_torch_installed(self) -> None:
        try:
            import torch
            from wasb_lite.model import WasbLiteDiscNet, WasbLiteNhwcWrapper, count_parameters
        except ImportError:
            self.skipTest("torch not installed in lightweight environment")

        net = WasbLiteDiscNet(base_channels=32)
        params = count_parameters(net)
        self.assertGreater(params, 500_000)
        self.assertLess(params, 2_500_000)

        wrapper = WasbLiteNhwcWrapper(net).eval()
        x = torch.zeros((1, INPUT_HEIGHT, INPUT_WIDTH, INPUT_CHANNELS), dtype=torch.float32)
        with torch.no_grad():
            y = wrapper(x)
        self.assertEqual(tuple(y.shape), (1, INPUT_HEIGHT, INPUT_WIDTH, 1))
        self.assertGreaterEqual(float(y.min().item()), 0.0)
        self.assertLessEqual(float(y.max().item()), 1.0)

    def test_real_clip_schema_parsing(self) -> None:
        try:
            from wasb_lite.dataset import load_real_clip_samples
        except ImportError:
            self.skipTest("torch not installed in lightweight environment")

        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            (tmp_dir / "throw1.mp4").write_bytes(b"placeholder")
            sidecar = {
                "schemaVersion": SCHEMA_VERSION,
                "videoFileName": "throw1.mp4",
                "throwType": "Backhand",
                "isLeftHanded": False,
                "fps": 30.0,
                "videoWidth": 1280,
                "videoHeight": 720,
                "isManualOrNudged": True,
                "points": [
                    {"timestampMs": 1000, "x": 0.40, "y": 0.65, "confidence": 1.0, "visibility": 1},
                    {"timestampMs": 1033, "x": 0.44, "y": 0.60, "confidence": 1.0, "visibility": 1},
                    {"timestampMs": 1066, "x": 0.48, "y": 0.56, "confidence": 1.0, "visibility": 1},
                ],
            }
            (tmp_dir / "throw1.json").write_text(json.dumps(sidecar), encoding="utf-8")
            samples = load_real_clip_samples(tmp_dir)
            self.assertEqual(len(samples), 1)
            self.assertAlmostEqual(samples[0].cx_norm or 0.0, 0.44, places=5)


if __name__ == "__main__":
    unittest.main()
