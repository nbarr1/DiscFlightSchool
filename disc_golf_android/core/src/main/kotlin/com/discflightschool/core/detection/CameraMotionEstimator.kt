package com.discflightschool.core.detection

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Per-frame 2D translational camera motion estimate in normalized `[0..1]`
 * frame coordinates.
 *
 * `dx` and `dy` represent how much static background pixels shifted from the
 * previous frame to this frame (`curr ≈ prev + (dx, dy)`). `cumulativeDx` and
 * `cumulativeDy` track total background drift relative to frame 0 so past
 * flight points stay world-locked onto the fairway during tripod wind shake
 * or gentle follow-panning.
 */
data class CameraMotionFrame(
    val frameIndex: Int,
    val timestampMs: Long,
    /** Step translation of static background in normalized X (`curr - prev`). */
    val dx: Double,
    /** Step translation of static background in normalized Y (`curr - prev`). */
    val dy: Double,
    /** Cumulative background shift from frame 0 in normalized X. */
    val cumulativeDx: Double,
    /** Cumulative background shift from frame 0 in normalized Y. */
    val cumulativeDy: Double,
    /** Number of static background blocks that agreed on this motion vector. */
    val inlierCount: Int,
) {
    /**
     * Project a normalized point observed at `sourceFrame` into the coordinate
     * space of `targetFrame`, compensating for background drift between them.
     */
    companion object {
        fun compensate(
            x: Double,
            y: Double,
            sourceMotion: CameraMotionFrame?,
            targetMotion: CameraMotionFrame?,
        ): Pair<Double, Double> {
            if (sourceMotion == null || targetMotion == null) return x to y
            val shiftX = targetMotion.cumulativeDx - sourceMotion.cumulativeDx
            val shiftY = targetMotion.cumulativeDy - sourceMotion.cumulativeDy
            return (x + shiftX) to (y + shiftY)
        }
    }
}

/**
 * Lightweight, allocation-conscious sparse block-matching + trimmed-median
 * global motion estimator (GMC) for pure-JVM `:core`.
 *
 * Samples a grid of textured background patches (automatically skipping the
 * thrower's exclusion box and low-gradient flat sky patches), finds the best
 * integer-pixel SAD match within a small search radius, refines to sub-pixel
 * accuracy via parabolic interpolation, and takes the trimmed median across
 * patches so moving discs, swaying branches, or walking players are rejected
 * as outliers.
 */
