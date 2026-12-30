"""Physics-realistic synthetic 3-frame disc golf triplet generator.

Generates diverse outdoor field-work training triplets (t-1, t, t+1) at 512x288:
- Bright overcast/blue sky, dark pine tree lines, sunlit fairways, and clouds.
- Realistic thin edge-on spinning discs (aspect 0.16..0.55) scaled by distance
  (4..28 px diameter) across bright neon, white, yellow, blue, and dark rims.
- Sub-frame motion-blur streaking along the instantaneous flight vector
  (BlurBall insight: train the network to treat blur streaks as signal!).
- Tripod micro-shake, auto-exposure flicker, swaying foliage distractors,
  partial tree occlusions, and 15% pure hard-negative frames (no disc).
"""

from __future__ import annotations

import math
from dataclasses import dataclass

import numpy as np

from .constants import INPUT_HEIGHT, INPUT_WIDTH


@dataclass(frozen=True)
class SyntheticTriplet:
    prev_rgb: np.ndarray  # (H, W, 3) float32 in [0, 1]
    mid_rgb: np.ndarray   # (H, W, 3) float32 in [0, 1]
    next_rgb: np.ndarray  # (H, W, 3) float32 in [0, 1]
    target_heatmap: np.ndarray  # (H, W) float32 in [0, 1]
    center_xy: tuple[float, float] | None  # normalized (x, y) or None if invisible/negative


def build_13ch_tensor_nchw(
    prev_rgb: np.ndarray,
    mid_rgb: np.ndarray,
    next_rgb: np.ndarray,
) -> np.ndarray:
    """Pack 3 float32 RGB frames [H, W, 3] into [13, H, W] matching Android WasbHeatmapCodec."""
    l_prev = 0.299 * prev_rgb[..., 0] + 0.587 * prev_rgb[..., 1] + 0.114 * prev_rgb[..., 2]
    l_mid = 0.299 * mid_rgb[..., 0] + 0.587 * mid_rgb[..., 1] + 0.114 * mid_rgb[..., 2]
    l_next = 0.299 * next_rgb[..., 0] + 0.587 * next_rgb[..., 1] + 0.114 * next_rgb[..., 2]

    d_prev = l_mid - l_prev
    d_next = l_mid - l_next

    mdd = np.stack(
        [
            np.maximum(d_prev, 0.0),
            np.maximum(-d_prev, 0.0),
            np.maximum(d_next, 0.0),
            np.maximum(-d_next, 0.0),
        ],
        axis=0,
    ).astype(np.float32)

    stacked_rgb = np.concatenate(
        [
            np.transpose(prev_rgb, (2, 0, 1)),
            np.transpose(mid_rgb, (2, 0, 1)),
            np.transpose(next_rgb, (2, 0, 1)),
        ],
        axis=0,
    ).astype(np.float32)
    return np.concatenate([stacked_rgb, mdd], axis=0)


def make_gaussian_heatmap(
    width: int,
    height: int,
    cx_px: float,
    cy_px: float,
    sigma: float = 3.0,
) -> np.ndarray:
    """Generate a smooth 2D Gaussian target peak at (cx_px, cy_px)."""
    hm = np.zeros((height, width), dtype=np.float32)
    rad = int(math.ceil(sigma * 3.5))
    x0 = max(0, int(cx_px) - rad)
    x1 = min(width, int(cx_px) + rad + 1)
    y0 = max(0, int(cy_px) - rad)
    y1 = min(height, int(cy_px) + rad + 1)
    if x0 >= x1 or y0 >= y1:
        return hm
    yy, xx = np.mgrid[y0:y1, x0:x1]
    dist2 = (xx - cx_px) ** 2 + (yy - cy_px) ** 2
    hm[y0:y1, x0:x1] = np.exp(-dist2 / (2.0 * sigma * sigma)).astype(np.float32)
    return hm


