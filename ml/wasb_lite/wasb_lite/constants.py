"""Shared input/output tensor contract matching Android WasbHeatmapCodec.kt."""

INPUT_WIDTH: int = 512
INPUT_HEIGHT: int = 288
# 3x RGB (9 ch) + 4 TrackNetV5 signed luminance polarity diff channels = 13 ch.
INPUT_CHANNELS: int = 13
MODEL_FILENAME: str = "wasb_lite_disc_fp16.tflite"
SCHEMA_VERSION: str = "wasb_clip_v1"
