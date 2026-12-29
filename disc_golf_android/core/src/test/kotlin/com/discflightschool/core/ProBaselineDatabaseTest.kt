package com.discflightschool.core

import com.discflightschool.core.baseline.ProBaselineDatabase
import com.discflightschool.core.model.ThrowTypes
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProBaselineDatabaseTest {

    private val rawJson: String by lazy { TestAssets.readDataText("pro_baseline_db.json") }
    private val db: ProBaselineDatabase by lazy { ProBaselineDatabase.parse(rawJson) }

    @Test
    fun `loads all five pros with both backhand and forehand baselines`() {
        val expectedPlayers = listOf(
            "Paul McBeth",
            "Ricky Wysocki",
            "Eagle McMahon",
            "Calvin Heimburg",
            "Gannon Buhr",
        )
        assertEquals(expectedPlayers, db.playerNames)
        for (player in expectedPlayers) {
            assertTrue("$player should have BH", db.hasThrowType(player, ThrowTypes.BACKHAND))
            assertTrue("$player should have FH", db.hasThrowType(player, ThrowTypes.FOREHAND))
        }
    }

    @Test
    fun `hasThrowType returns false for unknown player or throw type`() {
        assertFalse(db.hasThrowType("Unknown Player", ThrowTypes.BACKHAND))
        assertFalse(db.hasThrowType("Paul McBeth", "ROLLER"))
    }

    @Test
    fun `phaseAnglesNullable preserves nulls for occluded forehand angles`() {
        val eagleFh = db.phaseAnglesNullable("Eagle McMahon", ThrowTypes.FOREHAND)
        assertNull(eagleFh.getValue("power_pocket")["leftElbowAngle"])
        assertNull(eagleFh.getValue("power_pocket")["leftShoulderAngle"])
        assertNull(eagleFh.getValue("release")["leftElbowAngle"])
        assertNull(eagleFh.getValue("release")["leftShoulderAngle"])

        val calvinFh = db.phaseAnglesNullable("Calvin Heimburg", ThrowTypes.FOREHAND)
        assertNull(calvinFh.getValue("wind_up")["leftElbowAngle"])
        assertNull(calvinFh.getValue("wind_up")["leftShoulderAngle"])
    }

    @Test
    fun `phaseAnglesWithFallback substitutes group means and emits warnings`() {
        val eagle = db.phaseAnglesWithFallback("Eagle McMahon", ThrowTypes.FOREHAND)
        assertEquals(129.0, eagle.angles.getValue("power_pocket").getValue("leftElbowAngle"), 1e-6)
        assertEquals(42.0, eagle.angles.getValue("power_pocket").getValue("leftShoulderAngle"), 1e-6)
        assertEquals(117.5, eagle.angles.getValue("release").getValue("leftElbowAngle"), 1e-6)
        assertEquals(36.5, eagle.angles.getValue("release").getValue("leftShoulderAngle"), 1e-6)
        assertTrue(
            eagle.qualityWarnings.any {
                it.contains("Eagle McMahon FH power_pocket: leftElbowAngle occluded") &&
                    it.contains("129.0°")
            },
        )

        val calvin = db.phaseAnglesWithFallback("Calvin Heimburg", ThrowTypes.FOREHAND)
        assertEquals(126.2, calvin.angles.getValue("wind_up").getValue("leftElbowAngle"), 1e-6)
        assertEquals(64.8, calvin.angles.getValue("wind_up").getValue("leftShoulderAngle"), 1e-6)
        assertTrue(
            calvin.qualityWarnings.any {
                it.contains("Calvin Heimburg FH wind_up: leftElbowAngle occluded") &&
                    it.contains("126.2°")
            },
        )
    }

    @Test
    fun `baselineDescription sorts converted spineAngle range endpoints ascending`() {
        val bhPowerPocket = db.baselineDescription(ThrowTypes.BACKHAND, "power_pocket", "spineAngle")
        assertNotNull(bhPowerPocket)
        assertTrue("Expected ascending 80.0–85.0° in: $bhPowerPocket", bhPowerPocket!!.contains("range 80.0–85.0°"))

        val fhWindUp = db.baselineDescription(ThrowTypes.FOREHAND, "wind_up", "spineAngle")
        assertNotNull(fhWindUp)
        assertTrue("Expected ascending 20.0–85.0° in: $fhWindUp", fhWindUp!!.contains("range 20.0–85.0°"))

        val rangeRegex = Regex("""range ([0-9.]+)–([0-9.]+)°""")
        for (throwType in listOf(ThrowTypes.BACKHAND, ThrowTypes.FOREHAND)) {
            for (phase in ProBaselineDatabase.phaseNames(throwType)) {
                val desc = db.baselineDescription(throwType, phase, "spineAngle")
                assertNotNull("Missing spineAngle description for $throwType/$phase", desc)
                val match = rangeRegex.find(desc!!)
                assertNotNull("Missing range in $desc", match)
                val low = match!!.groupValues[1].toDouble()
                val high = match.groupValues[2].toDouble()
                assertTrue("Range must be ascending for $throwType/$phase: $desc", low <= high)
            }
        }

        assertEquals(
            "Pro mean: 71.6° (SD ±21.6°, n=5) · range 46.0–96.0°",
            db.baselineDescription(ThrowTypes.BACKHAND, "power_pocket", "rightElbowAngle"),
        )
    }

    @Test
    fun `comparableAngle takes magnitude for xFactor and leaves other angles unchanged`() {
        assertEquals(45.0, ProBaselineDatabase.comparableAngle("xFactor", -45.0), 0.0)
        assertEquals(45.0, ProBaselineDatabase.comparableAngle("xFactor", 45.0), 0.0)
        assertEquals(0.0, ProBaselineDatabase.comparableAngle("xFactor", 0.0), 0.0)
        assertEquals(-12.5, ProBaselineDatabase.comparableAngle("spineAngle", -12.5), 0.0)
        assertEquals(95.0, ProBaselineDatabase.comparableAngle("rightElbowAngle", 95.0), 0.0)
    }

    @Test
    fun `deviationInSD treats signed xFactor symmetrically and handles zero SD or unknown keys`() {
        val pos = db.deviationInSD(ThrowTypes.BACKHAND, "reach_back", "xFactor", 45.0)
        val neg = db.deviationInSD(ThrowTypes.BACKHAND, "reach_back", "xFactor", -45.0)
        assertNotNull(pos)
        assertNotNull(neg)
        assertEquals(pos!!, neg!!, 1e-12)
        assertEquals((45.0 - 71.8) / 26.5, pos, 1e-9)

        assertNull(db.deviationInSD(ThrowTypes.BACKHAND, "reach_back", "unknownAngle", 50.0))
        assertNull(db.deviationInSD(ThrowTypes.BACKHAND, "nonexistent_phase", "rightElbowAngle", 90.0))

        val zeroSdDb = ProBaselineDatabase.parse(
            """
            {
              "baseline_summary": {
                "BH": {
                  "reach_back": {
                    "elbow_angle_deg": { "mean": 100.0, "sd": 0.0, "min": 100.0, "max": 100.0, "n": 1 }
                  }
                }
              }
            }
            """.trimIndent(),
        )
        assertNull(zeroSdDb.deviationInSD(ThrowTypes.BACKHAND, "reach_back", "rightElbowAngle", 110.0))
    }

    @Test
    fun `dataQualityFlags excludes FH high-SD flag from BH analyses and includes it for FH`() {
        val bhFlags = db.dataQualityFlags(playerName = "Paul McBeth", throwType = ThrowTypes.BACKHAND)
        val bhIssues = bhFlags.mapNotNull { (it["issue"] as? JsonPrimitive)?.content }
        assertEquals(1, bhIssues.size)
        assertFalse(bhIssues.any { it.contains("FH baselines have high SD") })
        assertTrue(bhIssues.any { it.contains("hip_rotation_deg = x_factor_deg") })

        val fhFlags = db.dataQualityFlags(playerName = "Paul McBeth", throwType = ThrowTypes.FOREHAND)
        val fhIssues = fhFlags.mapNotNull { (it["issue"] as? JsonPrimitive)?.content }
        assertEquals(2, fhIssues.size)
        assertTrue(fhIssues.any { it.contains("FH baselines have high SD") })
        assertTrue(fhIssues.any { it.contains("hip_rotation_deg = x_factor_deg") })

        val wysockiFh = db.dataQualityFlags(playerName = "Ricky Wysocki", throwType = ThrowTypes.FOREHAND)
        assertEquals(3, wysockiFh.size)
    }

    @Test
    fun `hasQualityWarning matches Wysocki FH flagged phases only`() {
        assertTrue(db.hasQualityWarning("Ricky Wysocki", ThrowTypes.FOREHAND, "power_pocket"))
        assertTrue(db.hasQualityWarning("Ricky Wysocki", ThrowTypes.FOREHAND, "release"))
        assertFalse(db.hasQualityWarning("Ricky Wysocki", ThrowTypes.FOREHAND, "wind_up"))
        assertFalse(db.hasQualityWarning("Ricky Wysocki", ThrowTypes.FOREHAND, "follow_through"))
        assertFalse(db.hasQualityWarning("Paul McBeth", ThrowTypes.BACKHAND, "power_pocket"))
    }

    @Test
    fun `remapPhaseFrameIndices swaps opening phase key and preserves plant and other phases`() {
        val bhMarks = mapOf(
            "reach_back" to 2,
            ProBaselineDatabase.PLANT to 5,
            "power_pocket" to 8,
            "release" to 12,
            "follow_through" to 16,
        )
        val asFh = ProBaselineDatabase.remapPhaseFrameIndices(bhMarks, ThrowTypes.FOREHAND)
        assertEquals(
            mapOf(
                "wind_up" to 2,
                ProBaselineDatabase.PLANT to 5,
                "power_pocket" to 8,
                "release" to 12,
                "follow_through" to 16,
            ),
            asFh,
        )

        val backToBh = ProBaselineDatabase.remapPhaseFrameIndices(asFh, ThrowTypes.BACKHAND)
        assertEquals(bhMarks, backToBh)

        // Does not overwrite if destination key already exists.
        val bothPresent = mapOf("reach_back" to 1, "wind_up" to 3, "release" to 9)
        assertEquals(bothPresent, ProBaselineDatabase.remapPhaseFrameIndices(bothPresent, ThrowTypes.FOREHAND))

        // No-op when source key is absent.
        val onlyRelease = mapOf("release" to 10)
        assertEquals(onlyRelease, ProBaselineDatabase.remapPhaseFrameIndices(onlyRelease, ThrowTypes.FOREHAND))
    }

    @Test
    fun `asset invariant - all 40 pro x_factor_deg values are non-null and non-negative`() {
        val root = Json.parseToJsonElement(rawJson).jsonObject
        val players = root.getValue("players").jsonObject
        var count = 0
        for ((playerName, playerEl) in players) {
            val throws = playerEl.jsonObject.getValue("throws").jsonObject
            for ((throwType, throwEl) in throws) {
                val phases = throwEl.jsonObject.getValue("phases").jsonObject
                for ((phaseName, phaseEl) in phases) {
                    val value = (phaseEl.jsonObject["x_factor_deg"] as? JsonPrimitive)?.doubleOrNull
                    assertNotNull("Null x_factor_deg at $playerName/$throwType/$phaseName", value)
                    assertTrue(
                        "Negative x_factor_deg ($value) at $playerName/$throwType/$phaseName",
                        value!! >= 0.0,
                    )
                    count++
                }
            }
        }
        assertEquals(40, count)
    }

    @Test
    fun `baselineDescription swaps one-sided null bounds for monotonically decreasing spineAngle`() {
        val synthetic = ProBaselineDatabase.parse(
            """
            {
              "baseline_summary": {
                "BH": {
                  "reach_back": {
                    "trunk_lateral_tilt_deg": { "mean": 15.0, "sd": 5.0, "min": 5.0, "max": null, "n": 3 },
                    "elbow_angle_deg": { "mean": 90.0, "sd": 10.0, "min": 50.0, "max": null, "n": 3 }
                  },
                  "power_pocket": {
                    "trunk_lateral_tilt_deg": { "mean": 15.0, "sd": 5.0, "min": null, "max": 30.0, "n": 3 },
                    "elbow_angle_deg": { "mean": 90.0, "sd": 10.0, "min": null, "max": 120.0, "n": 3 }
                  },
                  "release": {
                    "trunk_lateral_tilt_deg": { "mean": 15.0, "sd": 5.0, "min": null, "max": null, "n": 3 }
                  }
                }
              }
            }
            """.trimIndent(),
        )

        assertEquals(
            "Pro mean: 75.0° (SD ±5.0°, n=3) · range ?–85.0°",
            synthetic.baselineDescription(ThrowTypes.BACKHAND, "reach_back", "spineAngle"),
        )
        assertEquals(
            "Pro mean: 75.0° (SD ±5.0°, n=3) · range 60.0–?°",
            synthetic.baselineDescription(ThrowTypes.BACKHAND, "power_pocket", "spineAngle"),
        )
        assertEquals(
            "Pro mean: 75.0° (SD ±5.0°, n=3) · range ?–?°",
            synthetic.baselineDescription(ThrowTypes.BACKHAND, "release", "spineAngle"),
        )
        assertEquals(
            "Pro mean: 90.0° (SD ±10.0°, n=3) · range 50.0–?°",
            synthetic.baselineDescription(ThrowTypes.BACKHAND, "reach_back", "rightElbowAngle"),
        )
        assertEquals(
            "Pro mean: 90.0° (SD ±10.0°, n=3) · range ?–120.0°",
            synthetic.baselineDescription(ThrowTypes.BACKHAND, "power_pocket", "rightElbowAngle"),
        )
    }

    @Test
    fun `remapPhaseFrameIndices leaves indices unchanged for unknown throw type`() {
        val bhMarks = mapOf(
            "reach_back" to 2,
            ProBaselineDatabase.PLANT to 5,
            "power_pocket" to 8,
            "release" to 12,
            "follow_through" to 16,
        )
        assertEquals(bhMarks, ProBaselineDatabase.remapPhaseFrameIndices(bhMarks, "ROLLER"))

        val fhMarks = mapOf(
            "wind_up" to 2,
            ProBaselineDatabase.PLANT to 5,
            "power_pocket" to 8,
        )
        assertEquals(fhMarks, ProBaselineDatabase.remapPhaseFrameIndices(fhMarks, "ROLLER"))
        assertEquals(fhMarks, ProBaselineDatabase.remapPhaseFrameIndices(fhMarks, ""))
    }
}
