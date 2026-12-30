package com.discflightschool.core.posture

import com.discflightschool.core.baseline.ProBaselineDatabase
import com.discflightschool.core.model.FormFrame
import com.discflightschool.core.model.ThrowTypes
import kotlin.math.abs

/**
 * Target biomechanical angle range for one joint at one throw phase.
 *
 * Unlike a single-frame 2-D side-view pro average (which suffers from lens
 * foreshortening and tiny `n = 5` sample SDs), these ranges represent healthy
 * 3-D anatomical target windows suitable for 3/4 rear-oblique solo video.
 *
 * Any measured angle inside `[minDeg, maxDeg]` scores 100 (zero penalty for
 * normal body variation or deliberate hyzer/anhyzer shapes).
 */
data class AngleTargetRange(
    val minDeg: Double,
    val maxDeg: Double,
    val idealDeg: Double = (minDeg + maxDeg) / 2.0,
) {
    /** Degrees outside `[minDeg, maxDeg]` (0.0 when inside the target band). */
    fun distanceOutside(angle: Double): Double = when {
        !angle.isFinite() -> Double.NaN
        angle < minDeg -> minDeg - angle
        angle > maxDeg -> angle - maxDeg
        else -> 0.0
    }

    /** Signed deviation in degrees: negative = below [minDeg], positive = above [maxDeg], 0 = in range. */
    fun signedDeviation(angle: Double): Double = when {
        !angle.isFinite() -> Double.NaN
        angle < minDeg -> angle - minDeg
        angle > maxDeg -> angle - maxDeg
        else -> 0.0
    }

    /** 0–100 score for a single measurement against this target band. */
    fun score(angle: Double, penaltyPerDegree: Double = DEFAULT_PENALTY_PER_DEGREE): Double {
        val outside = distanceOutside(angle)
        if (!outside.isFinite()) return 0.0
        return (100.0 - outside * penaltyPerDegree).coerceIn(0.0, 100.0)
    }

    val rangeLabel: String
        get() = "${minDeg.toInt()}–${maxDeg.toInt()}°"

    companion object {
        /** Unified penalty rate outside a target band or pro phase reference. */
        const val DEFAULT_PENALTY_PER_DEGREE = 1.5
    }
}

/** One phase-by-phase comparison row against either [CompositeFormTargets] or a specific pro. */
data class TargetPhaseComparison(
    val angleKey: String,
    val userAngle: Double,
    val targetMin: Double,
    val targetMax: Double,
    val targetIdeal: Double,
) {
    /** Distance outside `[targetMin, targetMax]` (or `abs(user - ideal)` when min == max). */
    val difference: Double
        get() = when {
            userAngle < targetMin -> targetMin - userAngle
            userAngle > targetMax -> userAngle - targetMax
            else -> 0.0
        }

    val isPointTarget: Boolean get() = abs(targetMax - targetMin) < 1e-6
}

/**
 * Biomechanically validated 3-D composite target ranges for Backhand and Forehand
 * throws across all five phases (including `plant` braking/bracing per Tervonen 2025).
 *
 * All angle keys use the app's mirrored right-handed convention (`rightElbowAngle`
 * is always the throwing elbow, `rightShoulderAngle` the throwing shoulder, etc.).
 */
object CompositeFormTargets {

