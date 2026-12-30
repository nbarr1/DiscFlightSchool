package com.discflightschool.core.detection

import com.discflightschool.core.tracking.OcSortSettings
import com.discflightschool.core.tracking.OcSortTracker
import com.discflightschool.core.tracking.PixelBox
import com.discflightschool.core.tracking.TrackerDetection
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Downscaled packed RGB24 video frame on the clip's shared timestamp timeline.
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
 * Pluggable per-frame disc candidate detector.
 *
 * Milestone M3 ships [TripodMotionDiscDetector] as the zero-weight default
 * backend (0 MB model overhead, 100% offline). A future small quantized
 * YOLO11n LiteRT model can implement this same interface without modifying
 * the tracker pipeline or UI.
 */
interface DiscDetectorBackend {
    val name: String
    val confidenceFloor: Double

    fun reset(seed: ReleaseSeed? = null)

    fun detectFrame(frame: RgbFrame, frameIndex: Int): List<DiscDetection>
}

/**
 * Release-seeded, zero-weight on-device disc detector optimized for static
 * tripod field-work footage (the 3/4 rear-oblique setup standardized in
 * `PRODUCT.md`).
 *
 * Pipeline per frame:
 * 1. Maintain a slow EMA background image outside the active disc ROI so sky
 *    exposure shifts adapt without absorbing the moving disc.
 * 2. Extract compact moving foreground blobs inside a velocity-predicted ROI
 *    seeded from the pose release wrist (excluding large thrower follow-through
 *    blobs near the tee).
 * 3. Score candidates by foreground contrast, compactness, velocity continuity,
 *    and RGB appearance consistency with the locked disc patch.
 */
