package com.discflightschool.core.detection

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The geometry shared by every stage after inference: what counts as a
 * plausible flight path, how tightly to search for the disc next frame, and how
 * to fill the gaps.
 */
object Trajectory {

    /**
     * Maximum normalized distance a detection can jump per frame-step during
     * spatial coherence filtering (8% of the frame dimension).
     *
     * This is also the single source of truth for how wide the tracking-mode
     * search window is (see [searchWindowSizeFor]): a window wider than what
     * this constant allows would accept detections that
     * [filterSpatialCoherence] then discards downstream as an impossible jump,
     * silently undoing the tracker's work.
     */
    const val MAX_JUMP_PER_FRAME = 0.08

    /** Maximum consecutive frames to skip when building a coherent chain. */
    const val MAX_CHAIN_GAP = 5

    /**
     * How much wider than the coherence filter's raw per-frame budget the
     * tracking search window is, to absorb prediction error on top of the
     * motion the velocity estimate already accounts for.
     */
    const val TRACKING_WINDOW_MARGIN = 1.5
    const val MIN_TRACKING_WINDOW_SIZE = 0.15
    const val MAX_TRACKING_WINDOW_SIZE = 0.5

    /**
     * Frames the tracker will coast on velocity alone (no confirmed detection)
     * before giving up the lock and reverting to full-frame discovery. Matches
     * [MAX_CHAIN_GAP] — there is no point tolerating a gap here that the
     * coherence filter will not bridge anyway.
     */
    const val MAX_OCCLUSION_FRAMES = MAX_CHAIN_GAP

    /**
     * Exponential smoothing factor applied to new velocity estimates, so a
     * single noisy detection does not yank the predicted search window off the
     * disc's real trajectory.
     */
    const val VELOCITY_SMOOTHING = 0.6

    /** The largest gap, in frames, that interpolation will bridge. */
    const val MAX_INTERPOLATION_GAP = 10

    /**
     * Search-window side length, normalized to the frame's shorter dimension,
     * for a track that has not been confirmed in [frameGap] frames.
     */
    fun searchWindowSizeFor(frameGap: Int): Double {
        val gap = frameGap.coerceIn(1, MAX_OCCLUSION_FRAMES + 1)
        val size = MAX_JUMP_PER_FRAME * gap * 2 * TRACKING_WINDOW_MARGIN
        return size.coerceIn(MIN_TRACKING_WINDOW_SIZE, MAX_TRACKING_WINDOW_SIZE)
    }

    /**
     * Picks the candidate whose position best matches ([predictedX],
     * [predictedY]) — the track's last known position plus motion prediction —
     * instead of blindly taking the highest-confidence or largest detection.
     *
     * A small confidence term only breaks close ties; motion consistency
     * dominates, since a distant high-confidence blob is more likely clutter (a
     * hand, a second disc, a shadow) than the tracked disc suddenly
     * teleporting.
     */
    fun selectClosestCandidate(
        candidates: List<DiscDetection>,
        predictedX: Double,
        predictedY: Double,
    ): DiscDetection {
        var best = candidates.first()
        var bestScore = Double.POSITIVE_INFINITY
        for (candidate in candidates) {
            val dx = candidate.x - predictedX
            val dy = candidate.y - predictedY
            val score = hypot(dx, dy) - candidate.confidence * 0.02
            if (score < bestScore) {
                bestScore = score
                best = candidate
            }
        }
        return best
    }

    /**
     * Upper bound on per-frame step when extrapolating along a confirmed
     * velocity vector (handles fast initial launch near a behind-the-tee or
     * 3/4 rear camera without admitting random teleports).
     */
    const val MAX_VELOCITY_STEP_PER_FRAME = 0.22

    /** Minimum normalized net travel for a chain to count as an airborne flight rather than a stationary held disc. */
    const val MIN_FLIGHT_DISPLACEMENT = 0.05

