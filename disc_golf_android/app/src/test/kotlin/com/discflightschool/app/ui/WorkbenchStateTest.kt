package com.discflightschool.app.ui

import com.discflightschool.core.data.InMemoryKeyValueStore
import com.discflightschool.core.model.ThrowTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Pure-JVM verification of WorkbenchState defaults, draft JSON persistence, stale/corrupt recovery, and phase remapping. */
class WorkbenchStateTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    @Test
    fun `zero-arg WorkbenchState initializes clean defaults without a store`() {
        val workbench = WorkbenchState()
        assertNull(workbench.formVideoPath)
        assertNull(workbench.proPlayer)
        assertEquals(ThrowTypes.BACKHAND, workbench.throwType)
        assertFalse(workbench.isLeftHanded)
        assertNull(workbench.selectedBagDiscId)
        assertEquals(0L, workbench.analysisStartMs)
        assertEquals(0L, workbench.analysisEndMs)
        assertEquals(0, workbench.analysisFrameCount)
        assertTrue(workbench.phaseFrameIndices.isEmpty())
        assertEquals(-1, workbench.verificationIndex)
        assertNull(workbench.analysis)
    }

    @Test
    fun `draft round-trips across simulated process death while keeping analysis transient`() {
        val store = InMemoryKeyValueStore()
        val videoFile = tempFolder.newFile("throw_1.mp4").apply { writeBytes(byteArrayOf(1, 2, 3)) }

        val first = WorkbenchState(store)
        first.startFormSession(
            videoPath = videoFile.absolutePath,
            proPlayer = "Paul McBeth",
            throwType = ThrowTypes.BACKHAND,
            isLeftHanded = true,
            bagDiscId = "bag-disc-42",
        )
        first.analysisStartMs = 1_200L
        first.analysisEndMs = 4_800L
        first.analysisFrameCount = 72
        first.phaseFrameIndices = mapOf(
            "reach_back" to 5,
            "plant" to 12,
            "power_pocket" to 20,
            "release" to 32,
            "follow_through" to 50,
        )
        first.verificationIndex = 2

        assertNotNull(store.getString(WorkbenchState.DRAFT_KEY))

        // Simulate process death & restore into a new WorkbenchState instance
        val restored = WorkbenchState(store)
        assertEquals(videoFile.absolutePath, restored.formVideoPath)
        assertEquals("Paul McBeth", restored.proPlayer)
        assertEquals(ThrowTypes.BACKHAND, restored.throwType)
        assertTrue(restored.isLeftHanded)
        assertEquals("bag-disc-42", restored.selectedBagDiscId)
        assertEquals(1_200L, restored.analysisStartMs)
        assertEquals(4_800L, restored.analysisEndMs)
        assertEquals(72, restored.analysisFrameCount)
        assertEquals(first.phaseFrameIndices, restored.phaseFrameIndices)
        assertEquals(2, restored.verificationIndex)
        assertNull(restored.analysis)
    }

    @Test
    fun `stale draft pointing to deleted file and corrupt JSON are cleaned up safely`() {
        val store = InMemoryKeyValueStore()
        val videoFile = tempFolder.newFile("temporary_throw.mp4").apply { writeBytes(byteArrayOf(7)) }

        val first = WorkbenchState(store)
        first.startFormSession(videoFile.absolutePath, "Eagle McMahon", ThrowTypes.FOREHAND, false)
        assertNotNull(store.getString(WorkbenchState.DRAFT_KEY))

        // Delete video on disk -> restore must drop stale draft
        assertTrue(videoFile.delete())
        val afterDelete = WorkbenchState(store)
        assertNull(afterDelete.formVideoPath)
        assertNull(afterDelete.proPlayer)
        assertNull(store.getString(WorkbenchState.DRAFT_KEY))

        // Corrupt JSON -> restore must drop corrupt draft without throwing
        store.putString(WorkbenchState.DRAFT_KEY, "{not valid json!!!")
        val afterCorrupt = WorkbenchState(store)
        assertNull(afterCorrupt.formVideoPath)
        assertNull(store.getString(WorkbenchState.DRAFT_KEY))
    }

    @Test
    fun `remapPhaseKeysForThrowType swaps reach_back and wind_up, preserves plant, and re-persists`() {
        val store = InMemoryKeyValueStore()
        val videoFile = tempFolder.newFile("remap.mp4").apply { writeBytes(byteArrayOf(4)) }

        val workbench = WorkbenchState(store)
        workbench.startFormSession(videoFile.absolutePath, null, ThrowTypes.BACKHAND, false)
        workbench.phaseFrameIndices = mapOf(
            "reach_back" to 3,
            "plant" to 8,
            "power_pocket" to 14,
            "release" to 21,
            "follow_through" to 30,
        )

        workbench.setThrowTypeWithPhaseRemap(ThrowTypes.FOREHAND)
        assertEquals(ThrowTypes.FOREHAND, workbench.throwType)
        assertEquals(3, workbench.phaseFrameIndices["wind_up"])
        assertNull(workbench.phaseFrameIndices["reach_back"])
        assertEquals(8, workbench.phaseFrameIndices["plant"])

        // Reload confirms remapped keys were persisted
        val reloaded = WorkbenchState(store)
        assertEquals(ThrowTypes.FOREHAND, reloaded.throwType)
        assertEquals(3, reloaded.phaseFrameIndices["wind_up"])
        assertEquals(8, reloaded.phaseFrameIndices["plant"])

        // Remap back to backhand
        reloaded.remapPhaseKeysForThrowType(ThrowTypes.BACKHAND)
        assertEquals(3, reloaded.phaseFrameIndices["reach_back"])
        assertNull(reloaded.phaseFrameIndices["wind_up"])
    }

    @Test
    fun `clearFormSession resets all fields and removes persisted draft`() {
        val store = InMemoryKeyValueStore()
        val videoFile = tempFolder.newFile("clear.mp4").apply { writeBytes(byteArrayOf(9)) }

        val workbench = WorkbenchState(store)
        workbench.startFormSession(
            videoFile.absolutePath,
            "Simon Lizotte",
            ThrowTypes.BACKHAND,
            true,
            bagDiscId = "disc-99",
        )
        workbench.verificationIndex = 1
        assertNotNull(store.getString(WorkbenchState.DRAFT_KEY))

        workbench.clearFormSession()
        assertNull(workbench.formVideoPath)
        assertNull(workbench.proPlayer)
        assertNull(workbench.selectedBagDiscId)
        assertEquals(ThrowTypes.BACKHAND, workbench.throwType)
        assertFalse(workbench.isLeftHanded)
        assertEquals(-1, workbench.verificationIndex)
        assertNull(store.getString(WorkbenchState.DRAFT_KEY))
    }

    @Test
    fun `loadSavedSession restores form frames, phases, flight points, and cues even when video was deleted`() {
        val workbench = WorkbenchState(InMemoryKeyValueStore())
        val summary = com.discflightschool.core.model.ThrowSessionSummary(
            id = "saved-99",
            date = java.time.Instant.parse("2026-07-10T18:00:00Z"),
            throwType = ThrowTypes.BACKHAND,
            isLeftHanded = false,
            videoPath = null, // Video deleted to free space
            trimStartMs = 1_000L,
            trimEndMs = 3_000L,
            disc = com.discflightschool.core.model.DiscSnapshot(
                bagDiscId = "bag-1",
                brand = "Discraft",
                mold = "Buzzz",
                category = com.discflightschool.core.model.DiscCategories.MIDRANGE,
                speed = 5.0,
                glide = 4.0,
                turn = -1.0,
                fade = 1.0,
            ),
            formScore = 86.5,
            frameCount = 5,
            flightSummary = com.discflightschool.core.model.FlightSummary(
                hangTimeSeconds = 3.1,
                flightCurve = com.discflightschool.core.detection.FlightCurves.S_CURVE,
                pointCount = 6,
            ),
            hasDetail = true,
        )
        val detail = com.discflightschool.core.model.ThrowSessionDetail(
            id = "saved-99",
            phaseFrameIndices = mapOf("reach_back" to 0, "plant" to 1, "power_pocket" to 2, "release" to 3, "follow_through" to 4),
            formFrames = (0 until 5).map { idx ->
                com.discflightschool.core.model.FormFrame(
                    timestampMs = idx * 50L,
                    angles = mapOf("rightElbowAngle" to 92.0),
                )
            },
            flightPoints = listOf(
                com.discflightschool.core.model.FlightTrackPoint(1_150L, 0.50, 0.68),
                com.discflightschool.core.model.FlightTrackPoint(1_450L, 0.55, 0.56),
                com.discflightschool.core.model.FlightTrackPoint(1_750L, 0.60, 0.46),
                com.discflightschool.core.model.FlightTrackPoint(2_050L, 0.62, 0.44),
                com.discflightschool.core.model.FlightTrackPoint(2_350L, 0.56, 0.52),
                com.discflightschool.core.model.FlightTrackPoint(2_650L, 0.49, 0.65),
            ),
        )

        workbench.loadSavedSession(summary, detail)

        assertNull(workbench.formVideoPath)
        assertEquals("bag-1", workbench.selectedBagDiscId)
        assertEquals(5, workbench.analysis!!.frames.size)
        assertEquals(3, workbench.phaseFrameIndices["release"])
        assertEquals(6, workbench.flightPoints.size)
        assertEquals(com.discflightschool.core.detection.FlightCurves.S_CURVE, workbench.flightSummary!!.flightCurve)
        assertTrue(workbench.flightCues.isNotEmpty())
    }
}
