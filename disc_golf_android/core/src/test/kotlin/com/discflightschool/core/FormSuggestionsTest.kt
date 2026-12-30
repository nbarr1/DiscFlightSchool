package com.discflightschool.core

import com.discflightschool.core.baseline.ProBaselineDatabase
import com.discflightschool.core.model.FormFrame
import com.discflightschool.core.model.KnowledgeBaseContent
import com.discflightschool.core.model.ThrowTypes
import com.discflightschool.core.posture.CompositeFormTargets
import com.discflightschool.core.posture.FormSuggestions
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormSuggestionsTest {

    private val baseline: ProBaselineDatabase by lazy {
        ProBaselineDatabase.parse(TestAssets.readDataText("pro_baseline_db.json"))
    }

    private val kb: KnowledgeBaseContent by lazy {
        val json = Json { ignoreUnknownKeys = true }
        json.decodeFromString<KnowledgeBaseContent>(TestAssets.readDataText("knowledge_base.json"))
    }

    private fun frame(angles: Map<String, Double>, ms: Long = 0L) =
        FormFrame(timestampMs = ms, angles = angles)

    @Test
    fun `returns generic suggestions for empty frames and works offline with null baseline via composite targets`() {
        val bhEmpty = FormSuggestions.generate(emptyList(), baseline, ThrowTypes.BACKHAND)
        assertEquals(FormSuggestions.genericSuggestions(ThrowTypes.BACKHAND), bhEmpty)
        assertTrue(bhEmpty.any { it.kbArticleId == "drill_power_pocket" })

        val fhEmpty = FormSuggestions.generate(emptyList(), baseline = null, throwType = ThrowTypes.FOREHAND)
        assertEquals(FormSuggestions.genericSuggestions(ThrowTypes.FOREHAND), fhEmpty)
        assertTrue(fhEmpty.any { it.kbArticleId == "drill_forehand_snap" })

        // Non-empty frames with null baseline still evaluate cleanly against CompositeFormTargets.
        val composite = FormSuggestions.generate(
            frames = listOf(frame(mapOf("rightElbowAngle" to 95.0))),
            baseline = null,
            throwType = ThrowTypes.FOREHAND,
            phaseFrameIndices = mapOf("power_pocket" to 0),
        )
        assertEquals(FormSuggestions.positiveSuggestions(), composite)
    }

    @Test
    fun `returns positive suggestions when measured angles sit inside composite target range`() {
        // Textbook 3D backhand power pocket (elbow 88°, shoulder 90°, lead knee 168°, trunk 74°).
        val frames = listOf(
            frame(
                mapOf(
                    "rightElbowAngle" to 88.0,
                    "rightShoulderAngle" to 90.0,
                    "rightKneeAngle" to 168.0,
                    "spineAngle" to 74.0,
                ),
            ),
        )
        val result = FormSuggestions.generate(
            frames = frames,
            baseline = baseline,
            throwType = ThrowTypes.BACKHAND,
            phaseFrameIndices = mapOf("power_pocket" to 0),
        )
        assertEquals(FormSuggestions.positiveSuggestions(), result)
    }

    @Test
    fun `plant-to-release lead knee collapse triggers dedicated bracing cue linked to drill_plant_brace`() {
        val frames = listOf(
            frame(mapOf("rightKneeAngle" to 158.0), ms = 0L),   // plant
            frame(mapOf("rightKneeAngle" to 150.0), ms = 50L),  // power_pocket
            frame(mapOf("rightKneeAngle" to 132.0), ms = 100L), // release (collapsed 26°)
        )
        val result = FormSuggestions.generate(
            frames = frames,
            baseline = baseline,
            throwType = ThrowTypes.BACKHAND,
            phaseFrameIndices = mapOf(
                ProBaselineDatabase.PLANT to 0,
                "power_pocket" to 1,
                "release" to 2,
            ),
        )
        assertTrue(result.any { it.text.contains("collapsed") && it.kbArticleId == "drill_plant_brace" })
    }

    @Test
    fun `caps beginner cues to top 3 prioritized fixes and deduplicates by body segment`() {
        // Trigger deviations across 6 distinct segments and multiple phases.
        val badFrame = frame(
            mapOf(
                "rightElbowAngle" to 155.0,   // way too straight in power pocket
                "rightShoulderAngle" to 155.0, // wide shoulder
                "rightKneeAngle" to 115.0,    // collapsed lead knee
                "leftKneeAngle" to 178.0,     // locked trail knee
                "spineAngle" to 38.0,         // heavily hunched
                "xFactor" to 5.0,             // zero separation
                "leftElbowAngle" to 70.0,     // cramped off-arm
            ),
        )
        val frames = List(5) { badFrame }
        val marks = mapOf(
            "reach_back" to 0,
            ProBaselineDatabase.PLANT to 1,
            "power_pocket" to 2,
            "release" to 3,
            "follow_through" to 4,
        )

        val top3 = FormSuggestions.generate(
            frames = frames,
            baseline = baseline,
            throwType = ThrowTypes.BACKHAND,
            phaseFrameIndices = marks,
        )
        assertEquals(FormSuggestions.MAX_BEGINNER_SUGGESTIONS, top3.size)

        val allSegments = FormSuggestions.generate(
            frames = frames,
            baseline = baseline,
            throwType = ThrowTypes.BACKHAND,
            phaseFrameIndices = marks,
            maxSuggestions = 20,
        )
        assertTrue("Expected deduplication per segment (<=7), got ${allSegments.size}", allSegments.size in 4..7)
    }

    @Test
    fun `knee cues label lead vs trail accurately across BH and FH and link to drill_plant_brace`() {
        data class KneeCase(
            val throwType: String,
            val appKey: String,
            val expectedSide: String,
            val tooBentAngle: Double,
        )

        val cases = listOf(
            KneeCase(ThrowTypes.BACKHAND, "rightKneeAngle", "lead", tooBentAngle = 120.0),
            KneeCase(ThrowTypes.BACKHAND, "leftKneeAngle", "trail", tooBentAngle = 85.0),
            KneeCase(ThrowTypes.FOREHAND, "leftKneeAngle", "lead", tooBentAngle = 115.0),
            KneeCase(ThrowTypes.FOREHAND, "rightKneeAngle", "trail", tooBentAngle = 85.0),
        )

        for (case in cases) {
            val tips = FormSuggestions.generate(
                frames = listOf(frame(mapOf(case.appKey to case.tooBentAngle))),
                baseline = baseline,
                throwType = case.throwType,
                phaseFrameIndices = mapOf("power_pocket" to 0),
            )
            val tip = tips.single()
            assertTrue(
                "Expected ${case.expectedSide} knee cue for ${case.throwType}/${case.appKey}: ${tip.text}",
                tip.text.contains("Your ${case.expectedSide} knee"),
            )
            assertEquals("drill_plant_brace", tip.kbArticleId)
        }
    }

    @Test
    fun `negative xFactor normalizes magnitude cleanly without displaying negative sign`() {
        // Composite reach_back xFactor target is 25–75°; -45° has magnitude 45° (inside range).
        val matchingNegative = FormSuggestions.generate(
            frames = listOf(frame(mapOf("xFactor" to -45.0))),
            baseline = baseline,
            throwType = ThrowTypes.BACKHAND,
            phaseFrameIndices = mapOf("reach_back" to 0),
        )
        assertEquals(FormSuggestions.positiveSuggestions(), matchingNegative)

        val smallNegative = FormSuggestions.generate(
            frames = listOf(frame(mapOf("xFactor" to -5.0))),
            baseline = baseline,
            throwType = ThrowTypes.BACKHAND,
            phaseFrameIndices = mapOf("reach_back" to 0),
        )
        val tip = smallNegative.single()
        assertTrue("Expected positive 5.0° in: ${tip.text}", tip.text.contains("(5.0°)"))
        assertFalse("Must not display negative angle in: ${tip.text}", tip.text.contains("(-5.0°)"))
        assertEquals("drill_hip_shoulder_timing", tip.kbArticleId)

        val negZeroTip = FormSuggestions.suggestionForAngle(
            appKey = "xFactor",
            phaseName = "reach_back",
            throwType = ThrowTypes.BACKHAND,
            userAngle = -0.0,
            refAngle = 71.8,
            refLabel = "Paul McBeth",
            deviationSD = -2.71,
        )
        assertNotNull(negZeroTip)
        assertTrue(negZeroTip!!.text.contains("(0.0°)"))
        assertFalse(negZeroTip.text.contains("(-0.0°)"))
    }

    @Test
    fun `phase-accurate copy matches each phase and pro comparison uses pro refLabel`() {
        val reachBackBent = FormSuggestions.suggestionForAngle(
            "rightElbowAngle", "reach_back", ThrowTypes.BACKHAND, 95.0, 160.0, "Paul McBeth", -2.2,
        )!!
        assertTrue(reachBackBent.text.contains("reach-back"))
        assertFalse("Reach-back cue must not tell user to extend at release", reachBackBent.text.contains("at release"))
        assertEquals("drill_power_pocket", reachBackBent.kbArticleId)

        val pocketStraight = FormSuggestions.suggestionForAngle(
            "rightElbowAngle", "power_pocket", ThrowTypes.BACKHAND, 130.0, 75.0, "Paul McBeth", 2.2,
        )!!
        assertTrue(pocketStraight.text.contains("avoid rounding"))
        assertTrue(pocketStraight.text.contains("Paul McBeth"))

        val fhPocket = FormSuggestions.suggestionForAngle(
            "rightElbowAngle", "power_pocket", ThrowTypes.FOREHAND, 145.0, 95.0, "pro average", 2.0,
        )!!
        assertTrue(fhPocket.text.contains("forehand snap"))
        assertEquals("drill_forehand_snap", fhPocket.kbArticleId)

        val spineCue = FormSuggestions.suggestionForAngle(
            "spineAngle", "power_pocket", ThrowTypes.BACKHAND, 45.0, 80.0, "pro average", -2.5,
        )!!
        assertEquals("drill_posture_nose_angle", spineCue.kbArticleId)

        val offArmCue = FormSuggestions.suggestionForAngle(
            "leftElbowAngle", "power_pocket", ThrowTypes.BACKHAND, 80.0, 140.0, "pro average", -2.0,
        )!!
        assertEquals("drill_off_arm", offArmCue.kbArticleId)
        assertNull(
            FormSuggestions.suggestionForAngle(
                "leftElbowAngle", "power_pocket", ThrowTypes.FOREHAND, 80.0, 140.0, "pro average", -2.0,
            ),
        )

        // Pro comparison mode via generate()
        val paulAngles = baseline.phaseAnglesWithFallback("Paul McBeth", ThrowTypes.BACKHAND).angles
        val withPro = FormSuggestions.generate(
            frames = listOf(frame(mapOf("rightElbowAngle" to 160.0))),
            baseline = baseline,
            throwType = ThrowTypes.BACKHAND,
            proPhaseAngles = paulAngles,
            phaseFrameIndices = mapOf("power_pocket" to 0),
            proName = "Paul McBeth",
        )
        assertTrue(withPro.single().text.contains("Paul McBeth"))
    }

    @Test
    fun `every emitted kbArticleId exists in bundled knowledge_base json`() {
        val validIds = kb.articles.map { it.id }.toSet()
        val emitted = mutableListOf<String>()

        emitted += FormSuggestions.genericSuggestions(ThrowTypes.BACKHAND).mapNotNull { it.kbArticleId }
        emitted += FormSuggestions.genericSuggestions(ThrowTypes.FOREHAND).mapNotNull { it.kbArticleId }
        emitted += FormSuggestions.positiveSuggestions().mapNotNull { it.kbArticleId }

        val keys = listOf(
            "rightElbowAngle",
            "rightShoulderAngle",
            "rightKneeAngle",
            "leftKneeAngle",
            "spineAngle",
            "xFactor",
            "leftElbowAngle",
        )
        for (throwType in listOf(ThrowTypes.BACKHAND, ThrowTypes.FOREHAND)) {
            for (phase in ProBaselineDatabase.markedPhaseNames(throwType)) {
                for (key in keys) {
                    for (sd in listOf(-2.0, 2.0)) {
                        FormSuggestions.suggestionForAngle(
                            appKey = key,
                            phaseName = phase,
                            throwType = throwType,
                            userAngle = 90.0,
                            refAngle = 110.0,
                            refLabel = "pro average",
                            deviationSD = sd,
                        )?.kbArticleId?.let { emitted += it }
                    }
                    CompositeFormTargets.targetsFor(throwType)[phase]?.get(key)?.let { range ->
                        FormSuggestions.suggestionForTargetRange(key, phase, throwType, 20.0, range, -20.0)
                            ?.kbArticleId?.let { emitted += it }
                        FormSuggestions.suggestionForTargetRange(key, phase, throwType, 175.0, range, 20.0)
                            ?.kbArticleId?.let { emitted += it }
                    }
                }
            }
        }

        assertTrue(emitted.isNotEmpty())
        for (articleId in emitted.distinct()) {
            assertTrue("Dangling kbArticleId '$articleId' not in knowledge_base.json", articleId in validIds)
        }
    }

    @Test
    fun `suggestionForAngle returns null within one SD or for non-finite inputs`() {
        val withinRangeSds = listOf(-1.0, -0.5, 0.0, 0.5, 1.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)
        for (sd in withinRangeSds) {
            assertNull(
                FormSuggestions.suggestionForAngle(
                    appKey = "rightElbowAngle",
                    phaseName = "power_pocket",
                    throwType = ThrowTypes.BACKHAND,
                    userAngle = 90.0,
                    refAngle = 100.0,
                    refLabel = "pro average",
                    deviationSD = sd,
                ),
            )
        }
        assertNull(
            FormSuggestions.suggestionForAngle(
                "rightKneeAngle", "power_pocket", ThrowTypes.BACKHAND, Double.NaN, 175.2, "pro average", -2.5,
            ),
        )
    }

    @Test
    fun `generate returns insufficient-measurements guidance instead of praise when no finite angles exist`() {
        val allNaN = FormSuggestions.generate(
            frames = listOf(
                frame(
                    mapOf(
                        "rightElbowAngle" to Double.NaN,
                        "rightKneeAngle" to Double.NaN,
                        "xFactor" to Double.NaN,
                    ),
                ),
            ),
            baseline = baseline,
            throwType = ThrowTypes.BACKHAND,
            phaseFrameIndices = mapOf("power_pocket" to 0),
        )
        assertEquals(FormSuggestions.insufficientMeasurementsSuggestions(), allNaN)
        assertTrue(allNaN.none { it.text.contains("NaN") })

        val emptyAngles = FormSuggestions.generate(
            frames = listOf(frame(emptyMap())),
            baseline = baseline,
            throwType = ThrowTypes.BACKHAND,
            phaseFrameIndices = mapOf("power_pocket" to 0),
        )
        assertEquals(FormSuggestions.insufficientMeasurementsSuggestions(), emptyAngles)
    }
}