def _render_outdoor_background(
    rng: np.random.Generator,
    width: int,
    height: int,
) -> np.ndarray:
    bg = np.zeros((height, width, 3), dtype=np.float32)
    horizon = int(height * rng.uniform(0.36, 0.58))

    # Sky gradient: blue sky, bright overcast white, or golden-hour haze.
    sky_mode = rng.choice(["blue", "overcast", "bright_glare"])
    if sky_mode == "blue":
        top = np.array([0.24, 0.48, 0.85], dtype=np.float32) + rng.uniform(-0.08, 0.08, 3)
        bot = np.array([0.64, 0.78, 0.94], dtype=np.float32) + rng.uniform(-0.06, 0.06, 3)
    elif sky_mode == "overcast":
        top = np.array([0.74, 0.77, 0.80], dtype=np.float32) + rng.uniform(-0.06, 0.06, 3)
        bot = np.array([0.84, 0.86, 0.88], dtype=np.float32) + rng.uniform(-0.05, 0.05, 3)
    else:
        top = np.array([0.86, 0.89, 0.93], dtype=np.float32)
        bot = np.array([0.94, 0.95, 0.96], dtype=np.float32)

    t_sky = np.linspace(0.0, 1.0, max(1, horizon), dtype=np.float32)[:, None, None]
    bg[:horizon] = np.clip(top * (1.0 - t_sky) + bot * t_sky, 0.0, 1.0)

    # Fairway grass gradient.
    grass_top = np.array([0.16, 0.34, 0.14], dtype=np.float32) + rng.uniform(-0.05, 0.07, 3)
    grass_bot = np.array([0.25, 0.46, 0.18], dtype=np.float32) + rng.uniform(-0.05, 0.07, 3)
    t_g = np.linspace(0.0, 1.0, max(1, height - horizon), dtype=np.float32)[:, None, None]
    bg[horizon:] = np.clip(grass_top * (1.0 - t_g) + grass_bot * t_g, 0.0, 1.0)

    # Tree-line silhouettes along horizon.
    n_trees = int(rng.integers(5, 16))
    for _ in range(n_trees):
        tx = int(rng.integers(0, width))
        tw = int(rng.integers(14, 52))
        th = int(rng.integers(24, 95))
        y0 = max(0, horizon - th)
        y1 = min(height, horizon + int(rng.integers(4, 18)))
        x0 = max(0, tx - tw // 2)
        x1 = min(width, tx + tw // 2)
        tree_col = np.array(
            [rng.uniform(0.08, 0.18), rng.uniform(0.16, 0.30), rng.uniform(0.07, 0.16)],
            dtype=np.float32,
        )
        bg[y0:y1, x0:x1] = 0.72 * tree_col + 0.28 * bg[y0:y1, x0:x1]

    # Subtle sensor texture.
    bg += rng.normal(0.0, 0.012, size=bg.shape).astype(np.float32)
    return np.clip(bg, 0.0, 1.0)


def _draw_blurred_disc(
    frame: np.ndarray,
    cx: float,
    cy: float,
    vx: float,
    vy: float,
    rx: float,
    ry: float,
    color: np.ndarray,
    shutter_fraction: float,
    alpha: float = 0.92,
) -> None:
    """Composite a motion-blurred tilted disc streak via sub-frame supersampling."""
    h, w, _ = frame.shape
    steps = max(3, min(11, int(math.hypot(vx, vy) * shutter_fraction * 0.8) + 3))
    weight = alpha / steps

    for s in range(steps):
        u = (s / max(1, steps - 1)) - 0.5
        sx = cx + vx * shutter_fraction * u
        sy = cy + vy * shutter_fraction * u

        x0 = max(0, int(math.floor(sx - rx - 1)))
        x1 = min(w, int(math.ceil(sx + rx + 2)))
        y0 = max(0, int(math.floor(sy - ry - 1)))
        y1 = min(h, int(math.ceil(sy + ry + 2)))
        if x0 >= x1 or y0 >= y1:
            continue

        yy, xx = np.mgrid[y0:y1, x0:x1]
        norm_r2 = ((xx - sx) / max(0.6, rx)) ** 2 + ((yy - sy) / max(0.45, ry)) ** 2
        mask = np.clip(1.0 - norm_r2, 0.0, 1.0)
        mask = np.sqrt(mask)[..., None] * weight
        frame[y0:y1, x0:x1] = frame[y0:y1, x0:x1] * (1.0 - mask) + color * mask


def _shift_frame(frame: np.ndarray, dx: int, dy: int) -> np.ndarray:
    if dx == 0 and dy == 0:
        return frame.copy()
    out = np.roll(frame, shift=(dy, dx), axis=(0, 1))
    return out


def generate_synthetic_triplet(
    rng: np.random.Generator,
    width: int = INPUT_WIDTH,
    height: int = INPUT_HEIGHT,
    hard_negative_prob: float = 0.15,
) -> SyntheticTriplet:
    """Create one realistic 3-frame disc golf flight triplet + Gaussian heatmap target."""
    base_bg = _render_outdoor_background(rng, width, height)

    # Simulate slight tripod wind shake + minor auto-exposure drift across frames.
    shake_prev = (int(rng.integers(-1, 2)), int(rng.integers(-1, 2)))
    shake_next = (int(rng.integers(-1, 2)), int(rng.integers(-1, 2)))
    prev_rgb = np.clip(_shift_frame(base_bg, *shake_prev) + rng.uniform(-0.015, 0.015), 0.0, 1.0)
    mid_rgb = np.clip(base_bg.copy() + rng.normal(0.0, 0.008, base_bg.shape).astype(np.float32), 0.0, 1.0)
    next_rgb = np.clip(_shift_frame(base_bg, *shake_next) + rng.uniform(-0.015, 0.015), 0.0, 1.0)

    # Add 1-3 swaying foliage / background distractor blobs that shift only slightly.
    n_clutter = int(rng.integers(1, 4))
    for _ in range(n_clutter):
        lx = rng.uniform(0.05 * width, 0.95 * width)
        ly = rng.uniform(0.35 * height, 0.90 * height)
        col = np.array([rng.uniform(0.1, 0.35), rng.uniform(0.22, 0.48), rng.uniform(0.08, 0.25)], dtype=np.float32)
        _draw_blurred_disc(prev_rgb, lx, ly, 0.0, 0.0, 4.0, 4.0, col, 0.1, alpha=0.65)
        _draw_blurred_disc(mid_rgb, lx + rng.uniform(-1.5, 1.5), ly + rng.uniform(-1.0, 1.0), 0.0, 0.0, 4.0, 4.0, col, 0.1, alpha=0.65)
        _draw_blurred_disc(next_rgb, lx + rng.uniform(-1.5, 1.5), ly + rng.uniform(-1.0, 1.0), 0.0, 0.0, 4.0, 4.0, col, 0.1, alpha=0.65)

    if rng.random() < hard_negative_prob:
        return SyntheticTriplet(
            prev_rgb=prev_rgb,
            mid_rgb=mid_rgb,
            next_rgb=next_rgb,
            target_heatmap=np.zeros((height, width), dtype=np.float32),
            center_xy=None,
        )

    # Sample disc position, velocity, and slight aerodynamic curvature.
    cx = float(rng.uniform(0.08 * width, 0.92 * width))
    cy = float(rng.uniform(0.08 * height, 0.85 * height))
    speed = float(rng.uniform(4.0, 32.0))
    angle = float(rng.uniform(-math.pi, math.pi))
    vx = speed * math.cos(angle)
    vy = speed * math.sin(angle)
    ax = float(rng.uniform(-1.8, 1.8))
    ay = float(rng.uniform(0.2, 2.2))  # gravity + nose drop

    prev_x = cx - vx + 0.5 * ax
    prev_y = cy - vy + 0.5 * ay
    next_x = cx + vx + 0.5 * ax
    next_y = cy + vy + 0.5 * ay

    # Distance-scaled disc radius (edge-on thin profile).
    rx = float(rng.uniform(2.0, 11.5))
    ry = float(rx * rng.uniform(0.22, 0.55))
    shutter = float(rng.uniform(0.25, 0.65))

    palette = [
        np.array([0.98, 0.18, 0.68], dtype=np.float32),  # neon pink
        np.array([0.96, 0.94, 0.16], dtype=np.float32),  # chartreuse / yellow
        np.array([0.98, 0.42, 0.10], dtype=np.float32),  # bright orange
        np.array([0.16, 0.72, 0.98], dtype=np.float32),  # sky blue
        np.array([0.95, 0.95, 0.94], dtype=np.float32),  # white disc
        np.array([0.18, 0.18, 0.24], dtype=np.float32),  # dark rim against sky
    ]
    disc_color = palette[int(rng.integers(0, len(palette)))]

    _draw_blurred_disc(prev_rgb, prev_x, prev_y, vx, vy, rx * 1.03, ry * 1.03, disc_color, shutter)
    _draw_blurred_disc(mid_rgb, cx, cy, vx, vy, rx, ry, disc_color, shutter)
    _draw_blurred_disc(next_rgb, next_x, next_y, vx, vy, rx * 0.97, ry * 0.97, disc_color, shutter)

    sigma = max(2.2, min(4.5, rx * 0.45))
    heatmap = make_gaussian_heatmap(width, height, cx, cy, sigma=sigma)
    return SyntheticTriplet(
        prev_rgb=prev_rgb,
        mid_rgb=mid_rgb,
        next_rgb=next_rgb,
        target_heatmap=heatmap,
        center_xy=(cx / width, cy / height),
    )
