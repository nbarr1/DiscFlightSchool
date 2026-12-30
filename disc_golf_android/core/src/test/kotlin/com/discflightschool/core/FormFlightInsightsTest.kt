package com.discflightschool.core

import com.discflightschool.core.baseline.ProBaselineDatabase
import com.discflightschool.core.detection.FlightCurves
import com.discflightschool.core.detection.LaunchBands
import com.discflightschool.core.model.DiscCategories
import com.discflightschool.core.model.DiscSnapshot
import com.discflightschool.core.model.FlightSummary
import com.discflightschool.core.model.FormFrame
import com.discflightschool.core.model.ThrowTypes
import com.discflightschool.core.posture.FormFlightInsights
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FormFlightInsightsTest {

    private fun framesWithPhases(
        plantAngles: Map<String, Double> = emptyMap(),
        pocketAngles: Map<String, Double> = emptyMap(),
        releaseAngles: Map<String, Double> = emptyMap(),
    ): Pair<List<FormFrame>, Map<String, Int>> {
        // Space phases by 2 frames so windowRadius = 1 mirrors a real 20 fps clip
        // without blending power_pocket into release.
        val frames = listOf(
            FormFrame(timestampMs = 0L, angles = emptyMap()),
            FormFrame(timestampMs = 50L, angles = emptyMap()),
            FormFrame(timestampMs = 100L, angles = plantAngles),
            FormFrame(timestampMs = 150L, angles = emptyMap()),
            FormFrame(timestampMs = 200L, angles = pocketAngles),
            FormFrame(timestampMs = 250L, angles = emptyMap()),
            FormFrame(timestampMs = 300L, angles = releaseAngles),
            FormFrame(timestampMs = 350L, angles = emptyMap()),
            FormFrame(timestampMs = 400L, angles = emptyMap()),
        )
        val phases = mapOf(
            "reach_back" to 0,
            ProBaselineDatabase.PLANT to 2,
            "power_pocket" to 4,
            "release" to 6,
            "follow_through" to 8,
        )
        return frames to phases
    }

    @Test
    fun `returns empty insights when pose frames or tracked flight are missing`() {
        val (frames, phases) = framesWithPhases()
        assertTrue(
            FormFlightInsights.generate(
                frames = emptyList(),
                phaseFrameIndices = phases,
                throwType = ThrowTypes.BACKHAND,
                flightSummary = FlightSummary(flightCurve = FlightCurves.S_CURVE, pointCount = 10),
            ).isEmpty(),
        )
        assertTrue(
            FormFlightInsights.generate(
                frames = frames,
                phaseFrameIndices = phases,
                throwType = ThrowTypes.BACKHAND,
                flightSummary = null,
            ).isEmpty(),
        )
        assertTrue(
            FormFlightInsights.generate(
                frames = frames,
                phaseFrameIndices = phases,
                throwType = ThrowTypes.BACKHAND,
                flightSummary = FlightSummary(pointCount = 1),
            ).isEmpty(),
        )
    }

    @Test
    fun `connects nose-up risk to upright release spine and early hyzer fade to lead-knee collapse`() {
        val (frames, phases) = framesWithPhases(
            plantAngles = mapOf("rightKneeAngle" to 165.0),
            pocketAngles = mapOf("rightElbowAngle" to 90.0),
            releaseAngles = mapOf(
                "rightKneeAngle" to 145.0,
                "spineAngle" to 86.0, // comparableAngle(86) = 4° lean (very upright)
                "rightElbowAngle" to 150.0,
            ),
        )
        val summary = FlightSummary(
            hangTimeSeconds = 2.4,
            flightCurve = FlightCurves.HYZER_ARC,
            apparentLaunchBand = LaunchBands.NOSE_UP_RISK,
            apparentLaunchDeg = 31.0,
            pointCount = 24,
        )

        val insights = FormFlightInsights.generate(
            frames = frames,
            phaseFrameIndices = phases,
            throwType = ThrowTypes.BACKHAND,
            flightSummary = summary,
        )

        assertEquals(2, insights.size)
        assertTrue(insights.any { it.kbArticleId == "drill_posture_nose_angle" })
        assertTrue(insights.any { it.kbArticleId == "drill_plant_brace" })
    }

    @Test
    fun `connects backhand rounding and forehand elbow flare to turnover flights`() {
        val (bhFrames, bhPhases) = framesWithPhases(
            pocketAngles = mapOf("rightElbowAngle" to 128.0),
        )
        val turnoverSummary = FlightSummary(
            hangTimeSeconds = 3.1,
            flightCurve = FlightCurves.TURNOVER,
            apparentLaunchBand = LaunchBands.LEVEL,
            pointCount = 20,
        )
        val bhInsights = FormFlightInsights.generate(
            frames = bhFrames,
            phaseFrameIndices = bhPhases,
            throwType = ThrowTypes.BACKHAND,
            flightSummary = turnoverSummary,
        )
        assertTrue(bhInsights.any { it.kbArticleId == "drill_power_pocket" })

        val (fhFrames, fhPhases) = framesWithPhases(
            pocketAngles = mapOf("rightElbowAngle" to 132.0),
        )
        val fhInsights = FormFlightInsights.generate(
            frames = fhFrames,
            phaseFrameIndices = fhPhases,
            throwType = ThrowTypes.FOREHAND,
            flightSummary = turnoverSummary,
        )
        assertTrue(fhInsights.any { it.kbArticleId == "drill_forehand_snap" })
    }

    @Test
    fun `reinforces clean power-pocket leverage on S-Curve and links only valid KB article IDs`() {
        val (frames, phases) = framesWithPhases(
            pocketAngles = mapOf("rightElbowAngle" to 92.0),
            releaseAngles = mapOf("rightElbowAngle" to 155.0, "spineAngle" to 72.0),
        )
        val disc = DiscSnapshot(
            brand = "Discraft",
            mold = "Buzzz",
            category = DiscCategories.MIDRANGE,
            speed = 5.0,
            glide = 4.0,
            turn = -1.0,
            fade = 1.0,
        )
        val sCurve = FlightSummary(
            hangTimeSeconds = 3.5,
            flightCurve = FlightCurves.S_CURVE,
            apparentLaunchBand = LaunchBands.LEVEL,
            pointCount = 30,
        )

        val positive = FormFlightInsights.generate(
            frames = frames,
            phaseFrameIndices = phases,
            throwType = ThrowTypes.BACKHAND,
            flightSummary = sCurve,
            disc = disc,
        )
        assertEquals(1, positive.size)
        assertEquals("flight_tip_3", positive.first().kbArticleId)
        assertTrue(positive.first().text.contains("Discraft Buzzz"))

        // Verify all emitted KB IDs across scenarios exist in knowledge_base.json
        val kbIds = Json.parseToJsonElement(locateKnowledgeBase().readText())
            .jsonObject["articles"]!!
            .jsonArray
            .map { it.jsonObject["id"]!!.jsonPrimitive.content }
            .toSet()

        val driver = DiscSnapshot(
            brand = "Innova",
            mold = "Destroyer",
            category = DiscCategories.DISTANCE_DRIVER,
            speed = 12.0,
            glide = 5.0,
            turn = -1.0,
            fade = 3.0,
        )
        val driverFade = FormFlightInsights.generate(
            frames = frames,
            phaseFrameIndices = phases,
            throwType = ThrowTypes.BACKHAND,
            flightSummary = FlightSummary(
                hangTimeSeconds = 2.1,
                flightCurve = FlightCurves.HYZER_ARC,
                pointCount = 18,
            ),
            disc = driver,
        )
        assertTrue(driverFade.any { it.kbArticleId == "flight_tip_1" })

        val allIds = (positive + driverFade).mapNotNull { it.kbArticleId }
        assertTrue(allIds.isNotEmpty())
        allIds.forEach { id ->
            assertTrue("Dangling KB ID in FormFlightInsights: $id", id in kbIds)
        }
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
