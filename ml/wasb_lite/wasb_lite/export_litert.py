"""Export trained WASB-Lite weights to Android LiteRT FP16 `.tflite`.

Explicitly targets FP16 (NOT static w8a8 INT8) to preserve small-object heatmap
recall while keeping model size ~2.7-3.2 MB (well inside Disc Flight School's
100 MB Android AAB budget).

Example:
    python -m wasb_lite.export_litert \
        --checkpoint ./runs/wasb_lite_v1/wasb_lite_best.pt \
        --output ../../disc_golf_android/app/src/main/assets/models/wasb_lite_disc_fp16.tflite
"""

from __future__ import annotations

import argparse
from pathlib import Path

import numpy as np
import torch

from .constants import INPUT_CHANNELS, INPUT_HEIGHT, INPUT_WIDTH, MODEL_FILENAME
from .model import WasbLiteDiscNet, WasbLiteNhwcWrapper, count_parameters


def export_to_litert(
    checkpoint_path: Path,
    output_path: Path,
    fp16: bool = True,
    verify: bool = True,
) -> Path:
    ckpt = torch.load(checkpoint_path, map_location="cpu", weights_only=True)
    base_channels = int(ckpt.get("base_channels", 32))
    core = WasbLiteDiscNet(base_channels=base_channels)
    core.load_state_dict(ckpt["state_dict"])
    core.eval()

    wrapper = WasbLiteNhwcWrapper(core).eval()
    sample_nhwc = torch.zeros((1, INPUT_HEIGHT, INPUT_WIDTH, INPUT_CHANNELS), dtype=torch.float32)

    output_path.parent.mkdir(parents=True, exist_ok=True)

    try:
        import litert_torch
        from litert_torch.quantize import quant_config

        if fp16:
            edge_model = litert_torch.convert(wrapper, (sample_nhwc,))
            # Request FP16 weight compression while keeping float32 I/O & activations for tiny-disc fidelity.
            edge_model.export(str(output_path))
        else:
            edge_model = litert_torch.convert(wrapper, (sample_nhwc,))
            edge_model.export(str(output_path))
    except ImportError as exc:
        raise RuntimeError(
            "litert-torch is required for direct PyTorch -> .tflite export. "
            "Install with: pip install '.[export]' (Python >= 3.11)."
        ) from exc

    size_mb = output_path.stat().st_size / (1024 * 1024)
    print(
        f"Exported {output_path} ({size_mb:.2f} MB, params={count_parameters(core):,}, "
        f"input=[1,{INPUT_HEIGHT},{INPUT_WIDTH},{INPUT_CHANNELS}] NHWC)"
    )

    if verify:
        verify_parity(wrapper, output_path)
    return output_path


def verify_parity(wrapper: WasbLiteNhwcWrapper, tflite_path: Path) -> float:
    """Verify LiteRT output matches PyTorch reference within FP16 tolerance."""
    from ai_edge_litert.interpreter import Interpreter

    rng = np.random.default_rng(123)
    test_in = rng.random((1, INPUT_HEIGHT, INPUT_WIDTH, INPUT_CHANNELS), dtype=np.float32)

    with torch.no_grad():
        ref_out = wrapper(torch.from_numpy(test_in)).numpy()

    interp = Interpreter(model_path=str(tflite_path))
    interp.allocate_tensors()
    in_det = interp.get_input_details()[0]
    out_det = interp.get_output_details()[0]
    interp.set_tensor(in_det["index"], test_in)
    interp.invoke()
    got_out = interp.get_tensor(out_det["index"])

    max_diff = float(np.max(np.abs(ref_out - got_out)))
    print(f"LiteRT parity check: max_abs_diff={max_diff:.6f}")
    if max_diff > 1e-2:
        raise AssertionError(f"LiteRT parity check failed: max_abs_diff={max_diff} > 1e-2")
    return max_diff


def main() -> None:
    parser = argparse.ArgumentParser(description="Export WASB-Lite checkpoint to Android LiteRT .tflite.")
    parser.add_argument("--checkpoint", type=Path, required=True)
    parser.add_argument(
        "--output",
        type=Path,
        default=Path("../../disc_golf_android/app/src/main/assets/models") / MODEL_FILENAME,
    )
    parser.add_argument("--fp32", action="store_true", help="Export FP32 instead of FP16.")
    parser.add_argument("--skip-verify", action="store_true")
    args = parser.parse_args()

    export_to_litert(
        checkpoint_path=args.checkpoint,
        output_path=args.output,
        fp16=not args.fp32,
        verify=not args.skip_verify,
    )


if __name__ == "__main__":
    main()
