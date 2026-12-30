package com.discflightschool.core

import com.discflightschool.core.data.InMemoryKeyValueStore
import com.discflightschool.core.data.InMemoryThrowDetailStore
import com.discflightschool.core.data.ThrowSessionRepository
import com.discflightschool.core.geometry.Vec2
import com.discflightschool.core.model.DiscCategories
import com.discflightschool.core.model.DiscSnapshot
import com.discflightschool.core.model.FlightSummary
import com.discflightschool.core.model.FlightTrackPoint
import com.discflightschool.core.model.FormFrame
import com.discflightschool.core.model.FormSessionRecord
import com.discflightschool.core.model.ThrowSessionDetail
import com.discflightschool.core.model.ThrowSessionSummary
import com.discflightschool.core.model.ThrowTypes
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM verification of unified ThrowSessionRepository, lazy detail eviction, and legacy migration. */
class ThrowSessionRepositoryTest {

    private val sampleDisc = DiscSnapshot(
        bagDiscId = "bag-1",
        brand = "Innova",
        mold = "TeeBird",
        category = DiscCategories.FAIRWAY_DRIVER,
        speed = 7.0,
        glide = 5.0,
        turn = 0.0,
        fade = 2.0,
        plastic = "Star",
        weightGrams = 172,
    )

    private val sampleFlight = FlightSummary(
        hangTimeSeconds = 4.2,
        hangTimeTruncated = true,
        flightCurve = "Hyzer Arc",
        apparentLaunchBand = "Level",
        apparentLaunchDeg = 8.5,
        pointCount = 34,
    )

    private fun sampleSummary(
        id: String,
        date: Instant = Instant.parse("2026-07-01T12:00:00Z"),
        throwType: String = ThrowTypes.BACKHAND,
        score: Double? = 84.5,
        disc: DiscSnapshot? = sampleDisc,
        videoPath: String? = "/videos/$id.mp4",
        flightSummary: FlightSummary? = null,
    ): ThrowSessionSummary = ThrowSessionSummary(
        id = id,
        date = date,
        throwType = throwType,
        isLeftHanded = false,
        videoPath = videoPath,
        trimStartMs = 500L,
        trimEndMs = 3_500L,
        disc = disc,
        proPlayer = "Paul McBeth",
        formScore = score,
        frameCount = 24,
        avgAngles = mapOf("rightElbowAngle" to 92.0, "xFactor" to 44.0),
        distanceFeet = 330.0,
        flightSummary = flightSummary,
    )

    private fun sampleDetail(id: String): ThrowSessionDetail = ThrowSessionDetail(
        id = id,
        phaseFrameIndices = mapOf("reach_back" to 2, "power_pocket" to 8, "release" to 12),
        formFrames = listOf(
            FormFrame(
                timestampMs = 0L,
                angles = mapOf("rightElbowAngle" to 92.0),
                keyPoints = mapOf("right_elbow" to Vec2(0.4, 0.5)),
                landmarkConf = mapOf("right_elbow" to 0.95),
            ),
        ),
        flightPoints = listOf(
            FlightTrackPoint(timestampMs = 600L, x = 0.52, y = 0.48, confidence = 0.91, interpolated = false),
            FlightTrackPoint(timestampMs = 633L, x = 0.55, y = 0.44, confidence = 0.85, interpolated = true),
        ),
        notes = "Slight headwind",
    )

    @Test
    fun `summary and detail models round-trip cleanly through JSON`() {
        val summary = sampleSummary(id = "rt-1", flightSummary = sampleFlight)
        val decodedSummary = ThrowSessionSummary.fromJson(summary.toJson())
        assertEquals(summary, decodedSummary)

        val detail = sampleDetail("rt-1")
        val decodedDetail = ThrowSessionDetail.fromJson(detail.toJson())
        assertEquals(detail, decodedDetail)
    }

    @Test
    fun `upsertSession stores compact index and lazy detail and evicts detail blobs past MAX_SESSIONS`() {
        val store = InMemoryKeyValueStore()
        val detailStore = InMemoryThrowDetailStore()
        val repo = ThrowSessionRepository(store, detailStore)
        val baseTime = Instant.parse("2026-07-01T00:00:00Z")

        val totalToInsert = ThrowSessionRepository.MAX_SESSIONS + 5
        for (i in 0 until totalToInsert) {
            val id = "throw-$i"
            repo.upsertSession(
                summary = sampleSummary(id = id, date = baseTime.plusSeconds(i.toLong())),
                detail = sampleDetail(id),
            )
        }

        assertEquals(ThrowSessionRepository.MAX_SESSIONS, repo.sessions.value.size)
        // Newest session is retained with detail
        val newestId = "throw-${totalToInsert - 1}"
        assertTrue(repo.sessionById(newestId)!!.hasDetail)
        assertNotNull(repo.loadDetail(newestId))
        assertEquals(2, repo.loadDetail(newestId)!!.flightPoints.size)

        // Oldest 5 evicted sessions had both index entries and detail blobs cleaned up
        for (i in 0 until 5) {
            assertNull(repo.sessionById("throw-$i"))
            assertNull(repo.loadDetail("throw-$i"))
        }

        // Reload from store preserves index without touching detailStore
        val reloaded = ThrowSessionRepository(store, detailStore)
        assertEquals(ThrowSessionRepository.MAX_SESSIONS, reloaded.sessions.value.size)
        assertEquals(newestId, reloaded.sessions.value.first().id)
    }

