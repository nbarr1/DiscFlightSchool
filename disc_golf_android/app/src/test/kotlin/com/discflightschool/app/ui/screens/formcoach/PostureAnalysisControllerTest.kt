package com.discflightschool.app.ui.screens.formcoach

import com.discflightschool.app.ui.WorkbenchState
import com.discflightschool.app.video.FrameExtractor
import com.discflightschool.core.baseline.ProBaselineDatabase
import com.discflightschool.core.data.BagRepository
import com.discflightschool.core.data.FormHistoryRepository
import com.discflightschool.core.data.InMemoryKeyValueStore
import com.discflightschool.core.data.InMemoryThrowDetailStore
import com.discflightschool.core.data.ThrowSessionRepository
import com.discflightschool.core.detection.DetectionQualityReport
import com.discflightschool.core.detection.FlightCurves
import com.discflightschool.core.detection.FlightMetricsAnalyzer
import com.discflightschool.core.model.DiscCategories
import com.discflightschool.core.model.FlightTrackPoint
import com.discflightschool.core.model.FormAnalysis
import com.discflightschool.core.model.FormFrame
import com.discflightschool.core.model.ThrowTypes
import java.io.File
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM verification of PostureAnalysisController pro filtering, phase remapping, history upserts, and helpers. */
class PostureAnalysisControllerTest {

    private fun loadRealDatabase(): ProBaselineDatabase =
        ProBaselineDatabase.parse(locateAsset("pro_baseline_db.json").readText())

    private fun syntheticDatabase(): ProBaselineDatabase = ProBaselineDatabase.parse(
        """
        {
          "players": {
            "Backhand Only Pro": {
              "throws": {
                "BH": {
                  "phases": {
                    "reach_back": { "elbow_flexion_deg": 165.0 },
                    "power_pocket": { "elbow_flexion_deg": 75.0 },
                    "release": { "elbow_flexion_deg": 150.0 },
                    "follow_through": { "elbow_flexion_deg": 115.0 }
                  }
                }
              }
            },
            "Both Throws Pro": {
              "throws": {
                "BH": {
                  "phases": {
                    "reach_back": { "elbow_flexion_deg": 160.0 },
                    "power_pocket": { "elbow_flexion_deg": 80.0 },
                    "release": { "elbow_flexion_deg": 150.0 },
                    "follow_through": { "elbow_flexion_deg": 110.0 }
                  }
                },
                "FH": {
                  "phases": {
                    "wind_up": { "elbow_flexion_deg": 110.0 },
                    "power_pocket": { "elbow_flexion_deg": 90.0 },
                    "release": { "elbow_flexion_deg": 155.0 },
                    "follow_through": { "elbow_flexion_deg": 130.0 }
                  }
                }
              }
            }
          }
        }
        """.trimIndent(),
    )

    private fun sampleAnalysis(
        id: String = "session-1",
        elbowAngle: Double = 90.0,
        failureReason: String? = null,
    ): FormAnalysis {
        val frames = if (failureReason != null) {
            emptyList()
        } else {
            (0 until 10).map { i ->
                FormFrame(
                    timestampMs = i * FrameExtractor.POSE_INTERVAL_MS,
                    angles = mapOf(
                        "rightElbowAngle" to elbowAngle,
                        "rightShoulderAngle" to 100.0,
                        "rightKneeAngle" to 160.0,
                        "spineAngle" to 85.0,
                    ),
                )
            }
        }
        return FormAnalysis(
            id = id,
            date = Instant.parse("2026-06-01T12:00:00Z"),
            videoPath = "/tmp/clip.mp4",
            frames = frames,
            score = 0.0,
            failureReason = failureReason,
        )
    }

