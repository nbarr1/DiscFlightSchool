package com.discflightschool.app.video

import android.graphics.Bitmap
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.Log
import androidx.core.graphics.scale
import com.discflightschool.core.detection.RgbFrame
import com.discflightschool.core.video.FrameSampling
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Metadata returned after decoding a clip range through [SequentialFrameSource]. */
data class DecodedClipMetadata(
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val fps: Double,
    val decodedFrameCount: Int,
    val usedHardwareCodec: Boolean,
)

/**
 * Single-pass streaming video frame source.
 *
 * Unlike [FrameSource] (which seeks per frame and writes JPEGs to cache),
 * [SequentialFrameSource] streams downscaled upright [RgbFrame] buffers directly
 * to a consumer callback in timestamp order with zero temporary disk I/O.
 */
interface SequentialFrameSource {
    suspend fun decodeRange(
        videoPath: String,
        startMs: Long = 0L,
        endMs: Long? = null,
        targetFps: Double = 30.0,
        maxWidth: Int = DEFAULT_WORKING_WIDTH,
        onProgress: ((Float) -> Unit)? = null,
        onFrame: suspend (RgbFrame, Int) -> Unit,
    ): DecodedClipMetadata?

    companion object {
        /**
         * Default working width for flight tracking. Raised from 320 to 640 so
         * downrange discs (8-14 px in 1080p) stay above the ~3 px appearance floor
         * while keeping single-pass decode and temporal detection fast on mobile.
         */
        const val DEFAULT_WORKING_WIDTH = 640
    }
}

/**
 * Hardware-accelerated sequential decoder backed by `MediaExtractor` +
 * `MediaCodec` (`COLOR_FormatYUV420Flexible`), with a graceful in-memory
 * `MediaMetadataRetriever` fallback for codecs or clips where YUV output images
 * are unavailable.
 *
 * Eliminates the repeated I-frame re-seek overhead and JPEG cache churn of
 * random-access frame extraction while honoring video rotation metadata so
 * downstream detectors always receive upright frames.
 */
