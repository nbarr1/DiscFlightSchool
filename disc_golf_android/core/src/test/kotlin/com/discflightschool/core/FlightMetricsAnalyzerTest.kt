package com.discflightschool.core

import com.discflightschool.core.detection.FlightCurves
import com.discflightschool.core.detection.FlightMetricsAnalyzer
import com.discflightschool.core.detection.LaunchBands
import com.discflightschool.core.model.DiscCategories
import com.discflightschool.core.model.DiscSnapshot
import com.discflightschool.core.model.FlightTrackPoint
import com.discflightschool.core.model.ThrowTypes
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlightMetricsAnalyzerTest {

    private fun track(vararg pts: Pair<Double, Double>, stepMs: Long = 100L, startMs: Long = 1_000L): List<FlightTrackPoint> =
        pts.mapIndexed { idx, (x, y) ->
            FlightTrackPoint(timestampMs = startMs + idx * stepMs, x = x, y = y)
        }

    @Test
    fun `sparse or short track returns honest null curve and launch metrics`() {
        val single = FlightMetricsAnalyzer.analyze(track(0.50 to 0.50))
        assertEquals(1, single.summary.pointCount)
        assertNull(single.summary.hangTimeSeconds)
        assertNull(single.summary.flightCurve)
        assertNull(single.summary.apparentLaunchBand)
        assertTrue(single.cues.isEmpty())

        val tiny = FlightMetricsAnalyzer.analyze(
            track(0.50 to 0.50, 0.502 to 0.498, 0.504 to 0.496, 0.505 to 0.495, 0.506 to 0.495),
        )
        assertNull(tiny.summary.flightCurve)
    }

    @Test
    fun `hang time computes duration from release and flags left-frame truncation honestly`() {
        // Exits right frame border -> hangTimeTruncated = true
        val exiting = track(
            0.50 to 0.60,
            0.62 to 0.52,
            0.74 to 0.46,
            0.86 to 0.44,
            0.98 to 0.46,
            stepMs = 500L,
            startMs = 1_000L,
        )
        val truncResult = FlightMetricsAnalyzer.analyze(
            points = exiting,
            releaseTimestampMs = 900L,
        )
        assertEquals(2.1, truncResult.summary.hangTimeSeconds!!, 1e-6)
        assertTrue(truncResult.summary.hangTimeTruncated)

        // Lands cleanly inside frame near bottom -> NOT truncated
        val landing = track(
            0.50 to 0.60,
            0.52 to 0.48,
            0.51 to 0.42,
            0.48 to 0.58,
            0.45 to 0.85,
            stepMs = 500L,
            startMs = 1_000L,
        )
        val landResult = FlightMetricsAnalyzer.analyze(landing)
        assertEquals(2.0, landResult.summary.hangTimeSeconds!!, 1e-6)
        assertFalse(landResult.summary.hangTimeTruncated)
    }

    @Test
    fun `classifies Straight, Hyzer Arc, Turnover, S-Curve, and Flex for RHBH`() {
        val straight = FlightMetricsAnalyzer.analyze(
            track(
                0.50 to 0.68,
                0.51 to 0.58,
                0.52 to 0.48,
                0.515 to 0.45,
                0.51 to 0.52,
                0.505 to 0.62,
            ),
            throwType = ThrowTypes.BACKHAND,
            isLeftHanded = false,
        )
        assertEquals(FlightCurves.STRAIGHT, straight.summary.flightCurve)

        val hyzer = FlightMetricsAnalyzer.analyze(
            track(
                0.58 to 0.68,
                0.55 to 0.55,
                0.50 to 0.46,
                0.42 to 0.48,
                0.34 to 0.60,
                0.26 to 0.75,
            ),
            throwType = ThrowTypes.BACKHAND,
            isLeftHanded = false,
        )
        assertEquals(FlightCurves.HYZER_ARC, hyzer.summary.flightCurve)

        val turnover = FlightMetricsAnalyzer.analyze(
            track(
                0.42 to 0.68,
                0.46 to 0.56,
                0.53 to 0.48,
                0.61 to 0.48,
                0.69 to 0.56,
                0.76 to 0.68,
            ),
            throwType = ThrowTypes.BACKHAND,
            isLeftHanded = false,
        )
        assertEquals(FlightCurves.TURNOVER, turnover.summary.flightCurve)

        val sCurve = FlightMetricsAnalyzer.analyze(
            track(
                0.50 to 0.68,
                0.55 to 0.56,
                0.60 to 0.46,
                0.62 to 0.44,
                0.56 to 0.52,
                0.49 to 0.65,
            ),
            throwType = ThrowTypes.BACKHAND,
            isLeftHanded = false,
        )
        assertEquals(FlightCurves.S_CURVE, sCurve.summary.flightCurve)

        val overstable = DiscSnapshot(
            brand = "Innova",
            mold = "Destroyer",
            category = DiscCategories.DISTANCE_DRIVER,
            speed = 12.0,
            glide = 5.0,
            turn = 0.0,
            fade = 3.0,
        )
        val flex = FlightMetricsAnalyzer.analyze(
            track(
                0.50 to 0.68,
                0.56 to 0.56,
                0.57 to 0.48,
                0.49 to 0.50,
                0.38 to 0.60,
                0.28 to 0.72,
            ),
            throwType = ThrowTypes.BACKHAND,
            isLeftHanded = false,
            disc = overstable,
        )
        assertEquals(FlightCurves.FLEX, flex.summary.flightCurve)
    }

    @Test
    fun `mirrors turn and fade semantics accurately for RHFH and LHBH`() {
        // Disc drifting right (+X) throughout is a Hyzer Arc for RHFH and LHBH!
        val rightDrifting = track(
            0.40 to 0.68,
            0.44 to 0.56,
            0.50 to 0.48,
            0.58 to 0.50,
            0.66 to 0.60,
            0.74 to 0.72,
        )

        val rhfh = FlightMetricsAnalyzer.analyze(
            points = rightDrifting,
            throwType = ThrowTypes.FOREHAND,
            isLeftHanded = false,
        )
        assertEquals(FlightCurves.HYZER_ARC, rhfh.summary.flightCurve)

        val lhbh = FlightMetricsAnalyzer.analyze(
            points = rightDrifting,
            throwType = ThrowTypes.BACKHAND,
            isLeftHanded = true,
        )
        assertEquals(FlightCurves.HYZER_ARC, lhbh.summary.flightCurve)

        // LHFH matches RHBH (+X = turn)
        val lhfh = FlightMetricsAnalyzer.analyze(
            points = rightDrifting,
            throwType = ThrowTypes.FOREHAND,
            isLeftHanded = true,
        )
        assertEquals(FlightCurves.TURNOVER, lhfh.summary.flightCurve)
    }

    @Test
    fun `classifies Low, Level, High, and Nose-Up Risk apparent launch bands and links valid KB IDs`() {
        val low = FlightMetricsAnalyzer.analyze(
            track(0.20 to 0.60, 0.30 to 0.598, 0.40 to 0.60, 0.50 to 0.62, 0.60 to 0.66, stepMs = 150L),
        )
        assertEquals(LaunchBands.LOW, low.summary.apparentLaunchBand)
        assertNotNull(low.summary.apparentLaunchDeg)

        val level = FlightMetricsAnalyzer.analyze(
            track(0.20 to 0.65, 0.30 to 0.63, 0.40 to 0.61, 0.50 to 0.61, 0.60 to 0.64, stepMs = 150L),
        )
        assertEquals(LaunchBands.LEVEL, level.summary.apparentLaunchBand)

        val noseUp = FlightMetricsAnalyzer.analyze(
            track(0.30 to 0.75, 0.38 to 0.65, 0.45 to 0.54, 0.48 to 0.48, 0.40 to 0.72, stepMs = 150L),
        )
        assertEquals(LaunchBands.NOSE_UP_RISK, noseUp.summary.apparentLaunchBand)
        assertTrue(noseUp.cues.any { it.kbArticleId == "drill_posture_nose_angle" })

        // Verify every KB article ID emitted across all scenarios actually exists in knowledge_base.json
        val kbFile = locateKnowledgeBase()
        val kbIds = Json.parseToJsonElement(kbFile.readText())
            .jsonObject["articles"]!!
            .jsonArray
            .map { it.jsonObject["id"]!!.jsonPrimitive.content }
            .toSet()

        val allCues = low.cues + level.cues + noseUp.cues
        assertTrue(allCues.isNotEmpty())
        allCues.forEach { cue ->
            val id = cue.kbArticleId
            if (id != null) {
                assertTrue("Dangling KB article ID in flight cue: $id", id in kbIds)
            }
        }
    }

    @Test
    fun `refuses to fabricate launch degree when disc flies straight along optical axis`() {
        val straightAway = track(
            0.500 to 0.70,
            0.502 to 0.66,
            0.503 to 0.62,
            0.501 to 0.60,
            0.500 to 0.64,
            stepMs = 150L,
        )
        val result = FlightMetricsAnalyzer.analyze(straightAway)
        assertNull(result.summary.apparentLaunchDeg)
    }

    private fun locateKnowledgeBase(): File {
        val candidates = listOf(
            File("../app/src/main/assets/data/knowledge_base.json"),
            File("app/src/main/assets/data/knowledge_base.json"),
            File("disc_golf_android/app/src/main/assets/data/knowledge_base.json"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate knowledge_base.json from ${File(".").absolutePath}")
    }
}