    @Test
    fun `failed analysis never scores or saves while real analysis without pro scores against composite targets`() = runTest {
        val store = InMemoryKeyValueStore()
        val history = FormHistoryRepository(store)
        val workbench = WorkbenchState()
        val db = loadRealDatabase()
        val pro = db.playerNames.first { db.hasThrowType(it, ThrowTypes.BACKHAND) }
        val controller = PostureAnalysisController(workbench, history) { db }

        // Failed analysis must never score, suggest, start verification, or save to history
        workbench.proPlayer = pro
        workbench.phaseFrameIndices = mapOf("reach_back" to 1, "power_pocket" to 4, "release" to 7, "follow_through" to 9)
        workbench.analysis = sampleAnalysis(id = "failed-1", failureReason = "No body pose detected")
        controller.refreshDerived(persistHistory = true)
        controller.startVerificationIfNeeded()

        assertNull(controller.state.value.deviationScore)
        assertTrue(controller.state.value.suggestions.isEmpty())
        assertEquals(-1, workbench.verificationIndex)
        assertTrue(history.sessions.value.isEmpty())

        // Real analysis without a selected pro scores immediately against CompositeFormTargets
        workbench.proPlayer = null
        workbench.analysis = sampleAnalysis(id = "real-1")
        controller.refreshDerived(persistHistory = true)
        controller.startVerificationIfNeeded()

        assertEquals(0, workbench.verificationIndex)
        assertEquals(1, history.sessions.value.size)
        val saved = history.sessions.value.first()
        assertEquals("real-1", saved.id)
        assertNotNull(saved.score)
        assertTrue(saved.score!! in 0.0..100.0)
        assertNull(saved.proPlayer)
        assertTrue(workbench.proPhaseAngles.isNotEmpty())
        assertTrue(workbench.proDataWarnings.isEmpty())
    }

    @Test
    fun `selectPro switches between composite target and pro match while preserving distanceFeet`() = runTest {
        val history = FormHistoryRepository(InMemoryKeyValueStore())
        val workbench = WorkbenchState()
        val db = loadRealDatabase()
        val pro = db.playerNames.first { db.hasThrowType(it, ThrowTypes.BACKHAND) }
        val controller = PostureAnalysisController(workbench, history) { db }

        workbench.analysis = sampleAnalysis(id = "s-1", elbowAngle = 120.0)
        controller.refreshDerived(persistHistory = true)
        assertTrue(controller.saveDistance("s-1", 345.5))
        assertEquals(1, history.sessions.value.size)
        assertNotNull(history.sessions.value.first().score)
        assertEquals(345.5, history.sessions.value.first().distanceFeet!!, 1e-9)

        // Selecting a pro updates score in-place (still 1 record), adds 2D caveat, and keeps distanceFeet
        controller.selectPro(pro)
        assertEquals(1, history.sessions.value.size)
        val withPro = history.sessions.value.first()
        assertNotNull(withPro.score)
        assertEquals(pro, withPro.proPlayer)
        assertEquals(345.5, withPro.distanceFeet!!, 1e-9)
        assertTrue(PostureAnalysisController.PRO_2D_CAVEAT in workbench.proDataWarnings)

        // Post-pose-correction refresh updates score & avgAngles in-place
        workbench.analysis = sampleAnalysis(id = "s-1", elbowAngle = 75.0)
        controller.refreshDerived(persistHistory = true)
        assertEquals(1, history.sessions.value.size)
        assertEquals(75.0, history.sessions.value.first().avgAngles.getValue("rightElbowAngle"), 1e-6)
        assertEquals(345.5, history.sessions.value.first().distanceFeet!!, 1e-9)

        // Clearing pro returns to composite target scoring while preserving distanceFeet
        controller.selectPro(null)
        assertEquals(1, history.sessions.value.size)
        assertNotNull(history.sessions.value.first().score)
        assertNull(history.sessions.value.first().proPlayer)
        assertTrue(workbench.proDataWarnings.isEmpty())
        assertEquals(345.5, history.sessions.value.first().distanceFeet!!, 1e-9)
    }

    @Test
    fun `selectThrowType remaps reach_back and wind_up, filters pros, and clears unsupported pro`() = runTest {
        val history = FormHistoryRepository(InMemoryKeyValueStore())
        val workbench = WorkbenchState()
        val db = syntheticDatabase()
        val controller = PostureAnalysisController(workbench, history) { db }

        workbench.proPlayer = "Backhand Only Pro"
        workbench.throwType = ThrowTypes.BACKHAND
        workbench.phaseFrameIndices = mapOf(
            "reach_back" to 2,
            "plant" to 4,
            "power_pocket" to 5,
            "release" to 7,
            "follow_through" to 9,
        )
        workbench.analysis = sampleAnalysis(id = "s-toggle")

        controller.refreshDerived(persistHistory = true)
        assertEquals(listOf("Backhand Only Pro", "Both Throws Pro"), controller.state.value.players)
        assertEquals("Backhand Only Pro", workbench.proPlayer)

        // Toggle to Forehand -> Backhand Only Pro dropped, falls back to FH composite score, reach_back -> wind_up
        controller.selectThrowType(ThrowTypes.FOREHAND)
        assertEquals(ThrowTypes.FOREHAND, workbench.throwType)
        assertNull(workbench.proPlayer)
        assertEquals(listOf("Both Throws Pro"), controller.state.value.players)
        assertEquals(2, workbench.phaseFrameIndices["wind_up"])
        assertNull(workbench.phaseFrameIndices["reach_back"])
        assertEquals(4, workbench.phaseFrameIndices["plant"])
        assertEquals(ThrowTypes.FOREHAND, history.sessions.value.first().throwType)
        assertNotNull(history.sessions.value.first().score)

        // Toggle back to Backhand -> wind_up remapped back to reach_back
        controller.selectThrowType(ThrowTypes.BACKHAND)
        assertEquals(2, workbench.phaseFrameIndices["reach_back"])
        assertNull(workbench.phaseFrameIndices["wind_up"])
    }