    /**
     * Backhand target ranges (3-D anatomical space):
     * - `rightElbowAngle`: throwing elbow
     * - `rightShoulderAngle`: throwing upper-arm to torso angle (true 3-D, not 2-D foreshortened)
     * - `rightKneeAngle`: lead (brace) knee
     * - `leftKneeAngle`: trail knee
     * - `spineAngle`: 3-D trunk inclination from horizontal (90° = upright)
     * - `xFactor`: magnitude of hip-shoulder separation in horizontal plane
     * - `leftElbowAngle`: off-arm elbow
     */
    private val BACKHAND: Map<String, Map<String, AngleTargetRange>> = mapOf(
        "reach_back" to mapOf(
            "rightElbowAngle" to AngleTargetRange(135.0, 180.0, 160.0),
            "rightShoulderAngle" to AngleTargetRange(65.0, 115.0, 90.0),
            "rightKneeAngle" to AngleTargetRange(135.0, 175.0, 155.0),
            "leftKneeAngle" to AngleTargetRange(125.0, 165.0, 145.0),
            "spineAngle" to AngleTargetRange(60.0, 88.0, 76.0),
            "xFactor" to AngleTargetRange(25.0, 75.0, 48.0),
        ),
        ProBaselineDatabase.PLANT to mapOf(
            "rightElbowAngle" to AngleTargetRange(100.0, 165.0, 135.0),
            "rightShoulderAngle" to AngleTargetRange(70.0, 115.0, 90.0),
            "rightKneeAngle" to AngleTargetRange(140.0, 175.0, 158.0),
            "leftKneeAngle" to AngleTargetRange(115.0, 160.0, 138.0),
            "spineAngle" to AngleTargetRange(60.0, 88.0, 76.0),
            "xFactor" to AngleTargetRange(25.0, 70.0, 45.0),
        ),
        "power_pocket" to mapOf(
            "rightElbowAngle" to AngleTargetRange(65.0, 110.0, 88.0),
            "rightShoulderAngle" to AngleTargetRange(70.0, 115.0, 90.0),
            "rightKneeAngle" to AngleTargetRange(150.0, 180.0, 168.0),
            "leftKneeAngle" to AngleTargetRange(110.0, 155.0, 132.0),
            "spineAngle" to AngleTargetRange(60.0, 88.0, 76.0),
            "xFactor" to AngleTargetRange(15.0, 60.0, 35.0),
            "leftElbowAngle" to AngleTargetRange(115.0, 175.0, 148.0),
        ),
        "release" to mapOf(
            "rightElbowAngle" to AngleTargetRange(135.0, 180.0, 160.0),
            "rightShoulderAngle" to AngleTargetRange(75.0, 125.0, 98.0),
            "rightKneeAngle" to AngleTargetRange(155.0, 180.0, 172.0),
            "spineAngle" to AngleTargetRange(58.0, 88.0, 75.0),
        ),
        "follow_through" to mapOf(
            "rightElbowAngle" to AngleTargetRange(95.0, 165.0, 130.0),
            "rightKneeAngle" to AngleTargetRange(145.0, 180.0, 165.0),
            "spineAngle" to AngleTargetRange(55.0, 88.0, 74.0),
        ),
    )

