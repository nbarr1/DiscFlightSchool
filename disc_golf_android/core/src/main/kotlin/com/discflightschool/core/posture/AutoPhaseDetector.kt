package com.discflightschool.core.posture

import com.discflightschool.core.baseline.ProBaselineDatabase
import com.discflightschool.core.geometry.Vec2
import com.discflightschool.core.model.FormFrame
import com.discflightschool.core.model.ThrowTypes
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Throw time window discovered automatically inside a longer solo tripod clip. */
data class ThrowWindow(
    val startMs: Long,
    val endMs: Long,
    val peakMs: Long,
    val detected: Boolean,
)

/** Output of kinematic automatic 5-phase detection over a dense [FormFrame] sequence. */
data class AutoPhaseResult(
    val phaseFrameIndices: Map<String, Int>,
    /** 0.0..1.0 estimate of how cleanly the throw motion burst stood out from background movement. */
    val confidence: Double,
    val throwStartFrame: Int,
    val throwEndFrame: Int,
)

/**
 * Pure-Kotlin kinematic detector that locates a throw inside a longer solo
 * tripod video and estimates all five throw phases (`reach_back`/`wind_up`,
 * `plant`, `power_pocket`, `release`, `follow_through`) without requiring
 * manual frame-by-frame scrubbing.
 */
object AutoPhaseDetector {

    private const val RIGHT_SHOULDER = "PoseLandmarkType.rightShoulder"
    private const val LEFT_SHOULDER = "PoseLandmarkType.leftShoulder"
    private const val RIGHT_ELBOW = "PoseLandmarkType.rightElbow"
    private const val LEFT_ELBOW = "PoseLandmarkType.leftElbow"
    private const val RIGHT_WRIST = "PoseLandmarkType.rightWrist"
    private const val LEFT_WRIST = "PoseLandmarkType.leftWrist"
    private const val RIGHT_HIP = "PoseLandmarkType.rightHip"
    private const val LEFT_HIP = "PoseLandmarkType.leftHip"
    private const val RIGHT_ANKLE = "PoseLandmarkType.rightAnkle"
    private const val LEFT_ANKLE = "PoseLandmarkType.leftAnkle"

    /** Pre-release lead time included in an auto-located throw window. */
    const val WINDOW_PRE_PEAK_MS = 1_800L

    /** Post-release follow-through margin included in an auto-located throw window. */
    const val WINDOW_POST_PEAK_MS = 1_200L

    /** Minimum normalized wrist speed (torso-heights per second) to count as an active throw burst. */
    private const val MIN_BURST_SPEED_PER_SEC = 1.2

    /**
     * Locate the ~3-second throw window inside a coarsely sampled clip (e.g. a
     * 15–30s solo tripod recording containing walk-up and walk-back).
     */
    fun locateThrowWindowMs(
        coarseFrames: List<FormFrame>,
        videoDurationMs: Long,
        isLeftHanded: Boolean,
    ): ThrowWindow {
        val safeDuration = videoDurationMs.coerceAtLeast(0L)
        if (coarseFrames.size < 3 || safeDuration <= 0L) {
            return ThrowWindow(
                startMs = 0L,
                endMs = min(safeDuration, 4_500L),
                peakMs = min(safeDuration, 4_500L) / 2L,
                detected = false,
            )
        }

        val speeds = throwingArmSpeedPerSecond(coarseFrames, isLeftHanded)
        val smoothed = smoothZeroPadded(speeds, radius = 1)
        var peakIdx = -1
        var peakSpeed = 0.0
        for (i in smoothed.indices) {
            if (smoothed[i] > peakSpeed) {
                peakSpeed = smoothed[i]
                peakIdx = i
            }
        }

        if (peakIdx < 0 || peakSpeed < MIN_BURST_SPEED_PER_SEC) {
            val fallbackEnd = min(safeDuration, 6_000L)
            return ThrowWindow(
                startMs = 0L,
                endMs = fallbackEnd,
                peakMs = fallbackEnd / 2L,
                detected = false,
            )
        }

        val peakMs = coarseFrames[peakIdx].timestampMs.coerceIn(0L, safeDuration)
        val startMs = (peakMs - WINDOW_PRE_PEAK_MS).coerceAtLeast(0L)
        val endMs = (peakMs + WINDOW_POST_PEAK_MS).coerceAtMost(safeDuration)
        return ThrowWindow(
            startMs = startMs,
            endMs = max(endMs, min(safeDuration, startMs + 1_000L)),
            peakMs = peakMs,
            detected = true,
        )
    }

