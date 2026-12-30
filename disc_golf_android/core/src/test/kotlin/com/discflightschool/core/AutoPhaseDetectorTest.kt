package com.discflightschool.core

import com.discflightschool.core.baseline.ProBaselineDatabase
import com.discflightschool.core.geometry.Vec2
import com.discflightschool.core.model.FormFrame
import com.discflightschool.core.model.ThrowTypes
import com.discflightschool.core.posture.AutoPhaseDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM verification of solo-tripod throw-window localization and 5-phase kinematic detection. */
class AutoPhaseDetectorTest {

    private fun synthThrowFrames(
        frameCount: Int = 50,
        stepMs: Long = 50L,
        isLeftHanded: Boolean = false,
        throwType: String = ThrowTypes.BACKHAND,
    ): List<FormFrame> {
        val throwWrist = if (isLeftHanded) "PoseLandmarkType.leftWrist" else "PoseLandmarkType.rightWrist"
        val leadAnkle = if ((throwType == ThrowTypes.BACKHAND) != isLeftHanded) {
            "PoseLandmarkType.rightAnkle"
        } else {
            "PoseLandmarkType.leftAnkle"
        }

        // Synthetic throw timeline (at 50ms/frame):
        //   0..9:   approach
        //   10..15: reach_back / wind_up (peak at ~12, straight elbow 165°, wrist far back x=40)
        //   16..20: plant (lead ankle drops to y=460 & stops moving around frame 18)
        //   21..25: power_pocket (peak bend around frame 23, elbow 78°, wrist near chest x=150)
        //   26..30: release (peak wrist whip around frame 28, elbow snaps to 165°, big wrist jump)
        //   31..49: follow_through (wrist slows down around frame 38+)
        return (0 until frameCount).map { i ->
            val elbow = when {
                i < 10 -> 130.0
                i <= 15 -> 165.0 - kotlin.math.abs(i - 12) * 3.0
                i <= 20 -> 150.0 - (i - 15) * 12.0
                i <= 25 -> 78.0 + kotlin.math.abs(i - 23) * 6.0
                i <= 29 -> 95.0 + (i - 25) * 18.0
                else -> 135.0
            }
            val wristX = when {
                i < 8 -> 140.0
                i == 8 -> 115.0
                i == 9 -> 85.0
                i <= 15 -> 40.0 + kotlin.math.abs(i - 12) * 12.0
                i <= 21 -> 76.0 + (i - 15) * 12.0
                i <= 25 -> 150.0 + (i - 21) * 4.0
                i == 26 -> 195.0
                i == 27 -> 270.0
                i == 28 -> 365.0 // peak whip
                i == 29 -> 420.0
                i == 30 -> 445.0
                else -> 455.0 + (i - 30) * 1.0
            }
            val ankleX = when {
                i < 16 -> 120.0 + i * 6.0
                i <= 20 -> 210.0 // planted & still
                else -> 210.0
            }
            val ankleY = when {
                i < 16 -> 430.0
                else -> 465.0 // grounded
            }
            FormFrame(
                timestampMs = i * stepMs,
                angles = mapOf(
                    "rightElbowAngle" to elbow,
                    "xFactor" to if (i in 10..18) 52.0 else 15.0,
                ),
                keyPoints = mapOf(
                    "PoseLandmarkType.rightShoulder" to Vec2(165.0, 150.0),
                    "PoseLandmarkType.leftShoulder" to Vec2(135.0, 150.0),
                    "PoseLandmarkType.rightHip" to Vec2(160.0, 270.0),
                    "PoseLandmarkType.leftHip" to Vec2(140.0, 270.0),
                    throwWrist to Vec2(wristX, 160.0),
                    leadAnkle to Vec2(ankleX, ankleY),
                ),
            )
        }
    }

    @Test
    fun `locateThrowWindowMs finds throw burst inside a 20-second solo tripod clip`() {
        // Coarse 3 fps scan (~333ms step) over 20s where the player walks casually until 13s,
        // whips the arm at ~13.3s–14.0s, then stands still.
        val coarseFrames = (0 until 60).map { i ->
            val tMs = i * 333L
            val wristX = when {
                i < 40 -> 150.0 + (i % 2) * 2.0
                i == 40 -> 110.0
                i == 41 -> 330.0 // burst at ~13.65s
                i == 42 -> 420.0
                else -> 422.0
            }
            FormFrame(
                timestampMs = tMs,
                keyPoints = mapOf(
                    "PoseLandmarkType.rightShoulder" to Vec2(165.0, 150.0),
                    "PoseLandmarkType.leftShoulder" to Vec2(135.0, 150.0),
                    "PoseLandmarkType.rightHip" to Vec2(160.0, 270.0),
                    "PoseLandmarkType.leftHip" to Vec2(140.0, 270.0),
                    "PoseLandmarkType.rightWrist" to Vec2(wristX, 160.0),
                ),
            )
        }

        val window = AutoPhaseDetector.locateThrowWindowMs(
            coarseFrames = coarseFrames,
            videoDurationMs = 20_000L,
            isLeftHanded = false,
        )

        assertTrue(window.detected)
        assertTrue("Expected peak near 13.6s, got ${window.peakMs}", window.peakMs in 12_500L..14_500L)
        assertTrue(window.startMs >= 10_000L)
        assertTrue(window.endMs <= 16_000L)
        assertTrue(window.endMs - window.startMs in 2_500L..3_200L)
    }

