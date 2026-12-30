package com.discflightschool.core.detection

import com.discflightschool.core.model.FlightTrackPoint
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Editable Bezier/Catmull-Rom control handle for Ace Trace-style "Free Curve"
 * / "Nudge Curve" touch-up.
 *
 * Users can grab any of the 5 automatically placed handles (Release, Early,
 * Apex, Fade, Landing) and drag it to refine an imperfect auto-tracked curve
 * in seconds—without tapping frame-by-frame.
 */
data class CurveControlHandle(
    val id: String,
    val label: String,
    val timestampMs: Long,
    /** Normalized X coordinate in `[0..1]`. */
    val x: Double,
    /** Normalized Y coordinate in `[0..1]`. */
    val y: Double,
)

/**
 * Extracts editable 5-point curve handles from any tracked flight path and
 * evaluates a smooth Catmull-Rom spline back into dense timestamped
 * [FlightTrackPoint]s.
 */
object FlightCurveEditor {

    private val DEFAULT_LABELS = listOf("Release", "Early", "Apex", "Fade", "Landing")

    /**
     * Extract `handleCount` (default 5) well-spaced control handles along
     * [points]: Release (first), Early (~25% arc), Apex (highest point or 50%),
     * Fade (~75% arc), and Landing (last).
     */
    fun extractHandles(
        points: List<FlightTrackPoint>,
        handleCount: Int = 5,
    ): List<CurveControlHandle> {
        val sorted = points.sortedBy { it.timestampMs }
        if (sorted.size < 2) return emptyList()

        val count = handleCount.coerceIn(2, sorted.size)
        if (count == 2) {
            return listOf(
                CurveControlHandle("release", "Release", sorted.first().timestampMs, sorted.first().x, sorted.first().y),
                CurveControlHandle("landing", "Landing", sorted.last().timestampMs, sorted.last().x, sorted.last().y),
            )
        }

        // Compute cumulative arc length to place interior handles evenly along the visual flight path.
        val cumLen = DoubleArray(sorted.size)
        for (i in 1 until sorted.size) {
            cumLen[i] = cumLen[i - 1] + hypot(sorted[i].x - sorted[i - 1].x, sorted[i].y - sorted[i - 1].y)
        }
        val totalLen = cumLen.last().coerceAtLeast(1e-9)

        val chosenIndices = IntArray(count)
        chosenIndices[0] = 0
        chosenIndices[count - 1] = sorted.lastIndex

        // Anchor the middle handle near the visual apex (minimum Y in image coords) if interior.
        val midSlot = count / 2
        var apexIdx = sorted.indices.minByOrNull { sorted[it].y } ?: (sorted.size / 2)
        if (apexIdx <= 0 || apexIdx >= sorted.lastIndex) {
            apexIdx = indexAtArcFraction(cumLen, totalLen, 0.5)
        }

        for (slot in 1 until count - 1) {
            val idx = if (slot == midSlot && count == 5) {
                apexIdx.coerceIn(1, sorted.lastIndex - 1)
            } else {
                val frac = slot.toDouble() / (count - 1).toDouble()
                indexAtArcFraction(cumLen, totalLen, frac).coerceIn(1, sorted.lastIndex - 1)
            }
            chosenIndices[slot] = idx
        }

        // Enforce strictly increasing timestamps/indices across handles.
        for (slot in 1 until count - 1) {
            if (chosenIndices[slot] <= chosenIndices[slot - 1]) {
                chosenIndices[slot] = (chosenIndices[slot - 1] + 1).coerceAtMost(sorted.lastIndex - 1)
            }
        }
        for (slot in count - 2 downTo 1) {
            if (chosenIndices[slot] >= chosenIndices[slot + 1]) {
                chosenIndices[slot] = (chosenIndices[slot + 1] - 1).coerceAtLeast(1)
            }
        }

        return chosenIndices.mapIndexed { slot, ptIdx ->
            val pt = sorted[ptIdx]
            val label = DEFAULT_LABELS.getOrElse(slot) { "Pt ${slot + 1}" }
            CurveControlHandle(
                id = label.lowercase(),
                label = label,
                timestampMs = pt.timestampMs,
                x = pt.x.coerceIn(0.0, 1.0),
                y = pt.y.coerceIn(0.0, 1.0),
            )
        }
    }

