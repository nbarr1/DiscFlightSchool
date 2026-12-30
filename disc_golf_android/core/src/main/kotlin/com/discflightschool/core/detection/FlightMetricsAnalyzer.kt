package com.discflightschool.core.detection

import com.discflightschool.core.model.DiscSnapshot
import com.discflightschool.core.model.FlightSummary
import com.discflightschool.core.model.FlightTrackPoint
import com.discflightschool.core.model.ThrowTypes
import com.discflightschool.core.posture.FormSuggestion
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Honest 2-D flight curve labels derived from rear / 3/4 rear-oblique footage. */
object FlightCurves {
    const val STRAIGHT = "Straight"
    const val HYZER_ARC = "Hyzer Arc"
    const val TURNOVER = "Turnover"
    const val S_CURVE = "S-Curve"
    const val FLEX = "Flex"
}

/** Qualitative frame-relative launch elevation bands (uncalibrated to world horizon). */
object LaunchBands {
    const val LOW = "Low"
    const val LEVEL = "Level"
    const val HIGH = "High"
    const val NOSE_UP_RISK = "Nose-Up Risk"
}

/** Combined quantitative summary and coaching cues for a tracked disc flight. */
data class FlightAnalysisSummary(
    val summary: FlightSummary,
    val cues: List<FormSuggestion>,
)

/**
 * Computes honest, monocular-safe flight metrics and plain-language coaching
 * cues from a 2-D [FlightTrackPoint] sequence.
 *
 * By design, this analyzer never fabricates world-space distance in feet,
 * release speed in mph, or true world nose/hyzer degrees from a single
 * uncalibrated camera. Every metric stays strictly within what 2-D video on a
 * shared timestamp timeline can measure honestly:
 * - Hang time (with explicit left-frame truncation detection).
 * - Observed 2-D flight curve (Straight, Hyzer Arc, Turnover, S-Curve, Flex).
 * - Frame-relative apparent launch elevation band (Low, Level, High, Nose-Up Risk).
 */
object FlightMetricsAnalyzer {

    private const val EDGE_MARGIN = 0.035
    private const val APPROACHING_EDGE_MARGIN = 0.075
    private const val MIN_CURVE_POINTS = 5
    private const val MIN_SPAN_FOR_CURVE = 0.05
    private const val MIN_LAUNCH_DX_FOR_DEG = 0.025
    private const val MIN_HANG_TIME_SECONDS = 0.05

    fun analyze(
        points: List<FlightTrackPoint>,
        throwType: String = ThrowTypes.BACKHAND,
        isLeftHanded: Boolean = false,
        releaseTimestampMs: Long? = null,
        disc: DiscSnapshot? = null,
    ): FlightAnalysisSummary {
        val valid = points
            .filter { it.x.isFinite() && it.y.isFinite() }
            .sortedBy { it.timestampMs }

        if (valid.size < 2) {
            return FlightAnalysisSummary(
                summary = FlightSummary(pointCount = valid.size),
                cues = emptyList(),
            )
        }

        val first = valid.first()
        val last = valid.last()
        val startMs = releaseTimestampMs
            ?.takeIf { it <= last.timestampMs && it >= first.timestampMs - 500L }
            ?: first.timestampMs
        val rawHangSec = (last.timestampMs - startMs).coerceAtLeast(0L) / 1000.0
        val hangTimeSeconds = rawHangSec.takeIf { it >= MIN_HANG_TIME_SECONDS }
        val hangTimeTruncated = isLeftFrameTruncated(valid)

        val (apparentLaunchDeg, apparentLaunchBand) = estimateApparentLaunch(valid)
        val flightCurve = classifyFlightCurve(
            points = valid,
            throwType = throwType,
            isLeftHanded = isLeftHanded,
            disc = disc,
        )

        val summary = FlightSummary(
            hangTimeSeconds = hangTimeSeconds,
            hangTimeTruncated = hangTimeTruncated,
            flightCurve = flightCurve,
            apparentLaunchBand = apparentLaunchBand,
            apparentLaunchDeg = apparentLaunchDeg,
            pointCount = valid.size,
        )
        val cues = buildCoachingCues(
            summary = summary,
            disc = disc,
        )
        return FlightAnalysisSummary(summary = summary, cues = cues)
    }

    /**
     * Detect whether the disc exited the left, right, or top border of the frame
     * before landing (so hang time is only a lower bound). Reaching the bottom
     * edge while descending is treated as landing in frame, not truncation.
     */
    private fun isLeftFrameTruncated(points: List<FlightTrackPoint>): Boolean {
        val last = points.last()
        if (last.x <= EDGE_MARGIN || last.x >= 1.0 - EDGE_MARGIN || last.y <= EDGE_MARGIN) {
            return true
        }
        if (points.size < 3) return false
        val prev = points[points.lastIndex - 1]
        val dx = last.x - prev.x
        val dy = last.y - prev.y
        val nextX = last.x + dx * 1.5
        val nextY = last.y + dy * 1.5
        val exitingLeft = last.x <= APPROACHING_EDGE_MARGIN && dx < -0.008 && nextX <= 0.0
        val exitingRight = last.x >= 1.0 - APPROACHING_EDGE_MARGIN && dx > 0.008 && nextX >= 1.0
        val exitingTop = last.y <= APPROACHING_EDGE_MARGIN && dy < -0.008 && nextY <= 0.0
        return exitingLeft || exitingRight || exitingTop
    }

