package com.discflightschool.core.detection

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Packed RGB24 video frame on the clip's shared timestamp timeline.
 *
 * Kept lightweight and framework-free inside `:core` so the detection and
 * tracking pipeline can be tested deterministically on the JVM.
 */
class RgbFrame(
    val width: Int,
    val height: Int,
    val timestampMs: Long,
    /** Interleaved R, G, B bytes of length `width * height * 3`. */
    val rgb: ByteArray,
) {
    init {
        require(width > 0 && height > 0) { "Frame dimensions must be positive: ${width}x${height}" }
        require(rgb.size >= width * height * 3) {
            "RGB buffer too small: ${rgb.size} < ${width * height * 3}"
        }
    }
}

/** Normalized [0..1] axis-aligned bounding box in image space. */
data class NormalizedBox(
    val x1: Double,
    val y1: Double,
    val x2: Double,
    val y2: Double,
) {
    fun contains(x: Double, y: Double): Boolean = x in x1..x2 && y in y1..y2
}

/**
 * Release-frame anchor extracted from pose landmarks (or a user tap) so the
 * flight tracker starts searching right where the disc leaves the hand.
 */
data class ReleaseSeed(
    val timestampMs: Long,
    /** Normalized 0..1 release wrist X. */
    val x: Double,
    /** Normalized 0..1 release wrist Y. */
    val y: Double,
    /** Optional normalized bounding box around the thrower to suppress follow-through blobs. */
    val throwerExcludeBox: NormalizedBox? = null,
)

/**
 * Pluggable per-frame (or multi-frame temporal) disc candidate detector.
 *
 * Supports both causal 1-frame detectors and 1-frame-lag 3-frame temporal
 * detectors (such as [TripodMotionDiscDetector] and Android's
 * `WasbLiteDiscDetector`): returned [DiscDetection]s carry their true
 * `frameIndex` and `timestampMs`, and [flush] emits any buffered final frame
 * once decoding completes.
 */
interface DiscDetectorBackend {
    val name: String
    val confidenceFloor: Double

    fun reset(seed: ReleaseSeed? = null)

    fun detectFrame(frame: RgbFrame, frameIndex: Int): List<DiscDetection>

    /** Emit any pending detections buffered by a multi-frame temporal window. */
    fun flush(): List<DiscDetection> = emptyList()
}

/**
 * Camera-stabilized, 3-frame temporal-intersection disc candidate detector
 * (0 MB model overhead, 100% offline).
 *
 * Why 3-frame symmetric intersection (`min(|I_t - I_{t-1}|, |I_t - I_{t+1}|)`)
 * beats legacy single-frame EMA background subtraction on outdoor footage:
 * 1. A flying disc occupies `(x, y)` in frame `t` and is absent in *both* `t-1`
 *    and `t+1`, producing a strong symmetric peak—even as a thin edge-on streak.
 * 2. Slow phone auto-exposure/white-balance drift, static shadows, and
 *    one-way background shifts cancel out, enabling a far lower threshold
 *    ([DEFAULT_DIFF_THRESHOLD] = 22) that picks up faint sky discs.
 * 3. Per-frame [CameraMotionEstimator] shifts align `t-1` and `t+1` onto `t`
 *    before differencing, neutralizing tripod wind shake and gentle pans.
 * 4. Emits all top-[MAX_CANDIDATES_PER_FRAME] compact blobs *without* greedy
 *    frame-1 color locking, letting [FlightTrackingPipeline]'s multi-hypothesis
 *    kinematic linker select the true flight arc globally.
 */