    /**
     * Forehand target ranges (3-D anatomical space):
     * - `rightElbowAngle`: throwing elbow (stays tucked through pocket, extends at snap)
     * - `rightShoulderAngle`: throwing upper-arm angle
     * - `leftKneeAngle`: lead (brace) knee
     * - `rightKneeAngle`: trail knee
     * - `spineAngle`: lower floor (35–85°) to allow natural sidearm tilt
     */
    private val FOREHAND: Map<String, Map<String, AngleTargetRange>> = mapOf(
        "wind_up" to mapOf(
            "rightElbowAngle" to AngleTargetRange(80.0, 140.0, 110.0),
            "rightShoulderAngle" to AngleTargetRange(40.0, 100.0, 70.0),
            "leftKneeAngle" to AngleTargetRange(130.0, 172.0, 150.0),
            "rightKneeAngle" to AngleTargetRange(120.0, 165.0, 142.0),
            "spineAngle" to AngleTargetRange(40.0, 85.0, 68.0),
        ),
        ProBaselineDatabase.PLANT to mapOf(
            "rightElbowAngle" to AngleTargetRange(75.0, 125.0, 98.0),
            "rightShoulderAngle" to AngleTargetRange(35.0, 95.0, 65.0),
            "leftKneeAngle" to AngleTargetRange(135.0, 175.0, 155.0),
            "rightKneeAngle" to AngleTargetRange(115.0, 160.0, 138.0),
            "spineAngle" to AngleTargetRange(35.0, 85.0, 64.0),
        ),
        "power_pocket" to mapOf(
            "rightElbowAngle" to AngleTargetRange(75.0, 120.0, 95.0),
            "rightShoulderAngle" to AngleTargetRange(30.0, 90.0, 60.0),
            "leftKneeAngle" to AngleTargetRange(145.0, 180.0, 162.0),
            "rightKneeAngle" to AngleTargetRange(115.0, 160.0, 138.0),
            "spineAngle" to AngleTargetRange(35.0, 85.0, 62.0),
        ),
        "release" to mapOf(
            "rightElbowAngle" to AngleTargetRange(125.0, 178.0, 152.0),
            "rightShoulderAngle" to AngleTargetRange(45.0, 105.0, 75.0),
            "leftKneeAngle" to AngleTargetRange(150.0, 180.0, 166.0),
            "spineAngle" to AngleTargetRange(35.0, 85.0, 62.0),
        ),
        "follow_through" to mapOf(
            "rightElbowAngle" to AngleTargetRange(100.0, 170.0, 135.0),
            "leftKneeAngle" to AngleTargetRange(145.0, 180.0, 165.0),
            "spineAngle" to AngleTargetRange(40.0, 88.0, 68.0),
        ),
    )

    /** Ordered 5-phase target ranges for [throwType]. */
    fun targetsFor(throwType: String): Map<String, Map<String, AngleTargetRange>> =
        if (throwType == ThrowTypes.FOREHAND) FOREHAND else BACKHAND

    /**
     * Ideal center angle per phase & joint, compatible with `SkeletonOverlay`
     * and waveform markers when no individual pro is selected.
     */
    fun phaseIdeals(throwType: String): Map<String, Map<String, Double>> =
        targetsFor(throwType).mapValues { (_, angles) ->
            angles.mapValues { (_, range) -> range.idealDeg }
        }

    /**
     * Compute a unified 0–100 form score against [targetsFor] using the marked
     * or auto-detected phase windows (±1 frame around each phase).
     *
     * Returns `null` when no finite angles overlap the target phases (honest
     * absence rather than `0.0`).
     */
    fun computeCompositeScore(
        frames: List<FormFrame>,
        throwType: String,
        phaseFrameIndices: Map<String, Int>? = null,
    ): Double? {
        if (frames.isEmpty()) return null
        val targets = targetsFor(throwType)
        val userPhases = PostureMath.extractAllPhaseAngles(frames, throwType, phaseFrameIndices)

        var sum = 0.0
        var count = 0
        for ((phaseName, phaseTargets) in targets) {
            val userAngles = userPhases[phaseName] ?: continue
            for ((angleKey, range) in phaseTargets) {
                val raw = userAngles[angleKey] ?: continue
                if (!raw.isFinite()) continue
                val comparable = ProBaselineDatabase.comparableAngle(angleKey, raw)
                sum += range.score(comparable)
                count++
            }
        }
        return if (count > 0) sum / count else null
    }

    /** Build phase-by-phase comparison rows against the composite target ranges. */
    fun compareWithTargets(
        userAngles: Map<String, Double>,
        phaseTargets: Map<String, AngleTargetRange>,
    ): List<TargetPhaseComparison> = phaseTargets.mapNotNull { (angleKey, range) ->
        val raw = userAngles[angleKey] ?: return@mapNotNull null
        if (!raw.isFinite()) return@mapNotNull null
        val normalized = ProBaselineDatabase.comparableAngle(angleKey, raw)
        TargetPhaseComparison(
            angleKey = angleKey,
            userAngle = normalized,
            targetMin = range.minDeg,
            targetMax = range.maxDeg,
            targetIdeal = range.idealDeg,
        )
    }
}
