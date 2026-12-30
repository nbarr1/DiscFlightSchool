package com.discflightschool.app.pose

import com.discflightschool.app.video.FrameExtractor
import com.discflightschool.app.video.FrameSource
import com.discflightschool.core.geometry.Vec2
import com.discflightschool.core.geometry.Vec3
import com.discflightschool.core.model.FormFrame
import com.discflightschool.core.video.ExtractedFrame
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Pure-JVM verification of PostureAnalyzer pipeline, cancellation, safe errors, and angle recalculation. */
class PostureAnalyzerTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    private class FakeFrameSource(
        private val onExtract: suspend (
            videoPath: String,
            outputDir: File,
            fps: Double,
            maxFrames: Int,
            startMs: Long,
            endMs: Long?,
        ) -> List<ExtractedFrame>,
    ) : FrameSource {
        var lastStartMs: Long? = null
        var lastEndMs: Long? = null
        var lastMaxFrames: Int? = null
        var lastOutputDir: File? = null

        override suspend fun extractFrames(
            videoPath: String,
            outputDir: File,
            fps: Double,
            maxFrames: Int,
            startMs: Long,
            endMs: Long?,
            onProgress: ((Float) -> Unit)?,
        ): List<ExtractedFrame> {
            lastStartMs = startMs
            lastEndMs = endMs
            lastMaxFrames = maxFrames
            lastOutputDir = outputDir
            outputDir.mkdirs()
            return onExtract(videoPath, outputDir, fps, maxFrames, startMs, endMs)
        }
    }

    private class FakeDetectorClient(
        private val onDetect: suspend (String) -> DetectedPose?,
    ) : PoseDetectorClient {
        var closed = false

        override suspend fun detectFromFile(imagePath: String): DetectedPose? = onDetect(imagePath)

        override fun close() {
            closed = true
        }
    }

    private fun fullPose(
        zScale: Double = 20.0,
        rightElbowConf: Double = 0.95,
    ): DetectedPose {
        // Right elbow bent at ~90 deg, left elbow straight (~180 deg)
        val p2 = mapOf(
            "PoseLandmarkType.rightShoulder" to Vec2(200.0, 100.0),
            "PoseLandmarkType.rightElbow" to Vec2(200.0, 200.0),
            "PoseLandmarkType.rightWrist" to Vec2(300.0, 200.0),
            "PoseLandmarkType.leftShoulder" to Vec2(100.0, 100.0),
            "PoseLandmarkType.leftElbow" to Vec2(50.0, 100.0),
            "PoseLandmarkType.leftWrist" to Vec2(0.0, 100.0),
            "PoseLandmarkType.rightHip" to Vec2(190.0, 250.0),
            "PoseLandmarkType.leftHip" to Vec2(110.0, 250.0),
            "PoseLandmarkType.rightKnee" to Vec2(190.0, 350.0),
            "PoseLandmarkType.rightAnkle" to Vec2(190.0, 450.0),
            "PoseLandmarkType.leftKnee" to Vec2(110.0, 350.0),
            "PoseLandmarkType.leftAnkle" to Vec2(110.0, 450.0),
        )
        val p3 = mapOf(
            "PoseLandmarkType.rightShoulder" to Vec3(200.0, 100.0, zScale),
            "PoseLandmarkType.rightElbow" to Vec3(200.0, 200.0, zScale),
            "PoseLandmarkType.rightWrist" to Vec3(300.0, 200.0, zScale),
            "PoseLandmarkType.leftShoulder" to Vec3(100.0, 100.0, -zScale),
            "PoseLandmarkType.leftElbow" to Vec3(50.0, 100.0, -zScale),
            "PoseLandmarkType.leftWrist" to Vec3(0.0, 100.0, -zScale),
            "PoseLandmarkType.rightHip" to Vec3(190.0, 250.0, 0.0),
            "PoseLandmarkType.leftHip" to Vec3(110.0, 250.0, 0.0),
            "PoseLandmarkType.rightKnee" to Vec3(190.0, 350.0, 0.0),
            "PoseLandmarkType.rightAnkle" to Vec3(190.0, 450.0, 0.0),
            "PoseLandmarkType.leftKnee" to Vec3(110.0, 350.0, 0.0),
            "PoseLandmarkType.leftAnkle" to Vec3(110.0, 450.0, 0.0),
        )
        val conf = p2.keys.associateWith { 0.95 }.toMutableMap().apply {
            this["PoseLandmarkType.rightElbow"] = rightElbowConf
        }
        return DetectedPose(
            imageWidth = 640.0,
            imageHeight = 480.0,
            points2D = p2,
            points3D = p3,
            confidences = conf,
        )
    }

    @Test
    fun `empty extracted frames returns failed analysis with empty frames and clear reason`() = runTest {
        val source = FakeFrameSource { _, _, _, _, _, _ -> emptyList() }
        val analyzer = PostureAnalyzer(source, FakeDetectorClient { null })

        val result = analyzer.analyzeForm(
            videoPath = "/tmp/clip.mp4",
            cacheDir = tempFolder.root,
            startMs = 500L,
            endMs = 3_500L,
            frameCount = 60,
        )

        assertTrue(result.isFailed)
        assertTrue(result.frames.isEmpty())
        assertTrue(result.failureReason.orEmpty().contains("No frames could be extracted"))
        assertEquals(500L, source.lastStartMs)
        assertEquals(3_500L, source.lastEndMs)
        assertEquals(60, source.lastMaxFrames)
    }

    @Test
    fun `decoded frames with zero detected poses returns failed analysis with 3_4 rear guidance`() = runTest {
        val source = FakeFrameSource { _, _, _, _, _, _ ->
            listOf(ExtractedFrame(0, "f0.jpg"), ExtractedFrame(1, "f1.jpg"))
        }
        val detector = FakeDetectorClient { DetectedPose(imageWidth = 640.0, imageHeight = 480.0) }
        val analyzer = PostureAnalyzer(source, detector)

        val result = analyzer.analyzeForm("/tmp/clip.mp4", tempFolder.root)

        assertTrue(result.isFailed)
        assertTrue(result.frames.isEmpty())
        assertTrue(result.failureReason.orEmpty().contains("No body pose was detected"))
        assertTrue(result.failureReason.orEmpty().contains("3/4 rear angle"))
    }

    @Test
    fun `3D pose detection aligns sparse indices, backfills dimensions, and reports progress`() = runTest {
        val source = FakeFrameSource { _, _, _, _, _, _ ->
            // Frame 0 skipped by extractor, frame 1 undecodable, frame 2 has full 3D pose
            listOf(
                ExtractedFrame(1, "bad.jpg"),
                ExtractedFrame(2, "good.jpg"),
            )
        }
        val detector = FakeDetectorClient { path ->
            if (path == "good.jpg") fullPose(zScale = 30.0) else null
        }
        val progress = mutableListOf<Float>()
        val analyzer = PostureAnalyzer(source, detector)

        val result = analyzer.analyzeForm(
            videoPath = "/tmp/clip.mp4",
            cacheDir = tempFolder.root,
            startMs = 1_000L,
            endMs = 4_000L,
            frameCount = 40,
            onProgress = { progress += it },
        )

        assertFalse(result.isFailed)
        assertEquals(3, result.frames.size)
        assertEquals(0L, result.frames[0].timestampMs)
        assertEquals(FrameExtractor.POSE_INTERVAL_MS, result.frames[1].timestampMs)
        assertEquals(2 * FrameExtractor.POSE_INTERVAL_MS, result.frames[2].timestampMs)
        // Earlier frames backfilled with known image dimensions
        assertEquals(640.0, result.frames[0].imageWidth!!, 1e-9)
        assertEquals(480.0, result.frames[0].imageHeight!!, 1e-9)
        assertNotNull(result.frames[2].angles["xFactor"])
        assertNotNull(result.frames[2].angles["spineAngle"])
        assertEquals(listOf(1f / 3f, 2f / 3f, 1f), progress)
        assertEquals(4_000L, source.lastEndMs)
        // Temp framesDir cleaned up in finally
        assertFalse(source.lastOutputDir!!.exists())
    }

    @Test
    fun `zero-depth pose falls back to 2D angles without xFactor`() = runTest {
        val source = FakeFrameSource { _, _, _, _, _, _ -> listOf(ExtractedFrame(0, "flat.jpg")) }
        val detector = FakeDetectorClient { fullPose(zScale = 0.0) }
        val analyzer = PostureAnalyzer(source, detector)

        val result = analyzer.analyzeForm("/tmp/clip.mp4", tempFolder.root)

        assertFalse(result.isFailed)
        assertNull(result.frames[0].angles["xFactor"])
        assertNotNull(result.frames[0].angles["rightElbowAngle"])
        assertEquals(90.0, result.frames[0].angles.getValue("rightElbowAngle"), 1.0)
    }

    @Test
    fun `low confidence landmark is excluded from angle calculation`() = runTest {
        val source = FakeFrameSource { _, _, _, _, _, _ -> listOf(ExtractedFrame(0, "low.jpg")) }
        val detector = FakeDetectorClient { fullPose(zScale = 0.0, rightElbowConf = 0.2) }
        val analyzer = PostureAnalyzer(source, detector)

        val result = analyzer.analyzeForm("/tmp/clip.mp4", tempFolder.root)

        assertFalse(result.isFailed)
        assertNull(result.frames[0].angles["rightElbowAngle"])
        assertNotNull(result.frames[0].angles["leftElbowAngle"])
    }

    @Test
    fun `left-handed analysis mirrors angles and negates xFactor while keeping physical keyPoints`() = runTest {
        val source = FakeFrameSource { _, _, _, _, _, _ -> listOf(ExtractedFrame(0, "p.jpg")) }
        val detector = FakeDetectorClient { fullPose(zScale = 30.0) }
        val analyzer = PostureAnalyzer(source, detector)

        val rh = analyzer.analyzeForm("/tmp/clip.mp4", tempFolder.root, isLeftHanded = false)
        val lh = analyzer.analyzeForm("/tmp/clip.mp4", tempFolder.root, isLeftHanded = true)

        assertEquals(
            rh.frames[0].angles.getValue("rightElbowAngle"),
            lh.frames[0].angles.getValue("leftElbowAngle"),
            1e-6,
        )
        assertEquals(
            rh.frames[0].angles.getValue("leftElbowAngle"),
            lh.frames[0].angles.getValue("rightElbowAngle"),
            1e-6,
        )
        assertEquals(
            -rh.frames[0].angles.getValue("xFactor"),
            lh.frames[0].angles.getValue("xFactor"),
            1e-6,
        )
        // Physical keyPoints stay unmirrored
        assertEquals(
            rh.frames[0].keyPoints.getValue("PoseLandmarkType.rightElbow"),
            lh.frames[0].keyPoints.getValue("PoseLandmarkType.rightElbow"),
        )
    }

    @Test
    fun `cancellation from frameSource or detector propagates CancellationException and cleans up`() = runTest {
        val source = FakeFrameSource { _, _, _, _, _, _ ->
            throw CancellationException("user left screen")
        }
        val analyzer = PostureAnalyzer(source, FakeDetectorClient { null })

        var caught: CancellationException? = null
        try {
            analyzer.analyzeForm("/tmp/clip.mp4", tempFolder.root)
        } catch (e: CancellationException) {
            caught = e
        }
        assertNotNull("CancellationException must not be swallowed", caught)
        assertFalse(source.lastOutputDir!!.exists())

        val source2 = FakeFrameSource { _, _, _, _, _, _ ->
            listOf(ExtractedFrame(0, "f0.jpg"), ExtractedFrame(1, "f1.jpg"))
        }
        val detector2 = FakeDetectorClient { path ->
            if (path == "f1.jpg") throw CancellationException("cancelled mid-loop")
            fullPose()
        }
        val analyzer2 = PostureAnalyzer(source2, detector2)
        var caughtMidLoop: CancellationException? = null
        try {
            analyzer2.analyzeForm("/tmp/clip.mp4", tempFolder.root)
        } catch (e: CancellationException) {
            caughtMidLoop = e
        }
        assertNotNull("Mid-loop CancellationException must propagate", caughtMidLoop)
        assertFalse(source2.lastOutputDir!!.exists())
    }

    @Test
    fun `unexpected exception returns failed analysis with empty frames and sanitized user-safe failureReason`() = runTest {
        val source = FakeFrameSource { _, _, _, _, _, _ ->
            throw IllegalStateException("Secret internal path /data/user/0/private.mp4 exploded")
        }
        val analyzer = PostureAnalyzer(source, FakeDetectorClient { null })

        val result = analyzer.analyzeForm("/tmp/clip.mp4", tempFolder.root)

        assertTrue(result.isFailed)
        assertTrue(result.frames.isEmpty())
        assertEquals(PostureAnalyzer.USER_SAFE_FAILURE_REASON, result.failureReason)
        assertFalse(result.failureReason!!.contains("IllegalStateException"))
        assertFalse(result.failureReason!!.contains("/data/user"))
    }

    @Test
    fun `recalculateFrameAngles preserves xFactor on non-torso and rigid edits without double-negation`() {
        val analyzer = PostureAnalyzer(FakeFrameSource { _, _, _, _, _, _ -> emptyList() }, FakeDetectorClient { null })
        val original = FormFrame(
            timestampMs = 0,
            angles = mapOf("xFactor" to -42.5, "rightElbowAngle" to 90.0),
            keyPoints = fullPose().points2D,
            landmarkConf = mapOf("PoseLandmarkType.rightWrist" to 0.35),
        )

        // 1. Non-torso edit on left-handed frame: preserves existing mirrored xFactor (-42.5) without negating again.
        val wristEdited = analyzer.recalculateFrameAngles(
            frame = original.withKeyPoint("PoseLandmarkType.rightWrist", Vec2(250.0, 200.0)),
            isLeftHanded = true,
            editedLandmarks = setOf("PoseLandmarkType.rightWrist"),
            rigidTranslation = false,
        )
        assertEquals(-42.5, wristEdited.angles.getValue("xFactor"), 1e-9)
        assertEquals(1.0, wristEdited.landmarkConf.getValue("PoseLandmarkType.rightWrist"), 1e-9)
        // Original frame stays immutable
        assertEquals(0.35, original.landmarkConf.getValue("PoseLandmarkType.rightWrist"), 1e-9)

        // 2. Torso edit drops stale 3D xFactor and marks edited shoulder confidence = 1.0.
        val shoulderEdited = analyzer.recalculateFrameAngles(
            frame = original.withKeyPoint("PoseLandmarkType.rightShoulder", Vec2(210.0, 110.0)),
            isLeftHanded = true,
            editedLandmarks = setOf("PoseLandmarkType.rightShoulder"),
            rigidTranslation = false,
        )
        assertNull(shoulderEdited.angles["xFactor"])
        assertEquals(1.0, shoulderEdited.landmarkConf.getValue("PoseLandmarkType.rightShoulder"), 1e-9)

        // 3. Rigid translation preserves xFactor even when all landmarks moved.
        val rigid = analyzer.recalculateFrameAngles(
            frame = original,
            isLeftHanded = true,
            editedLandmarks = emptySet(),
            rigidTranslation = true,
        )
        assertEquals(-42.5, rigid.angles.getValue("xFactor"), 1e-9)
        assertEquals(0.35, rigid.landmarkConf.getValue("PoseLandmarkType.rightWrist"), 1e-9)
    }

    @Test
    fun `analyzeFormAuto runs coarse scan on longer solo clips and auto-detects 5 throw phases`() = runTest {
        var extractCalls = 0
        val source = FakeFrameSource { _, _, fps, maxFrames, _, _ ->
            extractCalls++
            val count = if (fps <= 5.0) 15 else 20
            (0 until count.coerceAtMost(maxFrames)).map { idx ->
                ExtractedFrame(idx, "call${extractCalls}_f$idx.jpg")
            }
        }
        val detector = FakeDetectorClient { path ->
            // Simulate a fast wrist whip around frame 10 of the coarse scan.
            val pose = fullPose(zScale = 20.0)
            if (path.startsWith("call1_f10")) {
                val shifted2D = pose.points2D + ("PoseLandmarkType.rightWrist" to Vec2(520.0, 180.0))
                pose.copy(points2D = shifted2D)
            } else {
                pose
            }
        }
        val analyzer = PostureAnalyzer(source, detector)

        val autoResult = analyzer.analyzeFormAuto(
            videoPath = "/tmp/solo_tripod.mp4",
            cacheDir = tempFolder.root,
            throwType = com.discflightschool.core.model.ThrowTypes.BACKHAND,
            isLeftHanded = false,
            videoDurationMs = 12_000L,
        )

        assertEquals("Expected coarse scan + dense analysis passes", 2, extractCalls)
        assertFalse(autoResult.analysis.isFailed)
        assertNotNull(autoResult.autoPhases)
        assertEquals(5, autoResult.autoPhases!!.phaseFrameIndices.size)
        assertTrue(autoResult.endMs > autoResult.startMs)
    }

    @Test
    fun `close delegates to detector client`() {
        val detector = FakeDetectorClient { null }
        val analyzer = PostureAnalyzer(FakeFrameSource { _, _, _, _, _, _ -> emptyList() }, detector)
        analyzer.close()
        assertTrue(detector.closed)
    }
}
