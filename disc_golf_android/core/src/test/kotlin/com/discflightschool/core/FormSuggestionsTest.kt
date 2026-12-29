package com.discflightschool.core

import com.discflightschool.core.baseline.ProBaselineDatabase
import com.discflightschool.core.model.FormFrame
import com.discflightschool.core.model.KnowledgeBaseContent
import com.discflightschool.core.model.ThrowTypes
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
    fun `returns generic suggestions when frames are empty or baseline is null`() {
        val bhEmpty = FormSuggestions.generate(emptyList(), baseline, ThrowTypes.BACKHAND)
        assertEquals(FormSuggestions.genericSuggestions(ThrowTypes.BACKHAND), bhEmpty)
        assertTrue(bhEmpty.any { it.text.contains("reach-back") })

        val fhNull = FormSuggestions.generate(
            listOf(frame(mapOf("rightElbowAngle" to 90.0))),
            baseline = null,
            throwType = ThrowTypes.FOREHAND,
        )
        assertEquals(FormSuggestions.genericSuggestions(ThrowTypes.FOREHAND), fhNull)
        assertTrue(fhNull.any { it.text.contains("forehand sidearm snap") })
    }

    @Test
    fun `returns positive suggestions when measured angles sit within one SD`() {
        // BH power_pocket elbow mean is 71.6 (SD 21.6); 75.0 is well within +/- 1 SD.
        val frames = listOf(frame(mapOf("rightElbowAngle" to 75.0)))
        val result = FormSuggestions.generate(
            frames = frames,
            baseline = baseline,
            throwType = ThrowTypes.BACKHAND,
            phaseFrameIndices = mapOf("power_pocket" to 0),
        )
        assertEquals(FormSuggestions.positiveSuggestions(), result)
    }

    @Test
    fun `knee cues advise straightening when more bent and bending more when straighter across BH and FH`() {
        data class KneeCase(
            val throwType: String,
            val appKey: String,
            val expectedSide: String,
            val tooBentAngle: Double,
            val tooStraightAngle: Double,
        )

        // Real BH/FH power_pocket stats:
        // BH lead (rightKneeAngle): mean=175.2, sd=4.1
        // BH trail (leftKneeAngle): mean=125.4, sd=16.5
        // FH lead (leftKneeAngle): mean=158.2, sd=12.7
        // FH trail (rightKneeAngle): mean=143.6, sd=21.7
        val cases = listOf(
            KneeCase(ThrowTypes.BACKHAND, "rightKneeAngle", "lead", tooBentAngle = 150.0, tooStraightAngle = 180.0),
            KneeCase(ThrowTypes.BACKHAND, "leftKneeAngle", "trail", tooBentAngle = 90.0, tooStraightAngle = 165.0),
            KneeCase(ThrowTypes.FOREHAND, "leftKneeAngle", "lead", tooBentAngle = 120.0, tooStraightAngle = 179.0),
            KneeCase(ThrowTypes.FOREHAND, "rightKneeAngle", "trail", tooBentAngle = 100.0, tooStraightAngle = 179.0),
        )

        for (case in cases) {
            val bentSuggestions = FormSuggestions.generate(
                frames = listOf(frame(mapOf(case.appKey to case.tooBentAngle))),
                baseline = baseline,
                throwType = case.throwType,
                phaseFrameIndices = mapOf("power_pocket" to 0),
            )
            val bentTip = bentSuggestions.single()
            assertTrue(
                "Expected straighten cue for ${case.throwType}/${case.appKey} bent: ${bentTip.text}",
                bentTip.text.contains("Your ${case.expectedSide} knee") &&
                    bentTip.text.contains("below") &&
                    bentTip.text.contains("straighten to drive through the throw"),
            )
            assertEquals("bio_faq_4", bentTip.kbArticleId)

            val straightSuggestions = FormSuggestions.generate(
                frames = listOf(frame(mapOf(case.appKey to case.tooStraightAngle))),
                baseline = baseline,
                throwType = case.throwType,
                phaseFrameIndices = mapOf("power_pocket" to 0),
            )
            val straightTip = straightSuggestions.single()
            assertTrue(
                "Expected bend-more cue for ${case.throwType}/${case.appKey} straight: ${straightTip.text}",
                straightTip.text.contains("Your ${case.expectedSide} knee") &&
                    straightTip.text.contains("above") &&
                    straightTip.text.contains("bend more to load the legs for power"),
            )
            assertEquals("bio_faq_4", straightTip.kbArticleId)
        }
    }

    @Test
    fun `negative xFactor matching pro magnitude does not warn and small negative xFactor formats positive magnitude`() {
        // BH reach_back x_factor_deg: mean=71.8, sd=26.5.
        val matchingNegative = FormSuggestions.generate(
            frames = listOf(frame(mapOf("xFactor" to -71.8))),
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
        assertTrue(tip.text.contains("below pro average"))
        assertEquals("bio_tip_5", tip.kbArticleId)

        // Magnitude above pro mean + 1 SD produces no warning for xFactor.
        val largeNegative = FormSuggestions.generate(
            frames = listOf(frame(mapOf("xFactor" to -110.0))),
            baseline = baseline,
            throwType = ThrowTypes.BACKHAND,
            phaseFrameIndices = mapOf("reach_back" to 0),
        )
        assertEquals(FormSuggestions.positiveSuggestions(), largeNegative)
    }

    @Test
    fun `covers elbow, shoulder, spine, and off-arm elbow cues and pro-specific refLabel`() {
        val bhElbowHigh = FormSuggestions.suggestionForAngle(
            "rightElbowAngle", "power_pocket", ThrowTypes.BACKHAND, 120.0, 71.6, "Paul McBeth", 2.2,
        )
        assertTrue(bhElbowHigh!!.text.contains("tuck the disc tighter"))
        assertTrue(bhElbowHigh.text.contains("Paul McBeth"))

        val bhElbowLow = FormSuggestions.suggestionForAngle(
            "rightElbowAngle", "release", ThrowTypes.BACKHAND, 110.0, 155.0, "pro average", -2.0,
        )
        assertTrue(bhElbowLow!!.text.contains("extend fully toward the target"))

        val fhElbowHigh = FormSuggestions.suggestionForAngle(
            "rightElbowAngle", "power_pocket", ThrowTypes.FOREHAND, 140.0, 90.0, "pro average", 2.0,
        )
        assertTrue(fhElbowHigh!!.text.contains("maximise forehand snap"))

        val fhElbowLow = FormSuggestions.suggestionForAngle(
            "rightElbowAngle", "release", ThrowTypes.FOREHAND, 80.0, 130.0, "pro average", -2.0,
        )
        assertTrue(fhElbowLow!!.text.contains("increase leverage at release"))

        val shoulderLow = FormSuggestions.suggestionForAngle(
            "rightShoulderAngle", "reach_back", ThrowTypes.BACKHAND, 40.0, 90.0, "pro average", -2.0,
        )
        assertTrue(shoulderLow!!.text.contains("increase shoulder rotation"))

        val shoulderHigh = FormSuggestions.suggestionForAngle(
            "rightShoulderAngle", "power_pocket", ThrowTypes.BACKHAND, 130.0, 80.0, "pro average", 2.0,
        )
        assertTrue(shoulderHigh!!.text.contains("keep the shoulder more closed"))

        val spineLow = FormSuggestions.suggestionForAngle(
            "spineAngle", "power_pocket", ThrowTypes.BACKHAND, 65.0, 83.6, "pro average", -2.5,
        )
        assertTrue(spineLow!!.text.contains("stay taller"))

        val spineHigh = FormSuggestions.suggestionForAngle(
            "spineAngle", "power_pocket", ThrowTypes.BACKHAND, 90.0, 83.6, "pro average", 2.5,
        )
        assertTrue(spineHigh!!.text.contains("lean slightly into the throw"))

        val offArmBhLow = FormSuggestions.suggestionForAngle(
            "leftElbowAngle", "power_pocket", ThrowTypes.BACKHAND, 80.0, 130.0, "pro average", -2.0,
        )
        assertNotNull(offArmBhLow)
        assertNull(offArmBhLow!!.kbArticleId)
        assertNull(
            FormSuggestions.suggestionForAngle(
                "leftElbowAngle", "power_pocket", ThrowTypes.BACKHAND, 170.0, 130.0, "pro average", 2.0,
            ),
        )
        assertNull(
            FormSuggestions.suggestionForAngle(
                "leftElbowAngle", "power_pocket", ThrowTypes.FOREHAND, 80.0, 130.0, "pro average", -2.0,
            ),
        )

        // Verify pro-specific refLabel and trunk_lateral_tilt_deg fallback conversion in generate().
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

        // BH power_pocket raw trunk_lateral_tilt_deg mean = 6.4 -> converted 83.6 (SD 2.1).
        val spineFallback = FormSuggestions.generate(
            frames = listOf(frame(mapOf("spineAngle" to 70.0))),
            baseline = baseline,
            throwType = ThrowTypes.BACKHAND,
            phaseFrameIndices = mapOf("power_pocket" to 0),
        )
        assertTrue(spineFallback.single().text.contains("pro average range (83.6°)"))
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
            for (key in keys) {
                for (sd in listOf(-2.0, 2.0)) {
                    FormSuggestions.suggestionForAngle(
                        appKey = key,
                        phaseName = "power_pocket",
                        throwType = throwType,
                        userAngle = 90.0,
                        refAngle = 110.0,
                        refLabel = "pro average",
                        deviationSD = sd,
                    )?.kbArticleId?.let { emitted += it }
                }
            }
        }

        assertTrue(emitted.isNotEmpty())
        for (articleId in emitted.distinct()) {
            assertTrue("Dangling kbArticleId '$articleId' not in knowledge_base.json", articleId in validIds)
        }
    }

    @Test
    fun `direct suggestionForAngle normalizes negative and negative-zero xFactor`() {
        val negTip = FormSuggestions.suggestionForAngle(
            appKey = "xFactor",
            phaseName = "reach_back",
            throwType = ThrowTypes.BACKHAND,
            userAngle = -5.0,
            refAngle = 71.8,
            refLabel = "pro average",
            deviationSD = -2.52,
        )
        assertNotNull(negTip)
        assertTrue("Expected positive (5.0°) in: ${negTip!!.text}", negTip.text.contains("(5.0°)"))
        assertFalse("Must not contain (-5.0°) in: ${negTip.text}", negTip.text.contains("(-5.0°)"))

        val negZeroTip = FormSuggestions.suggestionForAngle(
            appKey = "xFactor",
            phaseName = "reach_back",
            throwType = ThrowTypes.BACKHAND,
            userAngle = -0.0,
            refAngle = 71.8,
            refLabel = "pro average",
            deviationSD = -2.71,
        )
        assertNotNull(negZeroTip)
        assertTrue("Expected (0.0°) in: ${negZeroTip!!.text}", negZeroTip.text.contains("(0.0°)"))
        assertFalse("Must not contain (-0.0°) in: ${negZeroTip.text}", negZeroTip.text.contains("(-0.0°)"))
    }

    @Test
    fun `suggestionForAngle returns null within one SD or for non-finite inputs`() {
        val keys = listOf(
            "rightElbowAngle",
            "rightShoulderAngle",
            "rightKneeAngle",
            "leftKneeAngle",
            "spineAngle",
            "xFactor",
            "leftElbowAngle",
        )
        val withinRangeSds = listOf(-1.0, -0.5, 0.0, 0.5, 1.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)

        for (throwType in listOf(ThrowTypes.BACKHAND, ThrowTypes.FOREHAND)) {
            for (key in keys) {
                for (sd in withinRangeSds) {
                    assertNull(
                        "Expected null for $throwType/$key at sd=$sd",
                        FormSuggestions.suggestionForAngle(
                            appKey = key,
                            phaseName = "power_pocket",
                            throwType = throwType,
                            userAngle = 120.0,
                            refAngle = 130.0,
                            refLabel = "pro average",
                            deviationSD = sd,
                        ),
                    )
                }
            }
        }

        assertNull(
            FormSuggestions.suggestionForAngle(
                "rightKneeAngle", "power_pocket", ThrowTypes.BACKHAND, Double.NaN, 175.2, "pro average", -2.5,
            ),
        )
        assertNull(
            FormSuggestions.suggestionForAngle(
                "rightKneeAngle", "power_pocket", ThrowTypes.BACKHAND, 150.0, Double.NaN, "pro average", -2.5,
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

        val mixed = FormSuggestions.generate(
            frames = listOf(
                frame(
                    mapOf(
                        "rightElbowAngle" to Double.NaN,
                        "rightKneeAngle" to 150.0,
                        "xFactor" to Double.NaN,
                    ),
                ),
            ),
            baseline = baseline,
            throwType = ThrowTypes.BACKHAND,
            phaseFrameIndices = mapOf("power_pocket" to 0),
        )
        assertEquals(1, mixed.size)
        assertTrue(mixed.single().text.contains("lead knee"))
        assertFalse(mixed.single().text.contains("NaN"))
    }
}
