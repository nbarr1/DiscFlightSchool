package com.discflightschool.app.detection

import android.content.Context
import android.util.Log
import com.discflightschool.core.detection.DiscDetection
import com.discflightschool.core.detection.DiscDetectorBackend
import com.discflightschool.core.detection.ReleaseSeed
import com.discflightschool.core.detection.RgbFrame
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import com.google.ai.edge.litert.TensorBuffer
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin preprocessing and heatmap peak decoding for the WASB-Lite +
 * TrackNetV5 MDD 3-frame temporal disc tracker.
 *
 * Kept free of Android/JNI calls so tensor packing and sub-pixel peak
 * extraction can be unit-tested deterministically on the JVM.
 */
object WasbHeatmapCodec {

    const val INPUT_WIDTH = 512
    const val INPUT_HEIGHT = 288
    /**
     * 13 NHWC input channels:
     * - 0..2: frame t-1 RGB in [0, 1]
     * - 3..5: frame t   RGB in [0, 1]
     * - 6..8: frame t+1 RGB in [0, 1]
     * - 9:  TrackNetV5 MDD positive diff vs t-1: max(0, Y_t - Y_{t-1})
     * - 10: TrackNetV5 MDD negative diff vs t-1: max(0, Y_{t-1} - Y_t)
     * - 11: TrackNetV5 MDD positive diff vs t+1: max(0, Y_t - Y_{t+1})
     * - 12: TrackNetV5 MDD negative diff vs t+1: max(0, Y_{t+1} - Y_t)
     */
    const val INPUT_CHANNELS = 13
    const val INPUT_ELEMENT_COUNT = INPUT_HEIGHT * INPUT_WIDTH * INPUT_CHANNELS

    /**
     * Pack 3 consecutive [RgbFrame]s into a flat NHWC float buffer of size
     * `INPUT_HEIGHT * INPUT_WIDTH * INPUT_CHANNELS` with bilinear nearest-fast
     * resampling and signed luminance polarity motion channels.
     */
    fun packTripletNhwc(
        prev: RgbFrame,
        mid: RgbFrame,
        next: RgbFrame,
        out: FloatArray = FloatArray(INPUT_ELEMENT_COUNT),
    ): FloatArray {
        require(out.size >= INPUT_ELEMENT_COUNT) {
            "Output buffer too small: ${out.size} < $INPUT_ELEMENT_COUNT"
        }
        val pw = prev.width
        val ph = prev.height
        val mw = mid.width
        val mh = mid.height
        val nw = next.width
        val nh = next.height

        val prevRgb = prev.rgb
        val midRgb = mid.rgb
        val nextRgb = next.rgb

        val inv255 = 1f / 255f
        var outIdx = 0

        for (y in 0 until INPUT_HEIGHT) {
            val py = ((y * ph) / INPUT_HEIGHT).coerceIn(0, ph - 1) * pw
            val my = ((y * mh) / INPUT_HEIGHT).coerceIn(0, mh - 1) * mw
            val ny = ((y * nh) / INPUT_HEIGHT).coerceIn(0, nh - 1) * nw

            for (x in 0 until INPUT_WIDTH) {
                val pOff = (py + ((x * pw) / INPUT_WIDTH).coerceIn(0, pw - 1)) * 3
                val mOff = (my + ((x * mw) / INPUT_WIDTH).coerceIn(0, mw - 1)) * 3
                val nOff = (ny + ((x * nw) / INPUT_WIDTH).coerceIn(0, nw - 1)) * 3

                val pr = (prevRgb[pOff].toInt() and 0xFF) * inv255
                val pg = (prevRgb[pOff + 1].toInt() and 0xFF) * inv255
                val pb = (prevRgb[pOff + 2].toInt() and 0xFF) * inv255

                val mr = (midRgb[mOff].toInt() and 0xFF) * inv255
                val mg = (midRgb[mOff + 1].toInt() and 0xFF) * inv255
                val mb = (midRgb[mOff + 2].toInt() and 0xFF) * inv255

                val nr = (nextRgb[nOff].toInt() and 0xFF) * inv255
                val ng = (nextRgb[nOff + 1].toInt() and 0xFF) * inv255
                val nb = (nextRgb[nOff + 2].toInt() and 0xFF) * inv255

                val lPrev = 0.299f * pr + 0.587f * pg + 0.114f * pb
                val lMid = 0.299f * mr + 0.587f * mg + 0.114f * mb
                val lNext = 0.299f * nr + 0.587f * ng + 0.114f * nb

                val dPrev = lMid - lPrev
                val dNext = lMid - lNext

                out[outIdx] = pr
                out[outIdx + 1] = pg
                out[outIdx + 2] = pb
                out[outIdx + 3] = mr
                out[outIdx + 4] = mg
                out[outIdx + 5] = mb
                out[outIdx + 6] = nr
                out[outIdx + 7] = ng
                out[outIdx + 8] = nb
                out[outIdx + 9] = if (dPrev > 0f) dPrev else 0f
                out[outIdx + 10] = if (dPrev < 0f) -dPrev else 0f
                out[outIdx + 11] = if (dNext > 0f) dNext else 0f
                out[outIdx + 12] = if (dNext < 0f) -dNext else 0f
                outIdx += INPUT_CHANNELS
            }
        }
        return out
    }