    /**
     * Automatically detect all five throw phases (`reach_back`/`wind_up`,
     * `plant`, `power_pocket`, `release`, `follow_through`) on a dense pose
     * sequence (typically 20 fps / 50 ms per frame).
     */
    fun detectPhases(
        frames: List<FormFrame>,
        throwType: String,
        isLeftHanded: Boolean,
    ): AutoPhaseResult {
        val ordered = ProBaselineDatabase.markedPhaseNames(throwType)
        if (frames.isEmpty()) {
            return AutoPhaseResult(emptyMap(), confidence = 0.0, throwStartFrame = 0, throwEndFrame = 0)
        }
        val last = frames.lastIndex
        if (frames.size < 5) {
            val evenly = ordered.mapIndexed { idx, phase ->
                val t = if (ordered.size <= 1) 0.0 else idx.toDouble() / (ordered.size - 1)
                phase to (t * last).roundToInt().coerceIn(0, last)
            }.toMap()
            return AutoPhaseResult(evenly, confidence = 0.2, throwStartFrame = 0, throwEndFrame = last)
        }

        val openingKey = ordered.first() // "reach_back" or "wind_up"
        val dtMs = medianFrameStepMs(frames).coerceAtLeast(10L)
        fun framesForMs(ms: Long): Int = max(1, (ms.toDouble() / dtMs).roundToInt())

        val rawWristSpeed = throwingArmSpeedPerSecond(frames, isLeftHanded)
        val wristSpeed = smoothZeroPadded(rawWristSpeed, radius = 1)
        val wristDistFromChest = throwingWristDistFromChest(frames, isLeftHanded)
        val elbowAngles = frames.map { it.angles["rightElbowAngle"] ?: Double.NaN }
        val elbowExtensionRate = positiveDerivativePerSecond(elbowAngles, frames)
        val xFactorMag = frames.map { it.angles["xFactor"]?.let(::abs) ?: Double.NaN }
        val leadAnkleSpeed = leadAnkleSpeedPerSecond(frames, throwType, isLeftHanded)
        val leadAnkleY = leadAnkleY(frames, throwType, isLeftHanded)

        // 1. Release: peak sustained wrist whip emerging from a bent power pocket.
        val releaseScore = DoubleArray(frames.size)
        val maxWrist = wristSpeed.maxOrNull()?.takeIf { it > 1e-6 } ?: 1.0
        val maxElbowRate = elbowExtensionRate.maxOrNull()?.takeIf { it > 1e-6 } ?: 1.0
        val hasWristSignal = wristSpeed.any { it > 0.1 }
        val hasElbowSignal = elbowAngles.count { it.isFinite() } >= 3
        val prePocketLookbackMin = framesForMs(50L)
        val prePocketLookbackMax = framesForMs(500L)

        for (i in frames.indices) {
            val normWrist = if (hasWristSignal) wristSpeed[i] / maxWrist else 0.0
            val normElbowRate = if (hasElbowSignal) elbowExtensionRate[i] / maxElbowRate else 0.0
            val elbowOpenBonus = elbowAngles[i].takeIf { it.isFinite() }
                ?.let { ((it - 105.0) / 75.0).coerceIn(0.0, 1.0) }
                ?: 0.0
            // True release happens right after a bent power pocket, unlike a fast reach-back.
            val lo = (i - prePocketLookbackMax).coerceAtLeast(0)
            val hi = (i - prePocketLookbackMin).coerceAtLeast(0)
            val minRecentElbow = if (hi >= lo && i > 0) {
                (lo..hi).mapNotNull { idx -> elbowAngles[idx].takeIf { it.isFinite() } }.minOrNull()
            } else {
                null
            }
            val prePocketBonus = minRecentElbow
                ?.let { ((125.0 - it) / 50.0).coerceIn(0.0, 1.0) }
                ?: 0.0
            releaseScore[i] = if (hasWristSignal) {
                0.55 * normWrist + 0.15 * normElbowRate + 0.10 * elbowOpenBonus + 0.20 * prePocketBonus
            } else {
                0.50 * normElbowRate + 0.25 * elbowOpenBonus + 0.25 * prePocketBonus
            }
        }

        // Keep at least 1 frame margin where possible so pre/post phases have room.
        val relSearchStart = min(max(1, framesForMs(150L)), last)
        val relSearchEnd = max(relSearchStart, last - min(1, last))
        var releaseIdx = relSearchStart
        var bestRelScore = -1.0
        for (i in relSearchStart..relSearchEnd) {
            if (releaseScore[i] > bestRelScore) {
                bestRelScore = releaseScore[i]
                releaseIdx = i
            }
        }

        // 2. Power pocket: 50–650 ms before release, minimum throwing elbow angle + wrist close to chest.
        val ppMinIdx = (releaseIdx - framesForMs(650L)).coerceAtLeast(0)
        val ppMaxIdx = (releaseIdx - framesForMs(50L)).coerceAtLeast(ppMinIdx)
        var powerPocketIdx = ((ppMinIdx + ppMaxIdx) / 2).coerceIn(0, releaseIdx)
        var bestPocketScore = Double.NEGATIVE_INFINITY
        for (i in ppMinIdx..ppMaxIdx) {
            val elbowBent = elbowAngles[i].takeIf { it.isFinite() }
                ?.let { (180.0 - it) / 140.0 }
                ?: 0.0
            val nearChest = wristDistFromChest[i].takeIf { it.isFinite() }
                ?.let { (1.5 - it).coerceIn(0.0, 1.5) / 1.5 }
                ?: 0.0
            val proximityPrior = 1.0 - (releaseIdx - i).toDouble() / max(1, releaseIdx - ppMinIdx + 1) * 0.2
            val candidate = 0.65 * elbowBent + 0.35 * nearChest + 0.1 * proximityPrior
            if (candidate > bestPocketScore) {
                bestPocketScore = candidate
                powerPocketIdx = i
            }
        }

        // 3. Opening phase (reach_back / wind_up): 100–1200 ms before power pocket.
        val openMinIdx = (powerPocketIdx - framesForMs(1_200L)).coerceAtLeast(0)
        val openMaxIdx = (powerPocketIdx - framesForMs(100L)).coerceAtLeast(openMinIdx)
        var openingIdx = openMinIdx
        var bestOpenScore = Double.NEGATIVE_INFINITY
        for (i in openMinIdx..openMaxIdx) {
            val reachDist = wristDistFromChest[i].takeIf { it.isFinite() }?.coerceIn(0.0, 2.5) ?: 0.0
            val xFac = xFactorMag[i].takeIf { it.isFinite() }?.let { (it / 80.0).coerceIn(0.0, 1.0) } ?: 0.0
            val elbowVal = elbowAngles[i].takeIf { it.isFinite() }
            val armScore = if (throwType == ThrowTypes.BACKHAND) {
                // Backhand reach-back has straighter elbow + extended wrist away from chest.
                val straightness = elbowVal?.let { ((it - 90.0) / 90.0).coerceIn(0.0, 1.0) } ?: 0.0
                0.5 * straightness + 0.35 * (reachDist / 2.5) + 0.15 * xFac
            } else {
                // Forehand wind-up peaks wrist distance back & torso coil with moderate elbow bend.
                val windUpBend = elbowVal?.let { (1.0 - abs(it - 110.0) / 70.0).coerceIn(0.0, 1.0) } ?: 0.0
                0.45 * (reachDist / 2.5) + 0.35 * windUpBend + 0.20 * xFac
            }
            if (armScore > bestOpenScore) {
                bestOpenScore = armScore
                openingIdx = i
            }
        }

        // 4. Plant: between opening and power_pocket, where lead ankle drops & stops moving.
        val plantIdx = if (powerPocketIdx - openingIdx <= 1) {
            openingIdx
        } else {
            val maxAnkleSpeed = (openingIdx..powerPocketIdx)
                .mapNotNull { idx -> leadAnkleSpeed[idx].takeIf { it.isFinite() } }
                .maxOrNull()
                ?.takeIf { it > 1e-6 }
                ?: 1.0
            val minAnkleY = (openingIdx..powerPocketIdx)
                .mapNotNull { idx -> leadAnkleY[idx].takeIf { it.isFinite() } }
                .minOrNull()
            val maxAnkleY = (openingIdx..powerPocketIdx)
                .mapNotNull { idx -> leadAnkleY[idx].takeIf { it.isFinite() } }
                .maxOrNull()
            val ySpan = if (minAnkleY != null && maxAnkleY != null) (maxAnkleY - minAnkleY).coerceAtLeast(1e-6) else 1.0

            var bestPlant = (openingIdx + powerPocketIdx) / 2
            var bestPlantScore = Double.NEGATIVE_INFINITY
            for (i in openingIdx..powerPocketIdx) {
                val stillness = leadAnkleSpeed[i].takeIf { it.isFinite() }
                    ?.let { 1.0 - (it / maxAnkleSpeed).coerceIn(0.0, 1.0) }
                    ?: 0.5
                // In image coords, larger Y = lower on screen (foot planted on ground).
                val grounded = if (minAnkleY != null && leadAnkleY[i].isFinite()) {
                    ((leadAnkleY[i] - minAnkleY) / ySpan).coerceIn(0.0, 1.0)
                } else {
                    0.5
                }
                // Slight bias toward the middle-to-late portion between reach_back and power_pocket.
                val frac = (i - openingIdx).toDouble() / max(1, powerPocketIdx - openingIdx)
                val timingPrior = 1.0 - abs(frac - 0.55)
                val score = 0.45 * stillness + 0.35 * grounded + 0.20 * timingPrior
                if (score > bestPlantScore) {
                    bestPlantScore = score
                    bestPlant = i
                }
            }
            bestPlant
        }

        // 5. Follow-through: 200–700 ms after release, where arm speed settles down.
        val ftMinIdx = (releaseIdx + framesForMs(200L)).coerceAtMost(last)
        val ftMaxIdx = (releaseIdx + framesForMs(700L)).coerceAtMost(last)
        var followThroughIdx = ftMaxIdx
        if (ftMinIdx <= ftMaxIdx && hasWristSignal) {
            var minSpeed = Double.POSITIVE_INFINITY
            for (i in ftMinIdx..ftMaxIdx) {
                if (wristSpeed[i] < minSpeed) {
                    minSpeed = wristSpeed[i]
                    followThroughIdx = i
                }
            }
        } else {
            followThroughIdx = ((ftMinIdx + ftMaxIdx) / 2).coerceIn(releaseIdx, last)
        }

        // Enforce strict chronological bounds.
        val finalOpening = openingIdx.coerceIn(0, last)
        val finalPlant = plantIdx.coerceIn(finalOpening, last)
        val finalPocket = powerPocketIdx.coerceIn(finalPlant, last)
        val finalRelease = releaseIdx.coerceIn(finalPocket, last)
        val finalFollow = followThroughIdx.coerceIn(finalRelease, last)

        val phases = linkedMapOf(
            openingKey to finalOpening,
            ProBaselineDatabase.PLANT to finalPlant,
            "power_pocket" to finalPocket,
            "release" to finalRelease,
            "follow_through" to finalFollow,
        )

        val confidence = estimateConfidence(
            frames = frames,
            wristSpeed = wristSpeed,
            releaseIdx = finalRelease,
            hasElbowSignal = hasElbowSignal,
        )

        return AutoPhaseResult(
            phaseFrameIndices = phases,
            confidence = confidence,
            throwStartFrame = finalOpening,
            throwEndFrame = finalFollow,
        )
    }

