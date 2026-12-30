"""Train WASB-Lite + TrackNetV5 MDD 3-frame disc tracker on synthetic + real clips.

Example (Colab T4 or local GPU):
    python -m wasb_lite.train \
        --real-clips-dir ./my_field_clips \
        --epochs 25 \
        --train-samples 4000 \
        --val-samples 400 \
        --out-dir ./runs/wasb_lite_v1
"""

from __future__ import annotations

import argparse
import math
from pathlib import Path

import torch
import torch.nn as nn
from torch.utils.data import DataLoader

from .dataset import DiscTripletDataset
from .model import WasbLiteDiscNet, count_parameters


class WeightedHeatmapFocalLoss(nn.Module):
    """WASB / CenterNet-style penalty-reduced focal loss for tiny Gaussian peaks."""

    def __init__(self, alpha: float = 2.0, beta: float = 4.0) -> None:
        super().__init__()
        self.alpha = alpha
        self.beta = beta

    def forward(self, pred: torch.Tensor, target: torch.Tensor) -> torch.Tensor:
        eps = 1e-6
        pred = pred.clamp(eps, 1.0 - eps)
        pos_mask = (target >= 0.8).float()
        neg_weights = torch.pow(1.0 - target, self.beta)

        pos_loss = -torch.log(pred) * torch.pow(1.0 - pred, self.alpha) * pos_mask
        neg_loss = -torch.log(1.0 - pred) * torch.pow(pred, self.alpha) * neg_weights * (1.0 - pos_mask)

        num_pos = pos_mask.sum().clamp(min=1.0)
        return (pos_loss.sum() + neg_loss.sum()) / num_pos


@torch.no_grad()
def evaluate_5px_f1(
    model: nn.Module,
    loader: DataLoader,
    device: torch.device,
    threshold: float = 0.35,
    tol_px: float = 5.0,
) -> dict[str, float]:
    """Compute TrackNet/WASB standard 5-pixel-tolerance Precision, Recall, and F1."""
    model.eval()
    tp = fp = fn = tn = 0

    for x, y in loader:
        x = x.to(device)
        preds = model(x)[:, 0].cpu()
        targets = y[:, 0]

        for b in range(preds.shape[0]):
            pmap = preds[b]
            tmap = targets[b]

            p_max = float(pmap.max().item())
            t_max = float(tmap.max().item())
            has_gt = t_max >= 0.5
            has_pred = p_max >= threshold

            if not has_gt and not has_pred:
                tn += 1
            elif not has_gt and has_pred:
                fp += 1
            elif has_gt and not has_pred:
                fn += 1
            else:
                p_flat = int(pmap.argmax().item())
                t_flat = int(tmap.argmax().item())
                w = pmap.shape[1]
                px, py = p_flat % w, p_flat // w
                tx, ty = t_flat % w, t_flat // w
                if math.hypot(px - tx, py - ty) <= tol_px:
                    tp += 1
                else:
                    fp += 1
                    fn += 1

    precision = tp / max(1, tp + fp)
    recall = tp / max(1, tp + fn)
    f1 = 2.0 * precision * recall / max(1e-9, precision + recall)
    return {
        "precision": precision,
        "recall": recall,
        "f1": f1,
        "tp": float(tp),
        "fp": float(fp),
        "fn": float(fn),
        "tn": float(tn),
    }


def main() -> None:
    parser = argparse.ArgumentParser(description="Train WASB-Lite disc tracker.")
    parser.add_argument("--real-clips-dir", type=Path, default=None, help="Directory with wasb_clip_v1 JSON + MP4 clips.")
    parser.add_argument("--real-ratio", type=float, default=0.5, help="Fraction of real clips when available.")
    parser.add_argument("--epochs", type=int, default=20)
    parser.add_argument("--batch-size", type=int, default=8)
    parser.add_argument("--lr", type=float, default=1.5e-3)
    parser.add_argument("--train-samples", type=int, default=2000)
    parser.add_argument("--val-samples", type=int, default=256)
    parser.add_argument("--base-channels", type=int, default=32)
    parser.add_argument("--out-dir", type=Path, default=Path("runs/wasb_lite"))
    args = parser.parse_args()

    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    args.out_dir.mkdir(parents=True, exist_ok=True)

    train_ds = DiscTripletDataset(
        num_samples=args.train_samples,
        real_clips_dir=args.real_clips_dir,
        real_sample_prob=args.real_ratio,
        seed=42,
        augment=True,
    )
    val_ds = DiscTripletDataset(
        num_samples=args.val_samples,
        real_clips_dir=args.real_clips_dir,
        real_sample_prob=args.real_ratio,
        seed=9001,
        augment=False,
    )

    train_loader = DataLoader(train_ds, batch_size=args.batch_size, shuffle=True, num_workers=0)
    val_loader = DataLoader(val_ds, batch_size=args.batch_size, shuffle=False, num_workers=0)

    model = WasbLiteDiscNet(base_channels=args.base_channels).to(device)
    print(f"WASB-Lite params: {count_parameters(model):,} | device: {device}")
    print(f"Real clip triplets loaded: {len(train_ds.real_samples)}")

    criterion = WeightedHeatmapFocalLoss()
    optimizer = torch.optim.AdamW(model.parameters(), lr=args.lr, weight_decay=1e-4)
    scheduler = torch.optim.lr_scheduler.CosineAnnealingLR(optimizer, T_max=max(1, args.epochs))

    best_f1 = -1.0
    for epoch in range(1, args.epochs + 1):
        model.train()
        running_loss = 0.0
        for x, y in train_loader:
            x = x.to(device)
            y = y.to(device)
            optimizer.zero_grad(set_to_none=True)
            pred = model(x)
            loss = criterion(pred[:, :1], y)
            loss.backward()
            torch.nn.utils.clip_grad_norm_(model.parameters(), 2.0)
            optimizer.step()
            running_loss += float(loss.item())
        scheduler.step()

        metrics = evaluate_5px_f1(model, val_loader, device)
        avg_loss = running_loss / max(1, len(train_loader))
        print(
            f"Epoch {epoch:02d}/{args.epochs} | loss={avg_loss:.4f} | "
            f"P={metrics['precision']:.3f} R={metrics['recall']:.3f} F1@5px={metrics['f1']:.3f}"
        )

        if metrics["f1"] >= best_f1:
            best_f1 = metrics["f1"]
            ckpt_path = args.out_dir / "wasb_lite_best.pt"
            torch.save(
                {
                    "state_dict": model.state_dict(),
                    "base_channels": args.base_channels,
                    "best_f1": best_f1,
                    "epoch": epoch,
                },
                ckpt_path,
            )

    print(f"Training complete. Best F1@5px={best_f1:.4f}. Saved to {args.out_dir / 'wasb_lite_best.pt'}")


if __name__ == "__main__":
    main()