    /**
     * Extract up to [maxPeaks] sub-pixel disc candidate detections from a flat
     * WASB-Lite output heatmap (`[H * W]` or `[H * W * C]` where channel 0 is
     * the sigmoid disc probability).
     *
     * Uses connected-component intensity-weighted centroiding around local
     * maxima with minimum suppression radius [nmsRadiusPx], matching WASB's
     * position-aware sub-pixel decoding.
     */
    fun decodeHeatmapPeaks(
        rawOutput: FloatArray,
        width: Int = INPUT_WIDTH,
        height: Int = INPUT_HEIGHT,
        frameIndex: Int,
        timestampMs: Long,
        threshold: Float = 0.25f,
        maxPeaks: Int = 5,
        nmsRadiusPx: Int = 8,
    ): List<DiscDetection> {
        val pixels = width * height
        if (pixels <= 0 || rawOutput.size < pixels) return emptyList()
        val channels = (rawOutput.size / pixels).coerceAtLeast(1)

        // Collect all local peaks above threshold.
        data class Peak(val x: Int, val y: Int, val score: Float)

        val candidates = ArrayList<Peak>()
        for (y in 1 until height - 1) {
            val row = y * width
            for (x in 1 until width - 1) {
                val score = rawOutput[(row + x) * channels]
                if (score < threshold) continue

                // Fast 8-neighbor local maximum check.
                var isMax = true
                loop@ for (dy in -1..1) {
                    val nRow = (y + dy) * width
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        if (rawOutput[(nRow + x + dx) * channels] > score) {
                            isMax = false
                            break@loop
                        }
                    }
                }
                if (isMax) {
                    candidates += Peak(x, y, score)
                }
            }
        }
        if (candidates.isEmpty()) return emptyList()

        candidates.sortByDescending { it.score }

        val kept = ArrayList<DiscDetection>(min(maxPeaks, candidates.size))
        val keptCenters = ArrayList<Pair<Int, Int>>(maxPeaks)

