package com.discflightschool.app.ui.screens.formcoach

import com.discflightschool.app.pose.PostureAnalyzer
import com.discflightschool.app.ui.components.SkeletonOverlay
import com.discflightschool.app.video.FrameSource
import com.discflightschool.core.geometry.Vec2
import com.discflightschool.core.model.FormAnalysis
import com.discflightschool.core.model.FormFrame
import com.discflightschool.core.video.ExtractedFrame
import java.io.File
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM verification of PoseCorrectionEditor state transitions, non-mutating sequential review, interpolation, and magnifier clamping. */
class PoseCorrectionEditorTest {

    private val analyzer = PostureAnalyzer(
        frameSource = object : FrameSource {
            override suspend fun extractFrames(
                videoPath: String,
                outputDir: File,
                fps: Double,
                maxFrames: Int,
                startMs: Long,
                endMs: Long?,
                onProgress: ((Float) -> Unit)?,
            ): List<ExtractedFrame> = emptyList()
        },
        detectorClient = object : com.discflightschool.app.pose.PoseDetectorClient {
            override suspend fun detectFromFile(imagePath: String) = null
            override fun close() = Unit
        },
    )

    private fun sampleAnalysis(frameCount: Int = 5): FormAnalysis {
        val frames = (0 until frameCount).map { idx ->
            FormFrame(
                timestampMs = idx * 50L,
                angles = mapOf("xFactor" to 40.0, "rightElbowAngle" to 90.0),
                keyPoints = mapOf(
                    "PoseLandmarkType.rightShoulder" to Vec2(200.0, 100.0),
                    "PoseLandmarkType.rightElbow" to Vec2(200.0, 200.0),
                    "PoseLandmarkType.rightWrist" to Vec2(300.0, 200.0),
                    "PoseLandmarkType.leftShoulder" to Vec2(100.0, 100.0),
                    "PoseLandmarkType.leftHip" to Vec2(110.0, 250.0),
                    "PoseLandmarkType.rightHip" to Vec2(190.0, 250.0),
                ),
                landmarkConf = mapOf(
                    "PoseLandmarkType.rightWrist" to 0.3,
                    "PoseLandmarkType.rightShoulder" to 0.9,
                ),
                imageWidth = 640.0,
                imageHeight = 480.0,
            )
        }
        return FormAnalysis(
            id = "a1",
            date = Instant.parse("2026-01-01T00:00:00Z"),
            videoPath = "/tmp/clip.mp4",
            frames = frames,
            score = 0.0,
        )
    }

    @Test
    fun `single-joint move updates working copy only, sets confidence, and preserves xFactor`() {
        val source = sampleAnalysis()
        val editor = PoseCorrectionEditor(
            source = source,
            initialFrame = 1,
            isLeftHanded = false,
            recalculateAngles = analyzer::recalculateFrameAngles,
        )

        editor.selectLandmark("PoseLandmarkType.rightWrist")
        editor.moveSelectedToImagePoint(Vec2(200.0, 300.0))

        val state = editor.state.value
        assertEquals(Vec2(200.0, 300.0), state.frames[1].keyPoints["PoseLandmarkType.rightWrist"])
        assertEquals(Vec2(300.0, 200.0), source.frames[1].keyPoints["PoseLandmarkType.rightWrist"])
        assertEquals(listOf(1), state.correctedFrames)
        assertEquals(1.0, state.frames[1].landmarkConf.getValue("PoseLandmarkType.rightWrist"), 1e-9)
        assertEquals(40.0, state.frames[1].angles.getValue("xFactor"), 1e-9)
        assertEquals(180.0, state.frames[1].angles.getValue("rightElbowAngle"), 1e-6)
    }

