package com.discflightschool.core

import com.discflightschool.core.detection.FlightCurves
import com.discflightschool.core.detection.FlightMetricsAnalyzer
import com.discflightschool.core.detection.FlightTrackingPipeline
import com.discflightschool.core.detection.NormalizedBox
import com.discflightschool.core.detection.ReleaseSeed
import com.discflightschool.core.detection.RgbFrame
import com.discflightschool.core.detection.TripodMotionDiscDetector
import com.discflightschool.core.model.ThrowTypes
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * End-to-end pure-JVM tests of [TripodMotionDiscDetector] + [FlightTrackingPipeline]
 * on synthetic tripod video frames (static sky/grass background + bright moving
 * disc + follow-through distractor inside thrower box).
 */
class TripodMotionDiscDetectorTest {

    private fun renderScene(
        width: Int,
        height: Int,
        timestampMs: Long,
        discXNorm: Double?,
        discYNorm: Double?,
        discRadiusPx: Int = 3,
        distractorBox: NormalizedBox? = null,
    ): RgbFrame {
        val rgb = ByteArray(width * height * 3)
        val horizon = (height * 0.45).toInt()
        for (y in 0 until height) {
            val isSky = y < horizon
            for (x in 0 until width) {
                val idx = (y * width + x) * 3
                if (isSky) {
                    rgb[idx] = 110.toByte()
                    rgb[idx + 1] = 150.toByte()
                    rgb[idx + 2] = 205.toByte()
                } else {
                    rgb[idx] = 52.toByte()
                    rgb[idx + 1] = 108.toByte()
                    rgb[idx + 2] = 48.toByte()
                }
            }
        }

        // Optional moving body distractor inside thrower box (large blob > 2% area)
        if (distractorBox != null) {
            val x1 = (distractorBox.x1 * width).roundToInt().coerceIn(0, width - 1)
            val x2 = (distractorBox.x2 * width).roundToInt().coerceIn(0, width - 1)
            val y1 = (distractorBox.y1 * height).roundToInt().coerceIn(0, height - 1)
            val y2 = (distractorBox.y2 * height).roundToInt().coerceIn(0, height - 1)
            for (y in y1..y2) {
                for (x in x1..x2) {
                    val idx = (y * width + x) * 3
                    rgb[idx] = 210.toByte()
                    rgb[idx + 1] = 210.toByte()
                    rgb[idx + 2] = 210.toByte()
                }
            }
        }

        // Bright neon pink disc
        if (discXNorm != null && discYNorm != null) {
            val cx = (discXNorm * width).roundToInt()
            val cy = (discYNorm * height).roundToInt()
            for (dy in -discRadiusPx..discRadiusPx) {
                for (dx in -discRadiusPx..discRadiusPx) {
                    if (dx * dx + dy * dy <= discRadiusPx * discRadiusPx) {
                        val px = cx + dx
                        val py = cy + dy
                        if (px in 0 until width && py in 0 until height) {
                            val idx = (py * width + px) * 3
                            rgb[idx] = 250.toByte()
                            rgb[idx + 1] = 35.toByte()
                            rgb[idx + 2] = 180.toByte()
                        }
                    }
                }
            }
        }

        return RgbFrame(width = width, height = height, timestampMs = timestampMs, rgb = rgb)
    }

