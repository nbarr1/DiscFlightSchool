package com.discflightschool.app.detection

import com.discflightschool.app.video.DecodedClipMetadata
import com.discflightschool.app.video.SequentialFrameSource
import com.discflightschool.core.detection.CurveControlHandle
import com.discflightschool.core.detection.DiscDetection
import com.discflightschool.core.detection.DiscDetectorBackend
import com.discflightschool.core.detection.ReleaseSeed
import com.discflightschool.core.detection.RgbFrame
import com.discflightschool.core.model.ThrowTypes
import kotlin.math.abs
import kotlin.math.exp
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WasbAndHybridBackendTest {

    @Test
    fun `packTripletNhwc produces 13 channels with non-zero signed MDD motion polarity`() {
        val w = 32
        val h = 18
        val bg = ByteArray(w * h * 3) { 80.toByte() }
        val mid = bg.copyOf()
        // Paint a bright disc patch in the center of mid frame only.
        for (y in 7..10) {
            for (x in 14..18) {
                val off = (y * w + x) * 3
                mid[off] = 240.toByte()
                mid[off + 1] = 240.toByte()
                mid[off + 2] = 240.toByte()
            }
        }
        val fPrev = RgbFrame(w, h, 0L, bg)
        val fMid = RgbFrame(w, h, 33L, mid)
        val fNext = RgbFrame(w, h, 66L, bg)

        val packed = WasbHeatmapCodec.packTripletNhwc(fPrev, fMid, fNext)
        assertEquals(WasbHeatmapCodec.INPUT_ELEMENT_COUNT, packed.size)

        // Inspect center pixel of the 512x288 packed tensor.
        val cy = WasbHeatmapCodec.INPUT_HEIGHT / 2
        val cx = WasbHeatmapCodec.INPUT_WIDTH / 2
        val base = (cy * WasbHeatmapCodec.INPUT_WIDTH + cx) * WasbHeatmapCodec.INPUT_CHANNELS
        // Channel 9 = max(0, Y_mid - Y_prev), Channel 11 = max(0, Y_mid - Y_next)
        assertTrue("Expected positive MDD prev diff > 0.4, got ${packed[base + 9]}", packed[base + 9] > 0.4f)
        assertEquals(0f, packed[base + 10], 1e-4f)
        assertTrue("Expected positive MDD next diff > 0.4, got ${packed[base + 11]}", packed[base + 11] > 0.4f)
        assertEquals(0f, packed[base + 12], 1e-4f)
    }

    @Test
    fun `decodeHeatmapPeaks extracts sub-pixel peak accurately on 1-ch and 3-ch outputs`() {
        val w = 64
        val h = 36
        val targetX = 41.3
        val targetY = 14.7

        // 1-channel heatmap
        val hm1 = FloatArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val dx = x - targetX
                val dy = y - targetY
                hm1[y * w + x] = exp(-(dx * dx + dy * dy) / 6.0).toFloat()
            }
        }
        val peaks1 = WasbHeatmapCodec.decodeHeatmapPeaks(
            rawOutput = hm1,
            width = w,
            height = h,
            frameIndex = 7,
            timestampMs = 233L,
        )
        assertEquals(1, peaks1.size)
        assertEquals(7, peaks1[0].frameIndex)
        assertTrue(abs(peaks1[0].x - (targetX + 0.5) / w) < 0.025)
        assertTrue(abs(peaks1[0].y - (targetY + 0.5) / h) < 0.035)

        // 3-channel BlurBall-style output (channel 0 = heatmap, 1..2 = blur orientation)
        val hm3 = FloatArray(w * h * 3)
        for (i in hm1.indices) {
            hm3[i * 3] = hm1[i]
            hm3[i * 3 + 1] = 0.5f
            hm3[i * 3 + 2] = -0.5f
        }
        val peaks3 = WasbHeatmapCodec.decodeHeatmapPeaks(
            rawOutput = hm3,
            width = w,
            height = h,
            frameIndex = 8,
            timestampMs = 266L,
        )
        assertEquals(1, peaks3.size)
        assertEquals(peaks1[0].x, peaks3[0].x, 1e-6)
        assertEquals(peaks1[0].y, peaks3[0].y, 1e-6)
    }

    @Test
    fun `HybridDiscDetectorBackend falls back cleanly when ML model is absent and closes ML backend when present`() {
        val fallbackHybrid = HybridDiscDetectorBackend(mlBackendProvider = { null })
        assertEquals("TemporalMotionV2", fallbackHybrid.name)
        fallbackHybrid.close()

        var closed = false
        val fakeMl = object : DiscDetectorBackend, AutoCloseable {
            override val name: String = "WASB-Lite (LiteRT)"
            override val confidenceFloor: Double = 0.25
            override fun reset(seed: ReleaseSeed?) = Unit
            override fun detectFrame(frame: RgbFrame, frameIndex: Int): List<DiscDetection> = listOf(
                DiscDetection(frameIndex, 0.5, 0.4, 0.02, 0.02, 0.9, frame.timestampMs),
            )
            override fun close() {
                closed = true
            }
        }
        val mlHybrid = HybridDiscDetectorBackend(mlBackendProvider = { fakeMl })
        assertEquals("WASB-Lite (LiteRT)", mlHybrid.name)
        val dets = mlHybrid.detectFrame(RgbFrame(8, 8, 100L, ByteArray(8 * 8 * 3)), 1)
        assertEquals(1, dets.size)
        mlHybrid.close()
        assertTrue(closed)
    }

    @Test
    fun `FlightTrackerEngine buildFromCurveHandles evaluates smooth trajectory and metrics`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val unusedSource = object : SequentialFrameSource {
            override suspend fun decodeRange(
                videoPath: String,
                startMs: Long,
                endMs: Long?,
                targetFps: Double,
                maxWidth: Int,
                onProgress: ((Float) -> Unit)?,
                onFrame: suspend (RgbFrame, Int) -> Unit,
            ): DecodedClipMetadata? = null
        }
        val engine = FlightTrackerEngine(frameSource = unusedSource, worker = dispatcher)
        val handles = listOf(
            CurveControlHandle("release", "Release", 1_000L, 0.40, 0.72),
            CurveControlHandle("early", "Early", 1_300L, 0.50, 0.52),
            CurveControlHandle("apex", "Apex", 1_650L, 0.58, 0.42),
            CurveControlHandle("fade", "Fade", 2_000L, 0.54, 0.54),
            CurveControlHandle("landing", "Landing", 2_400L, 0.42, 0.68),
        )
        val out = engine.buildFromCurveHandles(
            handles = handles,
            throwType = ThrowTypes.BACKHAND,
            isLeftHanded = false,
            releaseTimestampMs = 1_000L,
        )
        assertTrue(out.isManualTouchUp)
        assertEquals("CurveNudge", out.backendName)
        assertTrue(out.points.size >= 30)
        assertTrue((out.summary.hangTimeSeconds ?: 0.0) >= 1.2)
    }
}