    @Test
    fun `approveCurrentPhase advances workbench verificationIndex and resets on completion`() {
        val history = FormHistoryRepository(InMemoryKeyValueStore())
        val workbench = WorkbenchState()
        workbench.analysis = sampleAnalysis(id = "verify-1")
        workbench.phaseFrameIndices = mapOf("reach_back" to 1, "release" to 5)
        val controller = PostureAnalysisController(workbench, history) { null }

        controller.startVerificationIfNeeded()
        assertEquals(0, workbench.verificationIndex)
        assertFalse(controller.approveCurrentPhase(sortedPhaseCount = 2))
        assertEquals(1, workbench.verificationIndex)
        assertTrue(controller.approveCurrentPhase(sortedPhaseCount = 2))
        assertEquals(-1, workbench.verificationIndex)
    }

    @Test
    fun `unionAngleKeys and angleSeries recover keys when frame 0 is empty and emit NaN for gaps`() {
        val frames = listOf(
            FormFrame(timestampMs = 0),
            FormFrame(timestampMs = 50, angles = mapOf("rightElbowAngle" to 95.0)),
            FormFrame(timestampMs = 100, angles = mapOf("rightElbowAngle" to 120.0, "xFactor" to 42.0)),
            FormFrame(timestampMs = 150, angles = mapOf("xFactor" to 38.0)),
        )

        val keys = PostureAnalysisController.unionAngleKeys(frames)
        assertEquals(listOf("rightElbowAngle", "xFactor"), keys)

        val elbowSeries = PostureAnalysisController.angleSeries(frames, "rightElbowAngle")
        assertTrue(elbowSeries[0].isNaN())
        assertEquals(95.0, elbowSeries[1], 1e-9)
        assertEquals(120.0, elbowSeries[2], 1e-9)
        assertTrue(elbowSeries[3].isNaN())
    }

    @Test
    fun `phaseMarkersFor maps marked phases and evenly spaced fallback`() {
        val proPhaseAngles = mapOf(
            "reach_back" to mapOf("rightElbowAngle" to 165.0),
            "power_pocket" to mapOf("rightElbowAngle" to 75.0),
            "release" to mapOf("rightElbowAngle" to 150.0),
            "follow_through" to mapOf("rightElbowAngle" to 110.0),
        )
        val phases = listOf("reach_back", "power_pocket", "release", "follow_through")

        val marked = PostureAnalysisController.phaseMarkersFor(
            angleKeys = setOf("rightElbowAngle"),
            proPhaseAngles = proPhaseAngles,
            phaseFrameIndices = mapOf("reach_back" to 2, "power_pocket" to 5, "release" to 8, "follow_through" to 10),
            phases = phases,
            frameCount = 11,
        )
        val elbowMarkers = marked.getValue("rightElbowAngle")
        assertEquals(4, elbowMarkers.size)
        assertEquals(0.2, elbowMarkers[0].t, 1e-9)
        assertEquals("RB", elbowMarkers[0].label)
        assertEquals(1.0, elbowMarkers[3].t, 1e-9)
        assertEquals("FT", elbowMarkers[3].label)

        // Fallback when unmarked (or only plant marked)
        val fallback = PostureAnalysisController.phaseMarkersFor(
            angleKeys = setOf("rightElbowAngle"),
            proPhaseAngles = proPhaseAngles,
            phaseFrameIndices = mapOf("plant" to 3),
            phases = phases,
            frameCount = 31,
        )
        assertEquals(0.0, fallback.getValue("rightElbowAngle")[0].t, 1e-9)
        assertEquals(1.0, fallback.getValue("rightElbowAngle")[3].t, 1e-9)
    }