    @Test
    fun `tracks bright moving disc from release wrist across an S-curve while ignoring thrower follow-through`() {
        val width = 160
        val height = 90
        val fps = 30.0
        val throwerBox = NormalizedBox(0.28, 0.50, 0.45, 0.92)
        val seed = ReleaseSeed(
            timestampMs = 1_000L,
            x = 0.52,
            y = 0.62,
            throwerExcludeBox = throwerBox,
        )

        val pipeline = FlightTrackingPipeline(
            backend = TripodMotionDiscDetector(),
            fps = fps,
        )
        pipeline.reset(seed)

        // Frame 0: clean background just before release
        pipeline.processFrame(renderScene(width, height, 967L, discXNorm = null, discYNorm = null), 0)

        // Frames 1..25: RHBH S-curve — turns right (+X) then fades back cleanly (-X), climbing then descending
        val groundTruth = ArrayList<Triple<Int, Double, Double>>()
        for (i in 1..25) {
            val t = i / 25.0
            val discX = 0.52 + 0.14 * kotlin.math.sin(t * Math.PI * 0.90)
            val discY = 0.62 - 0.34 * t + 0.28 * t * t
            groundTruth += Triple(i, discX, discY)
            // Add a large thrower follow-through distractor inside throwerBox on frames 1..10
            val distractor = if (i <= 10) {
                NormalizedBox(0.30 + i * 0.003, 0.52, 0.42 + i * 0.003, 0.88)
            } else {
                null
            }
            val frame = renderScene(
                width = width,
                height = height,
                timestampMs = 1_000L + (i * 33L),
                discXNorm = discX,
                discYNorm = discY,
                distractorBox = distractor,
            )
            pipeline.processFrame(frame, i)
        }

        val result = pipeline.finish(videoWidth = width.toDouble(), videoHeight = height.toDouble())
        assertTrue(
            "Expected at least 15 tracked detections, got ${result.detections.size}",
            result.detections.size >= 15,
        )

        // Verify tracked centroids stay accurate to synthetic disc positions
        val truthByFrame = groundTruth.associate { it.first to (it.second to it.third) }
        val errors = result.detections.mapNotNull { det ->
            val gt = truthByFrame[det.frameIndex] ?: return@mapNotNull null
            hypot(det.x - gt.first, det.y - gt.second)
        }
        assertTrue(errors.isNotEmpty())
        val meanError = errors.average()
        assertTrue("Expected mean normalized tracking error < 0.03, got $meanError", meanError < 0.03)

        // Verify downstream FlightMetricsAnalyzer classifies the recovered path cleanly
        val points = result.toFlightTrackPoints(baseTimestampMs = 0L)
        val analyzed = FlightMetricsAnalyzer.analyze(
            points = points,
            throwType = ThrowTypes.BACKHAND,
            isLeftHanded = false,
            releaseTimestampMs = 1_000L,
        )
        assertEquals(FlightCurves.S_CURVE, analyzed.summary.flightCurve)
        assertTrue((analyzed.summary.hangTimeSeconds ?: 0.0) >= 0.5)
    }

    @Test
    fun `returns empty detections cleanly on static scene with no moving disc`() {
        val pipeline = FlightTrackingPipeline(
            backend = TripodMotionDiscDetector(),
            fps = 30.0,
        )
        pipeline.reset(ReleaseSeed(timestampMs = 0L, x = 0.5, y = 0.5))

        for (i in 0..10) {
            val frame = renderScene(160, 90, i * 33L, discXNorm = null, discYNorm = null)
            pipeline.processFrame(frame, i)
        }

        val result = pipeline.finish()
        assertTrue(result.detections.isEmpty())
    }

    @Test
    fun `bridges brief occlusion gap via OC-SORT and Trajectory interpolation`() {
        val width = 160
        val height = 90
        val pipeline = FlightTrackingPipeline(
            backend = TripodMotionDiscDetector(),
            fps = 30.0,
        )
        pipeline.reset(ReleaseSeed(timestampMs = 0L, x = 0.20, y = 0.65))
        pipeline.processFrame(renderScene(width, height, 0L, null, null), 0)

        for (i in 1..18) {
            // Hide disc behind a "tree" on frames 8..10
            val occluded = i in 8..10
            val x = 0.20 + i * 0.035
            val y = 0.65 - i * 0.02
            pipeline.processFrame(
                renderScene(
                    width = width,
                    height = height,
                    timestampMs = i * 33L,
                    discXNorm = if (occluded) null else x,
                    discYNorm = if (occluded) null else y,
                ),
                i,
            )
        }

        val result = pipeline.finish()
        assertTrue("Expected bridged track across occlusion, got ${result.detections.size}", result.detections.size >= 12)
        // Confirm frames 9 is filled smoothly between pre- and post-occlusion positions
        val bridged = result.detectionAtFrame(9)
        assertTrue(bridged != null)
        if (bridged != null) {
            val expectedX = 0.20 + 9 * 0.035
            assertTrue(abs(bridged.x - expectedX) < 0.04)
        }
    }
}