        for (peak in candidates) {
            if (kept.size >= maxPeaks) break
            val suppressed = keptCenters.any { (kx, ky) ->
                abs(kx - peak.x) <= nmsRadiusPx && abs(ky - peak.y) <= nmsRadiusPx
            }
            if (suppressed) continue

            // Sub-pixel weighted centroid in a ±3 px patch around the peak.
            var sumW = 0.0
            var sumX = 0.0
            var sumY = 0.0
            var minBx = peak.x
            var maxBx = peak.x
            var minBy = peak.y
            var maxBy = peak.y
            val localFloor = peak.score * 0.45f

            for (dy in -3..3) {
                val py = (peak.y + dy).coerceIn(0, height - 1)
                val row = py * width
                for (dx in -3..3) {
                    val px = (peak.x + dx).coerceIn(0, width - 1)
                    val v = rawOutput[(row + px) * channels]
                    if (v >= localFloor) {
                        sumW += v.toDouble()
                        sumX += (px + 0.5) * v.toDouble()
                        sumY += (py + 0.5) * v.toDouble()
                        if (px < minBx) minBx = px
                        if (px > maxBx) maxBx = px
                        if (py < minBy) minBy = py
                        if (py > maxBy) maxBy = py
                    }
                }
            }

            if (sumW <= 0.0) continue
            val cx = (sumX / sumW) / width.toDouble()
            val cy = (sumY / sumW) / height.toDouble()
            val bw = ((maxBx - minBx + 1).toDouble() / width.toDouble()).coerceIn(0.01, 0.15)
            val bh = ((maxBy - minBy + 1).toDouble() / height.toDouble()).coerceIn(0.01, 0.15)

            keptCenters += peak.x to peak.y
            kept += DiscDetection(
                frameIndex = frameIndex,
                x = cx.coerceIn(0.0, 1.0),
                y = cy.coerceIn(0.0, 1.0),
                width = bw,
                height = bh,
                confidence = peak.score.toDouble().coerceIn(0.0, 1.0),
                timestampMs = timestampMs,
            )
        }

        return kept
    }
}

/**
 * On-device **WASB-Lite + TrackNetV5 MDD** 3-frame temporal disc detector
 * running on Google AI Edge **LiteRT** (`CompiledModel` API).
 *
 * Searches for `wasb_lite_disc_fp16.tflite` first in user-sideloaded app
 * storage (`files/models/`) and then in bundled APK assets (`assets/models/`).
 * Pre-allocates its `TensorBuffer`s once and reuses them across every frame to
 * avoid per-frame native heap churn, and releases all native handles in [close].
 */
