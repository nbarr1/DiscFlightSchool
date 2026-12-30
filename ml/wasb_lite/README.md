# WASB-Lite Disc Flight Tracker (Training & Android LiteRT Export)

MIT-licensed **WASB-Lite + TrackNetV5 MDD** 3-frame temporal disc detector built specifically for **Disc Flight School**'s 100% offline Android app (`< 100 MB` AAB budget).

## Why This Architecture?
- **3-frame temporal input + signed polarity Motion Direction Decoupling (`[1, 288, 512, 13]` NHWC):** Takes 3 consecutive RGB frames `(t-1, t, t+1)` plus 4 signed luminance polarity channels (`pos/neg` diffs vs `t-1` and `t+1`), matching Android's [`WasbHeatmapCodec`](../../disc_golf_android/app/src/main/kotlin/com/discflightschool/app/detection/WasbLiteDiscDetector.kt) bit-for-bit.
- **High-resolution stride-1 HRNet + SE blocks (~1.35M params, ~2.7–3.2 MB FP16 `.tflite`):** Keeps tiny 4–12 px downrange discs alive without aggressive stride-4 downsampling, and exports in **FP16** (avoiding static `w8a8` INT8 small-object collapse).
- **Zero license risk:** Clean MIT code + your own field throws + procedural synthetic pretraining (no AGPL-3.0 Ultralytics weights, no non-commercial datasets).

## Quickstart (Google Colab Free T4 GPU or Local Python 3.11+)

```bash
cd ml/wasb_lite
pip install -e ".[export,dev]"
pytest
```

### 1. Pre-train on Synthetic Outdoor Disc Flights (Immediate Baseline)
```bash
python -m wasb_lite.train \
    --epochs 25 \
    --batch-size 8 \
    --train-samples 4000 \
    --val-samples 400 \
    --out-dir runs/wasb_lite_synth
```

### 2. Fine-Tune on Your Real Field Clips (Highest Accuracy!)
1. Record 20–50 throws on a 3/4 rear-oblique tripod in Disc Flight School (mix blue sky, bright overcast, and wooded fairways).
2. Use **Nudge curve** (5 handles) or **1-tap touch-up** to verify each flight path cleanly.
3. Tap **Export training label** inside the Flight Tracking card (saves `<clip>.json` in `wasb_clip_v1` schema).
4. Copy the `.mp4` videos and matching `.json` sidecars into a single folder (e.g., `real_clips/`) and run:
```bash
python -m wasb_lite.train \
    --real-clips-dir ./real_clips \
    --real-ratio 0.6 \
    --epochs 30 \
    --train-samples 5000 \
    --val-samples 500 \
    --out-dir runs/wasb_lite_field
```

### 3. Export to Android LiteRT & Drop Into the App
```bash
python -m wasb_lite.export_litert \
    --checkpoint runs/wasb_lite_field/wasb_lite_best.pt \
    --output ../../disc_golf_android/app/src/main/assets/models/wasb_lite_disc_fp16.tflite
```
Once `wasb_lite_disc_fp16.tflite` is placed in `disc_golf_android/app/src/main/assets/models/` (or sideloaded to `Android/data/com.discflightschool.app/files/models/wasb_lite_disc_fp16.tflite` via `adb push`), `HybridDiscDetectorBackend` automatically detects and runs **WASB-Lite (LiteRT)** on-device!