    /**
     * Find the strongest spatially coherent, velocity-consistent chain of detections.
     *
     * Fixes two real-world failure modes on solo tripod footage:
     * 1. Velocity-predicted gating accepts fast initial launch frames that move
     *    smoothly along the flight vector (> 0.08/frame) while still rejecting
     *    random jumps off the predicted path.
     * 2. Moving chains are preferred over stationary clusters (such as a disc
     *    held during walk-up), and early termination never fires on a stationary
     *    chain.
     */
    fun filterSpatialCoherence(
        detections: List<DiscDetection>,
        totalFrames: Int,
        maxJumpPerFrame: Double = MAX_JUMP_PER_FRAME,
        maxGap: Int = MAX_CHAIN_GAP,
    ): List<DiscDetection> {
        if (detections.size < 3) return detections

        val sorted = detections.sortedBy { it.frameIndex }
        val byFrame = HashMap<Int, DiscDetection>(sorted.size)
        for (detection in sorted) {
            byFrame[detection.frameIndex] = detection
        }

        var bestChain: List<DiscDetection> = emptyList()
        var bestIsMoving = false

        for (startIdx in sorted.indices) {
            val chain = ArrayList<DiscDetection>()
            chain += sorted[startIdx]
            var last = sorted[startIdx]
            var vx = 0.0
            var vy = 0.0
            var hasVelocity = false

            var frame = last.frameIndex + 1
            while (frame < totalFrames) {
                val detection = byFrame[frame]
                if (detection == null) {
                    if (frame - last.frameIndex > maxGap) break
                    frame++
                    continue
                }

                val frameGap = detection.frameIndex - last.frameIndex
                val maxDist = maxJumpPerFrame * frameGap
                val rawDist = hypot(detection.x - last.x, detection.y - last.y)

                val accepted = if (rawDist <= maxDist) {
                    true
                } else if (hasVelocity) {
                    val predX = last.x + vx * frameGap
                    val predY = last.y + vy * frameGap
                    val residual = hypot(detection.x - predX, detection.y - predY)
                    residual <= maxDist && rawDist <= MAX_VELOCITY_STEP_PER_FRAME * frameGap
                } else {
                    false
                }

                if (accepted) {
                    val stepVx = (detection.x - last.x) / frameGap
                    val stepVy = (detection.y - last.y) / frameGap
                    if (hasVelocity) {
                        vx = VELOCITY_SMOOTHING * stepVx + (1.0 - VELOCITY_SMOOTHING) * vx
                        vy = VELOCITY_SMOOTHING * stepVy + (1.0 - VELOCITY_SMOOTHING) * vy
                    } else {
                        vx = stepVx
                        vy = stepVy
                        hasVelocity = true
                    }
                    chain += detection
                    last = detection
                } else if (frame - last.frameIndex > maxGap) {
                    // Too far to be the same disc, and now too old to wait for.
                    break
                }
                frame++
            }

            val displacement = chainDisplacement(chain)
            val isMoving = displacement >= MIN_FLIGHT_DISPLACEMENT
            val better = when {
                bestChain.isEmpty() -> true
                isMoving && !bestIsMoving && chain.size >= 3 -> true
                !isMoving && bestIsMoving -> false
                else -> chain.size > bestChain.size
            }
            if (better) {
                bestChain = chain
                bestIsMoving = isMoving
            }

            // Only allow early termination when we already found a genuinely
            // moving flight covering > 40% of the clip (never lock onto walk-up).
            if (bestIsMoving && bestChain.size > totalFrames * 0.4) break
        }

        return bestChain
    }

    private fun chainDisplacement(chain: List<DiscDetection>): Double {
        if (chain.size < 2) return 0.0
        val first = chain.first()
        var maxDist = 0.0
        for (i in 1 until chain.size) {
            val d = hypot(chain[i].x - first.x, chain[i].y - first.y)
            if (d > maxDist) maxDist = d
        }
        return maxDist
    }

    /** Smooth detections using a moving-average window. */
    fun smoothDetections(
        detections: List<DiscDetection>,
        windowSize: Int = 3,
    ): List<DiscDetection> {
        if (detections.size < windowSize) return detections

        val sorted = detections.sortedBy { it.frameIndex }
        val smoothed = ArrayList<DiscDetection>(sorted.size)
        val halfWindow = windowSize / 2

        for (i in sorted.indices) {
            var sumX = 0.0
            var sumY = 0.0
            var sumW = 0.0
            var sumH = 0.0
            var count = 0

            for (j in max(0, i - halfWindow)..min(sorted.size - 1, i + halfWindow)) {
                sumX += sorted[j].x
                sumY += sorted[j].y
                sumW += sorted[j].width
                sumH += sorted[j].height
                count++
            }

            smoothed += sorted[i].copy(
                x = sumX / count,
                y = sumY / count,
                width = sumW / count,
                height = sumH / count,
            )
        }

        return smoothed
    }