    @Test
    fun `moveAllByImageDelta translates all landmarks rigidly and preserves xFactor through applyCorrections`() {
        val source = sampleAnalysis(frameCount = 5)
        val editor = PoseCorrectionEditor(
            source = source,
            initialFrame = 0,
            isLeftHanded = false,
            recalculateAngles = analyzer::recalculateFrameAngles,
        )

        editor.moveAllByImageDelta(Vec2(10.0, -5.0))
        assertEquals(Vec2(210.0, 95.0), editor.state.value.frames[0].keyPoints["PoseLandmarkType.rightShoulder"])
        assertEquals(40.0, editor.state.value.frames[0].angles.getValue("xFactor"), 1e-9)

        // Rigid shift on frame 4 as well -> frames 0..4 interpolated rigidly keep xFactor
        editor.seekToFrame(4)
        editor.moveAllByImageDelta(Vec2(20.0, -10.0))
        val applied = editor.applyCorrections()!!
        for (i in 0..4) {
            assertEquals(40.0, applied.frames[i].angles.getValue("xFactor"), 1e-9)
        }
        assertEquals(215.0, applied.frames[2].keyPoints.getValue("PoseLandmarkType.rightShoulder").x, 1e-4)
    }

    @Test
    fun `selectNextLandmark cycles present adjustable joints and is safe on empty frame`() {
        val source = sampleAnalysis(frameCount = 2).let {
            it.copy(frames = listOf(it.frames[0], FormFrame(timestampMs = 50)))
        }
        val editor = PoseCorrectionEditor(
            source = source,
            initialFrame = 0,
            isLeftHanded = false,
            recalculateAngles = analyzer::recalculateFrameAngles,
        )

        editor.selectNextLandmark(SkeletonOverlay.ADJUSTABLE_LANDMARKS)
        assertEquals("PoseLandmarkType.rightShoulder", editor.state.value.selectedLandmark)
        editor.selectNextLandmark(SkeletonOverlay.ADJUSTABLE_LANDMARKS)
        assertEquals("PoseLandmarkType.leftShoulder", editor.state.value.selectedLandmark)

        // Empty frame does not throw or crash
        editor.seekToFrame(1)
        editor.selectNextLandmark(SkeletonOverlay.ADJUSTABLE_LANDMARKS)
    }

    @Test
    fun `12-tap sequential review previews placements without mutating until commit, and Discard leaves state untouched`() {
        val source = sampleAnalysis()
        val editor = PoseCorrectionEditor(
            source = source,
            initialFrame = 2,
            isLeftHanded = false,
            recalculateAngles = analyzer::recalculateFrameAngles,
        )
        val beforeFrame = editor.state.value.frames[2]

        editor.startSequential()
        PLACEMENT_SEQUENCE.forEachIndexed { idx, _ ->
            editor.onSequentialTap(Vec2(10.0 * (idx + 1), 20.0 * (idx + 1)))
        }

        val inReview = editor.state.value
        assertTrue(inReview.sequentialMode)
        assertTrue(inReview.sequentialReview)
        assertEquals(12, inReview.sequentialPlacements.size)
        // Preview reflects placements, but underlying frame & corrections remain untouched!
        assertEquals(Vec2(10.0, 20.0), inReview.displayedFrame.keyPoints["PoseLandmarkType.rightShoulder"])
        assertEquals(beforeFrame, inReview.frames[2])
        assertFalse(inReview.hasCorrections)
        assertTrue(inReview.correctedFrames.isEmpty())

        // Redo step 10 trims steps 10 and 11 without touching frames
        editor.redoSequentialStep(10)
        assertFalse(editor.state.value.sequentialReview)
        assertEquals(10, editor.state.value.sequentialStep)
        assertEquals(10, editor.state.value.sequentialPlacements.size)
        assertEquals(beforeFrame, editor.state.value.frames[2])

        // Discard exits sequential mode with zero side effects
        editor.discardSequential()
        assertFalse(editor.state.value.sequentialMode)
        assertFalse(editor.state.value.hasCorrections)
        assertEquals(beforeFrame, editor.state.value.frames[2])

        // Re-run all 12 taps and explicitly commit -> applies once & drops stale 3D xFactor
        editor.startSequential()
        PLACEMENT_SEQUENCE.forEachIndexed { idx, _ ->
            editor.onSequentialTap(Vec2(100.0 + idx * 5.0, 100.0 + idx * 10.0))
        }
        editor.commitSequential()
        val committed = editor.state.value
        assertFalse(committed.sequentialMode)
        assertTrue(committed.hasCorrections)
        assertEquals(listOf(2), committed.correctedFrames)
        assertEquals(Vec2(100.0, 100.0), committed.frames[2].keyPoints["PoseLandmarkType.rightShoulder"])
        assertNull(committed.frames[2].angles["xFactor"])
        assertEquals(1.0, committed.frames[2].landmarkConf.getValue("PoseLandmarkType.rightShoulder"), 1e-9)
    }

