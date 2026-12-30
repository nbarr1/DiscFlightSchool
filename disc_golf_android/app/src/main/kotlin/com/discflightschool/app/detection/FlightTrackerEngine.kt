package com.discflightschool.app.detection

import com.discflightschool.app.pose.ThrowerMaskExtractor
import com.discflightschool.app.pose.TimestampedPersonMask
import com.discflightschool.app.video.SequentialFrameSource
import com.discflightschool.core.detection.CameraMotionFrame
import com.discflightschool.core.detection.CurveControlHandle
import com.discflightschool.core.detection.DetectionCancelledException
import com.discflightschool.core.detection.DetectionQualityReport
import com.discflightschool.core.detection.DiscDetectorBackend
import com.discflightschool.core.detection.FlightCurveEditor
import com.discflightschool.core.detection.FlightMetricsAnalyzer
import com.discflightschool.core.detection.FlightTrackingPipeline
import com.discflightschool.core.detection.FlightTrackingResult
import com.discflightschool.core.detection.NormalizedBox
import com.discflightschool.core.detection.ReleaseSeed
import com.discflightschool.core.detection.TripodMotionDiscDetector
import com.discflightschool.core.detection.assessDetectionQuality
import com.discflightschool.core.model.DiscSnapshot
import com.discflightschool.core.model.FlightSummary
import com.discflightschool.core.model.FlightTrackPoint
import com.discflightschool.core.model.FormFrame
import com.discflightschool.core.model.ThrowTypes
import com.discflightschool.core.posture.FormSuggestion
import com.discflightschool.core.tracking.GeometricSplineTracker
import com.discflightschool.core.tracking.TrackerSeedPoint
import com.discflightschool.core.tracking.TrackerSession
import kotlin.math.max
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Complete result of an automatic, curve-nudged, or keyframe-assisted disc flight tracking pass. */
data class FlightTrackingOutput(
    val points: List<FlightTrackPoint>,
    val summary: FlightSummary,
    val cues: List<FormSuggestion>,
    val quality: DetectionQualityReport,
    val trackingResult: FlightTrackingResult,
    val isManualTouchUp: Boolean = false,
    val backendName: String = "TemporalMotionV2",
    val cameraMotions: List<CameraMotionFrame> = emptyList(),
    val throwerMasks: List<TimestampedPersonMask> = emptyList(),
)

/**
 * Orchestrates single-pass sequential video decoding, pluggable on-device disc
 * detection (WASB-Lite LiteRT when weights are bundled, otherwise upgraded
 * camera-stabilized 3-frame TemporalMotionV2), multi-hypothesis RTS spline
 * tracking, optional ML Kit Selfie Segmentation thrower cut-out masks, honest
 * monocular flight metrics, 5-handle curve nudging, and 1-tap keyframe touch-up.
 */
