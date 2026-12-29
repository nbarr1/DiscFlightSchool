package com.discflightschool.core

import com.discflightschool.core.geometry.Vec2
import com.discflightschool.core.model.FormAnalysis
import com.discflightschool.core.model.FormFrame
import com.discflightschool.core.model.ThrowTypes
import com.discflightschool.core.posture.PostureMath
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PostureMathTest {

    private fun frame(angles: Map<String, Double>, ms: Long = 0) =
        FormFrame(timestampMs = ms, angles = angles)

    // ── kneeSideLabel ────────────────────────────────────────────────────

    @Test
    fun `backhand right knee is the lead leg`() {
        assertEquals("lead", PostureMath.kneeSideLabel("rightKneeAngle", ThrowTypes.BACKHAND))
        assertEquals("trail", PostureMath.kneeSideLabel("leftKneeAngle", ThrowTypes.BACKHAND))
    }

    @Test
    fun `forehand right knee is the trail leg`() {
        assertEquals("trail", PostureMath.kneeSideLabel("rightKneeAngle", ThrowTypes.FOREHAND))
        assertEquals("lead", PostureMath.kneeSideLabel("leftKneeAngle", ThrowTypes.FOREHAND))
    }

    @Test
    fun `the knee label always matches the pro-data key it is compared against`() {
        for (throwType in listOf(ThrowTypes.BACKHAND, ThrowTypes.FOREHAND)) {
            for (appKey in listOf("rightKneeAngle", "leftKneeAngle")) {
                val label = PostureMath.kneeSideLabel(appKey, throwType)
                assertEquals(
                    "$appKey/$throwType label disagrees with its data key",
                    "${label}_knee_flexion_deg",
                    PostureMath.reverseAngleKey(appKey, throwType),
                )
            }
        }
    }

    @Test
    fun `kneeSideLabel returns null for non-knee angles`() {
        assertNull(PostureMath.kneeSideLabel("rightElbowAngle", ThrowTypes.BACKHAND))
        assertNull(PostureMath.kneeSideLabel("spineAngle", ThrowTypes.FOREHAND))
        assertNull(PostureMath.kneeSideLabel("nonsense", ThrowTypes.BACKHAND))
    }

    // ── reverseAngleKey ──────────────────────────────────────────────────

    @Test
    fun `maps shared angles identically for both throw types`() {
        for (key in listOf(
            "rightElbowAngle",
            "rightShoulderAngle",
            "spineAngle",
            "leftElbowAngle",
            "leftShoulderAngle",
            "xFactor",
        )) {
            assertEquals(
                "$key should not depend on throw type",
                PostureMath.reverseAngleKey(key, ThrowTypes.BACKHAND),
                PostureMath.reverseAngleKey(key, ThrowTypes.FOREHAND),
            )
        }
    }

    @Test
    fun `mirrors only the knees between throw types`() {
        assertNotEquals(
            PostureMath.reverseAngleKey("rightKneeAngle", ThrowTypes.BACKHAND),
            PostureMath.reverseAngleKey("rightKneeAngle", ThrowTypes.FOREHAND),
        )
    }

    @Test
    fun `reverseAngleKey returns null for an unknown key`() {
        assertNull(PostureMath.reverseAngleKey("bogus", ThrowTypes.BACKHAND))
    }

    // ── clampToPhysiologicalLimits ───────────────────────────────────────

    @Test
    fun `leaves in-range angles untouched`() {
        val result = PostureMath.clampToPhysiologicalLimits(
            mapOf(
                "rightElbowAngle" to 95.0,
                "rightKneeAngle" to 150.0,
                "spineAngle" to 80.0,
            ),
        )
        assertEquals(95.0, result.getValue("rightElbowAngle"), 0.0)
        assertEquals(150.0, result.getValue("rightKneeAngle"), 0.0)
        assertEquals(80.0, result.getValue("spineAngle"), 0.0)
    }

    @Test
    fun `clamps values just outside the range to the boundary`() {
        // The elbow range is 40 to 180; 35 is 5 outside, within the tolerance.
        val result = PostureMath.clampToPhysiologicalLimits(
            mapOf("rightElbowAngle" to 35.0, "rightKneeAngle" to 185.0),
        )
        assertEquals(40.0, result.getValue("rightElbowAngle"), 0.0)
        assertEquals(180.0, result.getValue("rightKneeAngle"), 0.0)
    }

    @Test
    fun `drops values far outside the range rather than clamping them`() {
        // A 15 degree knee is a bad landmark, not a tight knee. Carrying it
        // forward as a clamped 30 would silently corrupt the score, so the key
        // is omitted and downstream code sees "not measured".
        val result = PostureMath.clampToPhysiologicalLimits(
            mapOf(
                "rightKneeAngle" to 15.0,
                "rightElbowAngle" to 5.0,
                "spineAngle" to 10.0,
            ),
        )
        assertFalse(result.containsKey("rightKneeAngle"))
        assertFalse(result.containsKey("rightElbowAngle"))
        assertFalse(result.containsKey("spineAngle"))
    }

    @Test
    fun `passes through angles with no defined range`() {
        val result = PostureMath.clampToPhysiologicalLimits(mapOf("xFactor" to -35.0))
        assertEquals(-35.0, result.getValue("xFactor"), 0.0)
    }

    @Test
    fun `clamping handles an empty map`() {
        assertTrue(PostureMath.clampToPhysiologicalLimits(emptyMap()).isEmpty())
    }

    // ── mirrorAngles ─────────────────────────────────────────────────────

    @Test
    fun `mirroring swaps left and right for a left-handed thrower`() {
        val mirrored = PostureMath.mirrorAngles(
            mapOf(
                "rightElbowAngle" to 90.0,
                "leftKneeAngle" to 150.0,
                "spineAngle" to 85.0,
            ),
        )
        assertEquals(90.0, mirrored.getValue("leftElbowAngle"), 0.0)
        assertEquals(150.0, mirrored.getValue("rightKneeAngle"), 0.0)
        assertEquals(85.0, mirrored.getValue("spineAngle"), 0.0)
    }

    @Test
    fun `mirroring negates signed xFactor without producing negative zero`() {
        val pos = PostureMath.mirrorAngles(mapOf("xFactor" to 45.0))
        assertEquals(-45.0, pos.getValue("xFactor"), 0.0)

        val neg = PostureMath.mirrorAngles(mapOf("xFactor" to -30.0))
        assertEquals(30.0, neg.getValue("xFactor"), 0.0)

        val zero = PostureMath.mirrorAngles(mapOf("xFactor" to 0.0))
        assertEquals(0.0, zero.getValue("xFactor"), 0.0)
        assertEquals(Double.POSITIVE_INFINITY, 1.0 / zero.getValue("xFactor"), 0.0)
    }

    // ── computeProDeviationScore ─────────────────────────────────────────

    private val proAngles = mapOf(
        "reach_back" to mapOf("rightElbowAngle" to 100.0),
        "power_pocket" to mapOf("rightElbowAngle" to 70.0),
        "release" to mapOf("rightElbowAngle" to 160.0),
        "follow_through" to mapOf("rightElbowAngle" to 120.0),
    )

    @Test
    fun `scoring returns 0 for empty frames`() {
        assertEquals(
            0.0,
            PostureMath.computeProDeviationScore(emptyList(), proAngles, ThrowTypes.BACKHAND),
            0.0,
        )
    }

    @Test
    fun `scoring returns 0 when there is no pro data`() {
        assertEquals(
            0.0,
            PostureMath.computeProDeviationScore(
                listOf(frame(mapOf("rightElbowAngle" to 90.0))),
                emptyMap(),
                ThrowTypes.BACKHAND,
            ),
            0.0,
        )
    }

    @Test
    fun `scores a perfect match at 100`() {
        val score = PostureMath.computeProDeviationScore(
            listOf(
                frame(mapOf("rightElbowAngle" to 100.0)),
                frame(mapOf("rightElbowAngle" to 100.0)),
            ),
            proAngles,
            ThrowTypes.BACKHAND,
            phaseFrameIndices = mapOf("reach_back" to 0),
        )
        assertEquals(100.0, score, 1e-9)
    }

    @Test
    fun `penalises deviation linearly at two points per degree`() {
        val score = PostureMath.computeProDeviationScore(
            listOf(frame(mapOf("rightElbowAngle" to 110.0))),
            proAngles,
            ThrowTypes.BACKHAND,
            phaseFrameIndices = mapOf("reach_back" to 0),
        )
        // 10 degrees off gives 100 - 20 = 80.
        assertEquals(80.0, score, 1e-9)
    }

    @Test
    fun `floors at 0 for extreme deviation rather than going negative`() {
        val score = PostureMath.computeProDeviationScore(
            listOf(frame(mapOf("rightElbowAngle" to 0.0))),
            proAngles,
            ThrowTypes.BACKHAND,
            phaseFrameIndices = mapOf("reach_back" to 0),
        )
        assertEquals(0.0, score, 0.0)
    }

    @Test
    fun `the score is always within 0 to 100`() {
        val score = PostureMath.computeProDeviationScore(
            listOf(
                frame(mapOf("rightElbowAngle" to 20.0)),
                frame(mapOf("rightElbowAngle" to 175.0)),
                frame(mapOf("rightElbowAngle" to 95.0)),
            ),
            proAngles,
            ThrowTypes.BACKHAND,
        )
        assertTrue(score in 0.0..100.0)
    }

    @Test
    fun `ignores angles absent from the pro reference`() {
        val score = PostureMath.computeProDeviationScore(
            listOf(frame(mapOf("rightElbowAngle" to 100.0, "unmatchedAngle" to 999.0))),
            proAngles,
            ThrowTypes.BACKHAND,
            phaseFrameIndices = mapOf("reach_back" to 0),
        )
        // Only the matched angle contributes, so the outlier cannot drag it down.
        assertEquals(100.0, score, 1e-9)
    }

    @Test
    fun `uses forehand phase names for FH`() {
        val fhAngles = mapOf(
            "wind_up" to mapOf("rightElbowAngle" to 90.0),
            "power_pocket" to mapOf("rightElbowAngle" to 70.0),
            "release" to mapOf("rightElbowAngle" to 160.0),
            "follow_through" to mapOf("rightElbowAngle" to 120.0),
        )
        val score = PostureMath.computeProDeviationScore(
            listOf(frame(mapOf("rightElbowAngle" to 90.0))),
            fhAngles,
            ThrowTypes.FOREHAND,
            phaseFrameIndices = mapOf("wind_up" to 0),
        )
        assertEquals(100.0, score, 1e-9)
    }

    @Test
    fun `snaps each frame to its nearest measured phase anchor`() {
        // Frame 0 is at reach_back (pro 100), frame 10 at release (pro 160).
        // A perfect throw matching both should still score 100.
        val frames = (0..10).map { frame(mapOf("rightElbowAngle" to if (it <= 5) 100.0 else 160.0)) }
        val score = PostureMath.computeProDeviationScore(
            frames,
            proAngles,
            ThrowTypes.BACKHAND,
            phaseFrameIndices = mapOf("reach_back" to 0, "release" to 10),
        )
        assertEquals(100.0, score, 1e-9)
    }

    @Test
    fun `falls back to evenly spaced phases without measured indices`() {
        val frames = (0 until 12).map { frame(mapOf("rightElbowAngle" to 100.0)) }
        val score = PostureMath.computeProDeviationScore(frames, proAngles, ThrowTypes.BACKHAND)
        // Not an exact value — only that the fallback path produces a usable
        // score rather than throwing or returning 0.
        assertTrue(score > 0.0)
        assertTrue(score <= 100.0)
    }

    @Test
    fun `frames with no angles contribute nothing but do not crash`() {
        val score = PostureMath.computeProDeviationScore(
            listOf(frame(emptyMap()), frame(mapOf("rightElbowAngle" to 100.0))),
            proAngles,
            ThrowTypes.BACKHAND,
            phaseFrameIndices = mapOf("reach_back" to 0, "release" to 1),
        )
        assertFalse(score.isNaN())
    }

    // ── smoothing ────────────────────────────────────────────────────────

    @Test
    fun `sparse filters skip unmeasured frames instead of propagating them`() {
        val data = listOf(10.0, Double.NaN, 12.0, 100.0, 11.0)

        val median = PostureMath.sparseMedianFilter(data, 3)
        assertFalse(median[3].isNaN())
        // The single spike is replaced by its neighbours' median.
        assertTrue(median[3] < 100.0)

        val averaged = PostureMath.sparseMovingAverage(data, 3)
        assertFalse(averaged[1].isNaN())
    }

    @Test
    fun `a frame with no measurement at all stays unmeasured`() {
        val averaged = PostureMath.sparseMovingAverage(
            listOf(Double.NaN, Double.NaN, Double.NaN),
            3,
        )
        assertTrue(averaged.all { it.isNaN() })
    }

    @Test
    fun `smoothing bridges a one-frame hole in an angle track`() {
        // A frame the detector had nothing to say about takes the value its
        // neighbours imply, rather than leaving a gap in the waveform. Frames
        // where no neighbour was measured either stay absent.
        val frames = listOf(
            frame(mapOf("rightElbowAngle" to 100.0)),
            frame(emptyMap()),
            frame(mapOf("rightElbowAngle" to 104.0)),
            frame(mapOf("rightElbowAngle" to 108.0)),
        )
        val smoothed = PostureMath.smoothFrameAngles(frames)

        assertTrue(smoothed[1].angles.containsKey("rightElbowAngle"))
        assertTrue(smoothed[1].angles.getValue("rightElbowAngle") in 100.0..108.0)
        // Input frames must remain untouched (immutability proof).
        assertTrue(frames[1].angles.isEmpty())
    }

    @Test
    fun `smoothing leaves a never-measured angle absent everywhere`() {
        val frames = listOf(frame(emptyMap()), frame(emptyMap()), frame(emptyMap()))
        val smoothed = PostureMath.smoothFrameAngles(frames)

        assertTrue(smoothed.all { it.angles.isEmpty() })
    }

    @Test
    fun `smoothKeyPoints smooths jitter without mutating inputs or inventing missing keys`() {
        val key = "PoseLandmarkType.rightWrist"
        val frames = listOf(
            FormFrame(timestampMs = 0, keyPoints = mapOf(key to Vec2(10.0, 20.0))),
            FormFrame(timestampMs = 100, keyPoints = mapOf(key to Vec2(100.0, 200.0))),
            FormFrame(timestampMs = 200, keyPoints = emptyMap()),
            FormFrame(timestampMs = 300, keyPoints = mapOf(key to Vec2(12.0, 22.0))),
            FormFrame(timestampMs = 400, keyPoints = mapOf(key to Vec2(14.0, 24.0))),
        )

        val smoothed = PostureMath.smoothKeyPoints(frames)

        // Frame 1 outlier is pulled toward its neighbours.
        val smoothedF1 = smoothed[1].keyPoints.getValue(key)
        assertTrue("Expected smoothed x < 100.0, got ${smoothedF1.x}", smoothedF1.x < 100.0)
        assertTrue("Expected smoothed y < 200.0, got ${smoothedF1.y}", smoothedF1.y < 200.0)
        // Frame 2 lacked the landmark and must not invent it.
        assertFalse(smoothed[2].keyPoints.containsKey(key))
        // Original frame 1 stays unmodified.
        assertEquals(Vec2(100.0, 200.0), frames[1].keyPoints.getValue(key))
    }

    // ── phase averaging ──────────────────────────────────────────────────

    @Test
    fun `phase angles average a window around the measured frame`() {
        val frames = (0 until 20).map { frame(mapOf("rightElbowAngle" to it.toDouble())) }
        val phases = PostureMath.extractUserPhaseAngles(
            frames,
            ThrowTypes.BACKHAND,
            mapOf("release" to 10),
        )
        // Frames 8 through 12 average to 10.
        assertEquals(10.0, phases.getValue("release").getValue("rightElbowAngle"), 1e-9)
    }

    // ── FormAnalysis failure reporting ───────────────────────────────────

    @Test
    fun `failureReason round-trips through JSON`() {
        val analysis = FormAnalysis(
            id = "a1",
            date = Instant.parse("2026-01-01T00:00:00Z"),
            videoPath = "/tmp/x.mp4",
            frames = emptyList(),
            score = 0.0,
            isMock = true,
            failureReason = "Analysis failed: boom",
        )

        val restored = FormAnalysis.fromJson(analysis.toJson())
        assertTrue(restored.isMock)
        assertEquals("Analysis failed: boom", restored.failureReason)
    }

    @Test
    fun `legacy records without failureReason still decode`() {
        val restored = FormAnalysis.fromJson(
            Json.parseToJsonElement(
                """
                {
                  "id": "legacy",
                  "date": "2026-01-01T00:00:00.000Z",
                  "videoPath": "/tmp/x.mp4",
                  "frames": [],
                  "score": 0.0,
                  "isMock": true
                }
                """.trimIndent(),
            ).jsonObject,
        )
        assertNull(restored.failureReason)
        assertTrue(restored.isMock)
    }

    @Test
    fun `a form frame round-trips its landmarks and depth`() {
        val original = FormFrame(
            timestampMs = 250,
            angles = mapOf("rightElbowAngle" to 92.5),
            keyPoints = mapOf(
                "PoseLandmarkType.rightElbow" to Vec2(0.4, 0.6),
            ),
            landmarkZ = mapOf("PoseLandmarkType.rightElbow" to -0.2),
            landmarkConf = mapOf("PoseLandmarkType.rightElbow" to 0.95),
            imageWidth = 640.0,
            imageHeight = 480.0,
        )

        val restored = FormFrame.fromJson(original.toJson())

        assertEquals(original.timestampMs, restored.timestampMs)
        assertEquals(original.angles, restored.angles)
        assertEquals(original.keyPoints, restored.keyPoints)
        assertEquals(original.landmarkZ, restored.landmarkZ)
        assertEquals(original.landmarkConf, restored.landmarkConf)
        assertEquals(original.imageWidth, restored.imageWidth)
        assertEquals(original.imageHeight, restored.imageHeight)
    }

    @Test
    fun `computeProDeviationScore scores negative xFactor symmetrically against unsigned pro baseline`() {
        val pro = mapOf(
            "reach_back" to mapOf("xFactor" to 60.0),
        )
        val score = PostureMath.computeProDeviationScore(
            listOf(frame(mapOf("xFactor" to -60.0))),
            pro,
            ThrowTypes.BACKHAND,
            phaseFrameIndices = mapOf("reach_back" to 0),
        )
        assertEquals(100.0, score, 1e-9)
    }

    @Test
    fun `comparePhaseAngles normalizes signed xFactor and omits unmeasured keys`() {
        val comparisons = PostureMath.comparePhaseAngles(
            userAngles = mapOf("xFactor" to -55.0, "rightElbowAngle" to 85.0),
            proAngles = mapOf(
                "xFactor" to 60.0,
                "rightElbowAngle" to 75.0,
                "spineAngle" to 82.0,
            ),
        )

        assertEquals(2, comparisons.size)
        val xFactor = comparisons.first { it.angleKey == "xFactor" }
        assertEquals(55.0, xFactor.userAngle, 1e-9)
        assertEquals(60.0, xFactor.proAngle, 1e-9)
        assertEquals(5.0, xFactor.difference, 1e-9)

        val elbow = comparisons.first { it.angleKey == "rightElbowAngle" }
        assertEquals(10.0, elbow.difference, 1e-9)
    }

    @Test
    fun `FormFrame fromJson tolerates explicit JsonNull on optional fields`() {
        val restored = FormFrame.fromJson(
            Json.parseToJsonElement(
                """
                {
                  "timestamp": 100,
                  "angles": null,
                  "keyPoints": null,
                  "landmarkZ": null,
                  "landmarkConf": null,
                  "imageWidth": null,
                  "imageHeight": null
                }
                """.trimIndent(),
            ).jsonObject,
        )

        assertEquals(100L, restored.timestampMs)
        assertTrue(restored.angles.isEmpty())
        assertTrue(restored.keyPoints.isEmpty())
        assertTrue(restored.landmarkZ.isEmpty())
        assertTrue(restored.landmarkConf.isEmpty())
        assertNull(restored.imageWidth)
        assertNull(restored.imageHeight)
    }

    @Test
    fun `FormFrame copy-on-write helpers and FormAnalysis deepCopy isolate snapshots`() {
        val kpKey = "PoseLandmarkType.rightWrist"
        val originalFrame = FormFrame(
            timestampMs = 0,
            angles = mapOf("rightElbowAngle" to 90.0),
            keyPoints = mapOf(kpKey to Vec2(1.0, 2.0)),
            landmarkZ = mapOf(kpKey to -0.1),
            landmarkConf = mapOf(kpKey to 0.9),
        )
        val moved = originalFrame.withKeyPoint(kpKey, Vec2(5.0, 6.0))
        val reAngled = moved.withAngles(mapOf("rightElbowAngle" to 120.0))

        assertEquals(Vec2(1.0, 2.0), originalFrame.keyPoints.getValue(kpKey))
        assertEquals(90.0, originalFrame.angles.getValue("rightElbowAngle"), 0.0)
        assertEquals(Vec2(5.0, 6.0), reAngled.keyPoints.getValue(kpKey))
        assertEquals(120.0, reAngled.angles.getValue("rightElbowAngle"), 0.0)

        val analysis = FormAnalysis(
            id = "a1",
            date = Instant.EPOCH,
            videoPath = "/tmp/clip.mp4",
            frames = listOf(originalFrame),
            score = 0.0,
        )
        val copied = analysis.deepCopy()
        assertEquals(analysis, copied)
        assertEquals(originalFrame.landmarkZ, copied.frames.single().landmarkZ)
        assertEquals(originalFrame.landmarkConf, copied.frames.single().landmarkConf)
    }

    @Test
    fun `mockAngles stays strictly within physiological ROM limits across the full throw`() {
        for (step in 0..20) {
            val progress = step / 20.0
            val angles = PostureMath.mockAngles(progress)
            val spine = angles.getValue("spineAngle")
            assertTrue("spineAngle ($spine) out of 40..90 at progress=$progress", spine in 40.0..90.0)
            assertEquals(
                "mockAngles at progress=$progress should survive physiological clamping unchanged",
                angles,
                PostureMath.clampToPhysiologicalLimits(angles),
            )
        }
    }

    @Test
    fun `extractUserPhaseAngles clamps window boundaries and falls back evenly when indices are null`() {
        val frames = (0 until 10).map { frame(mapOf("rightElbowAngle" to it * 10.0)) }

        val clamped = PostureMath.extractUserPhaseAngles(
            frames,
            ThrowTypes.BACKHAND,
            mapOf("reach_back" to 0, "follow_through" to 9),
        )
        // Frame 0 window is 0..2 -> mean(0, 10, 20) = 10.0.
        assertEquals(10.0, clamped.getValue("reach_back").getValue("rightElbowAngle"), 1e-9)
        // Frame 9 window is 7..9 -> mean(70, 80, 90) = 80.0.
        assertEquals(80.0, clamped.getValue("follow_through").getValue("rightElbowAngle"), 1e-9)

        val fallback = PostureMath.extractUserPhaseAngles(frames, ThrowTypes.BACKHAND, null)
        assertEquals(
            setOf("reach_back", "power_pocket", "release", "follow_through"),
            fallback.keys,
        )
        assertEquals(10.0, fallback.getValue("reach_back").getValue("rightElbowAngle"), 1e-9)
        assertEquals(80.0, fallback.getValue("follow_through").getValue("rightElbowAngle"), 1e-9)
    }

    @Test
    fun `clampToPhysiologicalLimits drops non-finite values including unmapped xFactor`() {
        val result = PostureMath.clampToPhysiologicalLimits(
            mapOf(
                "rightElbowAngle" to Double.NaN,
                "xFactor" to Double.NaN,
                "leftKneeAngle" to Double.POSITIVE_INFINITY,
                "customAngle" to Double.NEGATIVE_INFINITY,
                "spineAngle" to 80.0,
            ),
        )
        assertEquals(mapOf("spineAngle" to 80.0), result)
    }

    @Test
    fun `computeProDeviationScore, averageAngles, and comparePhaseAngles ignore non-finite values`() {
        val pro = mapOf(
            "power_pocket" to mapOf(
                "rightElbowAngle" to 71.6,
                "xFactor" to 55.0,
                "spineAngle" to Double.NaN,
            ),
        )
        val frames = listOf(
            frame(
                mapOf(
                    "rightElbowAngle" to 71.6,
                    "xFactor" to Double.NaN,
                    "spineAngle" to 80.0,
                ),
            ),
            frame(
                mapOf(
                    "rightElbowAngle" to Double.NaN,
                    "xFactor" to 55.0,
                ),
            ),
        )

        val score = PostureMath.computeProDeviationScore(
            frames = frames,
            phaseAngles = pro,
            throwType = ThrowTypes.BACKHAND,
            phaseFrameIndices = mapOf("power_pocket" to 0),
        )
        assertFalse("Score must not be poisoned to NaN", score.isNaN())
        assertEquals(100.0, score, 1e-9)

        val avg = PostureMath.averageAngles(frames)
        assertEquals(71.6, avg.getValue("rightElbowAngle"), 1e-9)
        assertEquals(55.0, avg.getValue("xFactor"), 1e-9)
        assertEquals(80.0, avg.getValue("spineAngle"), 1e-9)

        val comparisons = PostureMath.comparePhaseAngles(
            userAngles = mapOf(
                "rightElbowAngle" to 71.6,
                "xFactor" to Double.NaN,
                "spineAngle" to 80.0,
            ),
            proAngles = pro.getValue("power_pocket"),
        )
        assertEquals(1, comparisons.size)
        assertEquals("rightElbowAngle", comparisons.single().angleKey)
    }

    @Test
    fun `FormFrame fromJson skips nested JsonNull and malformed entries while preserving valid siblings`() {
        val restored = FormFrame.fromJson(
            Json.parseToJsonElement(
                """
                {
                  "timestamp": 250,
                  "angles": {
                    "rightElbowAngle": 92.5,
                    "leftElbowAngle": null,
                    "xFactor": "NaN"
                  },
                  "keyPoints": {
                    "PoseLandmarkType.rightElbow": { "dx": 0.4, "dy": 0.6 },
                    "PoseLandmarkType.leftElbow": null,
                    "PoseLandmarkType.badPoint": { "dx": null, "dy": 0.2 },
                    "PoseLandmarkType.nanPoint": { "dx": "NaN", "dy": 0.2 }
                  },
                  "landmarkZ": {
                    "PoseLandmarkType.rightElbow": -0.2,
                    "PoseLandmarkType.leftElbow": null
                  },
                  "landmarkConf": {
                    "PoseLandmarkType.rightElbow": 0.95,
                    "PoseLandmarkType.leftElbow": null,
                    "PoseLandmarkType.badConf": "Infinity"
                  },
                  "imageWidth": "NaN",
                  "imageHeight": 480.0
                }
                """.trimIndent(),
            ).jsonObject,
        )

        assertEquals(250L, restored.timestampMs)
        assertEquals(mapOf("rightElbowAngle" to 92.5), restored.angles)
        assertEquals(mapOf("PoseLandmarkType.rightElbow" to Vec2(0.4, 0.6)), restored.keyPoints)
        assertEquals(mapOf("PoseLandmarkType.rightElbow" to -0.2), restored.landmarkZ)
        assertEquals(mapOf("PoseLandmarkType.rightElbow" to 0.95), restored.landmarkConf)
        assertNull(restored.imageWidth)
        assertEquals(480.0, restored.imageHeight!!, 0.0)
    }
}