    /**
     * Fill gaps in detections using linear interpolation.
     *
     * Interpolated points carry a confidence of -1 so everything downstream can
     * tell a detected position from an invented one.
     */
    fun interpolateDetections(
        detections: List<DiscDetection>,
        fps: Double,
    ): List<DiscDetection> {
        if (detections.size < 2) return detections

        val sorted = detections.sortedBy { it.frameIndex }
        val result = ArrayList<DiscDetection>(sorted.size)

        for (i in 0 until sorted.size - 1) {
            val start = sorted[i]
            val end = sorted[i + 1]
            result += start

            val gap = end.frameIndex - start.frameIndex
            if (gap > 1 && gap <= MAX_INTERPOLATION_GAP) {
                for (f in 1 until gap) {
                    val t = f.toDouble() / gap
                    result += DiscDetection(
                        frameIndex = start.frameIndex + f,
                        x = start.x + (end.x - start.x) * t,
                        y = start.y + (end.y - start.y) * t,
                        width = start.width + (end.width - start.width) * t,
                        height = start.height + (end.height - start.height) * t,
                        confidence = -1.0,
                        timestampMs = DiscDetection.timestampFor(start.frameIndex + f, fps),
                    )
                }
            }
        }

        result += sorted.last()
        return result
    }

    /** Largest occlusion gap (in frames) bridged by cubic spline interpolation. */
    const val MAX_SPLINE_INTERPOLATION_GAP = 16

    /**
     * Multi-hypothesis kinematic trajectory linker over per-frame candidate lists.
     *
     * Replaces greedy single-blob locking: tracks up to [maxActiveHypotheses]
     * competing constant-acceleration hypotheses simultaneously across the clip,
     * bridges tree/sky occlusions up to [maxOcclusionGap] frames, stitches
     * compatible pre-/post-occlusion tracklets, and selects the cleanest moving
     * flight arc (preferring paths seeded near [seed] when available).
     */
    fun selectBestMultiHypothesisTrajectory(
        perFrameCandidates: Map<Int, List<DiscDetection>>,
        seed: ReleaseSeed? = null,
        maxOcclusionGap: Int = 14,
        maxActiveHypotheses: Int = 36,
    ): List<DiscDetection> {
        if (perFrameCandidates.isEmpty()) return emptyList()

        data class Hypothesis(
            val points: MutableList<DiscDetection>,
            var vx: Double = 0.0,
            var vy: Double = 0.0,
            var ax: Double = 0.0,
            var ay: Double = 0.0,
            var smoothnessPenalty: Double = 0.0,
        ) {
            fun last(): DiscDetection = points.last()

            fun predict(targetFrame: Int): Pair<Double, Double> {
                val last = points.last()
                val dt = (targetFrame - last.frameIndex).toDouble()
                if (points.size == 1) return last.x to last.y
                // True parabolic constant-acceleration extrapolation (with bounded
                // aerodynamic curvature so apex tree occlusions curve cleanly downward).
                val accelTerm = if (points.size >= 3) 0.5 * dt * dt else 0.0
                val clampedAx = ax.coerceIn(-0.012, 0.012)
                val clampedAy = ay.coerceIn(-0.008, 0.016)
                val px = (last.x + vx * dt + clampedAx * accelTerm).coerceIn(0.0, 1.0)
                val py = (last.y + vy * dt + clampedAy * accelTerm).coerceIn(0.0, 1.0)
                return px to py
            }

            fun extendedWith(cand: DiscDetection): Hypothesis {
                val last = points.last()
                val dt = (cand.frameIndex - last.frameIndex).coerceAtLeast(1).toDouble()
                val newVx = (cand.x - last.x) / dt
                val newVy = (cand.y - last.y) / dt
                val nextVx: Double
                val nextVy: Double
                val nextAx: Double
                val nextAy: Double
                var penalty = smoothnessPenalty
                if (points.size == 1) {
                    nextVx = newVx
                    nextVy = newVy
                    nextAx = 0.0
                    nextAy = 0.0
                } else {
                    val instAx = (newVx - vx) / dt
                    val instAy = (newVy - vy) / dt
                    val (predX, predY) = predict(cand.frameIndex)
                    val resid = hypot(cand.x - predX, cand.y - predY)
                    penalty += resid
                    nextVx = 0.65 * newVx + 0.35 * vx
                    nextVy = 0.65 * newVy + 0.35 * vy
                    nextAx = (0.45 * instAx + 0.55 * ax).coerceIn(-0.015, 0.015)
                    nextAy = (0.45 * instAy + 0.55 * ay).coerceIn(-0.010, 0.018)
                }
                val copy = ArrayList<DiscDetection>(points.size + 1)
                copy.addAll(points)
                copy.add(cand)
                return Hypothesis(copy, nextVx, nextVy, nextAx, nextAy, penalty)
            }
        }

        fun scoreHypothesis(h: Hypothesis): Double {
            val pts = h.points
            if (pts.isEmpty()) return -1e9
            val first = pts.first()
            val last = pts.last()
            val netDisp = hypot(last.x - first.x, last.y - first.y)
            val maxDisp = chainDisplacement(pts)
            val movingBonus = when {
                maxDisp >= MIN_FLIGHT_DISPLACEMENT && netDisp >= 0.035 -> 120.0
                maxDisp >= MIN_FLIGHT_DISPLACEMENT -> 65.0
                else -> -40.0
            }
            val meanConf = pts.sumOf { it.confidence.coerceAtLeast(0.0) } / pts.size
            val meanResid = if (pts.size > 2) h.smoothnessPenalty / (pts.size - 2) else 0.0

            // Measure path efficiency (arc / displacement) to penalize erratic zigzag clutter.
            var arcLen = 0.0
            for (i in 1 until pts.size) {
                arcLen += hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y)
            }
            val zigzagPenalty = if (maxDisp > 0.02 && arcLen > maxDisp * 2.4) {
                (arcLen / maxDisp - 2.4) * 35.0
            } else {
                0.0
            }

            // Reward hypotheses whose origin aligns with the pose release wrist & release time.
            val seedBonus = if (seed != null) {
                val spatialDist = hypot(first.x - seed.x, first.y - seed.y)
                val timeDiffMs = kotlin.math.abs(first.timestampMs - seed.timestampMs)
                val spatialTerm = ((0.30 - spatialDist) / 0.30).coerceIn(0.0, 1.0) * 28.0
                val timeTerm = if (timeDiffMs <= 650L) 12.0 else 0.0
                spatialTerm + timeTerm
            } else {
                0.0
            }

            return movingBonus +
                pts.size * 4.5 +
                maxDisp * 50.0 +
                meanConf * 12.0 +
                seedBonus -
                meanResid * 220.0 -
                zigzagPenalty
        }

