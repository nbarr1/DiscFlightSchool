package com.discflightschool.core

import com.discflightschool.core.baseline.ProBaselineDatabase
import com.discflightschool.core.model.FormFrame
import com.discflightschool.core.model.ThrowTypes
import com.discflightschool.core.posture.AngleTargetRange
import com.discflightschool.core.posture.CompositeFormTargets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Verifies biomechanically validated 3-D composite target ranges and unified range scoring. */
class CompositeFormTargetsTest {

    @Test
    fun `textbook 3D backhand power pocket and hyzer trunk tilt score 100 instead of false errors`() {
        // A textbook 3D power pocket has ~90° shoulder angle (NOT side-view foreshortened 14.6°)
        // and ~68° trunk tilt on a controlled hyzer.
        val frames = listOf(
            FormFrame(
                timestampMs = 0L,
                angles = mapOf(
                    "rightElbowAngle" to 88.0,
                    "rightShoulderAngle" to 92.0,
                    "rightKneeAngle" to 168.0,
                    "leftKneeAngle" to 132.0,
                    "spineAngle" to 68.0,
                    "xFactor" to -38.0, // signed negative must compare by magnitude
                    "leftElbowAngle" to 145.0,
                ),
            ),
        )
        val score = CompositeFormTargets.computeCompositeScore(
            frames = frames,
            throwType = ThrowTypes.BACKHAND,
            phaseFrameIndices = mapOf("power_pocket" to 0),
        )
        assertNotNull(score)
        assertEquals(100.0, score!!, 1e-9)
    }

    @Test
    fun `forehand sidearm trunk tilt and tucked elbow score cleanly across all 5 phases`() {
        val fhTargets = CompositeFormTargets.targetsFor(ThrowTypes.FOREHAND)
        assertEquals(ProBaselineDatabase.markedPhaseNames(ThrowTypes.FOREHAND).toSet(), fhTargets.keys)

        val frames = listOf(
            FormFrame(
                timestampMs = 0L,
                angles = mapOf(
                    "rightElbowAngle" to 95.0,
                    "rightShoulderAngle" to 60.0,
                    "leftKneeAngle" to 160.0,
                    "rightKneeAngle" to 135.0,
                    "spineAngle" to 42.0, // athletic sidearm lean
                ),
            ),
        )
        val score = CompositeFormTargets.computeCompositeScore(
            frames = frames,
            throwType = ThrowTypes.FOREHAND,
            phaseFrameIndices = mapOf("power_pocket" to 0),
        )
        assertEquals(100.0, score!!, 1e-9)
    }

    @Test
    fun `AngleTargetRange penalizes outside band smoothly and computeCompositeScore returns null without data`() {
        val range = AngleTargetRange(minDeg = 65.0, maxDeg = 110.0)
        assertEquals(0.0, range.distanceOutside(65.0), 1e-9)
        assertEquals(0.0, range.distanceOutside(110.0), 1e-9)
        assertEquals(100.0, range.score(90.0), 1e-9)
        assertEquals(10.0, range.distanceOutside(120.0), 1e-9)
        assertEquals(10.0, range.signedDeviation(120.0), 1e-9)
        assertEquals(-10.0, range.signedDeviation(55.0), 1e-9)
        assertEquals(85.0, range.score(120.0), 1e-9)
        assertEquals(0.0, range.score(200.0), 1e-9)

        assertNull(CompositeFormTargets.computeCompositeScore(emptyList(), ThrowTypes.BACKHAND))
        assertNull(
            CompositeFormTargets.computeCompositeScore(
                listOf(FormFrame(timestampMs = 0L, angles = mapOf("rightElbowAngle" to Double.NaN))),
                ThrowTypes.BACKHAND,
                mapOf("power_pocket" to 0),
            ),
        )

        val ideals = CompositeFormTargets.phaseIdeals(ThrowTypes.BACKHAND)
        assertTrue(ProBaselineDatabase.PLANT in ideals)
        assertEquals(5, ideals.size)
    }
}