class TripodMotionDiscDetector(
    private val diffThreshold: Int = DEFAULT_DIFF_THRESHOLD,
    override val confidenceFloor: Double = DEFAULT_CONFIDENCE_FLOOR,
) : DiscDetectorBackend {

    override val name: String = "TripodMotion"

    private var seed: ReleaseSeed? = null
    private var bgRgb: FloatArray? = null
    private var bgWidth: Int = 0
    private var bgHeight: Int = 0

    // Running target state for ROI prediction and color consistency.
    private var lastX: Double? = null
    private var lastY: Double? = null
    private var velX: Double = 0.0
    private var velY: Double = 0.0
    private var lastFrameIndex: Int = -1
    private var missedFrames: Int = 0
    private var hasColorLock: Boolean = false
    private var targetR: Double = 0.0
    private var targetG: Double = 0.0
    private var targetB: Double = 0.0

    // Reusable scratch buffers to keep per-frame allocations near zero.
    private var fgMask: ByteArray = ByteArray(0)
    private var visited: ByteArray = ByteArray(0)
    private var bfsQueue: IntArray = IntArray(0)

    override fun reset(seed: ReleaseSeed?) {
        this.seed = seed
        bgRgb = null
        bgWidth = 0
        bgHeight = 0
        lastX = null
        lastY = null
        velX = 0.0
        velY = 0.0
        lastFrameIndex = -1
        missedFrames = 0
        hasColorLock = false
        targetR = 0.0
        targetG = 0.0
        targetB = 0.0
    }

    override fun detectFrame(frame: RgbFrame, frameIndex: Int): List<DiscDetection> {
        val w = frame.width
        val h = frame.height
        val pixelCount = w * h
        val rgb = frame.rgb

        if (bgRgb == null || bgWidth != w || bgHeight != h) {
            bgWidth = w
            bgHeight = h
            bgRgb = FloatArray(pixelCount * 3) { i -> (rgb[i].toInt() and 0xFF).toFloat() }
            if (fgMask.size < pixelCount) fgMask = ByteArray(pixelCount)
            if (visited.size < pixelCount) visited = ByteArray(pixelCount)
            if (bfsQueue.size < pixelCount) bfsQueue = IntArray(pixelCount)
            return emptyList()
        }

        val bg = bgRgb!!
        val roi = computeSearchRoi(frame.timestampMs, frameIndex)
        val xMin = (roi.x1 * w).toInt().coerceIn(0, w - 1)
        val yMin = (roi.y1 * h).toInt().coerceIn(0, h - 1)
        val xMax = (roi.x2 * w).toInt().coerceIn(xMin, w - 1)
        val yMax = (roi.y2 * h).toInt().coerceIn(yMin, h - 1)

        // Build foreground mask inside ROI and gently adapt background outside the active target.
        fgMask.fill(0)
        val diffThresholdL1 = diffThreshold * 2
        val maxChanThreshold = diffThreshold

        for (y in 0 until h) {
            val inRoiY = y in yMin..yMax
            val rowOffset = y * w
            for (x in 0 until w) {
                val pIdx = rowOffset + x
                val cIdx = pIdx * 3
                val r = rgb[cIdx].toInt() and 0xFF
                val g = rgb[cIdx + 1].toInt() and 0xFF
                val b = rgb[cIdx + 2].toInt() and 0xFF

                val dr = abs(r - bg[cIdx].toInt())
                val dg = abs(g - bg[cIdx + 1].toInt())
                val db = abs(b - bg[cIdx + 2].toInt())
                val l1 = dr + dg + db
                val maxCh = max(dr, max(dg, db))

                val isFg = l1 >= diffThresholdL1 || maxCh >= maxChanThreshold
                if (inRoiY && x in xMin..xMax && isFg) {
                    fgMask[pIdx] = 1
                } else if (!isFg) {
                    // Slow EMA adaptation on background pixels only.
                    bg[cIdx] += BG_ALPHA * (r - bg[cIdx])
                    bg[cIdx + 1] += BG_ALPHA * (g - bg[cIdx + 1])
                    bg[cIdx + 2] += BG_ALPHA * (b - bg[cIdx + 2])
                }
            }
        }

        val blobs = extractBlobs(
            rgb = rgb,
            bg = bg,
            w = w,
            h = h,
            xMin = xMin,
            yMin = yMin,
            xMax = xMax,
            yMax = yMax,
        )

        if (blobs.isEmpty()) {
            missedFrames++
            return emptyList()
        }

        val predX = predictedX(frameIndex)
        val predY = predictedY(frameIndex)
        val currentSeed = seed

        val scored = ArrayList<ScoredBlob>(blobs.size)
        for (blob in blobs) {
            // Suppress blobs sitting inside the thrower's follow-through box once
            // the disc has separated or if the blob is larger than a typical disc.
            val insideThrower = currentSeed?.throwerExcludeBox?.contains(blob.cx, blob.cy) == true
            if (insideThrower && (lastX != null || blob.areaFraction > 0.0045)) {
                continue
            }

            // Contrast strength (0..1)
            val contrastScore = (blob.meanDiff / 160.0).coerceIn(0.0, 1.0)
            // Compactness (filled blobs score higher than wispy foliage noise)
            val compactnessScore = blob.fillRatio.coerceIn(0.0, 1.0)

            // Spatial continuity to velocity prediction or release seed
            val distScore = if (predX != null && predY != null) {
                val dist = hypot(blob.cx - predX, blob.cy - predY)
                val expectedSpread = if (lastX != null) {
                    0.12 + 0.035 * min(missedFrames, 6)
                } else {
                    0.22
                }
                (1.0 - dist / expectedSpread).coerceIn(0.0, 1.0)
            } else {
                0.65
            }

            // Color similarity to locked disc appearance
            val colorScore = if (hasColorLock) {
                val cDist = (abs(blob.meanR - targetR) + abs(blob.meanG - targetG) + abs(blob.meanB - targetB)) / 3.0
                (1.0 - cDist / 110.0).coerceIn(0.0, 1.0)
            } else {
                0.65
            }

            // Small-disc size prior (penalize very large blobs near the upper cutoff)
            val sizeScore = if (blob.areaFraction <= 0.005) {
                1.0
            } else {
                (1.0 - (blob.areaFraction - 0.005) / 0.012).coerceIn(0.25, 1.0)
            }

            val confidence = (
                contrastScore * 0.28 +
                    compactnessScore * 0.14 +
                    distScore * 0.34 +
                    colorScore * 0.16 +
                    sizeScore * 0.08
                ).coerceIn(0.0, 0.98)

            if (confidence >= confidenceFloor) {
                scored += ScoredBlob(blob, confidence)
            }
        }

        if (scored.isEmpty()) {
            missedFrames++
            return emptyList()
        }

        scored.sortByDescending { it.confidence }
        val top = scored.first()

        // Update running velocity and color lock from the best candidate.
        val prevX = lastX
        val prevY = lastY
        if (prevX != null && prevY != null && lastFrameIndex >= 0 && frameIndex > lastFrameIndex) {
            val dt = (frameIndex - lastFrameIndex).toDouble()
            val instVx = (top.blob.cx - prevX) / dt
            val instVy = (top.blob.cy - prevY) / dt
            if (hypot(instVx, instVy) <= MAX_VELOCITY_PER_FRAME) {
                velX = velX * 0.45 + instVx * 0.55
                velY = velY * 0.45 + instVy * 0.55
            }
        }
        lastX = top.blob.cx
        lastY = top.blob.cy
        lastFrameIndex = frameIndex
        missedFrames = 0

        if (!hasColorLock) {
            targetR = top.blob.meanR
            targetG = top.blob.meanG
            targetB = top.blob.meanB
            hasColorLock = true
        } else {
            targetR = targetR * 0.75 + top.blob.meanR * 0.25
            targetG = targetG * 0.75 + top.blob.meanG * 0.25
            targetB = targetB * 0.75 + top.blob.meanB * 0.25
        }

        return scored.take(MAX_CANDIDATES_PER_FRAME).map { item ->
            DiscDetection(
                frameIndex = frameIndex,
                x = item.blob.cx,
                y = item.blob.cy,
                width = item.blob.normWidth,
                height = item.blob.normHeight,
                confidence = item.confidence,
                timestampMs = frame.timestampMs,
            )
        }
    }

    private fun computeSearchRoi(timestampMs: Long, frameIndex: Int): NormalizedBox {
        val px = predictedX(frameIndex)
        val py = predictedY(frameIndex)
        if (px != null && py != null) {
            if (lastX != null && missedFrames < 4) {
                val r = (0.15 + 0.045 * missedFrames).coerceAtMost(0.45)
                return NormalizedBox(
                    x1 = (px - r).coerceIn(0.0, 1.0),
                    y1 = (py - r).coerceIn(0.0, 1.0),
                    x2 = (px + r).coerceIn(0.0, 1.0),
                    y2 = (py + r).coerceIn(0.0, 1.0),
                )
            }
            // Before initial lock, expand around release wrist over the first 400 ms.
            val currentSeed = seed
            if (currentSeed != null && abs(timestampMs - currentSeed.timestampMs) <= 450L) {
                val r = (0.22 + 0.03 * missedFrames).coerceAtMost(0.55)
                return NormalizedBox(
                    x1 = (px - r).coerceIn(0.0, 1.0),
                    y1 = (py - r).coerceIn(0.0, 1.0),
                    x2 = (px + r).coerceIn(0.0, 1.0),
                    y2 = (py + r).coerceIn(0.0, 1.0),
                )
            }
        }
        return FULL_FRAME_ROI
    }

    private fun predictedX(frameIndex: Int): Double? {
        val lx = lastX
        if (lx != null && lastFrameIndex >= 0) {
            val dt = (frameIndex - lastFrameIndex).coerceIn(1, 5)
            return (lx + velX * dt).coerceIn(0.0, 1.0)
        }
        return seed?.x
    }

    private fun predictedY(frameIndex: Int): Double? {
        val ly = lastY
        if (ly != null && lastFrameIndex >= 0) {
            val dt = (frameIndex - lastFrameIndex).coerceIn(1, 5)
            return (ly + velY * dt).coerceIn(0.0, 1.0)
        }
        return seed?.y
    }

    private fun extractBlobs(
        rgb: ByteArray,
        bg: FloatArray,
        w: Int,
        h: Int,
        xMin: Int,
        yMin: Int,
        xMax: Int,
        yMax: Int,
    ): List<MotionBlob> {
        visited.fill(0)
        val totalPixels = (w * h).toDouble()
        val blobs = ArrayList<MotionBlob>()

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
                var sumX = 0.0
                var sumY = 0.0
                var minBx = sx
                var maxBx = sx
                var minBy = sy
                var maxBy = sy
                var sumR = 0.0
                var sumG = 0.0
                var sumB = 0.0
                var sumDiff = 0.0

                while (head < tail) {
                    val idx = bfsQueue[head++]
                    val px = idx % w
                    val py = idx / w
                    count++
                    sumX += px + 0.5
                    sumY += py + 0.5
                    if (px < minBx) minBx = px
                    if (px > maxBx) maxBx = px
                    if (py < minBy) minBy = py
                    if (py > maxBy) maxBy = py

                    val cIdx = idx * 3
                    val r = rgb[cIdx].toInt() and 0xFF
                    val g = rgb[cIdx + 1].toInt() and 0xFF
                    val b = rgb[cIdx + 2].toInt() and 0xFF
                    sumR += r
                    sumG += g
                    sumB += b
                    sumDiff += abs(r - bg[cIdx].toInt()) + abs(g - bg[cIdx + 1].toInt()) + abs(b - bg[cIdx + 2].toInt())

                    // 4-connected neighbors within ROI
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

                if (count < MIN_BLOB_PIXELS) continue
                val areaFraction = count / totalPixels
                if (areaFraction > MAX_BLOB_AREA_FRACTION) continue

                val bw = (maxBx - minBx + 1).toDouble()
                val bh = (maxBy - minBy + 1).toDouble()
                val aspect = bw / bh
                if (aspect < MIN_ASPECT_RATIO || aspect > MAX_ASPECT_RATIO) continue

                val fillRatio = count / (bw * bh)
                if (fillRatio < MIN_FILL_RATIO) continue

                blobs += MotionBlob(
                    cx = (sumX / count) / w.toDouble(),
                    cy = (sumY / count) / h.toDouble(),
                    normWidth = (bw / w.toDouble()).coerceIn(0.01, 0.25),
                    normHeight = (bh / h.toDouble()).coerceIn(0.01, 0.25),
                    areaFraction = areaFraction,
                    fillRatio = fillRatio,
                    meanR = sumR / count,
                    meanG = sumG / count,
                    meanB = sumB / count,
                    meanDiff = sumDiff / count,
                )
            }
        }
        return blobs
    }

    private data class MotionBlob(
        val cx: Double,
        val cy: Double,
        val normWidth: Double,
        val normHeight: Double,
        val areaFraction: Double,
        val fillRatio: Double,
        val meanR: Double,
        val meanG: Double,
        val meanB: Double,
        val meanDiff: Double,
    )

    private data class ScoredBlob(
        val blob: MotionBlob,
        val confidence: Double,
    )

    companion object {
        const val DEFAULT_DIFF_THRESHOLD = 36
        const val DEFAULT_CONFIDENCE_FLOOR = 0.22
        private const val BG_ALPHA = 0.05f
        private const val MIN_BLOB_PIXELS = 2
        private const val MAX_BLOB_AREA_FRACTION = 0.016
        private const val MIN_ASPECT_RATIO = 0.22
        private const val MAX_ASPECT_RATIO = 4.8
        private const val MIN_FILL_RATIO = 0.18
        private const val MAX_VELOCITY_PER_FRAME = 0.22
        private const val MAX_CANDIDATES_PER_FRAME = 4
        private val FULL_FRAME_ROI = NormalizedBox(0.0, 0.0, 1.0, 1.0)
    }
}

