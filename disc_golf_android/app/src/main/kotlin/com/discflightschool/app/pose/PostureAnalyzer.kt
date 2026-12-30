package com.discflightschool.app.pose

import android.graphics.BitmapFactory
import android.util.Log
import com.discflightschool.app.video.FrameExtractor
import com.discflightschool.app.video.FrameSource
import com.discflightschool.core.geometry.Vec2
import com.discflightschool.core.geometry.Vec3
import com.discflightschool.core.math.AngleCalculator
import com.discflightschool.core.model.FormAnalysis
import com.discflightschool.core.model.FormFrame
import com.discflightschool.core.posture.AutoPhaseDetector
import com.discflightschool.core.posture.AutoPhaseResult
import com.discflightschool.core.posture.LANDMARK_CONFIDENCE_THRESHOLD
import com.discflightschool.core.posture.PostureMath
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseDetector
import com.google.mlkit.vision.pose.PoseLandmark
import com.google.mlkit.vision.pose.accurate.AccuratePoseDetectorOptions
import java.io.File
import java.time.Instant
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.atan2
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Pose detection result for one decoded frame, decoupled from ML Kit and
 * Android [android.graphics.Bitmap] so [PostureAnalyzer] can be unit-tested on
 * the pure JVM.
 */
data class DetectedPose(
    val imageWidth: Double,
    val imageHeight: Double,
    val points2D: Map<String, Vec2> = emptyMap(),
    val points3D: Map<String, Vec3> = emptyMap(),
    val confidences: Map<String, Double> = emptyMap(),
)

/** Abstraction over frame decoding + pose inference for JVM testability. */
interface PoseDetectorClient {
    /**
     * Decode [imagePath] and detect a pose.
     *
     * Returns `null` if the file cannot be decoded into an image. Returns a
     * [DetectedPose] with empty landmark maps when the image decoded cleanly
     * (providing valid dimensions) but no person was found or inference failed
     * on that single frame.
     */
    suspend fun detectFromFile(imagePath: String): DetectedPose?

    fun close()
}

/** ML Kit implementation of [PoseDetectorClient] using non-blocking cancellation-safe tasks. */
class MlKitPoseDetectorClient : PoseDetectorClient {

    private val detectorLazy = lazy {
        PoseDetection.getClient(
            AccuratePoseDetectorOptions.Builder()
                .setDetectorMode(AccuratePoseDetectorOptions.SINGLE_IMAGE_MODE)
                .build(),
        )
    }
    private val detector: PoseDetector get() = detectorLazy.value

    override suspend fun detectFromFile(imagePath: String): DetectedPose? {
        currentCoroutineContext().ensureActive()
        val bitmap = withContext(Dispatchers.IO) {
            try {
                BitmapFactory.decodeFile(imagePath)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not decode frame image", e)
                null
            }
        } ?: return null

        val width = bitmap.width.toDouble()
        val height = bitmap.height.toDouble()

        val task = try {
            detector.process(InputImage.fromBitmap(bitmap, 0))
        } catch (e: Exception) {
            bitmap.recycle()
            Log.w(TAG, "Pose detection failed to start", e)
            return DetectedPose(imageWidth = width, imageHeight = height)
        }

        // Recycle only after ML Kit finishes reading the bitmap, even if the
        // calling coroutine cancels mid-inference.
        task.addOnCompleteListener { bitmap.recycle() }

        val pose = try {
            task.awaitCancellable()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Pose detection failed on frame", e)
            return DetectedPose(imageWidth = width, imageHeight = height)
        }

        val landmarks = pose.allPoseLandmarks
        if (landmarks.isEmpty()) {
            return DetectedPose(imageWidth = width, imageHeight = height)
        }

        val points2D = LinkedHashMap<String, Vec2>(landmarks.size)
        val points3D = LinkedHashMap<String, Vec3>(landmarks.size)
        val confidences = LinkedHashMap<String, Double>(landmarks.size)
        for (landmark in landmarks) {
            val name = PostureAnalyzer.LANDMARK_NAMES[landmark.landmarkType] ?: continue
            points2D[name] = Vec2(landmark.position.x.toDouble(), landmark.position.y.toDouble())
            points3D[name] = Vec3(
                landmark.position3D.x.toDouble(),
                landmark.position3D.y.toDouble(),
                landmark.position3D.z.toDouble(),
            )
            confidences[name] = landmark.inFrameLikelihood.toDouble()
        }
        return DetectedPose(
            imageWidth = width,
            imageHeight = height,
            points2D = points2D,
            points3D = points3D,
            confidences = confidences,
        )
    }