    @Test
    fun `applyCorrections interpolates between anchors and leaves out-of-span frames untouched`() {
        val source = sampleAnalysis(frameCount = 5)
        val editor = PoseCorrectionEditor(
            source = source,
            initialFrame = 1,
            isLeftHanded = false,
            recalculateAngles = analyzer::recalculateFrameAngles,
        )

        assertNull(editor.applyCorrections())

        editor.selectLandmark("PoseLandmarkType.rightWrist")
        editor.moveSelectedToImagePoint(Vec2(200.0, 200.0))
        editor.seekToFrame(3)
        editor.moveSelectedToImagePoint(Vec2(400.0, 200.0))

        val applied = editor.applyCorrections()!!
        // Frame 2 interpolated midway between 200 and 400
        assertEquals(300.0, applied.frames[2].keyPoints.getValue("PoseLandmarkType.rightWrist").x, 1e-4)
        // Non-torso wrist edit preserves xFactor across interpolated span
        assertEquals(40.0, applied.frames[2].angles.getValue("xFactor"), 1e-9)
        // Frame 0 and frame 4 outside anchor span remain completely untouched
        assertEquals(source.frames[0], applied.frames[0])
        assertEquals(source.frames[4], applied.frames[4])
    }

    @Test
    fun `handleBack steps out of sequential first, then confirms discard, then navigates back`() {
        val editor = PoseCorrectionEditor(
            source = sampleAnalysis(),
            initialFrame = 0,
            isLeftHanded = false,
            recalculateAngles = analyzer::recalculateFrameAngles,
        )
        assertEquals(BackAction.NAVIGATE_BACK, editor.handleBack())

        editor.startSequential()
        assertEquals(BackAction.DISMISSED_SEQUENTIAL, editor.handleBack())
        assertFalse(editor.state.value.sequentialMode)

        editor.selectLandmark("PoseLandmarkType.rightWrist")
        editor.moveSelectedToImagePoint(Vec2(250.0, 250.0))
        assertEquals(BackAction.CONFIRM_DISCARD, editor.handleBack())
    }

    @Test
    fun `computeMagnifierCrop clamps strictly within bitmap bounds at all four corners`() {
        assertNull(computeMagnifierCrop(10f, 10f, 0f, 100f, 640, 480, 140f, 140f))
        assertNull(computeMagnifierCrop(10f, 10f, 100f, 100f, 0, 480, 140f, 140f))

        val corners = listOf(
            0f to 0f,
            320f to 0f,
            0f to 240f,
            320f to 240f,
            160f to 120f,
        )
        for ((fx, fy) in corners) {
            val crop = computeMagnifierCrop(
                focusX = fx,
                focusY = fy,
                canvasWidth = 320f,
                canvasHeight = 240f,
                bitmapWidth = 640,
                bitmapHeight = 480,
                dstWidth = 140f,
                dstHeight = 140f,
                zoom = 2.5f,
            )
            assertNotNull(crop)
            crop!!
            assertTrue(crop.srcX >= 0)
            assertTrue(crop.srcY >= 0)
            assertTrue(crop.srcX + crop.srcWidth <= 640)
            assertTrue(crop.srcY + crop.srcHeight <= 480)
            assertTrue(crop.crosshairX in 0f..140f)
            assertTrue(crop.crosshairY in 0f..140f)
        }

        // Top-left corner: crosshair should be at (0, 0), not stuck at center (70, 70)
        val topLeft = computeMagnifierCrop(0f, 0f, 320f, 240f, 640, 480, 140f, 140f, 2.5f)!!
        assertEquals(0f, topLeft.crosshairX, 1e-4f)
        assertEquals(0f, topLeft.crosshairY, 1e-4f)

        // Bottom-right corner: crosshair should be at (140, 140)
        val bottomRight = computeMagnifierCrop(320f, 240f, 320f, 240f, 640, 480, 140f, 140f, 2.5f)!!
        assertEquals(140f, bottomRight.crosshairX, 1e-4f)
        assertEquals(140f, bottomRight.crosshairY, 1e-4f)
    }
}