class TripodMotionDiscDetector(
    private val diffThreshold: Int = DEFAULT_DIFF_THRESHOLD,
    override val confidenceFloor: Double = DEFAULT_CONFIDENCE_FLOOR,
) : DiscDetectorBackend {

    override val name: String = "TemporalMotionV2"

    private data class BufferedFrame(
        val frame: RgbFrame,
        val frameIndex: Int,
        val motionFromPrev: CameraMotionFrame,
    )

    private val cameraEstimator = CameraMotionEstimator()
    private var seed: ReleaseSeed? = null

    private var prevBuf: BufferedFrame? = null
    private var midBuf: BufferedFrame? = null
    private var bgRgb: FloatArray? = null
    private var bgW: Int = 0
    private var bgH: Int = 0

    // Reusable scratch buffers to keep per-frame allocations near zero.
    private var fgMask: ByteArray = ByteArray(0)
    private var edgeMotionMask: ByteArray = ByteArray(0)
    private var diffStrength: ShortArray = ShortArray(0)
    private var visited: ByteArray = ByteArray(0)
    private var bfsQueue: IntArray = IntArray(0)

    override fun reset(seed: ReleaseSeed?) {
        this.seed = seed
        cameraEstimator.reset()
        prevBuf = null
        midBuf = null
        bgRgb = null
        bgW = 0
        bgH = 0
    }

    override fun detectFrame(frame: RgbFrame, frameIndex: Int): List<DiscDetection> {
        val motion = cameraEstimator.estimate(
            frame = frame,
            frameIndex = frameIndex,
            excludeBox = seed?.throwerExcludeBox,
        )
        val currBuf = BufferedFrame(frame, frameIndex, motion)

        if (bgRgb == null || bgW != frame.width || bgH != frame.height) {
            bgW = frame.width
            bgH = frame.height
            bgRgb = FloatArray(frame.width * frame.height * 3) { i ->
                (frame.rgb[i].toInt() and 0xFF).toFloat()
            }
        }

        val prev = prevBuf
        val mid = midBuf

        if (prev == null) {
            prevBuf = currBuf
            return emptyList()
        }
        if (mid == null) {
            midBuf = currBuf
            return emptyList()
        }

        val detections = if (
            prev.frame.width == mid.frame.width &&
            prev.frame.height == mid.frame.height &&
            currBuf.frame.width == mid.frame.width &&
            currBuf.frame.height == mid.frame.height
        ) {
            detectTriplet(prev, mid, currBuf)
        } else {
            emptyList()
        }

        prevBuf = mid
        midBuf = currBuf
        return detections
    }

    override fun flush(): List<DiscDetection> {
        val prev = prevBuf ?: return emptyList()
        val last = midBuf ?: return emptyList()
        if (prev.frame.width != last.frame.width || prev.frame.height != last.frame.height) {
            return emptyList()
        }
        // 2-frame fallback for the final buffered frame so short clips keep their landing point.
        val result = detectPair(prev, last)
        prevBuf = null
        midBuf = null
        return result
    }

    private fun ensureScratch(pixelCount: Int) {
        if (fgMask.size < pixelCount) fgMask = ByteArray(pixelCount)
        if (edgeMotionMask.size < pixelCount) edgeMotionMask = ByteArray(pixelCount)
        if (diffStrength.size < pixelCount) diffStrength = ShortArray(pixelCount)
        if (visited.size < pixelCount) visited = ByteArray(pixelCount)
        if (bfsQueue.size < pixelCount) bfsQueue = IntArray(pixelCount)
    }

    /**
     * Estimate global exposure/brightness shift between `mid` and `bg` by
     * sampling a coarse grid so phone auto-exposure drift cancels out.
     */
    private fun estimateExposureOffset(midRgb: ByteArray, bg: FloatArray, w: Int, h: Int): Int {
        var sum = 0L
        var count = 0
        val stepX = max(1, w / 16)
        val stepY = max(1, h / 12)
        var y = stepY
        while (y < h - stepY) {
            val row = y * w
            var x = stepX
            while (x < w - stepX) {
                val c = (row + x) * 3
                val mr = midRgb[c].toInt() and 0xFF
                val mg = midRgb[c + 1].toInt() and 0xFF
                val mb = midRgb[c + 2].toInt() and 0xFF
                val dr = mr - bg[c].toInt()
                val dg = mg - bg[c + 1].toInt()
                val db = mb - bg[c + 2].toInt()
                val avg = (dr + dg + db) / 3
                if (abs(avg) < 35) {
                    sum += avg
                    count++
                }
                x += stepX
            }
            y += stepY
        }
        return if (count >= 12) (sum / count).toInt() else 0
    }

    private fun detectTriplet(
        prev: BufferedFrame,
        mid: BufferedFrame,
        next: BufferedFrame,
    ): List<DiscDetection> {
        val w = mid.frame.width
        val h = mid.frame.height
        val pixelCount = w * h
        ensureScratch(pixelCount)
        fgMask.fill(0)
        edgeMotionMask.fill(0)

        val prevRgb = prev.frame.rgb
        val midRgb = mid.frame.rgb
        val nextRgb = next.frame.rgb
        val bg = bgRgb

        // Align prev and next onto mid's coordinate system using estimated background shifts.
        val dxPrev = (mid.motionFromPrev.dx * w).roundToInt()
        val dyPrev = (mid.motionFromPrev.dy * h).roundToInt()
        val dxNext = (next.motionFromPrev.dx * w).roundToInt()
        val dyNext = (next.motionFromPrev.dy * h).roundToInt()
        val cumBgDx = (mid.motionFromPrev.cumulativeDx * w).roundToInt()
        val cumBgDy = (mid.motionFromPrev.cumulativeDy * h).roundToInt()
        val useBg = bg != null && abs(cumBgDx) <= 3 && abs(cumBgDy) <= 3
        val expOffset = if (useBg) estimateExposureOffset(midRgb, bg!!, w, h) else 0

        val marginX = max(max(abs(dxPrev), abs(dxNext)), if (useBg) abs(cumBgDx) else 0) + 1
        val marginY = max(max(abs(dyPrev), abs(dyNext)), if (useBg) abs(cumBgDy) else 0) + 1
        val xStart = marginX.coerceIn(0, w - 1)
        val xEnd = (w - 1 - marginX).coerceAtLeast(xStart)
        val yStart = marginY.coerceIn(0, h - 1)
        val yEnd = (h - 1 - marginY).coerceAtLeast(yStart)

        val l1Thresh = diffThreshold * 2
        val maxChThresh = diffThreshold
        val bgChThresh = max(diffThreshold + 12, 34)
        val bgL1Thresh = bgChThresh * 2
        val edgeMotionThresh = max(14, diffThreshold - 6)

        for (y in yStart..yEnd) {
            val rowOff = y * w
            val py = (y - dyPrev) * w
            val ny = (y + dyNext) * w
            val bgy = (y - cumBgDy) * w
            for (x in xStart..xEnd) {
                val pIdx = rowOff + x
                val cIdx = pIdx * 3
                val mr = midRgb[cIdx].toInt() and 0xFF
                val mg = midRgb[cIdx + 1].toInt() and 0xFF
                val mb = midRgb[cIdx + 2].toInt() and 0xFF

                val pPrevIdx = (py + (x - dxPrev)) * 3
                val dpr = abs(mr - (prevRgb[pPrevIdx].toInt() and 0xFF))
                val dpg = abs(mg - (prevRgb[pPrevIdx + 1].toInt() and 0xFF))
                val dpb = abs(mb - (prevRgb[pPrevIdx + 2].toInt() and 0xFF))
                val prevL1 = dpr + dpg + dpb
                val prevMax = max(dpr, max(dpg, dpb))

                val pNextIdx = (ny + (x + dxNext)) * 3
                val dnr = abs(mr - (nextRgb[pNextIdx].toInt() and 0xFF))
                val dng = abs(mg - (nextRgb[pNextIdx + 1].toInt() and 0xFF))
                val dnb = abs(mb - (nextRgb[pNextIdx + 2].toInt() and 0xFF))
                val nextL1 = dnr + dng + dnb
                val nextMax = max(dnr, max(dng, dnb))

                val symL1 = min(prevL1, nextL1)
                val symMax = min(prevMax, nextMax)
                val maxEdge = max(prevMax, nextMax)
                if (maxEdge >= edgeMotionThresh) {
                    edgeMotionMask[pIdx] = 1
                }

                val fastHit = symL1 >= l1Thresh || symMax >= maxChThresh
                var bgHit = false
                var bgL1 = 0
                if (useBg) {
                    val bIdx = (bgy + (x - cumBgDx)) * 3
                    val dbr = abs(mr - (bg!![bIdx].toInt() + expOffset))
                    val dbg = abs(mg - (bg[bIdx + 1].toInt() + expOffset))
                    val dbb = abs(mb - (bg[bIdx + 2].toInt() + expOffset))
                    bgL1 = dbr + dbg + dbb
                    val bgMax = max(dbr, max(dbg, dbb))
                    bgHit = bgL1 >= bgL1Thresh || bgMax >= bgChThresh
                    if (!fastHit && !bgHit && maxEdge < edgeMotionThresh) {
                        // Gently adapt clean static background pixels only.
                        bg[bIdx] += BG_ALPHA * (mr - bg[bIdx])
                        bg[bIdx + 1] += BG_ALPHA * (mg - bg[bIdx + 1])
                        bg[bIdx + 2] += BG_ALPHA * (mb - bg[bIdx + 2])
                    }
                }

                if (fastHit || bgHit) {
                    fgMask[pIdx] = 1
                    val strength = if (fastHit) max(symL1, bgL1) else bgL1
                    diffStrength[pIdx] = strength.coerceAtMost(Short.MAX_VALUE.toInt()).toShort()
                }
            }
        }

        return extractAndScoreBlobs(
            rgb = midRgb,
            w = w,
            h = h,
            xMin = xStart,
            yMin = yStart,
            xMax = xEnd,
            yMax = yEnd,
            frameIndex = mid.frameIndex,
            timestampMs = mid.frame.timestampMs,
        )
    }

    private fun detectPair(
        prev: BufferedFrame,
        last: BufferedFrame,
    ): List<DiscDetection> {
        val w = last.frame.width
        val h = last.frame.height
        val pixelCount = w * h
        ensureScratch(pixelCount)
        fgMask.fill(0)
        edgeMotionMask.fill(0)

        val prevRgb = prev.frame.rgb
        val lastRgb = last.frame.rgb
        val dxPrev = (last.motionFromPrev.dx * w).roundToInt()
        val dyPrev = (last.motionFromPrev.dy * h).roundToInt()

        val marginX = abs(dxPrev) + 1
        val marginY = abs(dyPrev) + 1
        val xStart = marginX.coerceIn(0, w - 1)
        val xEnd = (w - 1 - marginX).coerceAtLeast(xStart)
        val yStart = marginY.coerceIn(0, h - 1)
        val yEnd = (h - 1 - marginY).coerceAtLeast(yStart)

        val pairThresh = (diffThreshold * 1.25).roundToInt()
        val l1Thresh = pairThresh * 2

        for (y in yStart..yEnd) {
            val rowOff = y * w
            val py = (y - dyPrev) * w
            for (x in xStart..xEnd) {
                val pIdx = rowOff + x
                val cIdx = pIdx * 3
                val mr = lastRgb[cIdx].toInt() and 0xFF
                val mg = lastRgb[cIdx + 1].toInt() and 0xFF
                val mb = lastRgb[cIdx + 2].toInt() and 0xFF

                val pPrevIdx = (py + (x - dxPrev)) * 3
                val dpr = abs(mr - (prevRgb[pPrevIdx].toInt() and 0xFF))
                val dpg = abs(mg - (prevRgb[pPrevIdx + 1].toInt() and 0xFF))
                val dpb = abs(mb - (prevRgb[pPrevIdx + 2].toInt() and 0xFF))
                val prevL1 = dpr + dpg + dpb
                val prevMax = max(dpr, max(dpg, dpb))
                if (prevL1 >= l1Thresh || prevMax >= pairThresh) {
                    fgMask[pIdx] = 1
                    edgeMotionMask[pIdx] = 1
                    diffStrength[pIdx] = prevL1.coerceAtMost(Short.MAX_VALUE.toInt()).toShort()
                }
            }
        }

        return extractAndScoreBlobs(
            rgb = lastRgb,
            w = w,
            h = h,
            xMin = xStart,
            yMin = yStart,
            xMax = xEnd,
            yMax = yEnd,
            frameIndex = last.frameIndex,
            timestampMs = last.frame.timestampMs,
        )
    }

    private fun extractAndScoreBlobs(
        rgb: ByteArray,
        w: Int,
        h: Int,
        xMin: Int,
        yMin: Int,
        xMax: Int,
        yMax: Int,
        frameIndex: Int,
        timestampMs: Long,
    ): List<DiscDetection> {
        visited.fill(0)
        val totalPixels = (w * h).toDouble()
        val currentSeed = seed
        val scored = ArrayList<DiscDetection>()

        // Scale min pixel count modestly with resolution so 1-px noise is suppressed at 640p+
        // while keeping small downrange discs (3-5 px) detectable.
        val minPixels = max(MIN_BLOB_PIXELS, ((w / 320.0) * 1.5).roundToInt())

        for (sy in yMin..yMax) {
            val rowOff = sy * w
            for (sx in xMin..xMax) {
                val startIdx = rowOff + sx
                if (fgMask[startIdx].toInt() == 0 || visited[startIdx].toInt() != 0) continue

                var head = 0
                var tail = 0
                bfsQueue[tail++] = startIdx
                visited[startIdx] = 1

                var count = 0
                var movingEdgeCount = 0
                var sumX = 0.0
                var sumY = 0.0
                var minBx = sx
                var maxBx = sx
                var minBy = sy
                var maxBy = sy
                var sumDiff = 0.0
                var sumSat = 0.0

                while (head < tail) {
                    val idx = bfsQueue[head++]
                    val px = idx % w
                    val py = idx / w
                    val dVal = diffStrength[idx].toDouble()
                    val weight = dVal.coerceAtLeast(1.0)
                    count++
                    if (edgeMotionMask[idx].toInt() != 0) movingEdgeCount++
                    sumX += (px + 0.5) * weight
                    sumY += (py + 0.5) * weight
                    sumDiff += dVal
                    if (px < minBx) minBx = px
                    if (px > maxBx) maxBx = px
                    if (py < minBy) minBy = py
                    if (py > maxBy) maxBy = py

                    val cIdx = idx * 3
                    val r = rgb[cIdx].toInt() and 0xFF
                    val g = rgb[cIdx + 1].toInt() and 0xFF
                    val b = rgb[cIdx + 2].toInt() and 0xFF
                    val maxC = max(r, max(g, b))
                    val minC = min(r, min(g, b))
                    sumSat += (maxC - minC).toDouble()

                    // 4-connected flood fill inside bounds.
                    if (px > xMin) {
                        val n = idx - 1
                        if (fgMask[n].toInt() != 0 && visited[n].toInt() == 0) {
                            visited[n] = 1
                            bfsQueue[tail++] = n
                        }
                    }
                    if (px < xMax) {
                        val n = idx + 1
                        if (fgMask[n].toInt() != 0 && visited[n].toInt() == 0) {
                            visited[n] = 1
                            bfsQueue[tail++] = n
                        }
                    }
                    if (py > yMin) {
                        val n = idx - w
                        if (fgMask[n].toInt() != 0 && visited[n].toInt() == 0) {
                            visited[n] = 1
                            bfsQueue[tail++] = n
                        }
                    }
                    if (py < yMax) {
                        val n = idx + w
                        if (fgMask[n].toInt() != 0 && visited[n].toInt() == 0) {
                            visited[n] = 1
                            bfsQueue[tail++] = n
                        }
                    }
                }

                if (count < minPixels || movingEdgeCount == 0) continue
                val areaFraction = count / totalPixels
                if (areaFraction > MAX_BLOB_AREA_FRACTION) continue

                val bw = (maxBx - minBx + 1).toDouble()
                val bh = (maxBy - minBy + 1).toDouble()
                val aspect = bw / bh
                // Allow wider aspect ratios (up to 6.5) for fast motion-blurred horizontal disc streaks!
                if (aspect < MIN_ASPECT_RATIO || aspect > MAX_ASPECT_RATIO) continue

                val fillRatio = count / (bw * bh)
                if (fillRatio < MIN_FILL_RATIO) continue

                val totalWeight = sumDiff.coerceAtLeast(1.0)
                val cx = (sumX / totalWeight) / w.toDouble()
                val cy = (sumY / totalWeight) / h.toDouble()

                // Suppress large thrower follow-through limbs inside the body exclusion box.
                val insideThrower = currentSeed?.throwerExcludeBox?.contains(cx, cy) == true
                if (insideThrower && areaFraction > 0.0025) continue

                val meanDiff = sumDiff / count
                val meanSat = sumSat / count
                val contrastScore = (meanDiff / 140.0).coerceIn(0.0, 1.0)
                val compactnessScore = fillRatio.coerceIn(0.0, 1.0)
                val sizeScore = if (areaFraction <= 0.0045) {
                    1.0
                } else {
                    (1.0 - (areaFraction - 0.0045) / 0.012).coerceIn(0.20, 1.0)
                }
                // Gentle chroma bonus for bright neon/high-vis discs without penalizing white discs.
                val chromaBonus = (meanSat / 180.0).coerceIn(0.0, 1.0)
                val throwerPenalty = if (insideThrower) 0.18 else 0.0

                val confidence = (
                    contrastScore * 0.44 +
                        compactnessScore * 0.24 +
                        sizeScore * 0.20 +
                        chromaBonus * 0.12 -
                        throwerPenalty
                    ).coerceIn(0.0, 0.98)

                if (confidence >= confidenceFloor) {
                    scored += DiscDetection(
                        frameIndex = frameIndex,
                        x = cx.coerceIn(0.0, 1.0),
                        y = cy.coerceIn(0.0, 1.0),
                        width = (bw / w.toDouble()).coerceIn(0.008, 0.25),
                        height = (bh / h.toDouble()).coerceIn(0.008, 0.25),
                        confidence = confidence,
                        timestampMs = timestampMs,
                    )
                }
            }
        }

        scored.sortByDescending { it.confidence }
        return scored.take(MAX_CANDIDATES_PER_FRAME)
    }

    companion object {
        const val DEFAULT_DIFF_THRESHOLD = 22
        const val DEFAULT_CONFIDENCE_FLOOR = 0.20
        private const val BG_ALPHA = 0.04f
        private const val MIN_BLOB_PIXELS = 2
        private const val MAX_BLOB_AREA_FRACTION = 0.016
        private const val MIN_ASPECT_RATIO = 0.16
        private const val MAX_ASPECT_RATIO = 6.5
        private const val MIN_FILL_RATIO = 0.16
        private const val MAX_CANDIDATES_PER_FRAME = 10
    }
}