    /**
     * Estimate frame-relative apparent launch angle over the initial 120-380 ms
     * of flight. When horizontal screen travel is tiny (pure straight-away shot),
     * refuses to fabricate a degree reading and falls back to a qualitative band
     * only when vertical rise is unmistakable.
     */
    private fun estimateApparentLaunch(points: List<FlightTrackPoint>): Pair<Double?, String?> {
        val p0 = points.first()
        val p1 = pickLaunchReferencePoint(points) ?: return null to null

        val dyUp = p0.y - p1.y // Image Y increases downward; positive means climbing.
        val dxAbs = abs(p1.x - p0.x)
        val totalRise = p0.y - points.minOf { it.y }
        val minYIndex = points.indices.minByOrNull { points[it].y } ?: 0
        val lateDrop = if (minYIndex < points.lastIndex) {
            points.last().y - points[minYIndex].y
        } else {
            0.0
        }
        val stallSignature = totalRise >= 0.18 && lateDrop >= 0.12

        if (dxAbs < MIN_LAUNCH_DX_FOR_DEG) {
            val band = when {
                stallSignature || dyUp >= 0.16 -> LaunchBands.NOSE_UP_RISK
                dyUp >= 0.10 -> LaunchBands.HIGH
                dyUp >= 0.025 -> LaunchBands.LEVEL
                dyUp < 0.015 -> LaunchBands.LOW
                else -> null
            }
            return null to band
        }

        val deg = Math.toDegrees(atan2(dyUp, dxAbs)).coerceIn(-45.0, 75.0)
        val band = when {
            deg > 26.0 || (deg > 20.0 && stallSignature) -> LaunchBands.NOSE_UP_RISK
            deg > 16.0 -> LaunchBands.HIGH
            deg >= 6.0 -> LaunchBands.LEVEL
            else -> LaunchBands.LOW
        }
        return deg to band
    }

    private fun pickLaunchReferencePoint(points: List<FlightTrackPoint>): FlightTrackPoint? {
        val p0 = points.first()
        var fallback: FlightTrackPoint? = null
        for (i in 1 until points.size) {
            val pt = points[i]
            val dt = pt.timestampMs - p0.timestampMs
            val dist = hypot(pt.x - p0.x, pt.y - p0.y)
            if (dist >= 0.015) {
                fallback = pt
                if (dt in 120L..380L) return pt
                if (dt > 380L) return fallback
            }
        }
        return fallback
    }

    /**
     * Classify the observed 2-D lateral flight shape from rear / 3/4 rear-oblique
     * footage.
     *
     * Sign convention in image X (`+X` = right):
     * - RHBH and LHFH: high-speed turn moves `+X`, low-speed fade moves `-X`.
     * - LHBH and RHFH: high-speed turn moves `-X`, low-speed fade moves `+X`.
     */
    private fun classifyFlightCurve(
        points: List<FlightTrackPoint>,
        throwType: String,
        isLeftHanded: Boolean,
        disc: DiscSnapshot?,
    ): String? {
        if (points.size < MIN_CURVE_POINTS) return null

        val minX = points.minOf { it.x }
        val maxX = points.maxOf { it.x }
        val minY = points.minOf { it.y }
        val maxY = points.maxOf { it.y }
        val overallSpan = hypot(maxX - minX, maxY - minY)
        if (overallSpan < MIN_SPAN_FOR_CURVE) return null

        // +1 when natural high-speed turn drifts toward +X (RHBH, LHFH).
        val turnSign = if ((throwType == ThrowTypes.BACKHAND) != isLeftHanded) 1.0 else -1.0
        val x0 = points.first().x
        val turnOffsets = points.map { (it.x - x0) * turnSign }

        // Locate peak excursion in the turn direction across the first 80% of points.
        val searchLimit = max(1, ((points.size - 1) * 0.80).toInt())
        var peakTurnIdx = 0
        var peakTurn = 0.0
        for (i in 1..searchLimit) {
            if (turnOffsets[i] > peakTurn) {
                peakTurn = turnOffsets[i]
                peakTurnIdx = i
            }
        }

        val endTurnOffset = turnOffsets.last()
        val fadeAfterPeak = peakTurn - endTurnOffset // Positive when fading back against turn.

        // Split timeline at midpoint to measure early vs late lateral drift.
        val midIdx = points.size / 2
        val earlyDrift = turnOffsets[midIdx]
        val lateDrift = endTurnOffset - turnOffsets[midIdx]
        val lateralRange = (turnOffsets.maxOrNull() ?: 0.0) - (turnOffsets.minOrNull() ?: 0.0)

        // 1. S-Curve vs Flex: discernible high-speed turn followed by a clear fade-back.
        if (peakTurn >= 0.035 && fadeAfterPeak >= 0.035 && peakTurnIdx in 1 until points.lastIndex) {
            val isOverstableDisc = disc != null && (disc.fade >= 3.0 && disc.turn >= 0.0)
            val earlyFraction = peakTurnIdx.toDouble() / points.lastIndex.toDouble()
            val hardFadeDominates = fadeAfterPeak >= peakTurn * 1.55 && earlyFraction <= 0.55
            return if (isOverstableDisc || hardFadeDominates) {
                FlightCurves.FLEX
            } else {
                FlightCurves.S_CURVE
            }
        }

        // 2. Hyzer Arc: finishes clearly in the fade direction with accelerating or steady late fade.
        if (endTurnOffset <= -0.05 && lateDrift <= -0.025) {
            return FlightCurves.HYZER_ARC
        }

        // 3. Turnover: carries in the turn direction through late flight without fading back.
        if (endTurnOffset >= 0.06 && lateDrift >= 0.025 && fadeAfterPeak < 0.025) {
            return FlightCurves.TURNOVER
        }

        // 4. Straight: stays in a tight lateral corridor or decelerates smoothly without reversal.
        if (lateralRange < 0.085 || (abs(lateDrift) < 0.03 && abs(endTurnOffset) < 0.12)) {
            return FlightCurves.STRAIGHT
        }

        return if (endTurnOffset < 0.0) FlightCurves.HYZER_ARC else FlightCurves.TURNOVER
    }