        val active = ArrayList<Hypothesis>()
        val retired = ArrayList<Hypothesis>()
        val sortedFrames = perFrameCandidates.keys.sorted()

        for (frameIdx in sortedFrames) {
            val cands = perFrameCandidates[frameIdx].orEmpty()
            if (cands.isEmpty()) continue

            // Retire hypotheses that have gone dark past maxOcclusionGap.
            val stillAlive = ArrayList<Hypothesis>(active.size)
            for (h in active) {
                if (frameIdx - h.last().frameIndex > maxOcclusionGap) {
                    if (h.points.size >= 3) retired += h
                } else {
                    stillAlive += h
                }
            }
            active.clear()
            active.addAll(stillAlive)

            val nextWave = ArrayList<Hypothesis>(active.size + cands.size)
            val usedCandidates = BooleanArray(cands.size)

            for (h in active) {
                val dt = frameIdx - h.last().frameIndex
                val (predX, predY) = h.predict(frameIdx)
                val maxStep = if (h.points.size == 1) {
                    (0.13 * dt).coerceAtMost(0.24)
                } else {
                    (0.045 + 0.028 * dt).coerceAtMost(0.28)
                }

                // Find up to 2 best matching candidates for this hypothesis.
                var bestIdx = -1
                var bestDist = Double.POSITIVE_INFINITY
                var secondIdx = -1
                var secondDist = Double.POSITIVE_INFINITY

                for (ci in cands.indices) {
                    val c = cands[ci]
                    val rawStep = hypot(c.x - h.last().x, c.y - h.last().y)
                    if (rawStep > MAX_VELOCITY_STEP_PER_FRAME * dt) continue
                    val dist = hypot(c.x - predX, c.y - predY)
                    if (dist <= maxStep) {
                        if (dist < bestDist) {
                            secondIdx = bestIdx
                            secondDist = bestDist
                            bestIdx = ci
                            bestDist = dist
                        } else if (dist < secondDist) {
                            secondIdx = ci
                            secondDist = dist
                        }
                    }
                }

                if (bestIdx >= 0) {
                    nextWave += h.extendedWith(cands[bestIdx])
                    usedCandidates[bestIdx] = true
                    if (secondIdx >= 0 && secondDist <= bestDist * 1.35 + 0.015) {
                        nextWave += h.extendedWith(cands[secondIdx])
                        usedCandidates[secondIdx] = true
                    }
                } else {
                    // Coast hypothesis through brief occlusion.
                    nextWave += h
                }
            }

            // Spawn fresh hypotheses for candidates that could start a real track.
            for (ci in cands.indices) {
                if (!usedCandidates[ci] || active.size < maxActiveHypotheses / 2) {
                    nextWave += Hypothesis(mutableListOf(cands[ci]))
                }
            }

            // Deduplicate hypotheses sharing identical last 2 detections & prune to top K.
            val deduped = LinkedHashMap<Long, Hypothesis>()
            for (h in nextWave) {
                val last = h.last()
                val prevFrame = if (h.points.size >= 2) h.points[h.points.size - 2].frameIndex else -1
                val key = (last.frameIndex.toLong() shl 40) xor
                    (prevFrame.toLong() shl 20) xor
                    ((last.x * 1000.0).toLong() shl 10) xor
                    (last.y * 1000.0).toLong()
                val existing = deduped[key]
                if (existing == null || scoreHypothesis(h) > scoreHypothesis(existing)) {
                    deduped[key] = h
                }
            }

            active.clear()
            active.addAll(
                deduped.values
                    .sortedByDescending { scoreHypothesis(it) }
                    .take(maxActiveHypotheses),
            )
        }