/**
 * End-to-end pure-JVM flight tracking pipeline combining any [DiscDetectorBackend]
 * (either [TripodMotionDiscDetector] or Android's LiteRT `WasbLiteDiscDetector`)
 * with automatic [CameraMotionEstimator] stabilization, multi-hypothesis
 * constant-acceleration trajectory linking, bidirectional RTS Kalman smoothing,
 * and Catmull-Rom cubic spline occlusion bridging.
 */
class FlightTrackingPipeline(
    private val backend: DiscDetectorBackend = TripodMotionDiscDetector(),
    private val fps: Double = 30.0,
) {
    private val cameraEstimator = CameraMotionEstimator()
    private val cameraMotions = ArrayList<CameraMotionFrame>()
    private val motionByFrame = HashMap<Int, CameraMotionFrame>()
    private val perFrameCandidates = LinkedHashMap<Int, MutableList<DiscDetection>>()
    private var seed: ReleaseSeed? = null
    private var frameWidth: Double = 640.0
    private var frameHeight: Double = 360.0
    private var processedFrames: Int = 0

    fun reset(seed: ReleaseSeed? = null) {
        this.seed = seed
        backend.reset(seed)
        cameraEstimator.reset()
        cameraMotions.clear()
        motionByFrame.clear()
        perFrameCandidates.clear()
        processedFrames = 0
    }

    fun processFrame(frame: RgbFrame, frameIndex: Int) {
        frameWidth = frame.width.toDouble()
        frameHeight = frame.height.toDouble()
        processedFrames = max(processedFrames, frameIndex + 1)

        val motion = cameraEstimator.estimate(
            frame = frame,
            frameIndex = frameIndex,
            excludeBox = seed?.throwerExcludeBox,
        )
        cameraMotions += motion
        motionByFrame[frameIndex] = motion

        val candidates = backend.detectFrame(frame, frameIndex)
        recordCandidates(candidates)
    }

    private fun recordCandidates(candidates: List<DiscDetection>) {
        for (det in candidates) {
            perFrameCandidates.getOrPut(det.frameIndex) { ArrayList() } += det
        }
    }

    /**
     * Finalize tracking: flush buffered temporal frames, run multi-hypothesis
     * kinematic trajectory linking in camera-stabilized coordinates, apply
     * bidirectional RTS Kalman smoothing + Catmull-Rom occlusion bridging, and
     * re-project into each frame's native coordinates while attaching
     * [cameraMotions] for world-locked broadcast rendering.
     */
    fun finish(
        videoWidth: Double = frameWidth,
        videoHeight: Double = frameHeight,
    ): FlightTrackingResult {
        recordCandidates(backend.flush())

        if (perFrameCandidates.isEmpty()) {
            return FlightTrackingResult(
                detections = emptyList(),
                videoWidth = videoWidth,
                videoHeight = videoHeight,
                fps = fps,
                totalFrames = processedFrames,
                cameraMotions = cameraMotions.toList(),
            )
        }

        // Convert candidates into camera-stabilized frame-0 space for kinematic linking & RTS smoothing
        // so camera pans or tripod shake don't corrupt velocity/acceleration consistency!
        val stabilizedByFrame = LinkedHashMap<Int, List<DiscDetection>>(perFrameCandidates.size)
        for ((fIdx, cands) in perFrameCandidates) {
            val m = motionByFrame[fIdx]
            stabilizedByFrame[fIdx] = if (m != null && (m.cumulativeDx != 0.0 || m.cumulativeDy != 0.0)) {
                cands.map { d ->
                    d.copy(
                        x = (d.x - m.cumulativeDx).coerceIn(0.0, 1.0),
                        y = (d.y - m.cumulativeDy).coerceIn(0.0, 1.0),
                    )
                }
            } else {
                cands
            }
        }

        val chosenStabilized = Trajectory.selectBestMultiHypothesisTrajectory(
            perFrameCandidates = stabilizedByFrame,
            seed = seed,
        )
        if (chosenStabilized.isEmpty()) {
            return FlightTrackingResult(
                detections = emptyList(),
                videoWidth = videoWidth,
                videoHeight = videoHeight,
                fps = fps,
                totalFrames = processedFrames,
                cameraMotions = cameraMotions.toList(),
            )
        }

        val smoothedStabilized = Trajectory.smoothDetectionsRts(chosenStabilized)
        val interpolatedStabilized = Trajectory.interpolateDetectionsSpline(smoothedStabilized, fps)

        // Restore real timestamps and project stabilized coordinates back into each frame's native view.
        val realTimestamps = chosenStabilized.associate { it.frameIndex to it.timestampMs }
        val baseMs = chosenStabilized.firstOrNull()?.timestampMs ?: 0L
        val baseFrame = chosenStabilized.firstOrNull()?.frameIndex ?: 0
        val reProjected = interpolatedStabilized.map { det ->
            val ts = realTimestamps[det.frameIndex]
                ?: (baseMs + DiscDetection.timestampFor(det.frameIndex - baseFrame, fps))
            val m = motionByFrame[det.frameIndex]
            val nativeX = if (m != null) (det.x + m.cumulativeDx).coerceIn(0.0, 1.0) else det.x
            val nativeY = if (m != null) (det.y + m.cumulativeDy).coerceIn(0.0, 1.0) else det.y
            det.copy(
                x = nativeX,
                y = nativeY,
                timestampMs = ts,
            )
        }

        return FlightTrackingResult(
            detections = reProjected,
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            fps = fps,
            totalFrames = processedFrames,
            cameraMotions = cameraMotions.toList(),
        )
    }
}
