package com.discflightschool.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Pure-JVM verification of waveform gap segmentation, range computation, clamping, and TalkBack copy. */
class AngleWaveformTest {

    @Test
    fun `finiteSegments splits around NaN and Infinity including isolated single points`() {
        assertEquals(emptyList<IntRange>(), finiteSegments(emptyList()))
        assertEquals(listOf(0..2), finiteSegments(listOf(80.0, 90.0, 100.0)))
        assertEquals(
            emptyList<IntRange>(),
            finiteSegments(listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)),
        )
        assertEquals(
            listOf(1..2),
            finiteSegments(listOf(Double.NaN, 85.0, 95.0, Double.NaN)),
        )
        assertEquals(
            listOf(0..1, 3..4),
            finiteSegments(listOf(80.0, 90.0, Double.NaN, 100.0, 110.0)),
        )
        assertEquals(
            listOf(1..1),
            finiteSegments(listOf(Double.NaN, 95.0, Double.NaN)),
        )
        assertEquals(
            listOf(0..0, 2..2, 4..4),
            finiteSegments(listOf(90.0, Double.NaN, 100.0, Double.NaN, 110.0)),
        )
        assertEquals(listOf(0..0), finiteSegments(listOf(90.0)))
    }

    @Test
    fun `waveformRange ignores non-finite values, expands constant tracks, and pads outside markers`() {
        assertNull(waveformRange(emptyList()))
        assertNull(waveformRange(listOf(Double.NaN, Double.POSITIVE_INFINITY)))

        val mixed = waveformRange(listOf(Double.NaN, 80.0, 120.0, Double.NaN))!!
        assertEquals(80.0, mixed.min, 1e-9)
        assertEquals(120.0, mixed.max, 1e-9)
        assertEquals(40.0, mixed.span, 1e-9)

        // Constant series expands +-5 degrees so track still renders.
        val constant = waveformRange(listOf(90.0, 90.0, 90.0))!!
        assertEquals(85.0, constant.min, 1e-9)
        assertEquals(95.0, constant.max, 1e-9)
        assertEquals(10.0, constant.span, 1e-9)

        val single = waveformRange(listOf(120.0))!!
        assertEquals(115.0, single.min, 1e-9)
        assertEquals(125.0, single.max, 1e-9)

        // Markers outside data range expand bounds by +-5; non-finite markers ignored.
        val withMarkers = waveformRange(
            angleData = listOf(90.0, 110.0),
            phaseMarkers = listOf(
                PhaseMarker(0.2, 70.0, "PP"),
                PhaseMarker(0.8, 140.0, "Rel"),
                PhaseMarker(0.5, Double.NaN, "Bad"),
            ),
        )!!
        assertEquals(65.0, withMarkers.min, 1e-9)
        assertEquals(145.0, withMarkers.max, 1e-9)
    }

    @Test
    fun `clampedLabelX keeps labels inside canvas and never throws when canvas narrower than label`() {
        assertEquals(80f, clampedLabelX(markerX = 100f, labelWidth = 40f, canvasWidth = 200f), 1e-4f)
        assertEquals(0f, clampedLabelX(markerX = 5f, labelWidth = 40f, canvasWidth = 200f), 1e-4f)
        assertEquals(160f, clampedLabelX(markerX = 195f, labelWidth = 40f, canvasWidth = 200f), 1e-4f)
        assertEquals(0f, clampedLabelX(markerX = 5f, labelWidth = 40f, canvasWidth = 10f), 1e-4f)
        assertEquals(0f, clampedLabelX(markerX = 0f, labelWidth = 40f, canvasWidth = 0f), 1e-4f)
    }

    @Test
    fun `waveformDescription handles empty, all-NaN, mixed finite and NaN frames, and clamping`() {
        assertEquals("Elbow, no data", waveformDescription("Elbow", emptyList(), 0))
        assertEquals("Elbow, no data", waveformDescription("Elbow", listOf(Double.NaN, Double.NaN), 0))

        val data = listOf(Double.NaN, 80.0, 120.0)
        assertEquals(
            "Elbow from 80.0° to 120.0°, now not measured",
            waveformDescription("Elbow", data, currentFrame = 0),
        )
        assertEquals(
            "Elbow from 80.0° to 120.0°, now 80.0°",
            waveformDescription("Elbow", data, currentFrame = 1),
        )
        assertEquals(
            "Elbow from 80.0° to 120.0°, now 120.0°",
            waveformDescription("Elbow", data, currentFrame = 99),
        )
    }

    @Test
    fun `frameForFraction returns zero on non-finite fractions without throwing`() {
        assertEquals(0, frameForFraction(Double.NaN, 100))
        assertEquals(0, frameForFraction(Double.POSITIVE_INFINITY, 100))
        assertEquals(0, frameForFraction(Double.NEGATIVE_INFINITY, 100))
    }
}
