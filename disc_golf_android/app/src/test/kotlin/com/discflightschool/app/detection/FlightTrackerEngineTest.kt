package com.discflightschool.app.detection

import com.discflightschool.app.video.DecodedClipMetadata
import com.discflightschool.app.video.SequentialFrameSource
import com.discflightschool.core.detection.DetectionCancelledException
import com.discflightschool.core.detection.FlightCurves
import com.discflightschool.core.detection.RgbFrame
import com.discflightschool.core.geometry.Vec2
import com.discflightschool.core.model.FormFrame
import com.discflightschool.core.model.ThrowTypes
import com.discflightschool.core.tracking.TrackerSeedPoint
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FlightTrackerEngineTest {

    private fun renderFrame(width: Int, height: Int, tsMs: Long, discX: Double?, discY: Double?): RgbFrame {
        val rgb = ByteArray(width * height * 3)
        for (i in 0 until width * height) {
            rgb[i * 3] = 70.toByte()
            rgb[i * 3 + 1] = 120.toByte()
            rgb[i * 3 + 2] = 70.toByte()
        }
        if (discX != null && discY != null) {
            val cx = (discX * width).roundToInt()
            val cy = (discY * height).roundToInt()
            for (dy in -3..3) {
                for (dx in -3..3) {
                    val px = cx + dx
                    val py = cy + dy
                    if (px in 0 until width && py in 0 until height) {
                        val idx = (py * width + px) * 3
                        rgb[idx] = 250.toByte()
                        rgb[idx + 1] = 40.toByte()
                        rgb[idx + 2] = 180.toByte()
                    }
                }
            }
        }
        return RgbFrame(width, height, tsMs, rgb)
    }

    @Test
    fun `trackFlight runs single-pass sequential source and emits unified points and summary`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val fakeSource = object : SequentialFrameSource {
            override suspend fun decodeRange(
                videoPath: String,
                startMs: Long,
                endMs: Long?,
                targetFps: Double,
                maxWidth: Int,
                onProgress: ((Float) -> Unit)?,
                onFrame: suspend (RgbFrame, Int) -> Unit,
            ): DecodedClipMetadata {
                // Background frame + 16 frames of an RHBH Hyzer Arc
                onFrame(renderFrame(160, 90, 1_000L, null, null), 0)
                for (i in 1..16) {
                    val t = i / 16.0
                    val x = 0.60 - 0.28 * t * t
                    val y = 0.65 - 0.30 * t + 0.22 * t * t
                    onFrame(renderFrame(160, 90, 1_000L + i * 50L, x, y), i)
                    onProgress?.invoke(i / 16f)
                }
                return DecodedClipMetadata(
                    width = 1280,
                    height = 720,
                    durationMs = 2_000L,
                    fps = 20.0,
                    decodedFrameCount = 17,
                    usedHardwareCodec = true,
                )
            }
        }

        val engine = FlightTrackerEngine(frameSource = fakeSource, worker = dispatcher)
        var lastProgress = 0f
        val output = engine.trackFlight(
            videoPath = "/tmp/throw.mp4",
            throwType = ThrowTypes.BACKHAND,
            isLeftHanded = false,
            startMs = 1_000L,
            endMs = 2_000L,
            targetFps = 20.0,
            onProgress = { lastProgress = it },
        )

        assertFalse(output.isManualTouchUp)
        assertTrue(output.points.size >= 10)
        assertTrue(lastProgress >= 0.99f)
        assertEquals(FlightCurves.HYZER_ARC, output.summary.flightCurve)
        assertTrue((output.summary.hangTimeSeconds ?: 0.0) >= 0.4)
    }

    @Test
    fun `buildFromKeyframes produces smooth touch-up spline shifted onto trimStartMs timeline`() = runTest {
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
        val seeds = listOf(
            TrackerSeedPoint(frameIndex = 0, x = 0.45, y = 0.68),
            TrackerSeedPoint(frameIndex = 10, x = 0.56, y = 0.50),
            TrackerSeedPoint(frameIndex = 20, x = 0.62, y = 0.46),
            TrackerSeedPoint(frameIndex = 30, x = 0.52, y = 0.62),
        )
        val output = engine.buildFromKeyframes(
            videoPath = "/tmp/throw.mp4",
            keyframes = seeds,
            trimStartMs = 2_000L,
            fps = 30.0,
            throwType = ThrowTypes.BACKHAND,
            isLeftHanded = false,
            releaseTimestampMs = 2_000L,
        )

        assertTrue(output.isManualTouchUp)
        assertEquals(31, output.points.size)
        assertEquals(2_000L, output.points.first().timestampMs)
        assertEquals(3_000L, output.points.last().timestampMs)
        assertEquals(FlightCurves.S_CURVE, output.summary.flightCurve)
        assertFalse(output.quality.isLow)
    }

    @Test
    fun `extractReleaseSeed normalizes pixel landmarks and computes thrower body exclude box`() {
        val frame = FormFrame(
            timestampMs = 450L,
            imageWidth = 640.0,
            imageHeight = 360.0,
            keyPoints = mapOf(
                "PoseLandmarkType.rightWrist" to Vec2(384.0, 180.0),
                "PoseLandmarkType.leftShoulder" to Vec2(280.0, 140.0),
                "PoseLandmarkType.rightShoulder" to Vec2(330.0, 145.0),
                "PoseLandmarkType.leftHip" to Vec2(285.0, 220.0),
                "PoseLandmarkType.rightHip" to Vec2(325.0, 225.0),
                "PoseLandmarkType.rightAnkle" to Vec2(320.0, 320.0),
            ),
        )
        val seed = FlightTrackerEngine.extractReleaseSeed(
            frames = listOf(frame),
            phaseFrameIndices = mapOf("release" to 0),
            isLeftHanded = false,
            analysisStartMs = 1_500L,
        )

        assertNotNull(seed)
        assertEquals(1_950L, seed!!.timestampMs)
        assertEquals(0.6, seed.x, 1e-6)
        assertEquals(0.5, seed.y, 1e-6)
        assertNotNull(seed.throwerExcludeBox)
    }

    @Test
    fun `trackFlight translates coroutine cancellation into DetectionCancelledException`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val cancellingSource = object : SequentialFrameSource {
            override suspend fun decodeRange(
                videoPath: String,
                startMs: Long,
                endMs: Long?,
                targetFps: Double,
                maxWidth: Int,
                onProgress: ((Float) -> Unit)?,
                onFrame: suspend (RgbFrame, Int) -> Unit,
            ): DecodedClipMetadata? {
                throw CancellationException("user cancelled")
            }
        }
        val engine = FlightTrackerEngine(frameSource = cancellingSource, worker = dispatcher)
        var caughtCancelled = false
        try {
            engine.trackFlight(videoPath = "/tmp/throw.mp4")
        } catch (_: DetectionCancelledException) {
            caughtCancelled = true
        }
        assertTrue(caughtCancelled)
    }
}