    private fun estimateConfidence(
        frames: List<FormFrame>,
        wristSpeed: DoubleArray,
        releaseIdx: Int,
        hasElbowSignal: Boolean,
    ): Double {
        val poseCoverage = frames.count { it.keyPoints.isNotEmpty() || it.angles.isNotEmpty() }
            .toDouble() / frames.size
        val peak = wristSpeed.getOrElse(releaseIdx) { 0.0 }
        val sortedSpeeds = wristSpeed.filter { it > 0.0 }.sorted()
        val median = if (sortedSpeeds.isEmpty()) 0.0 else sortedSpeeds[sortedSpeeds.size / 2]
        val burstScore = when {
            peak >= MIN_BURST_SPEED_PER_SEC && median > 1e-6 ->
                ((peak / median - 1.0) / 3.0).coerceIn(0.25, 1.0)
            peak >= MIN_BURST_SPEED_PER_SEC -> 0.85
            hasElbowSignal -> 0.55
            else -> 0.2
        }
        return (0.55 * burstScore + 0.45 * poseCoverage).coerceIn(0.0, 1.0)
    }

    private fun throwingArmSpeedPerSecond(frames: List<FormFrame>, isLeftHanded: Boolean): DoubleArray {
        val wristKey = if (isLeftHanded) LEFT_WRIST else RIGHT_WRIST
        val elbowKey = if (isLeftHanded) LEFT_ELBOW else RIGHT_ELBOW
        val out = DoubleArray(frames.size)
        for (i in 1 until frames.size) {
            val dtSec = (frames[i].timestampMs - frames[i - 1].timestampMs) / 1000.0
            if (dtSec <= 1e-4) continue
            val p1 = frames[i - 1].keyPoints[wristKey] ?: frames[i - 1].keyPoints[elbowKey] ?: continue
            val p2 = frames[i].keyPoints[wristKey] ?: frames[i].keyPoints[elbowKey] ?: continue
            val scale = torsoHeight(frames[i]) ?: torsoHeight(frames[i - 1]) ?: 1.0
            out[i] = hypot(p2.x - p1.x, p2.y - p1.y) / (scale * dtSec)
        }
        return out
    }