    @Test
    fun `endBoundMs, throwTypeLabel, distance formatting, and validation bounds work accurately`() {
        assertEquals(1_000L, PostureAnalysisController.endBoundMs(1_000L, frameCount = 0))
        assertEquals(1_000L, PostureAnalysisController.endBoundMs(1_000L, frameCount = 1))
        assertEquals(1_450L, PostureAnalysisController.endBoundMs(1_000L, frameCount = 10))

        assertEquals("Backhand", PostureAnalysisController.throwTypeLabel(ThrowTypes.BACKHAND))
        assertEquals("Forehand", PostureAnalysisController.throwTypeLabel(ThrowTypes.FOREHAND))

        assertEquals("", PostureAnalysisController.formatDistanceInput(null))
        assertEquals("", PostureAnalysisController.formatDistanceInput(Double.NaN))
        assertEquals("310", PostureAnalysisController.formatDistanceInput(310.0))
        assertEquals("312.5", PostureAnalysisController.formatDistanceInput(312.5))
        assertEquals("312.25", PostureAnalysisController.formatDistanceInput(312.25))

        assertTrue(PostureAnalysisController.isValidDistanceInput(""))
        assertTrue(PostureAnalysisController.isValidDistanceInput("1"))
        assertTrue(PostureAnalysisController.isValidDistanceInput("312.5"))
        assertTrue(PostureAnalysisController.isValidDistanceInput("1500"))
        assertFalse(PostureAnalysisController.isValidDistanceInput("0"))
        assertFalse(PostureAnalysisController.isValidDistanceInput("0.5"))
        assertFalse(PostureAnalysisController.isValidDistanceInput("-10"))
        assertFalse(PostureAnalysisController.isValidDistanceInput("1500.1"))
        assertFalse(PostureAnalysisController.isValidDistanceInput("abc"))

        val history = FormHistoryRepository(InMemoryKeyValueStore())
        val workbench = WorkbenchState()
        val controller = PostureAnalysisController(workbench, history) { null }
        workbench.analysis = sampleAnalysis(id = "dist-1")
        runTest { controller.refreshDerived(persistHistory = true) }

        assertFalse(controller.saveDistance("dist-1", 0.5))
        assertFalse(controller.saveDistance("dist-1", 1501.0))
        assertFalse(controller.saveDistance("dist-1", Double.NaN))
        assertTrue(controller.saveDistance("dist-1", 402.5))
        assertEquals(402.5, history.sessions.value.first().distanceFeet!!, 1e-9)
        assertTrue(controller.saveDistance("dist-1", null))
        assertNull(history.sessions.value.first().distanceFeet)
    }

    @Test
    fun `unified ThrowSessionRepository persists disc snapshot, lazy detail, selectDisc, and synced distance`() = runTest {
        val kv = InMemoryKeyValueStore()
        val history = FormHistoryRepository(kv)
        val detailStore = InMemoryThrowDetailStore()
        val throwRepo = ThrowSessionRepository(kv, detailStore)
        val bagRepo = BagRepository(kv)
        val teebird = bagRepo.addCustom(
            brand = "Innova",
            mold = "TeeBird",
            category = DiscCategories.FAIRWAY_DRIVER,
            speed = 7.0,
            glide = 5.0,
            turn = 0.0,
            fade = 2.0,
            plastic = "Star",
            id = "bag-teebird",
        )
        val zone = bagRepo.addCustom(
            brand = "Discraft",
            mold = "Zone",
            category = DiscCategories.APPROACH,
            speed = 4.0,
            glide = 3.0,
            turn = 0.0,
            fade = 3.0,
            plastic = "ESP",
            id = "bag-zone",
        )

        val workbench = WorkbenchState()
        workbench.selectedBagDiscId = teebird.id
        workbench.phaseFrameIndices = mapOf("reach_back" to 1, "release" to 6)
        workbench.analysis = sampleAnalysis(id = "unified-1")

        val controller = PostureAnalysisController(
            workbench = workbench,
            formHistoryRepository = history,
            throwSessionRepository = throwRepo,
            bagRepository = bagRepo,
            loadDatabase = { syntheticDatabase() },
        )

        controller.refreshDerived(persistHistory = true)

        val saved = throwRepo.sessionById("unified-1")
        assertNotNull(saved)
        assertTrue(saved!!.hasDetail)
        assertEquals("Innova TeeBird (Star)", saved.disc?.labelWithPlastic)
        val detail = throwRepo.loadDetail("unified-1")
        assertNotNull(detail)
        assertEquals(10, detail!!.formFrames.size)
        assertEquals(6, detail.phaseFrameIndices["release"])

        // Switching disc updates the snapshot on the saved throw session
        controller.selectDisc(zone.id)
        assertEquals("Discraft Zone (ESP)", throwRepo.sessionById("unified-1")!!.disc?.labelWithPlastic)

        // Deleting the disc from the bag must NOT corrupt the snapshot on the saved throw
        bagRepo.deleteDisc(zone.id)
        assertEquals("Discraft Zone (ESP)", throwRepo.sessionById("unified-1")!!.disc?.labelWithPlastic)

        // Saving distance syncs across both repositories
        assertTrue(controller.saveDistance("unified-1", 285.0))
        assertEquals(285.0, throwRepo.sessionById("unified-1")!!.distanceFeet!!, 1e-9)
        assertEquals(285.0, history.sessions.value.first { it.id == "unified-1" }.distanceFeet!!, 1e-9)

        // Clearing disc removes the snapshot cleanly
        controller.selectDisc(null)
        assertNull(throwRepo.sessionById("unified-1")!!.disc)
    }