    override fun close() {
        if (detectorLazy.isInitialized()) {
            try {
                detectorLazy.value.close()
            } catch (_: Exception) {
                // Best-effort shutdown.
            }
        }
    }

    private companion object {
        const val TAG = "MlKitPoseDetectorClient"
    }
}

private suspend fun <T> Task<T>.awaitCancellable(): T =
    suspendCancellableCoroutine { cont ->
        addOnSuccessListener { result ->
            if (cont.isActive) cont.resume(result)
        }
        addOnFailureListener { error ->
            if (cont.isActive) cont.resumeWithException(error)
        }
        addOnCanceledListener {
            cont.cancel()
        }
    }

/**
 * Measures joint angles across a throw using pose detection.
 *
 * Angles are computed in 3-D whenever the detector reports usable depth, and
 * fall back to the image-plane calculation when it does not. A landmark below
 * [LANDMARK_CONFIDENCE_THRESHOLD] is dropped rather than used: a guessed
 * landmark produces a confident-looking angle that is simply wrong.
 */
class PostureAnalyzer(
    private val frameSource: FrameSource,
    private val detectorClient: PoseDetectorClient = MlKitPoseDetectorClient(),
) {

    /**
     * Analyse up to [frameCount] frames of [videoPath] between [startMs] and [endMs].
     *
     * When frames cannot be extracted, no body pose is detected, or analysis
     * fails, returns a [FormAnalysis] with empty [FormAnalysis.frames] and a
     * user-safe [FormAnalysis.failureReason] instead of fabricating synthetic
     * angles.
     */
    suspend fun analyzeForm(
        videoPath: String,
        cacheDir: File,
        startMs: Long = 0,
        endMs: Long? = null,
        frameCount: Int = 30,
        isLeftHanded: Boolean = false,
        onProgress: ((Float) -> Unit)? = null,
    ): FormAnalysis = withContext(Dispatchers.Default) {
        val framesDir = File(cacheDir, "pose_${System.currentTimeMillis()}")
        try {
            currentCoroutineContext().ensureActive()
            val extracted = frameSource.extractFrames(
                videoPath = videoPath,
                outputDir = framesDir,
                fps = 1000.0 / FrameExtractor.POSE_INTERVAL_MS,
                maxFrames = frameCount,
                startMs = startMs,
                endMs = endMs,
            )

            if (extracted.isEmpty()) {
                return@withContext failedAnalysis(
                    videoPath,
                    "No frames could be extracted from this video. Check that the clip is a " +
                        "supported format and long enough to analyse.",
                )
            }

            var imageWidth: Double? = null
            var imageHeight: Double? = null
            // One slot per sampled index, including any extraction skipped.
            // Every screen maps a frame's list position straight to a
            // playback time (start + position × interval), so a missing slot
            // would pair each later skeleton with footage from the wrong moment.
            val pathsByIndex = extracted.associate { it.index to it.path }
            val sampledCount = extracted.maxOf { it.index } + 1
            val frames = ArrayList<FormFrame>(sampledCount)

            for (i in 0 until sampledCount) {
                currentCoroutineContext().ensureActive()
                onProgress?.invoke((i + 1).toFloat() / sampledCount)

                val detected = pathsByIndex[i]?.let { path ->
                    detectorClient.detectFromFile(path)
                }
                if (detected == null) {
                    frames += FormFrame(
                        timestampMs = i * FrameExtractor.POSE_INTERVAL_MS,
                        imageWidth = imageWidth,
                        imageHeight = imageHeight,
                    )
                    continue
                }

                if (imageWidth == null && detected.imageWidth > 0.0 && detected.imageHeight > 0.0) {
                    imageWidth = detected.imageWidth
                    imageHeight = detected.imageHeight
                }

                if (detected.points2D.isEmpty()) {
                    frames += FormFrame(
                        timestampMs = i * FrameExtractor.POSE_INTERVAL_MS,
                        imageWidth = imageWidth,
                        imageHeight = imageHeight,
                    )
                    continue
                }

                val confidence = detected.confidences
                val depth = detected.points3D.mapValues { it.value.z }
                val keyPoints = detected.points2D
                val raw = angles3D(detected) ?: angles2D(detected)
                val oriented = if (isLeftHanded) PostureMath.mirrorAngles(raw) else raw

                frames += FormFrame(
                    timestampMs = i * FrameExtractor.POSE_INTERVAL_MS,
                    angles = PostureMath.clampToPhysiologicalLimits(oriented),
                    keyPoints = keyPoints,
                    landmarkZ = depth,
                    landmarkConf = confidence,
                    imageWidth = imageWidth,
                    imageHeight = imageHeight,
                )
            }

            // Frames exist but no pose was found in any of them — the thrower is
            // probably out of frame, too small, or the light is too poor. Return
            // an honest failure with filming guidance rather than placeholder data.
            if (frames.all { it.keyPoints.isEmpty() }) {
                return@withContext failedAnalysis(
                    videoPath,
                    "No body pose was detected in any frame. Place your phone on a tripod " +
                        "at a 3/4 rear angle (behind and slightly to your open side) with " +
                        "your full body in frame and good lighting, then try again.",
                )
            }

            // Frames before the first decodable image have no size yet. Pose
            // correction reads a frame without one as normalized coordinates,
            // so a landmark placed there would be interpolated against pixel
            // positions in its neighbours.
            val knownWidth = imageWidth
            val knownHeight = imageHeight
            if (knownWidth != null && knownHeight != null) {
                for (i in frames.indices) {
                    if (frames[i].imageWidth == null) {
                        frames[i] = frames[i].copy(imageWidth = knownWidth, imageHeight = knownHeight)
                    }
                }
            }

            val smoothedFrames = PostureMath.smoothKeyPoints(
                PostureMath.smoothFrameAngles(frames),
            )

            FormAnalysis(
                id = System.currentTimeMillis().toString(),
                date = Instant.now(),
                videoPath = videoPath,
                frames = smoothedFrames,
                score = 0.0,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Form analysis failed", e)
            failedAnalysis(
                videoPath,
                USER_SAFE_FAILURE_REASON,
            )
        } finally {
            try {
                framesDir.deleteRecursively()
            } catch (_: Exception) {
                // Best-effort cache cleanup.
            }
        }
    }

    /** Result of automatic throw-window localization, pose analysis, and 5-phase detection. */
    data class AutoFormAnalysisResult(
        val analysis: FormAnalysis,
        val startMs: Long,
        val endMs: Long,
        val autoPhases: AutoPhaseResult?,
    )

    /**
     * End-to-end automated analysis for solo tripod clips:
     * 1. If [videoDurationMs] exceeds [AUTO_COARSE_SCAN_THRESHOLD_MS] (5s), runs
     *    a fast coarse pose scan (~3 fps) to locate the ~3s active throw window
     *    so walk-up and walk-back footage are skipped automatically.
     * 2. Runs dense 20 fps pose analysis over the discovered throw window.
     * 3. Automatically detects all five throw phases (`reach_back`/`wind_up`,
     *    `plant`, `power_pocket`, `release`, `follow_through`) via
     *    [AutoPhaseDetector].
     */
    suspend fun analyzeFormAuto(
        videoPath: String,
        cacheDir: File,
        throwType: String,
        isLeftHanded: Boolean = false,
        videoDurationMs: Long? = null,
        onProgress: ((Float) -> Unit)? = null,
    ): AutoFormAnalysisResult = withContext(Dispatchers.Default) {
        val duration = videoDurationMs?.takeIf { it > 0L }
        var windowStartMs = 0L
        var windowEndMs = duration ?: AUTO_DEFAULT_WINDOW_MS
        var denseProgressOffset = 0f

        if (duration != null && duration > AUTO_COARSE_SCAN_THRESHOLD_MS) {
            denseProgressOffset = 0.30f
            val scanSpanMs = duration.coerceAtMost(AUTO_MAX_SCAN_DURATION_MS)
            val coarseFps = AUTO_COARSE_SCAN_FPS
            val coarseMaxFrames = ((scanSpanMs / 1000.0) * coarseFps).toInt().coerceIn(8, AUTO_MAX_COARSE_FRAMES)
            val scanDir = File(cacheDir, "pose_scan_${System.currentTimeMillis()}")
            try {
                currentCoroutineContext().ensureActive()
                val coarseExtracted = frameSource.extractFrames(
                    videoPath = videoPath,
                    outputDir = scanDir,
                    fps = coarseFps,
                    maxFrames = coarseMaxFrames,
                    startMs = 0L,
                    endMs = scanSpanMs,
                )
                val intervalMs = (1000.0 / coarseFps).toLong().coerceAtLeast(1L)
                val coarseFrames = ArrayList<FormFrame>(coarseExtracted.size)
                coarseExtracted.forEachIndexed { idx, frame ->
                    currentCoroutineContext().ensureActive()
                    onProgress?.invoke(
                        denseProgressOffset * (idx + 1).toFloat() / coarseExtracted.size.coerceAtLeast(1),
                    )
                    val detected = detectorClient.detectFromFile(frame.path)
                    if (detected != null && detected.points2D.isNotEmpty()) {
                        coarseFrames += FormFrame(
                            timestampMs = frame.index * intervalMs,
                            keyPoints = detected.points2D,
                            landmarkConf = detected.confidences,
                            imageWidth = detected.imageWidth,
                            imageHeight = detected.imageHeight,
                        )
                    }
                }
                val window = AutoPhaseDetector.locateThrowWindowMs(
                    coarseFrames = coarseFrames,
                    videoDurationMs = duration,
                    isLeftHanded = isLeftHanded,
                )
                windowStartMs = window.startMs
                windowEndMs = window.endMs
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Coarse throw-window scan failed; falling back to opening window", e)
                windowStartMs = 0L
                windowEndMs = duration.coerceAtMost(AUTO_FALLBACK_WINDOW_MS)
            } finally {
                try {
                    scanDir.deleteRecursively()
                } catch (_: Exception) {
                    // Best-effort cache cleanup.
                }
            }
        }

        val spanMs = (windowEndMs - windowStartMs).coerceAtLeast(500L)
        val denseFrameCount = ((spanMs + FrameExtractor.POSE_INTERVAL_MS - 1) / FrameExtractor.POSE_INTERVAL_MS)
            .toInt()
            .coerceIn(15, AUTO_MAX_DENSE_FRAMES)

        val analysis = analyzeForm(
            videoPath = videoPath,
            cacheDir = cacheDir,
            startMs = windowStartMs,
            endMs = windowEndMs,
            frameCount = denseFrameCount,
            isLeftHanded = isLeftHanded,
            onProgress = { dense ->
                onProgress?.invoke(denseProgressOffset + (1f - denseProgressOffset) * dense)
            },
        )

        val autoPhases = if (!analysis.isFailed && analysis.frames.isNotEmpty()) {
            AutoPhaseDetector.detectPhases(
                frames = analysis.frames,
                throwType = throwType,
                isLeftHanded = isLeftHanded,
            )
        } else {
            null
        }

        AutoFormAnalysisResult(
            analysis = analysis,
            startMs = windowStartMs,
            endMs = windowEndMs,
            autoPhases = autoPhases,
        )
    }

    /**
     * Recompute a frame's angles after the user has moved its landmarks.
     *
     * Applies the same handedness mirroring and range limits as [analyzeForm].
     * Preserves the existing 3-D `xFactor` whenever the torso landmarks were
     * not deformed (single non-torso joint edits or rigid whole-skeleton shifts),
     * and marks [editedLandmarks] as fully trusted (`1.0` confidence).
     */
    fun recalculateFrameAngles(
        frame: FormFrame,
        isLeftHanded: Boolean,
        editedLandmarks: Set<String> = emptySet(),
        rigidTranslation: Boolean = false,
    ): FormFrame {
        val recalculated = AngleCalculator.calculateFromKeyPoints(frame.keyPoints)
        val oriented = if (isLeftHanded) PostureMath.mirrorAngles(recalculated) else recalculated
        val clamped = PostureMath.clampToPhysiologicalLimits(oriented).toMutableMap()

        // Keep the original 3-D xFactor whenever the torso plane was not
        // deformed. It was already handedness-mirrored during analyzeForm, so
        // copy it *after* mirrorAngles to avoid double-negating it.
        val preserveXFactor = rigidTranslation || editedLandmarks.none { it in TORSO_LANDMARKS }
        if (preserveXFactor) {
            val existingXFactor = frame.angles["xFactor"]
            if (existingXFactor != null && existingXFactor.isFinite()) {
                clamped["xFactor"] = existingXFactor
            }
        }

        val updatedConf = if (editedLandmarks.isEmpty()) {
            frame.landmarkConf
        } else {
            frame.landmarkConf + editedLandmarks.associateWith { 1.0 }
        }

        return frame.copy(
            angles = clamped.toMap(),
            landmarkConf = updatedConf,
        )
    }

    fun close() {
        try {
            detectorClient.close()
        } catch (_: Exception) {
            // Best-effort shutdown.
        }
    }

    // ── Angle calculation ────────────────────────────────────────────────

    private fun angles2D(pose: DetectedPose): MutableMap<String, Double> {
        val angles = LinkedHashMap<String, Double>()

        fun trusted(name: String): Vec2? {
            if ((pose.confidences[name] ?: 0.0) < LANDMARK_CONFIDENCE_THRESHOLD) return null
            return pose.points2D[name]
        }

        fun set(key: String, a: Vec2?, b: Vec2?, c: Vec2?) {
            if (a == null || b == null || c == null) return
            val value = AngleCalculator.angleBetween(a, b, c)
            if (!value.isNaN()) angles[key] = value
        }

        val rShoulder = trusted(RIGHT_SHOULDER)
        val lShoulder = trusted(LEFT_SHOULDER)
        val rHip = trusted(RIGHT_HIP)
        val lHip = trusted(LEFT_HIP)

        set("rightElbowAngle", rShoulder, trusted(RIGHT_ELBOW), trusted(RIGHT_WRIST))
        set("leftElbowAngle", lShoulder, trusted(LEFT_ELBOW), trusted(LEFT_WRIST))
        set("rightShoulderAngle", trusted(RIGHT_ELBOW), rShoulder, rHip)
        set("leftShoulderAngle", trusted(LEFT_ELBOW), lShoulder, lHip)
        set("rightKneeAngle", rHip, trusted(RIGHT_KNEE), trusted(RIGHT_ANKLE))
        set("leftKneeAngle", lHip, trusted(LEFT_KNEE), trusted(LEFT_ANKLE))

        spineAngle(rShoulder, lShoulder, rHip, lHip)?.let { angles["spineAngle"] = it }

        return angles
    }

    /**
     * The 3-D angles, or null when the detector reported no usable depth.
     *
     * ML Kit returns z values on the same scale as x; a clip shot dead-on can
     * come back with every z at zero, in which case the 2-D calculation is the
     * honest one.
     */
    private fun angles3D(pose: DetectedPose): MutableMap<String, Double>? {
        val maxAbsZ = pose.points3D.values.maxOfOrNull { abs(it.z) } ?: 0.0
        if (maxAbsZ < MIN_USABLE_DEPTH) return null

        fun trusted(name: String): Vec3? {
            if ((pose.confidences[name] ?: 0.0) < LANDMARK_CONFIDENCE_THRESHOLD) return null
            return pose.points3D[name]
        }

        val angles = LinkedHashMap<String, Double>()

        fun set(key: String, a: Vec3?, b: Vec3?, c: Vec3?) {
            if (a == null || b == null || c == null) return
            val value = AngleCalculator.angleBetween3D(a, b, c)
            if (!value.isNaN()) angles[key] = value
        }

        val rShoulder = trusted(RIGHT_SHOULDER)
        val lShoulder = trusted(LEFT_SHOULDER)
        val rHip = trusted(RIGHT_HIP)
        val lHip = trusted(LEFT_HIP)

        set("rightElbowAngle", rShoulder, trusted(RIGHT_ELBOW), trusted(RIGHT_WRIST))
        set("leftElbowAngle", lShoulder, trusted(LEFT_ELBOW), trusted(LEFT_WRIST))
        set("rightShoulderAngle", trusted(RIGHT_ELBOW), rShoulder, rHip)
        set("leftShoulderAngle", trusted(LEFT_ELBOW), lShoulder, lHip)
        set("rightKneeAngle", rHip, trusted(RIGHT_KNEE), trusted(RIGHT_ANKLE))
        set("leftKneeAngle", lHip, trusted(LEFT_KNEE), trusted(LEFT_ANKLE))

        if (rShoulder != null && lShoulder != null && rHip != null && lHip != null) {
            val xFactor = AngleCalculator.xFactor3D(rShoulder, lShoulder, rHip, lHip)
            if (!xFactor.isNaN()) angles["xFactor"] = xFactor

            val trunk3D = AngleCalculator.trunkInclination3D(rShoulder, lShoulder, rHip, lHip)
            if (trunk3D.isFinite()) {
                angles["spineAngle"] = trunk3D
            } else {
                spineAngle(
                    Vec2(rShoulder.x, rShoulder.y),
                    Vec2(lShoulder.x, lShoulder.y),
                    Vec2(rHip.x, rHip.y),
                    Vec2(lHip.x, lHip.y),
                )?.let { angles["spineAngle"] = it }
            }
        }

        return angles.ifEmpty { null }
    }

    /** Trunk lean from the shoulder and hip midpoints: 90 degrees is upright. */
    private fun spineAngle(
        rightShoulder: Vec2?,
        leftShoulder: Vec2?,
        rightHip: Vec2?,
        leftHip: Vec2?,
    ): Double? {
        if (rightShoulder == null || leftShoulder == null || rightHip == null || leftHip == null) {
            return null
        }
        val shoulderMidX = (rightShoulder.x + leftShoulder.x) / 2
        val shoulderMidY = (rightShoulder.y + leftShoulder.y) / 2
        val hipMidX = (rightHip.x + leftHip.x) / 2
        val hipMidY = (rightHip.y + leftHip.y) / 2
        val spine = atan2(shoulderMidX - hipMidX, hipMidY - shoulderMidY) * (180.0 / Math.PI)
        return 90 - abs(spine)
    }

    private fun failedAnalysis(videoPath: String, failureReason: String): FormAnalysis =
        FormAnalysis(
            id = System.currentTimeMillis().toString(),
            date = Instant.now(),
            videoPath = videoPath,
            frames = emptyList(),
            score = 0.0,
            failureReason = failureReason,
        )

    companion object {
        private const val TAG = "PostureAnalyzer"

        /** Below this, every landmark's depth is effectively zero. */
        private const val MIN_USABLE_DEPTH = 0.01

        /** Clips longer than 5 seconds run a coarse pose scan first to skip solo walk-ups. */
        internal const val AUTO_COARSE_SCAN_THRESHOLD_MS = 5_000L
        private const val AUTO_MAX_SCAN_DURATION_MS = 30_000L
        private const val AUTO_COARSE_SCAN_FPS = 3.0
        private const val AUTO_MAX_COARSE_FRAMES = 60
        private const val AUTO_DEFAULT_WINDOW_MS = 4_500L
        private const val AUTO_FALLBACK_WINDOW_MS = 6_000L
        private const val AUTO_MAX_DENSE_FRAMES = 120

        internal const val USER_SAFE_FAILURE_REASON =
            "Could not complete pose analysis for this clip. Try a shorter or clearer video."

        private const val RIGHT_SHOULDER = "PoseLandmarkType.rightShoulder"
        private const val LEFT_SHOULDER = "PoseLandmarkType.leftShoulder"
        private const val RIGHT_ELBOW = "PoseLandmarkType.rightElbow"
        private const val LEFT_ELBOW = "PoseLandmarkType.leftElbow"
        private const val RIGHT_WRIST = "PoseLandmarkType.rightWrist"
        private const val LEFT_WRIST = "PoseLandmarkType.leftWrist"
        private const val RIGHT_HIP = "PoseLandmarkType.rightHip"
        private const val LEFT_HIP = "PoseLandmarkType.leftHip"
        private const val RIGHT_KNEE = "PoseLandmarkType.rightKnee"
        private const val LEFT_KNEE = "PoseLandmarkType.leftKnee"
        private const val RIGHT_ANKLE = "PoseLandmarkType.rightAnkle"
        private const val LEFT_ANKLE = "PoseLandmarkType.leftAnkle"

        /** Landmarks whose manual movement invalidates the 3-D `xFactor` measurement. */
        val TORSO_LANDMARKS: Set<String> = setOf(
            LEFT_SHOULDER,
            RIGHT_SHOULDER,
            LEFT_HIP,
            RIGHT_HIP,
        )

        /**
         * Landmark names, kept in the format earlier versions persisted so a
         * user's saved sessions and hand-corrected frames keep loading.
         */
        val LANDMARK_NAMES: Map<Int, String> = mapOf(
            PoseLandmark.NOSE to "PoseLandmarkType.nose",
            PoseLandmark.LEFT_EYE_INNER to "PoseLandmarkType.leftEyeInner",
            PoseLandmark.LEFT_EYE to "PoseLandmarkType.leftEye",
            PoseLandmark.LEFT_EYE_OUTER to "PoseLandmarkType.leftEyeOuter",
            PoseLandmark.RIGHT_EYE_INNER to "PoseLandmarkType.rightEyeInner",
            PoseLandmark.RIGHT_EYE to "PoseLandmarkType.rightEye",
            PoseLandmark.RIGHT_EYE_OUTER to "PoseLandmarkType.rightEyeOuter",
            PoseLandmark.LEFT_EAR to "PoseLandmarkType.leftEar",
            PoseLandmark.RIGHT_EAR to "PoseLandmarkType.rightEar",
            PoseLandmark.LEFT_MOUTH to "PoseLandmarkType.leftMouth",
            PoseLandmark.RIGHT_MOUTH to "PoseLandmarkType.rightMouth",
            PoseLandmark.LEFT_SHOULDER to LEFT_SHOULDER,
            PoseLandmark.RIGHT_SHOULDER to RIGHT_SHOULDER,
            PoseLandmark.LEFT_ELBOW to LEFT_ELBOW,
            PoseLandmark.RIGHT_ELBOW to RIGHT_ELBOW,
            PoseLandmark.LEFT_WRIST to LEFT_WRIST,
            PoseLandmark.RIGHT_WRIST to RIGHT_WRIST,
            PoseLandmark.LEFT_PINKY to "PoseLandmarkType.leftPinky",
            PoseLandmark.RIGHT_PINKY to "PoseLandmarkType.rightPinky",
            PoseLandmark.LEFT_INDEX to "PoseLandmarkType.leftIndex",
            PoseLandmark.RIGHT_INDEX to "PoseLandmarkType.rightIndex",
            PoseLandmark.LEFT_THUMB to "PoseLandmarkType.leftThumb",
            PoseLandmark.RIGHT_THUMB to "PoseLandmarkType.rightThumb",
            PoseLandmark.LEFT_HIP to LEFT_HIP,
            PoseLandmark.RIGHT_HIP to RIGHT_HIP,
            PoseLandmark.LEFT_KNEE to LEFT_KNEE,
            PoseLandmark.RIGHT_KNEE to RIGHT_KNEE,
            PoseLandmark.LEFT_ANKLE to LEFT_ANKLE,
            PoseLandmark.RIGHT_ANKLE to RIGHT_ANKLE,
            PoseLandmark.LEFT_HEEL to "PoseLandmarkType.leftHeel",
            PoseLandmark.RIGHT_HEEL to "PoseLandmarkType.rightHeel",
            PoseLandmark.LEFT_FOOT_INDEX to "PoseLandmarkType.leftFootIndex",
            PoseLandmark.RIGHT_FOOT_INDEX to "PoseLandmarkType.rightFootIndex",
        )

        /** The bone pairs drawn by the skeleton overlay. */
        val SKELETON_BONES: List<Pair<String, String>> = listOf(
            LEFT_SHOULDER to RIGHT_SHOULDER,
            LEFT_SHOULDER to LEFT_ELBOW,
            LEFT_ELBOW to LEFT_WRIST,
            RIGHT_SHOULDER to RIGHT_ELBOW,
            RIGHT_ELBOW to RIGHT_WRIST,
            LEFT_SHOULDER to LEFT_HIP,
            RIGHT_SHOULDER to RIGHT_HIP,
            LEFT_HIP to RIGHT_HIP,
            LEFT_HIP to LEFT_KNEE,
            LEFT_KNEE to LEFT_ANKLE,
            RIGHT_HIP to RIGHT_KNEE,
            RIGHT_KNEE to RIGHT_ANKLE,
        )
    }
}