class CameraMotionEstimator(
    private val gridCols: Int = 6,
    private val gridRows: Int = 4,
    private val patchRadius: Int = 4,
    private val maxSearchPx: Int = 8,
) {
    private var prevLuma: ByteArray? = null
    private var prevW: Int = 0
    private var prevH: Int = 0
    private var cumDx: Double = 0.0
    private var cumDy: Double = 0.0

    fun reset() {
        prevLuma = null
        prevW = 0
        prevH = 0
        cumDx = 0.0
        cumDy = 0.0
    }

    /**
     * Estimate background motion between the previous frame and [frame].
     * Returns zero shift on the very first frame or when dimensions change.
     */
    fun estimate(
        frame: RgbFrame,
        frameIndex: Int,
        excludeBox: NormalizedBox? = null,
    ): CameraMotionFrame {
        val w = frame.width
        val h = frame.height
        val currLuma = extractLuma(frame)
        val prev = prevLuma

        if (prev == null || prevW != w || prevH != h) {
            prevLuma = currLuma
            prevW = w
            prevH = h
            return CameraMotionFrame(
                frameIndex = frameIndex,
                timestampMs = frame.timestampMs,
                dx = 0.0,
                dy = 0.0,
                cumulativeDx = cumDx,
                cumulativeDy = cumDy,
                inlierCount = 0,
            )
        }

        // Adapt search radius slightly to resolution while staying fast.
        val searchPx = ((w / 80.0).roundToInt()).coerceIn(3, maxSearchPx)
        val margin = patchRadius + searchPx + 2
        if (w <= margin * 2 + 4 || h <= margin * 2 + 4) {
            prevLuma = currLuma
            return CameraMotionFrame(frameIndex, frame.timestampMs, 0.0, 0.0, cumDx, cumDy, 0)
        }

        val stepX = (w - 2 * margin).toDouble() / (gridCols - 1).coerceAtLeast(1)
        val stepY = (h - 2 * margin).toDouble() / (gridRows - 1).coerceAtLeast(1)

        val dxs = ArrayList<Double>(gridCols * gridRows)
        val dys = ArrayList<Double>(gridCols * gridRows)

        for (r in 0 until gridRows) {
            val cy = (margin + r * stepY).roundToInt().coerceIn(margin, h - margin - 1)
            val ny = cy.toDouble() / h.toDouble()
            for (c in 0 until gridCols) {
                val cx = (margin + c * stepX).roundToInt().coerceIn(margin, w - margin - 1)
                val nx = cx.toDouble() / w.toDouble()
                if (excludeBox?.contains(nx, ny) == true) continue

                // Skip flat sky/uniform regions with near-zero spatial gradient.
                if (patchTextureScore(prev, w, cx, cy) < MIN_TEXTURE_SCORE) continue

                val (bestDx, bestDy, bestSad, zeroSad) = matchPatch(prev, currLuma, w, cx, cy, searchPx)
                val patchPixels = (2 * patchRadius + 1) * (2 * patchRadius + 1)
                val meanAbsErr = bestSad.toDouble() / patchPixels
                if (meanAbsErr > MAX_PATCH_MAE) continue

                // Only accept non-zero shift if it genuinely improves over zero shift.
                val finalDx: Double
                val finalDy: Double
                if (bestDx == 0 && bestDy == 0) {
                    finalDx = 0.0
                    finalDy = 0.0
                } else if (bestSad < zeroSad * 0.92) {
                    finalDx = refineSubpixelX(prev, currLuma, w, cx, cy, bestDx, bestDy, searchPx)
                    finalDy = refineSubpixelY(prev, currLuma, w, cx, cy, bestDx, bestDy, searchPx)
                } else {
                    finalDx = 0.0
                    finalDy = 0.0
                }

                dxs += finalDx
                dys += finalDy
            }
        }

        prevLuma = currLuma

        if (dxs.size < MIN_VALID_PATCHES) {
            return CameraMotionFrame(
                frameIndex = frameIndex,
                timestampMs = frame.timestampMs,
                dx = 0.0,
                dy = 0.0,
                cumulativeDx = cumDx,
                cumulativeDy = cumDy,
                inlierCount = dxs.size,
            )
        }

        val medDxPx = median(dxs)
        val medDyPx = median(dys)

        // RANSAC-like inlier consensus: keep patches within 1.5 px of median shift.
        var sumDx = 0.0
        var sumDy = 0.0
        var inliers = 0
        for (i in dxs.indices) {
            if (abs(dxs[i] - medDxPx) <= INLIER_TOLERANCE_PX && abs(dys[i] - medDyPx) <= INLIER_TOLERANCE_PX) {
                sumDx += dxs[i]
                sumDy += dys[i]
                inliers++
            }
        }

        val refinedDxPx = if (inliers >= MIN_VALID_PATCHES) sumDx / inliers else 0.0
        val refinedDyPx = if (inliers >= MIN_VALID_PATCHES) sumDy / inliers else 0.0

        // Suppress tiny sub-0.25 px sensor jitter on rock-solid tripods.
        val cleanDxPx = if (abs(refinedDxPx) < DEADBAND_PX) 0.0 else refinedDxPx
        val cleanDyPx = if (abs(refinedDyPx) < DEADBAND_PX) 0.0 else refinedDyPx

        val normDx = cleanDxPx / w.toDouble()
        val normDy = cleanDyPx / h.toDouble()
        cumDx += normDx
        cumDy += normDy

        return CameraMotionFrame(
            frameIndex = frameIndex,
            timestampMs = frame.timestampMs,
            dx = normDx,
            dy = normDy,
            cumulativeDx = cumDx,
            cumulativeDy = cumDy,
            inlierCount = inliers,
        )
    }

    private fun patchTextureScore(luma: ByteArray, w: Int, cx: Int, cy: Int): Int {
        var score = 0
        for (dy in -patchRadius..patchRadius step 2) {
            val row = (cy + dy) * w
            for (dx in -patchRadius until patchRadius step 2) {
                val p = row + cx + dx
                val v0 = luma[p].toInt() and 0xFF
                val vx = luma[p + 1].toInt() and 0xFF
                val vy = luma[p + w].toInt() and 0xFF
                score += abs(v0 - vx) + abs(v0 - vy)
            }
        }
        return score
    }

    private data class MatchResult(
        val bestDx: Int,
        val bestDy: Int,
        val bestSad: Int,
        val zeroSad: Int,
    )

    private fun matchPatch(
        prev: ByteArray,
        curr: ByteArray,
        w: Int,
        cx: Int,
        cy: Int,
        searchPx: Int,
    ): MatchResult {
        val zeroSad = sadAt(prev, curr, w, cx, cy, 0, 0)
        var bestDx = 0
        var bestDy = 0
        var bestSad = zeroSad

        // Coarse step-2 search first for speed on 640px+ frames, then refine ±1 around winner.
        val coarseStep = if (searchPx >= 5) 2 else 1
        var dy = -searchPx
        while (dy <= searchPx) {
            var dx = -searchPx
            while (dx <= searchPx) {
                if (dx != 0 || dy != 0) {
                    val s = sadAt(prev, curr, w, cx, cy, dx, dy)
                    if (s < bestSad) {
                        bestSad = s
                        bestDx = dx
                        bestDy = dy
                    }
                }
                dx += coarseStep
            }
            dy += coarseStep
        }

        if (coarseStep > 1) {
            val cDx = bestDx
            val cDy = bestDy
            for (ry in (cDy - 1).coerceAtLeast(-searchPx)..(cDy + 1).coerceAtMost(searchPx)) {
                for (rx in (cDx - 1).coerceAtLeast(-searchPx)..(cDx + 1).coerceAtMost(searchPx)) {
                    if (rx == cDx && ry == cDy) continue
                    val s = sadAt(prev, curr, w, cx, cy, rx, ry)
                    if (s < bestSad) {
                        bestSad = s
                        bestDx = rx
                        bestDy = ry
                    }
                }
            }
        }

        return MatchResult(bestDx, bestDy, bestSad, zeroSad)
    }

    private fun sadAt(
        prev: ByteArray,
        curr: ByteArray,
        w: Int,
        cx: Int,
        cy: Int,
        shiftX: Int,
        shiftY: Int,
    ): Int {
        var sad = 0
        for (py in -patchRadius..patchRadius) {
            val prevRow = (cy + py) * w + cx
            val currRow = (cy + py + shiftY) * w + cx + shiftX
            for (px in -patchRadius..patchRadius) {
                val a = prev[prevRow + px].toInt() and 0xFF
                val b = curr[currRow + px].toInt() and 0xFF
                sad += abs(a - b)
            }
        }
        return sad
    }

    private fun refineSubpixelX(
        prev: ByteArray,
        curr: ByteArray,
        w: Int,
        cx: Int,
        cy: Int,
        dx: Int,
        dy: Int,
        searchPx: Int,
    ): Double {
        if (dx <= -searchPx || dx >= searchPx) return dx.toDouble()
        val sLeft = sadAt(prev, curr, w, cx, cy, dx - 1, dy).toDouble()
        val sMid = sadAt(prev, curr, w, cx, cy, dx, dy).toDouble()
        val sRight = sadAt(prev, curr, w, cx, cy, dx + 1, dy).toDouble()
        val denom = 2.0 * (sLeft - 2.0 * sMid + sRight)
        if (abs(denom) < 1e-6) return dx.toDouble()
        val delta = ((sLeft - sRight) / denom).coerceIn(-0.5, 0.5)
        return dx + delta
    }

    private fun refineSubpixelY(
        prev: ByteArray,
        curr: ByteArray,
        w: Int,
        cx: Int,
        cy: Int,
        dx: Int,
        dy: Int,
        searchPx: Int,
    ): Double {
        if (dy <= -searchPx || dy >= searchPx) return dy.toDouble()
        val sUp = sadAt(prev, curr, w, cx, cy, dx, dy - 1).toDouble()
        val sMid = sadAt(prev, curr, w, cx, cy, dx, dy).toDouble()
        val sDown = sadAt(prev, curr, w, cx, cy, dx, dy + 1).toDouble()
        val denom = 2.0 * (sUp - 2.0 * sMid + sDown)
        if (abs(denom) < 1e-6) return dy.toDouble()
        val delta = ((sUp - sDown) / denom).coerceIn(-0.5, 0.5)
        return dy + delta
    }

    companion object {
        private const val MIN_TEXTURE_SCORE = 80
        private const val MAX_PATCH_MAE = 26.0
        private const val MIN_VALID_PATCHES = 3
        private const val INLIER_TOLERANCE_PX = 1.5
        private const val DEADBAND_PX = 0.25

        internal fun extractLuma(frame: RgbFrame): ByteArray {
            val n = frame.width * frame.height
            val rgb = frame.rgb
            val out = ByteArray(n)
            var i = 0
            var c = 0
            while (i < n) {
                val r = rgb[c].toInt() and 0xFF
                val g = rgb[c + 1].toInt() and 0xFF
                val b = rgb[c + 2].toInt() and 0xFF
                // Fast Rec.601 integer luminance approximation.
                out[i] = ((77 * r + 150 * g + 29 * b) shr 8).toByte()
                i++
                c += 3
            }
            return out
        }

        private fun median(values: List<Double>): Double {
            val sorted = values.sorted()
            val mid = sorted.size / 2
            return if (sorted.size % 2 == 1) {
                sorted[mid]
            } else {
                0.5 * (sorted[mid - 1] + sorted[mid])
            }
        }
    }
}