    /**
     * Evaluate a smooth centripetal Catmull-Rom spline through [handles] at
     * roughly [fps] Hz, returning dense [FlightTrackPoint]s ready for rendering
     * and [FlightMetricsAnalyzer].
     */
    fun evaluateSpline(
        handles: List<CurveControlHandle>,
        fps: Double = 30.0,
    ): List<FlightTrackPoint> {
        val sorted = handles.sortedBy { it.timestampMs }
        if (sorted.size < 2) {
            return sorted.map { FlightTrackPoint(it.timestampMs, it.x, it.y, 1.0) }
        }
        val startMs = sorted.first().timestampMs
        val endMs = sorted.last().timestampMs
        val durationMs = (endMs - startMs).coerceAtLeast(1L)
        val safeFps = fps.coerceIn(10.0, 60.0)
        val sampleCount = ((durationMs / 1000.0) * safeFps).roundToInt().coerceIn(sorted.size, 240)

        val out = ArrayList<FlightTrackPoint>(sampleCount + 1)
        for (s in 0..sampleCount) {
            val ts = if (s == sampleCount) {
                endMs
            } else {
                startMs + ((durationMs.toDouble() * s) / sampleCount.toDouble()).roundToLong()
            }
            val (x, y) = sampleAt(sorted, ts)
            out += FlightTrackPoint(
                timestampMs = ts,
                x = x.coerceIn(0.0, 1.0),
                y = y.coerceIn(0.0, 1.0),
                confidence = 1.0,
            )
        }
        return out
    }

    private fun sampleAt(
        handles: List<CurveControlHandle>,
        timestampMs: Long,
    ): Pair<Double, Double> {
        if (timestampMs <= handles.first().timestampMs) return handles.first().x to handles.first().y
        if (timestampMs >= handles.last().timestampMs) return handles.last().x to handles.last().y

        var seg = 0
        for (i in 0 until handles.lastIndex) {
            if (timestampMs in handles[i].timestampMs..handles[i + 1].timestampMs) {
                seg = i
                break
            }
        }

        val p1 = handles[seg]
        val p2 = handles[seg + 1]
        val span = (p2.timestampMs - p1.timestampMs).coerceAtLeast(1L)
        val t = ((timestampMs - p1.timestampMs).toDouble() / span.toDouble()).coerceIn(0.0, 1.0)

        val p0 = if (seg > 0) handles[seg - 1] else extrapolate(p1, p2)
        val p3 = if (seg + 2 < handles.size) handles[seg + 2] else extrapolate(p2, p1)

        val x = catmullRom(p0.x, p1.x, p2.x, p3.x, t)
        val y = catmullRom(p0.y, p1.y, p2.y, p3.y, t)
        return x to y
    }

    private fun extrapolate(anchor: CurveControlHandle, neighbor: CurveControlHandle): CurveControlHandle =
        anchor.copy(
            x = 2.0 * anchor.x - neighbor.x,
            y = 2.0 * anchor.y - neighbor.y,
        )

    private fun catmullRom(p0: Double, p1: Double, p2: Double, p3: Double, t: Double): Double {
        val t2 = t * t
        val t3 = t2 * t
        return 0.5 * (
            (2.0 * p1) +
                (-p0 + p2) * t +
                (2.0 * p0 - 5.0 * p1 + 4.0 * p2 - p3) * t2 +
                (-p0 + 3.0 * p1 - 3.0 * p2 + p3) * t3
            )
    }

    private fun indexAtArcFraction(cumLen: DoubleArray, totalLen: Double, frac: Double): Int {
        val target = totalLen * frac
        for (i in cumLen.indices) {
            if (cumLen[i] >= target) return i
        }
        return cumLen.lastIndex
    }
}
