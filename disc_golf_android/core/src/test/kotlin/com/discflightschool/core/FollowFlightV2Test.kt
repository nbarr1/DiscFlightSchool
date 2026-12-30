package com.discflightschool.core

import com.discflightschool.core.detection.CameraMotionEstimator
import com.discflightschool.core.detection.CameraMotionFrame
import com.discflightschool.core.detection.DiscDetection
import com.discflightschool.core.detection.FlightCurveEditor
import com.discflightschool.core.detection.FlightDatasetExporter
import com.discflightschool.core.detection.FlightTrackingPipeline
import com.discflightschool.core.detection.NormalizedBox
import com.discflightschool.core.detection.ReleaseSeed
import com.discflightschool.core.detection.RgbFrame
import com.discflightschool.core.detection.Trajectory
import com.discflightschool.core.detection.TripodMotionDiscDetector
import com.discflightschool.core.detection.WasbTrainingClipExport
import com.discflightschool.core.model.FlightTrackPoint
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests covering Phase 1-3 core upgrades:
 * - Sparse background [CameraMotionEstimator] stabilization
 * - Camera-stabilized 3-frame temporal intersection under shake + exposure drift
 * - Multi-hypothesis trajectory linking across 10-frame tree occlusions
 * - Bidirectional RTS Kalman smoothing + outlier spike rejection
 * - 5-handle [FlightCurveEditor] spline re-evaluation
 * - `wasb_clip_v1` [FlightDatasetExporter] serialization
 */
class FollowFlightV2Test {