class SequentialFrameDecoder(
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : SequentialFrameSource {

    override suspend fun decodeRange(
        videoPath: String,
        startMs: Long,
        endMs: Long?,
        targetFps: Double,
        maxWidth: Int,
        onProgress: ((Float) -> Unit)?,
        onFrame: suspend (RgbFrame, Int) -> Unit,
    ): DecodedClipMetadata? = withContext(io) {
        currentCoroutineContext().ensureActive()
        val safeStartMs = startMs.coerceAtLeast(0L)
        val safeFps = targetFps.coerceIn(5.0, 60.0)
        val safeMaxWidth = maxWidth.coerceIn(64, 1280)

        val codecResult = try {
            decodeWithMediaCodec(
                videoPath = videoPath,
                startMs = safeStartMs,
                endMs = endMs,
                targetFps = safeFps,
                maxWidth = safeMaxWidth,
                onProgress = onProgress,
                onFrame = onFrame,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Hardware sequential decode failed; falling back to retriever", e)
            null
        }

        if (codecResult != null && codecResult.decodedFrameCount > 0) {
            return@withContext codecResult
        }

        decodeWithRetrieverFallback(
            videoPath = videoPath,
            startMs = safeStartMs,
            endMs = endMs,
            targetFps = safeFps,
            maxWidth = safeMaxWidth,
            onProgress = onProgress,
            onFrame = onFrame,
        )
    }

    private suspend fun decodeWithMediaCodec(
        videoPath: String,
        startMs: Long,
        endMs: Long?,
        targetFps: Double,
        maxWidth: Int,
        onProgress: ((Float) -> Unit)?,
        onFrame: suspend (RgbFrame, Int) -> Unit,
    ): DecodedClipMetadata? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(videoPath)
            val trackIndex = selectVideoTrack(extractor) ?: return null
            extractor.selectTrack(trackIndex)
            val format = extractor.getTrackFormat(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null

            val storedWidth = if (format.containsKey(MediaFormat.KEY_WIDTH)) format.getInteger(MediaFormat.KEY_WIDTH) else 0
            val storedHeight = if (format.containsKey(MediaFormat.KEY_HEIGHT)) format.getInteger(MediaFormat.KEY_HEIGHT) else 0
            if (storedWidth <= 0 || storedHeight <= 0) return null

            val rotation = readRotationDegrees(format, videoPath)
            val (displayW, displayH) = if (rotation == 90 || rotation == 270) {
                storedHeight to storedWidth
            } else {
                storedWidth to storedHeight
            }
            val (outW, outH) = scaledEvenDimensions(displayW, displayH, maxWidth)

            val durationMs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                (format.getLong(MediaFormat.KEY_DURATION) / 1000L).coerceAtLeast(0L)
            } else {
                0L
            }
            val sourceFps = readFrameRate(format) ?: targetFps
            val effectiveEndMs = when {
                endMs != null && durationMs > 0L -> min(endMs, durationMs)
                endMs != null -> endMs
                durationMs > 0L -> durationMs
                else -> startMs + DEFAULT_MAX_WINDOW_MS
            }.coerceAtLeast(startMs)
            val spanMs = max(1L, effectiveEndMs - startMs)

            format.setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
            )

            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(format, null, null, 0)
                start()
            }

            if (startMs > 0L) {
                extractor.seekTo(startMs * 1000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var frameIndex = 0
            var lastEmittedPtsMs = Long.MIN_VALUE
            val minIntervalMs = (1000.0 / targetFps).toLong().coerceAtLeast(1L)
            var emptyOutputSpins = 0

            while (!outputDone) {
                currentCoroutineContext().ensureActive()

                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inIndex >= 0) {
                        val inBuf = codec.getInputBuffer(inIndex)
                        if (inBuf != null) {
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(
                                    inIndex,
                                    0,
                                    0,
                                    0L,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                                )
                                inputDone = true
                            } else {
                                val sampleTimeUs = extractor.sampleTime
                                codec.queueInputBuffer(inIndex, 0, sampleSize, sampleTimeUs, 0)
                                extractor.advance()
                                if (sampleTimeUs / 1000L > effectiveEndMs + END_MARGIN_MS) {
                                    // Still feed EOS on next pass to flush trailing frames.
                                    inputDone = true
                                    val eosIndex = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                                    if (eosIndex >= 0) {
                                        codec.queueInputBuffer(
                                            eosIndex,
                                            0,
                                            0,
                                            0L,
                                            MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                val outIndex = codec.dequeueOutputBuffer(bufferInfo, CODEC_TIMEOUT_US)
                when {
                    outIndex >= 0 -> {
                        emptyOutputSpins = 0
                        val ptsMs = bufferInfo.presentationTimeUs / 1000L
                        val isEos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0

                        var rgbFrame: RgbFrame? = null
                        if (!isEos && bufferInfo.size > 0 && ptsMs >= startMs) {
                            if (ptsMs > effectiveEndMs) {
                                outputDone = true
                            } else if (lastEmittedPtsMs == Long.MIN_VALUE || ptsMs - lastEmittedPtsMs >= minIntervalMs - 4L) {
                                val image = try {
                                    codec.getOutputImage(outIndex)
                                } catch (_: Exception) {
                                    null
                                }
                                if (image != null) {
                                    try {
                                        rgbFrame = yuvImageToRgbFrame(
                                            image = image,
                                            outW = outW,
                                            outH = outH,
                                            rotation = rotation,
                                            timestampMs = ptsMs,
                                        )
                                    } finally {
                                        image.close()
                                    }
                                }
                            }
                        }

                        codec.releaseOutputBuffer(outIndex, false)

                        if (rgbFrame != null) {
                            onFrame(rgbFrame, frameIndex)
                            frameIndex++
                            lastEmittedPtsMs = ptsMs
                            val progress = ((ptsMs - startMs).toFloat() / spanMs.toFloat()).coerceIn(0f, 1f)
                            onProgress?.invoke(progress)
                        }

                        if (isEos) outputDone = true
                    }
                    outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        emptyOutputSpins++
                        if (inputDone && emptyOutputSpins > MAX_EMPTY_OUTPUT_SPINS) {
                            outputDone = true
                        }
                    }
                    else -> {
                        // INFO_OUTPUT_FORMAT_CHANGED or deprecated INFO_OUTPUT_BUFFERS_CHANGED.
                        emptyOutputSpins = 0
                    }
                }
            }

            onProgress?.invoke(1f)
            return DecodedClipMetadata(
                width = displayW,
                height = displayH,
                durationMs = durationMs,
                fps = min(sourceFps, targetFps),
                decodedFrameCount = frameIndex,
                usedHardwareCodec = true,
            )
        } finally {
            try {
                codec?.stop()
            } catch (_: Exception) {
                // Best-effort shutdown.
            }
            try {
                codec?.release()
            } catch (_: Exception) {
                // Best-effort shutdown.
            }
            try {
                extractor.release()
            } catch (_: Exception) {
                // Best-effort shutdown.
            }
        }
    }

    private suspend fun decodeWithRetrieverFallback(
        videoPath: String,
        startMs: Long,
        endMs: Long?,
        targetFps: Double,
        maxWidth: Int,
        onProgress: ((Float) -> Unit)?,
        onFrame: suspend (RgbFrame, Int) -> Unit,
    ): DecodedClipMetadata? {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(videoPath)
            val durationMs = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val storedW = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: return null
            val storedH = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: return null
            val rotation = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0
            val (displayW, displayH) = if (rotation == 90 || rotation == 270) {
                storedH to storedW
            } else {
                storedW to storedH
            }
            val (outW, outH) = scaledEvenDimensions(displayW, displayH, maxWidth)

            val fallbackFps = min(targetFps, FALLBACK_MAX_FPS)
            val timestamps = FrameSampling.sampleTimestamps(
                fps = fallbackFps,
                maxFrames = FALLBACK_MAX_FRAMES,
                startMs = startMs,
                endMs = endMs,
                durationMs = durationMs.takeIf { it > 0L },
            )
            if (timestamps.isEmpty()) return null

            var emitted = 0
            for ((idx, tsMs) in timestamps.withIndex()) {
                currentCoroutineContext().ensureActive()
                val rawBitmap = try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                        retriever.getScaledFrameAtTime(
                            tsMs * 1000L,
                            MediaMetadataRetriever.OPTION_CLOSEST,
                            outW,
                            outH,
                        )
                    } else {
                        retriever.getFrameAtTime(
                            tsMs * 1000L,
                            MediaMetadataRetriever.OPTION_CLOSEST,
                        )
                    }
                } catch (_: Exception) {
                    null
                } ?: continue

                val sizedBitmap = if (rawBitmap.width != outW || rawBitmap.height != outH) {
                    val scaled = rawBitmap.scale(outW, outH)
                    if (scaled !== rawBitmap) rawBitmap.recycle()
                    scaled
                } else {
                    rawBitmap
                }

                val rgbFrame = bitmapToRgbFrame(sizedBitmap, tsMs)
                sizedBitmap.recycle()
                onFrame(rgbFrame, emitted)
                emitted++
                onProgress?.invoke((idx + 1).toFloat() / timestamps.size.toFloat())
            }

            return DecodedClipMetadata(
                width = displayW,
                height = displayH,
                durationMs = durationMs,
                fps = fallbackFps,
                decodedFrameCount = emitted,
                usedHardwareCodec = false,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Retriever fallback failed for $videoPath", e)
            return null
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
                // Best-effort cleanup.
            }
        }
    }

    private fun selectVideoTrack(extractor: MediaExtractor): Int? {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)
            if (mime != null && mime.startsWith("video/")) return i
        }
        return null
    }

    private fun readRotationDegrees(format: MediaFormat, videoPath: String): Int {
        if (format.containsKey(MediaFormat.KEY_ROTATION)) {
            return normalizeRotation(format.getInteger(MediaFormat.KEY_ROTATION))
        }
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(videoPath)
            val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            normalizeRotation(rot)
        } catch (_: Exception) {
            0
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
                // Best-effort cleanup.
            }
        }
    }

    private fun readFrameRate(format: MediaFormat): Double? {
        if (!format.containsKey(MediaFormat.KEY_FRAME_RATE)) return null
        return try {
            format.getInteger(MediaFormat.KEY_FRAME_RATE).toDouble().takeIf { it in 5.0..240.0 }
        } catch (_: Exception) {
            try {
                format.getFloat(MediaFormat.KEY_FRAME_RATE).toDouble().takeIf { it in 5.0..240.0 }
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun yuvImageToRgbFrame(
        image: Image,
        outW: Int,
        outH: Int,
        rotation: Int,
        timestampMs: Long,
    ): RgbFrame? {
        val planes = image.planes
        if (planes.size < 3) return null

        val crop = image.cropRect
        val cropLeft = crop.left
        val cropTop = crop.top
        val cropW = crop.width().coerceAtLeast(1)
        val cropH = crop.height().coerceAtLeast(1)

        val yPlane = planes[0]
        val uPlane = planes[1]
        val vPlane = planes[2]
        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer

        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride
        val uRowStride = uPlane.rowStride
        val uPixelStride = uPlane.pixelStride
        val vRowStride = vPlane.rowStride
        val vPixelStride = vPlane.pixelStride
        val yLimit = yBuf.limit()
        val uLimit = uBuf.limit()
        val vLimit = vBuf.limit()

        val rgb = ByteArray(outW * outH * 3)
        var outIdx = 0

        for (dy in 0 until outH) {
            val vNorm = (dy + 0.5) / outH.toDouble()
            for (dx in 0 until outW) {
                val uNorm = (dx + 0.5) / outW.toDouble()
                val (su, sv) = when (rotation) {
                    90 -> vNorm to (1.0 - uNorm)
                    180 -> (1.0 - uNorm) to (1.0 - vNorm)
                    270 -> (1.0 - vNorm) to uNorm
                    else -> uNorm to vNorm
                }
                val sx = (cropLeft + (su * cropW).toInt()).coerceIn(cropLeft, cropLeft + cropW - 1)
                val sy = (cropTop + (sv * cropH).toInt()).coerceIn(cropTop, cropTop + cropH - 1)

                val yPos = sy * yRowStride + sx * yPixelStride
                val uvX = sx shr 1
                val uvY = sy shr 1
                val uPos = uvY * uRowStride + uvX * uPixelStride
                val vPos = uvY * vRowStride + uvX * vPixelStride

                val yVal = if (yPos in 0 until yLimit) (yBuf.get(yPos).toInt() and 0xFF) else 128
                val uVal = if (uPos in 0 until uLimit) (uBuf.get(uPos).toInt() and 0xFF) - 128 else 0
                val vVal = if (vPos in 0 until vLimit) (vBuf.get(vPos).toInt() and 0xFF) - 128 else 0

                // Integer BT.601 YUV -> RGB conversion.
                val c = (yVal - 16).coerceAtLeast(0)
                val r = ((298 * c + 409 * vVal + 128) shr 8).coerceIn(0, 255)
                val g = ((298 * c - 100 * uVal - 208 * vVal + 128) shr 8).coerceIn(0, 255)
                val b = ((298 * c + 516 * uVal + 128) shr 8).coerceIn(0, 255)

                rgb[outIdx++] = r.toByte()
                rgb[outIdx++] = g.toByte()
                rgb[outIdx++] = b.toByte()
            }
        }

        return RgbFrame(width = outW, height = outH, timestampMs = timestampMs, rgb = rgb)
    }

    private fun bitmapToRgbFrame(bitmap: Bitmap, timestampMs: Long): RgbFrame {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val rgb = ByteArray(w * h * 3)
        var out = 0
        for (px in pixels) {
            rgb[out++] = ((px shr 16) and 0xFF).toByte()
            rgb[out++] = ((px shr 8) and 0xFF).toByte()
            rgb[out++] = (px and 0xFF).toByte()
        }
        return RgbFrame(width = w, height = h, timestampMs = timestampMs, rgb = rgb)
    }

    companion object {
        private const val TAG = "SequentialFrameDecoder"
        private const val CODEC_TIMEOUT_US = 10_000L
        private const val END_MARGIN_MS = 250L
        private const val DEFAULT_MAX_WINDOW_MS = 8_000L
        private const val MAX_EMPTY_OUTPUT_SPINS = 60
        private const val FALLBACK_MAX_FPS = 15.0
        private const val FALLBACK_MAX_FRAMES = 90

        internal fun normalizeRotation(degrees: Int): Int = ((degrees % 360) + 360) % 360

        internal fun scaledEvenDimensions(
            displayWidth: Int,
            displayHeight: Int,
            maxWidth: Int,
        ): Pair<Int, Int> {
            val scale = if (displayWidth > maxWidth) maxWidth.toDouble() / displayWidth.toDouble() else 1.0
            val w = ((displayWidth * scale).roundToInt() and 0xFFFFFFFE.toInt()).coerceAtLeast(16)
            val h = ((displayHeight * scale).roundToInt() and 0xFFFFFFFE.toInt()).coerceAtLeast(16)
            return w to h
        }
    }
}