class FlightTrackerEngine(
    private val frameSource: SequentialFrameSource,
    private val backendFactory: () -> DiscDetectorBackend = { TripodMotionDiscDetector() },
    private val maskExtractor: ThrowerMaskExtractor? = null,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
) {

    /**
     * Track disc flight in a single sequential pass starting just before release
     * (`startMs`) through landing or frame exit (`endMs`).
     */
    suspend fun trackFlight(
        videoPath: String,
        throwType: String = ThrowTypes.BACKHAND,
        isLeftHanded: Boolean = false,
        releaseSeed: ReleaseSeed? = null,
        startMs: Long = 0L,
        endMs: Long? = null,
        targetFps: Double = DEFAULT_TRACK_FPS,
        disc: DiscSnapshot? = null,
        extractThrowerMasks: Boolean = true,
        onProgress: ((Float) -> Unit)? = null,
    ): FlightTrackingOutput = withContext(worker) {
        var backend: DiscDetectorBackend? = null
        try {
            currentCoroutineContext().ensureActive()
            val resolvedBackend = backendFactory()
            backend = resolvedBackend
            val pipeline = FlightTrackingPipeline(backend = resolvedBackend, fps = targetFps)
            pipeline.reset(releaseSeed)

            val decodeStart = releaseSeed?.let { (it.timestampMs - PRE_RELEASE_LEAD_MS).coerceAtLeast(0L) }
                ?: startMs.coerceAtLeast(0L)
            val decodeEnd = endMs ?: releaseSeed?.let { it.timestampMs + MAX_FLIGHT_WINDOW_MS }

            val collectedMasks = ArrayList<TimestampedPersonMask>()
            val maskWindowStart = releaseSeed?.let { it.timestampMs - 150L } ?: decodeStart
            val maskWindowEnd = maskWindowStart + MASK_CAPTURE_WINDOW_MS
            var lastMaskTimestampMs = Long.MIN_VALUE

            val metadata = frameSource.decodeRange(
                videoPath = videoPath,
                startMs = decodeStart,
                endMs = decodeEnd,
                targetFps = targetFps,
                maxWidth = SequentialFrameSource.DEFAULT_WORKING_WIDTH,
                onProgress = onProgress,
            ) { frame, frameIndex ->
                currentCoroutineContext().ensureActive()
                pipeline.processFrame(frame, frameIndex)

                // Sample compact foreground person masks during release & follow-through
                // so the flight ribbon emerges cleanly behind the thrower's body.
                if (
                    extractThrowerMasks &&
                    maskExtractor != null &&
                    collectedMasks.size < MAX_CACHED_MASKS &&
                    frame.timestampMs in maskWindowStart..maskWindowEnd &&
                    (lastMaskTimestampMs == Long.MIN_VALUE || frame.timestampMs - lastMaskTimestampMs >= MASK_SAMPLE_INTERVAL_MS)
                ) {
                    val mask = maskExtractor.extractMask(frame)
                    if (mask != null) {
                        collectedMasks += mask
                        lastMaskTimestampMs = frame.timestampMs
                    }
                }
            }

            val videoW = metadata?.width?.toDouble() ?: SequentialFrameSource.DEFAULT_WORKING_WIDTH.toDouble()
            val videoH = metadata?.height?.toDouble() ?: 360.0
            val trackingResult = pipeline.finish(videoWidth = videoW, videoHeight = videoH)
            val points = trackingResult.toFlightTrackPoints(baseTimestampMs = 0L)
            val quality = assessDetectionQuality(
                result = trackingResult,
                confidenceFloor = resolvedBackend.confidenceFloor,
            )
            val analysis = FlightMetricsAnalyzer.analyze(
                points = points,
                throwType = throwType,
                isLeftHanded = isLeftHanded,
                releaseTimestampMs = releaseSeed?.timestampMs,
                disc = disc,
            )

            FlightTrackingOutput(
                points = points,
                summary = analysis.summary,
                cues = analysis.cues,
                quality = quality,
                trackingResult = trackingResult,
                isManualTouchUp = false,
                backendName = resolvedBackend.name,
                cameraMotions = trackingResult.cameraMotions,
                throwerMasks = collectedMasks,
            )
        } catch (e: CancellationException) {
            throw DetectionCancelledException()
        } finally {
            if (backend is AutoCloseable) {
                runCatching { backend.close() }
            }
        }
    }

    /**
     * Re-evaluate a flight path from draggable 5-handle "Nudge Curve" control
     * points (Ace Trace Free Curve style), recomputing honest flight metrics
     * and coaching cues immediately.
     */
    suspend fun buildFromCurveHandles(
        handles: List<CurveControlHandle>,
        fps: Double = DEFAULT_TRACK_FPS,
        videoWidth: Double = 1280.0,
        videoHeight: Double = 720.0,
        throwType: String = ThrowTypes.BACKHAND,
        isLeftHanded: Boolean = false,
        releaseTimestampMs: Long? = null,
        disc: DiscSnapshot? = null,
        existingCameraMotions: List<CameraMotionFrame> = emptyList(),
        existingThrowerMasks: List<TimestampedPersonMask> = emptyList(),
    ): FlightTrackingOutput = withContext(worker) {
        require(handles.size >= 2) {
            "At least 2 curve handles are needed to evaluate a flight path."
        }
        val points = FlightCurveEditor.evaluateSpline(handles = handles, fps = fps)
        val result = FlightTrackingResult.fromFlightTrackPoints(
            points = points,
            fps = fps,
            baseTimestampMs = points.firstOrNull()?.timestampMs ?: 0L,
            videoWidth = videoWidth,
            videoHeight = videoHeight,
        ).copy(cameraMotions = existingCameraMotions)
        val analysis = FlightMetricsAnalyzer.analyze(
            points = points,
            throwType = throwType,
            isLeftHanded = isLeftHanded,
            releaseTimestampMs = releaseTimestampMs,
            disc = disc,
        )
        val quality = DetectionQualityReport(
            realDetections = handles.size,
            coverage = 1.0,
            interpolatedFraction = 0.0,
            meanConfidence = 1.0,
            flags = emptyList(),
        )
        FlightTrackingOutput(
            points = points,
            summary = analysis.summary,
            cues = analysis.cues,
            quality = quality,
            trackingResult = result,
            isManualTouchUp = true,
            backendName = "CurveNudge",
            cameraMotions = existingCameraMotions,
            throwerMasks = existingThrowerMasks,
        )
    }

    /**
     * Fit a smooth Catmull-Rom spline through 2+ user-tapped disc keyframes
     * (1-tap touch-up fallback when foliage, glare, or sky occludes automatic
     * tracking).
     */
    suspend fun buildFromKeyframes(
        videoPath: String,
        keyframes: List<TrackerSeedPoint>,
        trimStartMs: Long,
        fps: Double = DEFAULT_TRACK_FPS,
        videoWidth: Double = 1280.0,
        videoHeight: Double = 720.0,
        throwType: String = ThrowTypes.BACKHAND,
        isLeftHanded: Boolean = false,
        releaseTimestampMs: Long? = null,
        disc: DiscSnapshot? = null,
    ): FlightTrackingOutput = withContext(worker) {
        val sorted = keyframes
            .distinctBy { it.frameIndex }
            .sortedBy { it.frameIndex }
        require(sorted.size >= 2) {
            "At least 2 keyframe points are needed to build a touch-up flight path."
        }
        val totalFrames = (sorted.last().frameIndex + 1).coerceAtLeast(2)
        val session = TrackerSession(
            videoPath = videoPath,
            fps = fps,
            totalFrames = totalFrames,
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            trimStartMs = trimStartMs,
        )
        val tracker = GeometricSplineTracker()
        val result = tracker.track(session, sorted)
        val points = result.toFlightTrackPoints(baseTimestampMs = trimStartMs)
        val analysis = FlightMetricsAnalyzer.analyze(
            points = points,
            throwType = throwType,
            isLeftHanded = isLeftHanded,
            releaseTimestampMs = releaseTimestampMs,
            disc = disc,
        )
        val quality = DetectionQualityReport(
            realDetections = sorted.size,
            coverage = 1.0,
            interpolatedFraction = 0.0,
            meanConfidence = 1.0,
            flags = emptyList(),
        )
        FlightTrackingOutput(
            points = points,
            summary = analysis.summary,
            cues = analysis.cues,
            quality = quality,
            trackingResult = result,
            isManualTouchUp = true,
            backendName = "KeyframeTouchUp",
        )
    }

    companion object {
        const val DEFAULT_TRACK_FPS = 30.0
        const val PRE_RELEASE_LEAD_MS = 120L
        const val MAX_FLIGHT_WINDOW_MS = 7_000L
        private const val MASK_CAPTURE_WINDOW_MS = 1_300L
        private const val MASK_SAMPLE_INTERVAL_MS = 100L
        private const val MAX_CACHED_MASKS = 14

        private const val RIGHT_WRIST = "PoseLandmarkType.rightWrist"
        private const val LEFT_WRIST = "PoseLandmarkType.leftWrist"
        private const val RIGHT_ELBOW = "PoseLandmarkType.rightElbow"
        private const val LEFT_ELBOW = "PoseLandmarkType.leftElbow"

        /**
         * Extract a normalized [ReleaseSeed] (throwing wrist position + body
         * exclusion box on the shared clip timeline) from analyzed pose frames.
         */
        fun extractReleaseSeed(
            frames: List<FormFrame>,
            phaseFrameIndices: Map<String, Int>,
            isLeftHanded: Boolean,
            analysisStartMs: Long,
        ): ReleaseSeed? {
            if (frames.isEmpty()) return null
            val releaseIdx = (phaseFrameIndices["release"] ?: (frames.size / 2))
                .coerceIn(0, frames.lastIndex)

            // Search outward from releaseIdx if that exact frame missed the wrist.
            val wristKey = if (isLeftHanded) LEFT_WRIST else RIGHT_WRIST
            val elbowKey = if (isLeftHanded) LEFT_ELBOW else RIGHT_ELBOW
            var chosenFrame: FormFrame? = null
            var wristRaw = frames[releaseIdx].keyPoints[wristKey]
            if (wristRaw != null) {
                chosenFrame = frames[releaseIdx]
            } else {
                for (delta in 1..4) {
                    val after = (releaseIdx + delta).takeIf { it in frames.indices }
                    val before = (releaseIdx - delta).takeIf { it in frames.indices }
                    val fAfter = after?.let { frames[it] }
                    val fBefore = before?.let { frames[it] }
                    if (fAfter?.keyPoints?.get(wristKey) != null) {
                        chosenFrame = fAfter
                        wristRaw = fAfter.keyPoints[wristKey]
                        break
                    }
                    if (fBefore?.keyPoints?.get(wristKey) != null) {
                        chosenFrame = fBefore
                        wristRaw = fBefore.keyPoints[wristKey]
                        break
                    }
                }
            }
            val frame = chosenFrame ?: frames[releaseIdx]
            val anchor = wristRaw ?: frame.keyPoints[elbowKey] ?: return null

            val imgW = frame.imageWidth?.takeIf { it > 1.0 }
            val imgH = frame.imageHeight?.takeIf { it > 1.0 }
            fun normX(raw: Double): Double =
                if (imgW != null) (raw / imgW).coerceIn(0.0, 1.0) else raw.coerceIn(0.0, 1.0)
            fun normY(raw: Double): Double =
                if (imgH != null) (raw / imgH).coerceIn(0.0, 1.0) else raw.coerceIn(0.0, 1.0)

            val wx = normX(anchor.x)
            val wy = normY(anchor.y)

            // Compute a modest body box around the torso/legs so follow-through
            // limb motion near the tee does not steal lock once the disc leaves.
            val bodyPts = frame.keyPoints.entries
                .filterNot { it.key == wristKey }
                .map { normX(it.value.x) to normY(it.value.y) }
            val excludeBox = if (bodyPts.size >= 4) {
                val minX = bodyPts.minOf { it.first }
                val maxX = bodyPts.maxOf { it.first }
                val minY = bodyPts.minOf { it.second }
                val maxY = bodyPts.maxOf { it.second }
                val padX = max(0.02, (maxX - minX) * 0.08)
                val padY = max(0.02, (maxY - minY) * 0.05)
                NormalizedBox(
                    x1 = (minX - padX).coerceIn(0.0, 1.0),
                    y1 = (minY - padY).coerceIn(0.0, 1.0),
                    x2 = (maxX + padX).coerceIn(0.0, 1.0),
                    y2 = (maxY + padY).coerceIn(0.0, 1.0),
                )
            } else {
                null
            }

            return ReleaseSeed(
                timestampMs = (analysisStartMs + frame.timestampMs).coerceAtLeast(0L),
                x = wx,
                y = wy,
                throwerExcludeBox = excludeBox,
            )
        }
    }
}