        val allFinished = ArrayList<Hypothesis>(active.size + retired.size)
        allFinished.addAll(retired)
        allFinished.addAll(active.filter { it.points.size >= 2 })

        if (allFinished.isEmpty()) {
            return perFrameCandidates.entries
                .sortedBy { it.key }
                .mapNotNull { it.value.maxByOrNull { d -> d.confidence } }
        }

        // Bidirectional tracklet stitching: connect strong pre-tree & post-tree tracklets
        // whose extrapolated midpoint velocities agree across occlusions up to maxOcclusionGap.
        val stitched = ArrayList<Hypothesis>(allFinished)
        val sortedTracks = allFinished
            .filter { it.points.size >= 3 && chainDisplacement(it.points) >= 0.03 }
            .sortedBy { it.points.first().frameIndex }
        for (i in sortedTracks.indices) {
            val a = sortedTracks[i]
            val aLast = a.points.last()
            for (j in i + 1 until sortedTracks.size) {
                val b = sortedTracks[j]
                val bFirst = b.points.first()
                val gap = bFirst.frameIndex - aLast.frameIndex
                if (gap !in 2..maxOcclusionGap) continue

                val (fwdX, fwdY) = a.predict(bFirst.frameIndex)
                val fwdErr = hypot(bFirst.x - fwdX, bFirst.y - fwdY)

                // Compute b's entry velocity from its first 2-3 points to verify direction continuity.
                val bNext = b.points[min(2, b.points.lastIndex)]
                val bDt = (bNext.frameIndex - bFirst.frameIndex).coerceAtLeast(1).toDouble()
                val bVx = (bNext.x - bFirst.x) / bDt
                val gapVx = (bFirst.x - aLast.x) / gap.toDouble()
                val xConsistent = kotlin.math.abs(gapVx - a.vx) <= 0.035 &&
                    kotlin.math.abs(gapVx - bVx) <= 0.045

                if (fwdErr <= (0.08 + 0.02 * gap).coerceAtMost(0.32) && xConsistent) {
                    val merged = ArrayList<DiscDetection>(a.points.size + b.points.size)
                    merged.addAll(a.points)
                    merged.addAll(b.points)
                    stitched += Hypothesis(
                        points = merged,
                        vx = b.vx,
                        vy = b.vy,
                        ax = b.ax,
                        ay = b.ay,
                        smoothnessPenalty = a.smoothnessPenalty + b.smoothnessPenalty + fwdErr * 0.5,
                    )
                }
            }
        }