    @Test
    fun `locateThrowWindowMs falls back cleanly when clip is static or empty`() {
        val empty = AutoPhaseDetector.locateThrowWindowMs(emptyList(), videoDurationMs = 12_000L, isLeftHanded = false)
        assertFalse(empty.detected)
        assertEquals(0L, empty.startMs)
        assertTrue(empty.endMs > 0L)

        val staticFrames = (0 until 10).map { i ->
            FormFrame(
                timestampMs = i * 333L,
                keyPoints = mapOf(
                    "PoseLandmarkType.rightShoulder" to Vec2(160.0, 150.0),
                    "PoseLandmarkType.rightHip" to Vec2(160.0, 270.0),
                    "PoseLandmarkType.rightWrist" to Vec2(160.0, 210.0),
                ),
            )
        }
        val staticWindow = AutoPhaseDetector.locateThrowWindowMs(staticFrames, 12_000L, isLeftHanded = false)
        assertFalse(staticWindow.detected)
        assertEquals(0L, staticWindow.startMs)
        assertEquals(6_000L, staticWindow.endMs)
    }

    @Test
    fun `detectPhases finds chronologically ordered 5 phases for RH and LH Backhand and Forehand`() {
        for (throwType in listOf(ThrowTypes.BACKHAND, ThrowTypes.FOREHAND)) {
            for (isLeftHanded in listOf(false, true)) {
                val frames = synthThrowFrames(isLeftHanded = isLeftHanded, throwType = throwType)
                val result = AutoPhaseDetector.detectPhases(frames, throwType, isLeftHanded)
                val orderedKeys = ProBaselineDatabase.markedPhaseNames(throwType)

                assertEquals(orderedKeys.toSet(), result.phaseFrameIndices.keys)
                val indices = orderedKeys.map { result.phaseFrameIndices.getValue(it) }
                for (k in 0 until indices.size - 1) {
                    assertTrue(
                        "Phases not monotonic for $throwType/LH=$isLeftHanded: $result",
                        indices[k] <= indices[k + 1],
                    )
                }

                val opening = result.phaseFrameIndices.getValue(orderedKeys.first())
                val pocket = result.phaseFrameIndices.getValue("power_pocket")
                val release = result.phaseFrameIndices.getValue("release")
                val follow = result.phaseFrameIndices.getValue("follow_through")

                assertTrue("Opening ($opening) should precede pocket ($pocket)", opening < pocket)
                assertTrue("Pocket ($pocket) should sit near frame 21..26", pocket in 20..26)
                assertTrue("Release ($release) should sit near frame 27..30", release in 26..30)
                assertTrue("Follow-through ($follow) should follow release ($release)", follow > release)
                assertTrue("Expected confident burst detection, got ${result.confidence}", result.confidence >= 0.5)
            }
        }
    }

    @Test
    fun `detectPhases handles short sequences and elbow-only fallback without keypoints`() {
        val tiny = (0 until 3).map { FormFrame(timestampMs = it * 50L) }
        val tinyRes = AutoPhaseDetector.detectPhases(tiny, ThrowTypes.BACKHAND, isLeftHanded = false)
        assertEquals(5, tinyRes.phaseFrameIndices.size)
        assertTrue(tinyRes.phaseFrameIndices.values.all { it in 0..2 })

        // Elbow-only frames (no keypoints) still resolve monotonic phases cleanly.
        val elbowOnly = (0 until 20).map { i ->
            val angle = when {
                i < 5 -> 160.0
                i < 11 -> 75.0
                i < 16 -> 165.0
                else -> 125.0
            }
            FormFrame(timestampMs = i * 50L, angles = mapOf("rightElbowAngle" to angle))
        }
        val res = AutoPhaseDetector.detectPhases(elbowOnly, ThrowTypes.BACKHAND, isLeftHanded = false)
        assertEquals(5, res.phaseFrameIndices.size)
        assertTrue(res.phaseFrameIndices.getValue("reach_back") <= res.phaseFrameIndices.getValue("power_pocket"))
        assertTrue(res.phaseFrameIndices.getValue("power_pocket") <= res.phaseFrameIndices.getValue("release"))
    }
}
