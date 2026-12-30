"""MIT-licensed WASB-Lite + TrackNetV5 MDD + BlurBall SE temporal heatmap model.

Architecture highlights (grounded in WASB BMVC 2023, BlurBall 2025, and TrackNetV5 2025):
- Preserves full spatial resolution (288x512) in the primary branch (no aggressive
  stride-4 stem downsampling that erases 4-10 px distant flying discs).
- Consumes 13 channels: 3 consecutive RGB frames (9 ch) + 4 signed luminance
  polarity channels (TrackNetV5 Motion Direction Decoupling: pos/neg diffs vs t-1
  and t+1), explicitly encoding both motion occurrence and flight direction.
- Multi-scale HRNet-style fusion across 1x, 1/2x, and 1/4x scales with Squeeze-
  and-Excitation (SE) channel gating to isolate tiny high-speed disc streaks
  from blowing foliage and bright sky glare.
- Compact ~1.35M parameters (~2.7 MB as LiteRT FP16), fitting comfortably inside
  Disc Flight School's <100 MB Android AAB budget with zero commercial license
  restrictions.
"""

from __future__ import annotations

import torch
import torch.nn as nn
import torch.nn.functional as F

from .constants import INPUT_CHANNELS


class SqueezeExcite(nn.Module):
    def __init__(self, channels: int, reduction: int = 4) -> None:
        super().__init__()
        mid = max(8, channels // reduction)
        self.fc1 = nn.Conv2d(channels, mid, kernel_size=1)
        self.fc2 = nn.Conv2d(mid, channels, kernel_size=1)

    def forward(self, x: torch.Tensor) -> torch.Tensor:
        w = x.mean(dim=(2, 3), keepdim=True)
        w = F.relu(self.fc1(w), inplace=True)
        w = torch.sigmoid(self.fc2(w))
        return x * w


class ResidualSEBlock(nn.Module):
    def __init__(self, in_ch: int, out_ch: int, stride: int = 1) -> None:
        super().__init__()
        self.conv1 = nn.Conv2d(in_ch, out_ch, 3, stride=stride, padding=1, bias=False)
        self.bn1 = nn.BatchNorm2d(out_ch)
        self.conv2 = nn.Conv2d(out_ch, out_ch, 3, stride=1, padding=1, bias=False)
        self.bn2 = nn.BatchNorm2d(out_ch)
        self.se = SqueezeExcite(out_ch)
        self.shortcut = (
            nn.Sequential(
                nn.Conv2d(in_ch, out_ch, 1, stride=stride, bias=False),
                nn.BatchNorm2d(out_ch),
            )
            if stride != 1 or in_ch != out_ch
            else nn.Identity()
        )

    def forward(self, x: torch.Tensor) -> torch.Tensor:
        out = F.relu(self.bn1(self.conv1(x)), inplace=True)
        out = self.bn2(self.conv2(out))
        out = self.se(out)
        return F.relu(out + self.shortcut(x), inplace=True)


class MultiScaleFusionStage(nn.Module):
    """3-branch HRNet-style high-res + mid-res + low-res fusion block."""

    def __init__(self, c1: int, c2: int, c3: int) -> None:
        super().__init__()
        self.b1 = ResidualSEBlock(c1, c1)
        self.b2 = ResidualSEBlock(c2, c2)
        self.b3 = ResidualSEBlock(c3, c3)

        # Cross-scale projections (using simple bilinear upsample + 1x1 conv for clean LiteRT export).
        self.down_1_to_2 = nn.Sequential(
            nn.Conv2d(c1, c2, 3, stride=2, padding=1, bias=False),
            nn.BatchNorm2d(c2),
        )
        self.down_2_to_3 = nn.Sequential(
            nn.Conv2d(c2, c3, 3, stride=2, padding=1, bias=False),
            nn.BatchNorm2d(c3),
        )
        self.up_2_to_1 = nn.Sequential(
            nn.Conv2d(c2, c1, 1, bias=False),
            nn.BatchNorm2d(c1),
        )
        self.up_3_to_1 = nn.Sequential(
            nn.Conv2d(c3, c1, 1, bias=False),
            nn.BatchNorm2d(c1),
        )
        self.up_3_to_2 = nn.Sequential(
            nn.Conv2d(c3, c2, 1, bias=False),
            nn.BatchNorm2d(c2),
        )

    def forward(
        self, x1: torch.Tensor, x2: torch.Tensor, x3: torch.Tensor
    ) -> tuple[torch.Tensor, torch.Tensor, torch.Tensor]:
        y1 = self.b1(x1)
        y2 = self.b2(x2)
        y3 = self.b3(x3)

        f1 = F.relu(
            y1
            + F.interpolate(self.up_2_to_1(y2), size=y1.shape[-2:], mode="bilinear", align_corners=False)
            + F.interpolate(self.up_3_to_1(y3), size=y1.shape[-2:], mode="bilinear", align_corners=False),
            inplace=True,
        )
        f2 = F.relu(
            y2
            + self.down_1_to_2(y1)
            + F.interpolate(self.up_3_to_2(y3), size=y2.shape[-2:], mode="bilinear", align_corners=False),
            inplace=True,
        )
        f3 = F.relu(y3 + self.down_2_to_3(y2), inplace=True)
        return f1, f2, f3


class WasbLiteDiscNet(nn.Module):
    """Lightweight (~1.35M param) high-resolution 3-frame disc heatmap tracker."""

    def __init__(
        self,
        in_channels: int = INPUT_CHANNELS,
        base_channels: int = 32,
        blur_head: bool = False,
    ) -> None:
        super().__init__()
        c1 = base_channels
        c2 = base_channels * 2
        c3 = base_channels * 4
        self.blur_head = blur_head

        # High-resolution stride-1 stem (preserves 288x512 tiny disc detail).
        self.stem = nn.Sequential(
            nn.Conv2d(in_channels, c1, 3, stride=1, padding=1, bias=False),
            nn.BatchNorm2d(c1),
            nn.ReLU(inplace=True),
            ResidualSEBlock(c1, c1),
        )

        self.branch2_init = ResidualSEBlock(c1, c2, stride=2)
        self.branch3_init = ResidualSEBlock(c2, c3, stride=2)

        self.stage1 = MultiScaleFusionStage(c1, c2, c3)
        self.stage2 = MultiScaleFusionStage(c1, c2, c3)

        self.refine = nn.Sequential(
            nn.Conv2d(c1 + c2 + c3, c1 * 2, 3, padding=1, bias=False),
            nn.BatchNorm2d(c1 * 2),
            nn.ReLU(inplace=True),
            ResidualSEBlock(c1 * 2, c1),
        )

        out_ch = 3 if blur_head else 1
        self.head = nn.Conv2d(c1, out_ch, kernel_size=1)

    def forward(self, x: torch.Tensor) -> torch.Tensor:
        x1 = self.stem(x)
        x2 = self.branch2_init(x1)
        x3 = self.branch3_init(x2)

        x1, x2, x3 = self.stage1(x1, x2, x3)
        x1, x2, x3 = self.stage2(x1, x2, x3)

        fused = torch.cat(
            [
                x1,
                F.interpolate(x2, size=x1.shape[-2:], mode="bilinear", align_corners=False),
                F.interpolate(x3, size=x1.shape[-2:], mode="bilinear", align_corners=False),
            ],
            dim=1,
        )
        feat = self.refine(fused)
        logits = self.head(feat)
        if self.blur_head:
            # Channel 0: sigmoid heatmap; Channels 1..2: tanh blur-orientation (cos2θ, sin2θ)
            hm = torch.sigmoid(logits[:, :1])
            orient = torch.tanh(logits[:, 1:])
            return torch.cat([hm, orient], dim=1)
        return torch.sigmoid(logits)


class WasbLiteNhwcWrapper(nn.Module):
    """Export wrapper exposing NHWC [1, 288, 512, 13] -> [1, 288, 512, C] for Android LiteRT."""

    def __init__(self, core: WasbLiteDiscNet) -> None:
        super().__init__()
        self.core = core

    def forward(self, nhwc_input: torch.Tensor) -> torch.Tensor:
        nchw = nhwc_input.permute(0, 3, 1, 2).contiguous()
        out_nchw = self.core(nchw)
        return out_nchw.permute(0, 2, 3, 1).contiguous()


def count_parameters(model: nn.Module) -> int:
    return sum(p.numel() for p in model.parameters() if p.requires_grad)