    private fun buildCoachingCues(
        summary: FlightSummary,
        disc: DiscSnapshot?,
    ): List<FormSuggestion> {
        val cues = ArrayList<FormSuggestion>(3)

        when (summary.apparentLaunchBand) {
            LaunchBands.NOSE_UP_RISK -> {
                val degSuffix = summary.apparentLaunchDeg?.let {
                    " (~${format1(it)}° frame-relative)"
                } ?: ""
                cues += FormSuggestion(
                    text = "Steep apparent launch$degSuffix suggests possible nose-up flight or early stall. Check wrist alignment and pour-the-coffee nose angle at release.",
                    kbArticleId = "drill_posture_nose_angle",
                )
            }
            LaunchBands.LOW -> {
                cues += FormSuggestion(
                    text = "Low apparent launch trajectory — confirm your pull-through stays on a clean plane and isn't dipping downward into the ground early.",
                    kbArticleId = "flight_faq_3",
                )
            }
        }

        val hang = summary.hangTimeSeconds
        when (summary.flightCurve) {
            FlightCurves.HYZER_ARC -> {
                if (disc != null && disc.speed >= 10.0 && hang != null && !summary.hangTimeTruncated && hang < 2.8) {
                    cues += FormSuggestion(
                        text = "${disc.displayName} (speed ${formatCompact(disc.speed)}) faded early in ${format1(hang)}s. Try a slower fairway or neutral midrange to test whether arm speed matches the rim.",
                        kbArticleId = "flight_tip_1",
                    )
                } else {
                    cues += FormSuggestion(
                        text = "Consistent hyzer arc observed — solid for predictable fades. If you want straighter carry, flatten your release angle or drop down in stability.",
                        kbArticleId = "flight_faq_3",
                    )
                }
            }
            FlightCurves.TURNOVER -> {
                cues += FormSuggestion(
                    text = "Disc held a turnover line through late flight. If unintentional, check for smooth spin and clean release plane (avoiding off-axis wobble) or try a slightly more stable mold.",
                    kbArticleId = "flight_faq_4",
                )
            }
            FlightCurves.FLEX -> {
                cues += FormSuggestion(
                    text = "Flex flight observed: initial anhyzer drift fought back into a strong late fade. Great for shaping around obstacles, though neutral discs on flat lines are easier to repeat.",
                    kbArticleId = "flight_faq_3",
                )
            }
            FlightCurves.S_CURVE -> {
                cues += FormSuggestion(
                    text = "Balanced S-curve flight: the disc showed high-speed turn before fading back reliably. Repeat this release speed and spin for maximum distance carry.",
                    kbArticleId = "flight_faq_4",
                )
            }
            FlightCurves.STRAIGHT -> {
                cues += FormSuggestion(
                    text = "Clean straight flight corridor observed — strong sign of matched disc speed, clean spin, and controlled release angle.",
                    kbArticleId = "flight_tip_3",
                )
            }
        }

        return cues.take(2)
    }

    private fun format1(v: Double): String = String.format(Locale.US, "%.1f", v)

    private fun formatCompact(v: Double): String =
        if (v == v.toLong().toDouble()) v.toLong().toString() else format1(v)
}