    private fun throwingWristDistFromChest(frames: List<FormFrame>, isLeftHanded: Boolean): DoubleArray {
        val wristKey = if (isLeftHanded) LEFT_WRIST else RIGHT_WRIST
        return DoubleArray(frames.size) { i ->
            val kp = frames[i].keyPoints
            val wrist = kp[wristKey] ?: return@DoubleArray Double.NaN
            val rS = kp[RIGHT_SHOULDER]
            val lS = kp[LEFT_SHOULDER]
            val chest = when {
                rS != null && lS != null -> Vec2((rS.x + lS.x) / 2.0, (rS.y + lS.y) / 2.0)
                rS != null -> rS
                lS != null -> lS
                else -> return@DoubleArray Double.NaN
            }
            val scale = torsoHeight(frames[i]) ?: 1.0
            hypot(wrist.x - chest.x, wrist.y - chest.y) / scale
        }
    }

    private fun leadAnkleKey(throwType: String, isLeftHanded: Boolean): String {
        val isBackhand = throwType == ThrowTypes.BACKHAND
        val leadIsPhysicalRight = isBackhand != isLeftHanded
        return if (leadIsPhysicalRight) RIGHT_ANKLE else LEFT_ANKLE
    }

    private fun leadAnkleSpeedPerSecond(
        frames: List<FormFrame>,
        throwType: String,
        isLeftHanded: Boolean,
    ): DoubleArray {
        val key = leadAnkleKey(throwType, isLeftHanded)
        val out = DoubleArray(frames.size) { Double.NaN }
        for (i in 1 until frames.size) {
            val dtSec = (frames[i].timestampMs - frames[i - 1].timestampMs) / 1000.0
            if (dtSec <= 1e-4) continue
            val p1 = frames[i - 1].keyPoints[key] ?: continue
            val p2 = frames[i].keyPoints[key] ?: continue
            val scale = torsoHeight(frames[i]) ?: torsoHeight(frames[i - 1]) ?: 1.0
            out[i] = hypot(p2.x - p1.x, p2.y - p1.y) / (scale * dtSec)
        }
        return out
    }