class WasbLiteDiscDetector private constructor(
    private val env: Environment,
    private val model: CompiledModel,
    private val inputBuffers: List<TensorBuffer>,
    private val outputBuffers: List<TensorBuffer>,
    override val confidenceFloor: Double = DEFAULT_CONFIDENCE_FLOOR,
) : DiscDetectorBackend, AutoCloseable {

    override val name: String = "WASB-Lite (LiteRT)"

    private val inputFloatBuffer = FloatArray(WasbHeatmapCodec.INPUT_ELEMENT_COUNT)
    private var prevFrame: RgbFrame? = null
    private var midFrame: RgbFrame? = null
    private var midFrameIndex: Int = -1
    private var closed: Boolean = false

    override fun reset(seed: ReleaseSeed?) {
        prevFrame = null
        midFrame = null
        midFrameIndex = -1
    }

    override fun detectFrame(frame: RgbFrame, frameIndex: Int): List<DiscDetection> {
        if (closed) return emptyList()
        val prev = prevFrame
        val mid = midFrame
        if (prev == null) {
            prevFrame = frame
            return emptyList()
        }
        if (mid == null) {
            midFrame = frame
            midFrameIndex = frameIndex
            return emptyList()
        }

        val detections = runTriplet(prev, mid, frame, midFrameIndex)
        prevFrame = mid
        midFrame = frame
        midFrameIndex = frameIndex
        return detections
    }

    override fun flush(): List<DiscDetection> {
        if (closed) return emptyList()
        val prev = prevFrame ?: return emptyList()
        val last = midFrame ?: return emptyList()
        val lastIdx = midFrameIndex
        // Mirror the final frame as next so the temporal head still scores the landing frame.
        val detections = runTriplet(prev, last, last, lastIdx)
        prevFrame = null
        midFrame = null
        midFrameIndex = -1
        return detections
    }

    private fun runTriplet(
        prev: RgbFrame,
        mid: RgbFrame,
        next: RgbFrame,
        targetFrameIndex: Int,
    ): List<DiscDetection> {
        WasbHeatmapCodec.packTripletNhwc(prev, mid, next, inputFloatBuffer)
        inputBuffers[0].writeFloat(inputFloatBuffer)
        model.run(inputBuffers, outputBuffers)
        val rawHeatmap = outputBuffers[0].readFloat()
        return WasbHeatmapCodec.decodeHeatmapPeaks(
            rawOutput = rawHeatmap,
            width = WasbHeatmapCodec.INPUT_WIDTH,
            height = WasbHeatmapCodec.INPUT_HEIGHT,
            frameIndex = targetFrameIndex,
            timestampMs = mid.timestampMs,
            threshold = confidenceFloor.toFloat(),
        )
    }

    override fun close() {
        if (closed) return
        closed = true
        inputBuffers.forEach { runCatching { it.close() } }
        outputBuffers.forEach { runCatching { it.close() } }
        runCatching { model.close() }
        runCatching { env.close() }
    }

    companion object {
        private const val TAG = "WasbLiteDiscDetector"
        const val MODEL_FILENAME = "wasb_lite_disc_fp16.tflite"
        const val ASSET_MODEL_PATH = "models/$MODEL_FILENAME"
        const val DEFAULT_CONFIDENCE_FLOOR = 0.25

        /**
         * Returns the file path to an available WASB-Lite `.tflite` model
         * (preferring a user-sideloaded override in `filesDir/models/`, then
         * staging the bundled APK asset into `noBackupFilesDir/models/` for
         * memory-mapped LiteRT loading), or `null` if no weights are installed.
         */
        fun resolveModelFile(context: Context): File? {
            val sideloaded = File(File(context.filesDir, "models"), MODEL_FILENAME)
            if (sideloaded.isFile && sideloaded.length() > 1024L) {
                return sideloaded
            }

            val assetList = runCatching { context.assets.list("models") }.getOrNull() ?: return null
            if (MODEL_FILENAME !in assetList) return null

            val stagedDir = File(context.noBackupFilesDir, "models").apply { mkdirs() }
            val stagedFile = File(stagedDir, MODEL_FILENAME)
            if (stagedFile.isFile && stagedFile.length() > 1024L) {
                return stagedFile
            }

            val tmpFile = File(stagedDir, "$MODEL_FILENAME.tmp")
            return try {
                context.assets.open(ASSET_MODEL_PATH).use { input ->
                    FileOutputStream(tmpFile).use { output ->
                        input.copyTo(output)
                    }
                }
                if (stagedFile.exists()) stagedFile.delete()
                if (tmpFile.renameTo(stagedFile)) stagedFile else tmpFile
            } catch (e: Exception) {
                Log.w(TAG, "Failed staging bundled WASB-Lite model", e)
                tmpFile.delete()
                null
            }
        }

        fun isModelAvailable(context: Context): Boolean = resolveModelFile(context) != null

        /**
         * Create a ready-to-run [WasbLiteDiscDetector] off the main thread, or
         * return `null` cleanly if no `.tflite` weights are present or loading fails.
         */
        fun createOrNull(
            context: Context,
            confidenceFloor: Double = DEFAULT_CONFIDENCE_FLOOR,
        ): WasbLiteDiscDetector? {
            val modelFile = resolveModelFile(context) ?: return null
            var env: Environment? = null
            var model: CompiledModel? = null
            var inputs: List<TensorBuffer> = emptyList()
            var outputs: List<TensorBuffer> = emptyList()
            return try {
                env = Environment.create()
                model = CompiledModel.create(
                    modelFile.absolutePath,
                    CompiledModel.Options(Accelerator.CPU),
                    env,
                )
                inputs = model.createInputBuffers()
                outputs = model.createOutputBuffers()
                WasbLiteDiscDetector(
                    env = env,
                    model = model,
                    inputBuffers = inputs,
                    outputBuffers = outputs,
                    confidenceFloor = confidenceFloor,
                )
            } catch (e: Exception) {
                Log.w(TAG, "WASB-Lite LiteRT init failed; falling back to temporal motion detector", e)
                inputs.forEach { runCatching { it.close() } }
                outputs.forEach { runCatching { it.close() } }
                runCatching { model?.close() }
                runCatching { env?.close() }
                null
            }
        }
    }
}