        val winner = stitched.maxByOrNull { scoreHypothesis(it) } ?: return emptyList()
        return winner.points.sortedBy { it.frameIndex }
    }

    /**
     * Bidirectional Rauch-Tung-Striebel (RTS) constant-velocity Kalman smoother
     * preceded by single-frame outlier spike rejection.
     *
     * Unlike a causal filter (which lags curved flights) or a boxcar moving
     * average (which flattens apex height), RTS smoothing has zero phase lag,
     * handles uneven frame gaps cleanly, and yields broadcast-smooth arcs.
     */
    fun smoothDetectionsRts(
        detections: List<DiscDetection>,
        processNoise: Double = 3.5e-4,
        measurementNoise: Double = 1.6e-4,
    ): List<DiscDetection> {
        val sorted = detections.sortedBy { it.frameIndex }
        if (sorted.size < 3) return sorted

        // Step 1: Reject isolated 1-frame spike outliers before smoothing.
        val cleaned = ArrayList<DiscDetection>(sorted.size)
        cleaned += sorted.first()
        for (i in 1 until sorted.lastIndex) {
            val prev = cleaned.last()
            val curr = sorted[i]
            val next = sorted[i + 1]
            val totalGap = (next.frameIndex - prev.frameIndex).coerceAtLeast(1).toDouble()
            val alpha = ((curr.frameIndex - prev.frameIndex).toDouble() / totalGap).coerceIn(0.0, 1.0)
            val interpX = prev.x + (next.x - prev.x) * alpha
            val interpY = prev.y + (next.y - prev.y) * alpha
            val spikeDist = hypot(curr.x - interpX, curr.y - interpY)
            val chordLen = hypot(next.x - prev.x, next.y - prev.y)
            // Drop only obvious teleports that jump well off a smooth local chord.
            val isSpike = spikeDist > max(0.045, chordLen * 0.85) && curr.confidence < 0.85
            if (!isSpike) {
                cleaned += curr
            }
        }
        cleaned += sorted.last()
        if (cleaned.size < 3) return cleaned

        // Step 2: Run 1D RTS Kalman smoother independently on X and Y.
        val frames = IntArray(cleaned.size) { cleaned[it].frameIndex }
        val xs = DoubleArray(cleaned.size) { cleaned[it].x }
        val ys = DoubleArray(cleaned.size) { cleaned[it].y }
        val confs = DoubleArray(cleaned.size) { cleaned[it].confidence }

        val smoothX = rtsSmooth1D(frames, xs, confs, processNoise, measurementNoise)
        val smoothY = rtsSmooth1D(frames, ys, confs, processNoise, measurementNoise)

        return cleaned.mapIndexed { i, det ->
            det.copy(
                x = smoothX[i].coerceIn(0.0, 1.0),
                y = smoothY[i].coerceIn(0.0, 1.0),
            )
        }
    }

    /**
     * Fill occlusion gaps up to [maxGap] frames using time-aware **Cubic Hermite**
     * interpolation driven by the measured entry/exit velocities (`m1`, `m2`) of
     * surrounding confirmed detections.
     *
     * Unlike uniform Catmull-Rom (which assumes equal spacing and flattens arcs
     * across wide multi-frame gaps), time-scaled Cubic Hermite preserves true
     * $C^1$ velocity continuity and accurately reconstructs the parabolic apex
     * when a disc disappears behind a tree for 10+ frames.
     */
    fun interpolateDetectionsSpline(
        detections: List<DiscDetection>,
        fps: Double,
        maxGap: Int = MAX_SPLINE_INTERPOLATION_GAP,
    ): List<DiscDetection> {
        val sorted = detections.sortedBy { it.frameIndex }
        if (sorted.size < 2) return sorted

        val result = ArrayList<DiscDetection>(sorted.size)
        for (i in 0 until sorted.lastIndex) {
            val p1 = sorted[i]
            val p2 = sorted[i + 1]
            result += p1

            val gap = p2.frameIndex - p1.frameIndex
            if (gap in 2..maxGap) {
                val gapD = gap.toDouble()
                val chordVx = (p2.x - p1.x) / gapD
                val chordVy = (p2.y - p1.y) / gapD

                // Entry velocity m1 from up to 2 preceding confirmed points.
                val (m1x, m1y) = if (i > 0) {
                    val prev = sorted[max(0, i - 2)]
                    val dt = (p1.frameIndex - prev.frameIndex).coerceAtLeast(1).toDouble()
                    ((p1.x - prev.x) / dt) to ((p1.y - prev.y) / dt)
                } else {
                    chordVx to chordVy
                }

                // Exit velocity m2 from up to 2 following confirmed points.
                val (m2x, m2y) = if (i + 2 < sorted.size) {
                    val next = sorted[min(sorted.lastIndex, i + 3)]
                    val dt = (next.frameIndex - p2.frameIndex).coerceAtLeast(1).toDouble()
                    ((next.x - p2.x) / dt) to ((next.y - p2.y) / dt)
                } else {
                    chordVx to chordVy
                }

                // Bound tangents to avoid extreme overshoot if an endpoint is slightly noisy.
                val maxTangent = 0.45
                val t1x = (m1x * gapD).coerceIn(-maxTangent, maxTangent)
                val t1y = (m1y * gapD).coerceIn(-maxTangent, maxTangent)
                val t2x = (m2x * gapD).coerceIn(-maxTangent, maxTangent)
                val t2y = (m2y * gapD).coerceIn(-maxTangent, maxTangent)

                for (f in 1 until gap) {
                    val t = f.toDouble() / gapD
                    val sx = cubicHermite1D(p1.x, t1x, p2.x, t2x, t).coerceIn(0.0, 1.0)
                    val sy = cubicHermite1D(p1.y, t1y, p2.y, t2y, t).coerceIn(0.0, 1.0)
                    result += DiscDetection(
                        frameIndex = p1.frameIndex + f,
                        x = sx,
                        y = sy,
                        width = p1.width + (p2.width - p1.width) * t,
                        height = p1.height + (p2.height - p1.height) * t,
                        confidence = -1.0,
                        timestampMs = DiscDetection.timestampFor(p1.frameIndex + f, fps),
                    )
                }
            }
        }
        result += sorted.last()
        return result
    }

    private fun cubicHermite1D(p1: Double, m1: Double, p2: Double, m2: Double, t: Double): Double {
        val t2 = t * t
        val t3 = t2 * t
        val h00 = 2.0 * t3 - 3.0 * t2 + 1.0
        val h10 = t3 - 2.0 * t2 + t
        val h01 = -2.0 * t3 + 3.0 * t2
        val h11 = t3 - t2
        return h00 * p1 + h10 * m1 + h01 * p2 + h11 * m2
    }

    /**
     * Exact 2-state `[pos, vel]` Rauch-Tung-Striebel Kalman smoother over
     * potentially irregular frame indices.
     */
    private fun rtsSmooth1D(
        frames: IntArray,
        zs: DoubleArray,
        confs: DoubleArray,
        qBase: Double,
        rBase: Double,
    ): DoubleArray {
        val n = zs.size
        val xf0 = DoubleArray(n)
        val xf1 = DoubleArray(n)
        val pf00 = DoubleArray(n)
        val pf01 = DoubleArray(n)
        val pf11 = DoubleArray(n)

        val xp0 = DoubleArray(n)
        val xp1 = DoubleArray(n)
        val pp00 = DoubleArray(n)
        val pp01 = DoubleArray(n)
        val pp11 = DoubleArray(n)

        // Initialize from first two samples so initial velocity is accurate.
        val dt0 = (frames[1] - frames[0]).coerceAtLeast(1).toDouble()
        xf0[0] = zs[0]
        xf1[0] = (zs[1] - zs[0]) / dt0
        pf00[0] = rBase
        pf01[0] = 0.0
        pf11[0] = 0.01

        // Forward Kalman filter pass.
        for (k in 1 until n) {
            val dt = (frames[k] - frames[k - 1]).coerceAtLeast(1).toDouble()
            val dt2 = dt * dt
            val dt3 = dt2 * dt
            val dt4 = dt2 * dt2

            // Predict state: F = [[1, dt], [0, 1]]
            val px0 = xf0[k - 1] + dt * xf1[k - 1]
            val px1 = xf1[k - 1]
            xp0[k] = px0
            xp1[k] = px1

            // Predict covariance: P_pred = F P F^T + Q
            val q00 = 0.25 * dt4 * qBase
            val q01 = 0.5 * dt3 * qBase
            val q11 = dt2 * qBase

            val c00 = pf00[k - 1] + 2.0 * dt * pf01[k - 1] + dt2 * pf11[k - 1] + q00
            val c01 = pf01[k - 1] + dt * pf11[k - 1] + q01
            val c11 = pf11[k - 1] + q11
            pp00[k] = c00
            pp01[k] = c01
            pp11[k] = c11

            // Scale measurement variance gently by inverse confidence so sharper detections anchor tighter.
            val confWeight = confs[k].coerceIn(0.25, 1.0)
            val r = rBase / confWeight

            val s = c00 + r
            val k0 = c00 / s
            val k1 = c01 / s
            val innov = zs[k] - px0

            xf0[k] = px0 + k0 * innov
            xf1[k] = px1 + k1 * innov
            pf00[k] = (1.0 - k0) * c00
            pf01[k] = (1.0 - k0) * c01
            pf11[k] = (c11 - k1 * c01).coerceAtLeast(1e-9)
        }

        // Backward RTS smoother pass.
        val xs0 = DoubleArray(n)
        val xs1 = DoubleArray(n)
        xs0[n - 1] = xf0[n - 1]
        xs1[n - 1] = xf1[n - 1]

        for (k in n - 2 downTo 0) {
            val dt = (frames[k + 1] - frames[k]).coerceAtLeast(1).toDouble()
            val det = pp00[k + 1] * pp11[k + 1] - pp01[k + 1] * pp01[k + 1]
            if (det <= 1e-15) {
                xs0[k] = xf0[k]
                xs1[k] = xf1[k]
                continue
            }
            val inv00 = pp11[k + 1] / det
            val inv01 = -pp01[k + 1] / det
            val inv11 = pp00[k + 1] / det

            // A = P_f[k] * F^T = [[pf00 + dt*pf01, pf01], [pf01 + dt*pf11, pf11]]
            val a00 = pf00[k] + dt * pf01[k]
            val a01 = pf01[k]
            val a10 = pf01[k] + dt * pf11[k]
            val a11 = pf11[k]

            // Smoother gain G = A * P_pred[k+1]^{-1}
            val g00 = a00 * inv00 + a01 * inv01
            val g01 = a00 * inv01 + a01 * inv11
            val g10 = a10 * inv00 + a11 * inv01
            val g11 = a10 * inv01 + a11 * inv11

            val dx0 = xs0[k + 1] - xp0[k + 1]
            val dx1 = xs1[k + 1] - xp1[k + 1]
            xs0[k] = xf0[k] + g00 * dx0 + g01 * dx1
            xs1[k] = xf1[k] + g10 * dx0 + g11 * dx1
        }

        return xs0
    }
}