    private fun leadAnkleY(
        frames: List<FormFrame>,
        throwType: String,
        isLeftHanded: Boolean,
    ): DoubleArray {
        val key = leadAnkleKey(throwType, isLeftHanded)
        return DoubleArray(frames.size) { i ->
            frames[i].keyPoints[key]?.y ?: Double.NaN
        }
    }

    private fun positiveDerivativePerSecond(values: List<Double>, frames: List<FormFrame>): DoubleArray {
        val out = DoubleArray(values.size)
        for (i in 1 until values.size) {
            val a = values[i - 1]
            val b = values[i]
            if (!a.isFinite() || !b.isFinite()) continue
            val dtSec = (frames[i].timestampMs - frames[i - 1].timestampMs) / 1000.0
            if (dtSec <= 1e-4) continue
            val rate = (b - a) / dtSec
            if (rate > 0.0) out[i] = rate
        }
        return out
    }

    private fun torsoHeight(frame: FormFrame): Double? {
        val kp = frame.keyPoints
        val rS = kp[RIGHT_SHOULDER]
        val lS = kp[LEFT_SHOULDER]
        val rH = kp[RIGHT_HIP]
        val lH = kp[LEFT_HIP]
        val sMid = when {
            rS != null && lS != null -> Vec2((rS.x + lS.x) / 2.0, (rS.y + lS.y) / 2.0)
            rS != null -> rS
            lS != null -> lS
            else -> null
        }
        val hMid = when {
            rH != null && lH != null -> Vec2((rH.x + lH.x) / 2.0, (rH.y + lH.y) / 2.0)
            rH != null -> rH
            lH != null -> lH
            else -> null
        }
        if (sMid == null || hMid == null) return null
        return hypot(sMid.x - hMid.x, sMid.y - hMid.y).takeIf { it > 1e-4 }
    }

    private fun medianFrameStepMs(frames: List<FormFrame>): Long {
        if (frames.size < 2) return 50L
        val diffs = (1 until frames.size)
            .map { frames[it].timestampMs - frames[it - 1].timestampMs }
            .filter { it > 0L }
            .sorted()
        return if (diffs.isEmpty()) 50L else diffs[diffs.size / 2]
    }

    private fun smoothZeroPadded(values: DoubleArray, radius: Int): DoubleArray {
        if (values.isEmpty() || radius <= 0) return values
        return DoubleArray(values.size) { i ->
            val lo = (i - radius).coerceAtLeast(0)
            val hi = (i + radius).coerceAtMost(values.lastIndex)
            var sum = 0.0
            for (j in lo..hi) sum += values[j]
            sum / (hi - lo + 1)
        }
    }
}