    private fun renderTexturedScene(
        width: Int,
        height: Int,
        tsMs: Long,
        camShiftX: Int = 0,
        camShiftY: Int = 0,
        exposureBias: Int = 0,
        discXNorm: Double? = null,
        discYNorm: Double? = null,
        discRadiusPx: Int = 3,
    ): RgbFrame {
        val rgb = ByteArray(width * height * 3)
        for (y in 0 until height) {
            val wy = y - camShiftY
            for (x in 0 until width) {
                val wx = x - camShiftX
                // Textured checkerboard/tree-bark pattern so GMC patches have crisp gradients.
                val pattern = (((wx / 6) + (wy / 6)) and 1) * 38 + ((wx * 7 + wy * 11) and 15)
                val baseR = (65 + pattern + exposureBias).coerceIn(0, 255)
                val baseG = (105 + pattern + exposureBias).coerceIn(0, 255)
                val baseB = (72 + pattern + exposureBias).coerceIn(0, 255)
                val idx = (y * width + x) * 3
                rgb[idx] = baseR.toByte()
                rgb[idx + 1] = baseG.toByte()
                rgb[idx + 2] = baseB.toByte()
            }
        }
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
                            rgb[idx] = 252.toByte()
                            rgb[idx + 1] = 40.toByte()
                            rgb[idx + 2] = 175.toByte()
                        }
                    }
                }
            }
        }
        return RgbFrame(width, height, tsMs, rgb)
    }

    @Test
    fun `CameraMotionEstimator recovers known background pan accurately`() {
        val est = CameraMotionEstimator()
        val w = 160
        val h = 90
        val f0 = renderTexturedScene(w, h, 0L, camShiftX = 0, camShiftY = 0)
        val f1 = renderTexturedScene(w, h, 33L, camShiftX = 2, camShiftY = -1)
        val f2 = renderTexturedScene(w, h, 66L, camShiftX = 4, camShiftY = -2)

        val m0 = est.estimate(f0, 0)
        val m1 = est.estimate(f1, 1)
        val m2 = est.estimate(f2, 2)

        assertEquals(0.0, m0.dx, 1e-6)
        assertEquals(2.0 / w, m1.dx, 0.008)
        assertEquals(-1.0 / h, m1.dy, 0.012)
        assertEquals(4.0 / w, m2.cumulativeDx, 0.012)
        assertEquals(-2.0 / h, m2.cumulativeDy, 0.018)
        assertTrue(m1.inlierCount >= 3)

        val (wx, wy) = CameraMotionFrame.compensate(0.5, 0.5, m0, m2)
        assertEquals(0.5 + m2.cumulativeDx, wx, 1e-6)
        assertEquals(0.5 + m2.cumulativeDy, wy, 1e-6)
    }

    @Test
    fun `temporal 3-frame pipeline tracks disc through tripod shake and exposure drift`() {
        val w = 160
        val h = 90
        val seed = ReleaseSeed(
            timestampMs = 1_000L,
            x = 0.22,
            y = 0.68,
            throwerExcludeBox = NormalizedBox(0.05, 0.50, 0.18, 0.95),
        )
        val pipeline = FlightTrackingPipeline(backend = TripodMotionDiscDetector(), fps = 30.0)
        pipeline.reset(seed)

        pipeline.processFrame(renderTexturedScene(w, h, 967L, camShiftX = 0, camShiftY = 0), 0)

        val truth = HashMap<Int, Pair<Double, Double>>()
        for (i in 1..22) {
            val t = i / 22.0
            // Simulate 1-2 px wind wobble + gradual exposure drift across frames.
            val shakeX = if (i % 4 == 0) 1 else if (i % 4 == 2) -1 else 0
            val exposure = (i / 3) * 2
            val worldX = 0.22 + 0.58 * t
            val worldY = 0.68 - 0.34 * t + 0.24 * t * t
            val obsX = (worldX + shakeX.toDouble() / w).coerceIn(0.05, 0.95)
            truth[i] = obsX to worldY
            pipeline.processFrame(
                renderTexturedScene(
                    width = w,
                    height = h,
                    tsMs = 1_000L + i * 33L,
                    camShiftX = shakeX,
                    camShiftY = 0,
                    exposureBias = exposure,
                    discXNorm = obsX,
                    discYNorm = worldY,
                ),
                i,
            )
        }

        val result = pipeline.finish(w.toDouble(), h.toDouble())
        assertTrue("Expected >= 14 tracked points, got ${result.detections.size}", result.detections.size >= 14)
        assertEquals(23, result.cameraMotions.size)

        val errors = result.detections.mapNotNull { det ->
            val gt = truth[det.frameIndex] ?: return@mapNotNull null
            hypot(det.x - gt.first, det.y - gt.second)
        }
        assertTrue("Mean error too high: ${errors.average()}", errors.average() < 0.035)
    }

    @Test
    fun `multi-hypothesis linker bridges 10-frame tree occlusion and RTS removes single-frame spike`() {
        val candidates = LinkedHashMap<Int, List<DiscDetection>>()
        for (f in 0..26) {
            // Hide disc behind a tree on frames 10..19 (10-frame occlusion!).
            if (f in 10..19) {
                // Inject random foliage false positives far from the arc during occlusion.
                candidates[f] = listOf(
                    DiscDetection(f, 0.12 + (f % 3) * 0.01, 0.82, 0.02, 0.02, 0.45, f * 33L),
                )
                continue
            }
            val t = f / 26.0
            val trueX = 0.18 + 0.65 * t
            val trueY = 0.65 - 0.36 * sin(t * Math.PI)
            // Inject a 1-frame spike on frame 5 to test RTS spike rejection.
            val detY = if (f == 5) trueY + 0.14 else trueY
            val conf = if (f == 5) 0.40 else 0.88
            candidates[f] = listOf(
                DiscDetection(f, trueX, detY, 0.02, 0.02, conf, f * 33L),
                DiscDetection(f, 0.88, 0.85, 0.02, 0.02, 0.50, f * 33L), // stationary clutter
            )
        }

        val linked = Trajectory.selectBestMultiHypothesisTrajectory(
            perFrameCandidates = candidates,
            seed = ReleaseSeed(0L, 0.18, 0.65),
        )
        assertTrue("Expected track to span across 10-frame occlusion", linked.last().frameIndex >= 25)
        assertEquals(0, linked.first().frameIndex)

        val smoothed = Trajectory.smoothDetectionsRts(linked)
        val frame5 = smoothed.firstOrNull { it.frameIndex == 5 }
        // Frame 5 spike should have been rejected before smoothing!
        assertTrue(frame5 == null || abs(frame5.y - (0.65 - 0.36 * sin((5.0 / 26.0) * Math.PI))) < 0.04)

        val bridged = Trajectory.interpolateDetectionsSpline(smoothed, fps = 30.0)
        assertEquals(27, bridged.size)
        val midOcclusion = bridged.first { it.frameIndex == 14 }
        assertFalse(midOcclusion.isReal)
        val expectedMidY = 0.65 - 0.36 * sin((14.0 / 26.0) * Math.PI)
        assertEquals(expectedMidY, midOcclusion.y, 0.045)
    }

    @Test
    fun `FlightCurveEditor extracts 5 handles and smoothly warps spline when apex is nudged`() {
        val original = (0..30).map { i ->
            val t = i / 30.0
            FlightTrackPoint(
                timestampMs = 1_000L + i * 33L,
                x = 0.20 + 0.60 * t,
                y = 0.70 - 0.35 * sin(t * Math.PI),
                confidence = 0.9,
            )
        }

        val handles = FlightCurveEditor.extractHandles(original, handleCount = 5)
        assertEquals(5, handles.size)
        assertEquals("Release", handles.first().label)
        assertEquals("Apex", handles[2].label)
        assertEquals("Landing", handles.last().label)

        // Drag the Apex handle higher (smaller Y in image space).
        val nudged = handles.map { h ->
            if (h.id == "apex") h.copy(y = 0.18) else h
        }
        val rebuilt = FlightCurveEditor.evaluateSpline(nudged, fps = 30.0)
        assertTrue(rebuilt.size >= 25)
        val minY = rebuilt.minOf { it.y }
        assertTrue("Expected nudged curve apex near 0.18, got $minY", minY < 0.22)
    }

    @Test
    fun `FlightDatasetExporter produces valid wasb_clip_v1 JSON`() {
        val pts = listOf(
            FlightTrackPoint(1_000L, 0.30, 0.60, 0.95),
            FlightTrackPoint(1_033L, 0.35, 0.55, 0.92),
            FlightTrackPoint(1_066L, 0.40, 0.51, 0.90),
        )
        val export = FlightDatasetExporter.buildExport(
            videoFileName = "field_throw_01.mp4",
            throwType = "Backhand",
            isLeftHanded = false,
            fps = 30.0,
            videoWidth = 1920,
            videoHeight = 1080,
            isManualOrNudged = true,
            releaseTimestampMs = 1_000L,
            points = pts,
        )
        val json = FlightDatasetExporter.toJson(export)
        assertTrue(json.contains(WasbTrainingClipExport.SCHEMA_VERSION))
        assertTrue(json.contains("field_throw_01.mp4"))
        assertEquals(3, export.points.size)
    }
}