    @Test
    fun `applyFlightTracking persists flightSummary and flightPoints and updates curve on throw-type toggle`() = runTest {
        val store = InMemoryKeyValueStore()
        val detailStore = InMemoryThrowDetailStore()
        val history = FormHistoryRepository(store)
        val throwRepo = ThrowSessionRepository(store, detailStore)
        val bagRepo = BagRepository(store)
        val workbench = WorkbenchState()
        val db = syntheticDatabase()
        val controller = PostureAnalysisController(
            workbench = workbench,
            formHistoryRepository = history,
            throwSessionRepository = throwRepo,
            bagRepository = bagRepo,
            loadDatabase = { db },
        )

        workbench.throwType = ThrowTypes.BACKHAND
        workbench.isLeftHanded = false
        workbench.analysis = sampleAnalysis(id = "flight-1", elbowAngle = 128.0)
        controller.refreshDerived(persistHistory = true)

        // Right-drifting path: Turnover for RHBH, Hyzer Arc for RHFH
        val points = listOf(
            FlightTrackPoint(1_000L, 0.42, 0.68),
            FlightTrackPoint(1_200L, 0.46, 0.56),
            FlightTrackPoint(1_400L, 0.53, 0.48),
            FlightTrackPoint(1_600L, 0.61, 0.48),
            FlightTrackPoint(1_800L, 0.69, 0.56),
            FlightTrackPoint(2_000L, 0.76, 0.68),
        )
        val analyzed = FlightMetricsAnalyzer.analyze(points, ThrowTypes.BACKHAND, isLeftHanded = false)
        controller.applyFlightTracking(
            points = points,
            summary = analyzed.summary,
            cues = analyzed.cues,
            quality = DetectionQualityReport(6, 1.0, 0.0, 0.9, emptyList()),
            isManualTouchUp = false,
        )

        val savedSummary = throwRepo.sessionById("flight-1")!!.flightSummary
        assertNotNull(savedSummary)
        assertEquals(FlightCurves.TURNOVER, savedSummary!!.flightCurve)
        assertEquals(6, throwRepo.loadDetail("flight-1")!!.flightPoints.size)
        // Wide pocket elbow (128°) + BH Turnover produces a Form-Flight rounding insight
        assertTrue(controller.state.value.formFlightInsights.any { it.kbArticleId == "drill_power_pocket" })

        // Toggling to Forehand reclassifies the same 2-D flight path to Hyzer Arc and persists it
        controller.selectThrowType(ThrowTypes.FOREHAND)
        assertEquals(FlightCurves.HYZER_ARC, throwRepo.sessionById("flight-1")!!.flightSummary!!.flightCurve)
        assertEquals(6, throwRepo.loadDetail("flight-1")!!.flightPoints.size)

        // Clearing flight tracking wipes workbench, insights, and persisted flight fields while keeping form frames
        controller.clearFlightTracking()
        assertNull(throwRepo.sessionById("flight-1")!!.flightSummary)
        assertTrue(controller.state.value.formFlightInsights.isEmpty())
        assertTrue(throwRepo.loadDetail("flight-1")!!.flightPoints.isEmpty())
        assertEquals(10, throwRepo.loadDetail("flight-1")!!.formFrames.size)
    }

    private fun locateAsset(fileName: String): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            val direct = File(dir, "src/main/assets/data/$fileName")
            if (direct.isFile) return direct
            val nested = File(dir, "disc_golf_android/app/src/main/assets/data/$fileName")
            if (nested.isFile) return nested
            val appNested = File(dir, "app/src/main/assets/data/$fileName")
            if (appNested.isFile) return appNested
            dir = dir.parentFile
        }
        error("Could not locate asset $fileName from ${File("").absolutePath}")
    }
}