/**
 * End-to-end pure-JVM flight tracking pipeline combining any [DiscDetectorBackend]
 * with [OcSortTracker] and [Trajectory] coherence, smoothing, and gap
 * interpolation.
 *
 * Small fast-moving discs often have zero raw pixel-box IoU across adjacent
 * frames, so detections passed to [OcSortTracker] are padded to a minimum
 * association box (`MIN_ASSOC_BOX_NORM`) while preserving exact tight centroids
 * and boxes in the returned [FlightTrackingResult].
 */
class FlightTrackingPipeline(
    private val backend: DiscDetectorBackend = TripodMotionDiscDetector(),
    private val fps: Double = 30.0,
) {
    private val tracker = OcSortTracker(
        fps = fps,
        settings = OcSortSettings(
            lostTrackBuffer = 20,
            minimumConsecutiveFrames = 1,
            minimumIouThreshold = 0.01,
            directionConsistencyWeight = 0.4,
            highConfidenceThreshold = backend.confidenceFloor,
            deltaT = 2,
        ),
    )

    private val trackStreams = LinkedHashMap<Int, MutableList<DiscDetection>>()
    private val rawFallback = ArrayList<DiscDetection>()
    private var frameWidth: Double = 320.0
    private var frameHeight: Double = 180.0
    private var processedFrames: Int = 0

    fun reset(seed: ReleaseSeed? = null) {
        backend.reset(seed)
        trackStreams.clear()
        rawFallback.clear()
        processedFrames = 0
    }

    fun processFrame(frame: RgbFrame, frameIndex: Int) {
        frameWidth = frame.width.toDouble()
        frameHeight = frame.height.toDouble()
        processedFrames = max(processedFrames, frameIndex + 1)

        val candidates = backend.detectFrame(frame, frameIndex)
        if (candidates.isEmpty()) {
            tracker.update(emptyList())
            return
        }

        // Preserve highest-confidence candidate per frame as fallback in case
        // a very short clip never matures past OC-SORT's spawn frame.
        rawFallback += candidates.first()

        val assocDetections = candidates.map { det ->
            val halfW = max(det.width, MIN_ASSOC_BOX_NORM) * 0.5 * frameWidth
            val halfH = max(det.height, MIN_ASSOC_BOX_NORM) * 0.5 * frameHeight
            val cx = det.x * frameWidth
            val cy = det.y * frameHeight
            TrackerDetection(
                box = PixelBox(
                    x1 = cx - halfW,
                    y1 = cy - halfH,
                    x2 = cx + halfW,
                    y2 = cy + halfH,
                ),
                confidence = det.confidence,
            )
        }

        val tracked = tracker.update(assocDetections)
        for (match in tracked) {
            val det = candidates[match.detectionIndex]
            trackStreams.getOrPut(match.trackerId) { ArrayList() } += det
        }
    }

    /**
     * Finalize tracking, pick the best moving disc trajectory, and run spatial
     * coherence filtering, smoothing, and gap interpolation.
     */
    fun finish(
        videoWidth: Double = frameWidth,
        videoHeight: Double = frameHeight,
    ): FlightTrackingResult {
        // Choose the best OC-SORT track (longest genuinely moving track), falling
        // back to raw top detections when OC-SORT has fewer than 3 matched points.
        val chosenRaw = selectBestTrack()
        if (chosenRaw.isEmpty()) {
            return FlightTrackingResult(
                detections = emptyList(),
                videoWidth = videoWidth,
                videoHeight = videoHeight,
                fps = fps,
                totalFrames = processedFrames,
            )
        }

        val coherent = Trajectory.filterSpatialCoherence(chosenRaw, processedFrames)
        val smoothed = Trajectory.smoothDetections(coherent)
        val interpolated = Trajectory.interpolateDetections(smoothed, fps)

        // Restore real timestamps where available while interpolating smoothly across bridged frames.
        val realTimestamps = coherent.associate { it.frameIndex to it.timestampMs }
        val baseMs = coherent.firstOrNull()?.timestampMs ?: 0L
        val baseFrame = coherent.firstOrNull()?.frameIndex ?: 0
        val reTimed = interpolated.map { det ->
            val ts = realTimestamps[det.frameIndex]
                ?: (baseMs + DiscDetection.timestampFor(det.frameIndex - baseFrame, fps))
            det.copy(timestampMs = ts)
        }

        return FlightTrackingResult(
            detections = reTimed,
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            fps = fps,
            totalFrames = processedFrames,
        )
    }

    private fun selectBestTrack(): List<DiscDetection> {
        val candidates = trackStreams.values.filter { it.size >= 3 }
        if (candidates.isEmpty()) return rawFallback

        return candidates.maxByOrNull { stream ->
            val first = stream.first()
            val last = stream.last()
            val netDisp = hypot(last.x - first.x, last.y - first.y)
            val movingBonus = if (netDisp >= 0.05) 100.0 else 0.0
            val meanConf = stream.sumOf { it.confidence } / stream.size
            movingBonus + stream.size * 2.0 + netDisp * 30.0 + meanConf * 5.0
        } ?: rawFallback
    }

    companion object {
        /** Minimum normalized box width/height used for OC-SORT IoU association on small fast discs. */
        private const val MIN_ASSOC_BOX_NORM = 0.09
    }
}