/**
 * Mutable lock-on state for the track-by-detection state machine: the disc's
 * last confirmed position, its estimated per-frame velocity, and how long it
 * has been coasting without a confirmed detection.
 */
class DiscTrack(
    var x: Double,
    var y: Double,
    var lastFrameIndex: Int,
) {
    var vx: Double = 0.0
        private set
    var vy: Double = 0.0
        private set
    var occlusionStreak: Int = 0

    /**
     * Linearly extrapolate the position [frameGap] frames ahead of the last
     * confirmed detection.
     */
    fun predict(frameGap: Int): Pair<Double, Double> = Pair(
        (x + vx * frameGap).coerceIn(0.0, 1.0),
        (y + vy * frameGap).coerceIn(0.0, 1.0),
    )

    /**
     * Fold a newly confirmed detection into the track: updates the position,
     * smooths the velocity estimate, and resets the occlusion counter.
     */
    fun confirm(detection: DiscDetection) {
        val gap = detection.frameIndex - lastFrameIndex
        if (gap > 0) {
            val newVx = (detection.x - x) / gap
            val newVy = (detection.y - y) / gap
            val smoothing = Trajectory.VELOCITY_SMOOTHING
            vx = smoothing * newVx + (1 - smoothing) * vx
            vy = smoothing * newVy + (1 - smoothing) * vy
        }
        x = detection.x
        y = detection.y
        lastFrameIndex = detection.frameIndex
        occlusionStreak = 0
    }
}
