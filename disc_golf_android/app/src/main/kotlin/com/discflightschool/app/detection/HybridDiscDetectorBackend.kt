package com.discflightschool.app.detection

import android.content.Context
import com.discflightschool.core.detection.DiscDetection
import com.discflightschool.core.detection.DiscDetectorBackend
import com.discflightschool.core.detection.ReleaseSeed
import com.discflightschool.core.detection.RgbFrame
import com.discflightschool.core.detection.TripodMotionDiscDetector

/**
 * Automatic hybrid [DiscDetectorBackend] that transparently upgrades to
 * [WasbLiteDiscDetector] (LiteRT FP16) whenever `wasb_lite_disc_fp16.tflite`
 * is present in app assets or `files/models/`, and cleanly falls back to the
 * zero-weight camera-stabilized [TripodMotionDiscDetector] otherwise.
 */
class HybridDiscDetectorBackend(
    private val mlBackendProvider: () -> DiscDetectorBackend?,
    private val fallbackProvider: () -> DiscDetectorBackend = { TripodMotionDiscDetector() },
) : DiscDetectorBackend, AutoCloseable {

    private var active: DiscDetectorBackend? = null

    private fun resolveActive(): DiscDetectorBackend {
        active?.let { return it }
        val chosen = runCatching { mlBackendProvider() }.getOrNull() ?: fallbackProvider()
        active = chosen
        return chosen
    }

    override val name: String
        get() = resolveActive().name

    override val confidenceFloor: Double
        get() = resolveActive().confidenceFloor

    override fun reset(seed: ReleaseSeed?) {
        resolveActive().reset(seed)
    }

    override fun detectFrame(frame: RgbFrame, frameIndex: Int): List<DiscDetection> =
        resolveActive().detectFrame(frame, frameIndex)

    override fun flush(): List<DiscDetection> =
        resolveActive().flush()

    override fun close() {
        val current = active
        active = null
        if (current is AutoCloseable) {
            runCatching { current.close() }
        }
    }

    companion object {
        fun forContext(context: Context): HybridDiscDetectorBackend {
            val appContext = context.applicationContext
            return HybridDiscDetectorBackend(
                mlBackendProvider = { WasbLiteDiscDetector.createOrNull(appContext) },
                fallbackProvider = { TripodMotionDiscDetector() },
            )
        }
    }
}
