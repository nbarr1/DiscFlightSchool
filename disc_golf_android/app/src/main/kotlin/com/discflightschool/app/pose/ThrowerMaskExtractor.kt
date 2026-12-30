package com.discflightschool.app.pose

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.discflightschool.core.detection.RgbFrame
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.Segmenter
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Timestamped foreground person alpha mask extracted via on-device ML Kit
 * Selfie Segmentation so the broadcast flight ribbon can render *behind* the
 * thrower's body and follow-through arm (matching Shot Tracer Pro / JomezPro).
 */
data class TimestampedPersonMask(
    val timestampMs: Long,
    val maskBitmap: ImageBitmap,
)

/**
 * Looks up the nearest cached person foreground mask within [maxDeltaMs] of
 * the active playback timestamp.
 */
object PersonMaskLookup {
    const val DEFAULT_MAX_DELTA_MS = 180L

    fun nearestMask(
        masks: List<TimestampedPersonMask>,
        positionMs: Long,
        maxDeltaMs: Long = DEFAULT_MAX_DELTA_MS,
    ): ImageBitmap? {
        if (masks.isEmpty()) return null
        var best: TimestampedPersonMask? = null
        var bestDelta = Long.MAX_VALUE
        for (item in masks) {
            val d = abs(item.timestampMs - positionMs)
            if (d < bestDelta) {
                bestDelta = d
                best = item
            }
        }
        return if (bestDelta <= maxDeltaMs) best?.maskBitmap else null
    }
}

/**
 * Offline ML Kit Selfie Segmentation wrapper that turns sampled throw/release
 * frames into lightweight alpha-mask [ImageBitmap]s for `BlendMode.DstOut`
 * foreground compositing in `FlightTrackOverlay`.
 */
class ThrowerMaskExtractor(
    private val worker: CoroutineDispatcher = Dispatchers.Default,
) : AutoCloseable {

    private val segmenter: Segmenter by lazy {
        val options = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.STREAM_MODE)
            .enableRawSizeMask()
            .build()
        Segmentation.getClient(options)
    }

    /**
     * Run on-device person segmentation on a single upright [RgbFrame] and
     * return an alpha-channel [ImageBitmap] where white alpha = foreground person.
     */
    suspend fun extractMask(
        frame: RgbFrame,
        confidenceThreshold: Float = 0.55f,
    ): TimestampedPersonMask? = withContext(worker) {
        val inputBitmap = rgbFrameToBitmap(frame)
        try {
            val inputImage = InputImage.fromBitmap(inputBitmap, 0)
            val mask = suspendCancellableCoroutine { cont ->
                segmenter.process(inputImage)
                    .addOnSuccessListener { result ->
                        if (cont.isActive) cont.resume(result)
                    }
                    .addOnFailureListener { err ->
                        if (cont.isActive) cont.resumeWithException(err)
                    }
            }

            val mw = mask.width
            val mh = mask.height
            if (mw <= 0 || mh <= 0) return@withContext null

            val buffer = mask.buffer
            buffer.rewind()
            val pixels = IntArray(mw * mh)
            var foregroundCount = 0
            val softSpan = (1f - confidenceThreshold).coerceAtLeast(0.15f)
            for (i in 0 until mw * mh) {
                val conf = buffer.float
                if (conf >= confidenceThreshold) {
                    val alpha = (((conf - confidenceThreshold) / softSpan).coerceIn(0f, 1f) * 255f).toInt()
                    pixels[i] = Color.argb(alpha, 255, 255, 255)
                    foregroundCount++
                } else {
                    pixels[i] = Color.TRANSPARENT
                }
            }
            if (foregroundCount < (mw * mh) / 200) {
                return@withContext null
            }

            val maskBmp = Bitmap.createBitmap(pixels, mw, mh, Bitmap.Config.ARGB_8888)
            TimestampedPersonMask(
                timestampMs = frame.timestampMs,
                maskBitmap = maskBmp.asImageBitmap(),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Selfie segmentation failed for frame at ${frame.timestampMs}ms", e)
            null
        } finally {
            inputBitmap.recycle()
        }
    }

    override fun close() {
        runCatching { segmenter.close() }
    }

    companion object {
        private const val TAG = "ThrowerMaskExtractor"

        private fun rgbFrameToBitmap(frame: RgbFrame): Bitmap {
            val w = frame.width
            val h = frame.height
            val rgb = frame.rgb
            val pixels = IntArray(w * h)
            var i = 0
            var c = 0
            while (i < pixels.size) {
                val r = rgb[c].toInt() and 0xFF
                val g = rgb[c + 1].toInt() and 0xFF
                val b = rgb[c + 2].toInt() and 0xFF
                pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                i++
                c += 3
            }
            return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        }
    }
}