    @Test
    fun `migrateLegacyFormHistoryIfNeeded imports once idempotently and preserves distances`() {
        val store = InMemoryKeyValueStore()
        val detailStore = InMemoryThrowDetailStore()
        val repo = ThrowSessionRepository(store, detailStore)

        val legacy = listOf(
            FormSessionRecord(
                id = "legacy-1",
                date = Instant.parse("2026-06-01T10:00:00Z"),
                score = 78.0,
                throwType = ThrowTypes.BACKHAND,
                proPlayer = "Simon Lizotte",
                frameCount = 20,
                avgAngles = mapOf("rightElbowAngle" to 88.0),
                distanceFeet = 315.0,
            ),
            FormSessionRecord(
                id = "legacy-2",
                date = Instant.parse("2026-06-02T10:00:00Z"),
                score = null,
                throwType = ThrowTypes.FOREHAND,
                proPlayer = null,
                frameCount = 18,
                distanceFeet = null,
            ),
        )

        repo.migrateLegacyFormHistoryIfNeeded(legacy)
        assertEquals(2, repo.sessions.value.size)
        assertEquals("legacy-2", repo.sessions.value.first().id)
        val migrated1 = repo.sessionById("legacy-1")!!
        assertEquals(78.0, migrated1.formScore!!, 1e-9)
        assertEquals(315.0, migrated1.distanceFeet!!, 1e-9)
        assertFalse(migrated1.hasDetail)

        // Delete a migrated session and re-run migration -> must NOT re-import
        repo.deleteSession("legacy-1")
        assertEquals(1, repo.sessions.value.size)
        repo.migrateLegacyFormHistoryIfNeeded(legacy)
        assertEquals(1, repo.sessions.value.size)
        assertNull(repo.sessionById("legacy-1"))
    }

    @Test
    fun `setDistance, setDisc, clearVideoPath, deleteSession, clearAll, filter, and trend work properly`() {
        val store = InMemoryKeyValueStore()
        val detailStore = InMemoryThrowDetailStore()
        val repo = ThrowSessionRepository(store, detailStore)
        val t0 = Instant.parse("2026-07-01T12:00:00Z")

        repo.upsertSession(
            sampleSummary("s-1", date = t0, throwType = ThrowTypes.BACKHAND, score = 70.0, videoPath = "/v/1.mp4"),
            sampleDetail("s-1"),
        )
        repo.upsertSession(
            sampleSummary(
                "s-2",
                date = t0.plusSeconds(60),
                throwType = ThrowTypes.BACKHAND,
                score = 82.0,
                disc = null,
                videoPath = "/v/2.mp4",
                flightSummary = sampleFlight,
            ),
            sampleDetail("s-2"),
        )
        repo.upsertSession(
            sampleSummary("s-3", date = t0.plusSeconds(120), throwType = ThrowTypes.FOREHAND, score = null, videoPath = "/v/1.mp4"),
            sampleDetail("s-3"),
        )

        // setDistance & setDisc
        assertTrue(repo.setDistance("s-2", 365.5))
        assertEquals(365.5, repo.sessionById("s-2")!!.distanceFeet!!, 1e-9)
        assertTrue(repo.setDistance("s-2", null))
        assertNull(repo.sessionById("s-2")!!.distanceFeet)
        assertTrue(repo.setDisc("s-2", sampleDisc))
        assertEquals("bag-1", repo.sessionById("s-2")!!.disc?.bagDiscId)

        // clearVideoPath detaches matching path while preserving analytics & disc
        repo.clearVideoPath("/v/1.mp4")
        assertNull(repo.sessionById("s-1")!!.videoPath)
        assertNull(repo.sessionById("s-3")!!.videoPath)
        assertEquals("/v/2.mp4", repo.sessionById("s-2")!!.videoPath)
        assertEquals(70.0, repo.sessionById("s-1")!!.formScore!!, 1e-9)
        assertEquals("bag-1", repo.sessionById("s-1")!!.disc?.bagDiscId)

        // Filter & trend
        assertEquals(listOf("s-2"), repo.filter(flightCurve = "Hyzer Arc").map { it.id })
        assertEquals(listOf("s-2", "s-1"), repo.filter(throwType = ThrowTypes.BACKHAND, bagDiscId = "bag-1").map { it.id })
        assertEquals(listOf("s-1", "s-2"), repo.trend(ThrowTypes.BACKHAND, n = 10).map { it.id })
        assertTrue(repo.trend(ThrowTypes.FOREHAND, n = 10).isEmpty())

        // Delete single session removes detail too
        repo.deleteSession("s-1")
        assertNull(repo.sessionById("s-1"))
        assertNull(repo.loadDetail("s-1"))
        assertNotNull(repo.loadDetail("s-2"))

        // Clear all wipes everything
        repo.clearAll()
        assertTrue(repo.sessions.value.isEmpty())
        assertNull(repo.loadDetail("s-2"))
        assertNull(store.getStringList(ThrowSessionRepository.INDEX_KEY))
    }
}
