package com.discflightschool.core

import com.discflightschool.core.data.FormHistoryRepository
import com.discflightschool.core.data.InMemoryKeyValueStore
import com.discflightschool.core.data.KeyValueStore
import com.discflightschool.core.model.FormSessionRecord
import com.discflightschool.core.model.ThrowTypes
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormHistoryRepositoryTest {

    private fun record(
        id: String,
        score: Double? = 80.0,
        throwType: String = ThrowTypes.BACKHAND,
        proPlayer: String? = "Paul McBeth",
        distanceFeet: Double? = null,
        secondOffset: Long = 0L,
    ) = FormSessionRecord(
        id = id,
        date = Instant.parse("2026-06-01T12:00:00Z").plusSeconds(secondOffset),
        score = score,
        throwType = throwType,
        proPlayer = proPlayer,
        frameCount = 24,
        avgAngles = mapOf("rightElbowAngle" to 85.0),
        distanceFeet = distanceFeet,
    )

    @Test
    fun `autoLoad false defers reading from store until reload is called`() {
        val store = InMemoryKeyValueStore()
        val writer = FormHistoryRepository(store)
        writer.saveSession(record("s1", score = 88.0))

        val lazyRepo = FormHistoryRepository(store, autoLoad = false)
        assertTrue(lazyRepo.sessions.value.isEmpty())

        lazyRepo.reload()
        assertEquals(listOf("s1"), lazyRepo.sessions.value.map { it.id })
    }

    @Test
    fun `saveSession keeps newest first, enforces MAX_RECORDS cap, and survives reload`() {
        val store = InMemoryKeyValueStore()
        val repo = FormHistoryRepository(store)

        val total = FormHistoryRepository.MAX_RECORDS + 10
        for (i in 1..total) {
            repo.saveSession(record("s$i", score = 70.0 + (i % 20), secondOffset = i.toLong()))
        }

        assertEquals(FormHistoryRepository.MAX_RECORDS, repo.sessions.value.size)
        assertEquals("s$total", repo.sessions.value.first().id)
        assertEquals("s11", repo.sessions.value.last().id)

        val reloaded = FormHistoryRepository(store)
        assertEquals(repo.sessions.value, reloaded.sessions.value)
    }

    @Test
    fun `upsertSession replaces an existing id in place without duplicating`() {
        val store = InMemoryKeyValueStore()
        val repo = FormHistoryRepository(store)

        repo.saveSession(record("s1", score = 70.0))
        repo.saveSession(record("s2", score = 80.0))
        repo.saveSession(record("s3", score = 90.0))
        assertEquals(listOf("s3", "s2", "s1"), repo.sessions.value.map { it.id })

        repo.upsertSession(record("s2", score = 95.0, proPlayer = "Ricky Wysocki"))
        assertEquals(listOf("s3", "s2", "s1"), repo.sessions.value.map { it.id })
        assertEquals(95.0, repo.sessions.value[1].score!!, 0.0)
        assertEquals("Ricky Wysocki", repo.sessions.value[1].proPlayer)

        // saveSession delegates to upsertSession as well.
        repo.saveSession(record("s1", score = 77.5))
        assertEquals(3, repo.sessions.value.size)
        assertEquals(77.5, FormHistoryRepository(store).sessions.value.last().score!!, 0.0)
    }

    @Test
    fun `updateSession transforms matching record in place preserving distanceFeet and returns false when absent`() {
        val store = InMemoryKeyValueStore()
        val repo = FormHistoryRepository(store)

        repo.saveSession(record("s1", score = null, proPlayer = null, distanceFeet = 365.0))

        val updated = repo.updateSession("s1") { existing ->
            existing.copy(
                score = 84.5,
                proPlayer = "Eagle McMahon",
                throwType = ThrowTypes.FOREHAND,
                avgAngles = mapOf("rightElbowAngle" to 92.0),
            )
        }
        assertTrue(updated)
        assertFalse(repo.updateSession("missing") { it.copy(score = 99.0) })

        val reloaded = FormHistoryRepository(store).sessions.value.single()
        assertEquals(84.5, reloaded.score!!, 0.0)
        assertEquals("Eagle McMahon", reloaded.proPlayer)
        assertEquals(ThrowTypes.FOREHAND, reloaded.throwType)
        assertEquals(365.0, reloaded.distanceFeet!!, 0.0)
        assertEquals(92.0, reloaded.avgAngles.getValue("rightElbowAngle"), 0.0)
    }

    @Test
    fun `nullable score round-trips through JSON while legacy numeric scores remain compatible`() {
        val store = InMemoryKeyValueStore()
        val repo = FormHistoryRepository(store)

        val unscored = record("unscored", score = null, proPlayer = null)
        repo.saveSession(unscored)

        val reloaded = FormHistoryRepository(store).sessions.value.single()
        assertNull(reloaded.score)
        assertNull(reloaded.proPlayer)

        val legacyInt = FormSessionRecord.fromJson(
            Json.parseToJsonElement(
                """
                {
                  "id": "legacy-87",
                  "date": "2026-01-01T00:00:00Z",
                  "score": 87,
                  "throwType": "BH",
                  "frameCount": 18
                }
                """.trimIndent(),
            ).jsonObject,
        )
        assertEquals(87.0, legacyInt.score!!, 0.0)

        val legacyZero = FormSessionRecord.fromJson(
            Json.parseToJsonElement(
                """
                {
                  "id": "legacy-0",
                  "date": "2026-01-01T00:00:00Z",
                  "score": 0.0,
                  "throwType": "BH",
                  "frameCount": 18
                }
                """.trimIndent(),
            ).jsonObject,
        )
        assertEquals(0.0, legacyZero.score!!, 0.0)
    }

    @Test
    fun `trend and trendOf filter by throwType, exclude unscored nulls, cap at n, and return oldest first`() {
        val repo = FormHistoryRepository(InMemoryKeyValueStore())
        // Saved oldest -> newest; repository stores newest first.
        repo.saveSession(record("bh1", score = 60.0, throwType = ThrowTypes.BACKHAND))
        repo.saveSession(record("bh_null", score = null, throwType = ThrowTypes.BACKHAND, proPlayer = null))
        repo.saveSession(record("fh1", score = 70.0, throwType = ThrowTypes.FOREHAND))
        repo.saveSession(record("bh2", score = 75.0, throwType = ThrowTypes.BACKHAND))
        repo.saveSession(record("bh3", score = 85.0, throwType = ThrowTypes.BACKHAND))
        repo.saveSession(record("bh4", score = 92.0, throwType = ThrowTypes.BACKHAND))

        val lastTwoBh = repo.trend(ThrowTypes.BACKHAND, n = 2)
        assertEquals(listOf("bh3", "bh4"), lastTwoBh.map { it.id })

        val allBh = FormHistoryRepository.trendOf(repo.sessions.value, ThrowTypes.BACKHAND, n = 10)
        assertEquals(listOf("bh1", "bh2", "bh3", "bh4"), allBh.map { it.id })
        assertTrue(allBh.all { it.score != null })

        val fh = repo.trend(ThrowTypes.FOREHAND, n = 10)
        assertEquals(listOf("fh1"), fh.map { it.id })
    }

    @Test
    fun `clearHistory wipes state and store, and corrupt JSON entries are skipped`() {
        val good = record("good", score = 81.0)
        val store = InMemoryKeyValueStore(
            mapOf(
                FormHistoryRepository.KEY to listOf(
                    good.toJson().toString(),
                    "{ invalid json",
                    """{"id": "missing-fields"}""",
                ),
            ),
        )
        val repo = FormHistoryRepository(store)
        assertEquals(listOf("good"), repo.sessions.value.map { it.id })

        repo.clearHistory()
        assertTrue(repo.sessions.value.isEmpty())
        assertTrue(FormHistoryRepository(store).sessions.value.isEmpty())
    }

    @Test
    fun `FormSessionRecord treats non-finite score and distanceFeet strings as null and serializes safely`() {
        val parsed = FormSessionRecord.fromJson(
            Json.parseToJsonElement(
                """
                {
                  "id": "corrupt-float",
                  "date": "2026-01-01T00:00:00Z",
                  "score": "NaN",
                  "throwType": "BH",
                  "frameCount": 12,
                  "distanceFeet": "Infinity"
                }
                """.trimIndent(),
            ).jsonObject,
        )
        assertNull(parsed.score)
        assertNull(parsed.distanceFeet)

        val serialized = record("nan-record", score = Double.NaN, distanceFeet = Double.NEGATIVE_INFINITY).toJson()
        val roundTripped = FormSessionRecord.fromJson(serialized)
        assertNull(roundTripped.score)
        assertNull(roundTripped.distanceFeet)
    }

    @Test
    fun `trendOf returns empty list for zero or negative n without throwing`() {
        val sessions = listOf(record("s1", score = 80.0), record("s2", score = 90.0))
        assertTrue(FormHistoryRepository.trendOf(sessions, ThrowTypes.BACKHAND, n = 0).isEmpty())
        assertTrue(FormHistoryRepository.trendOf(sessions, ThrowTypes.BACKHAND, n = -1).isEmpty())
        assertTrue(FormHistoryRepository.trendOf(sessions, ThrowTypes.BACKHAND, n = -50).isEmpty())
    }

    @Test
    fun `concurrent saveSession calls serialize state update and persistence without stale overwrite`() {
        val delegate = InMemoryKeyValueStore()
        val firstWriteEntered = CountDownLatch(1)
        val firstCall = AtomicBoolean(true)
        val slowFirstWriteStore = object : KeyValueStore by delegate {
            override fun putStringList(key: String, value: List<String>) {
                if (firstCall.compareAndSet(true, false)) {
                    firstWriteEntered.countDown()
                    Thread.sleep(60)
                }
                synchronized(delegate) {
                    delegate.putStringList(key, value)
                }
            }

            override fun getStringList(key: String): List<String>? = synchronized(delegate) {
                delegate.getStringList(key)
            }
        }

        val repo = FormHistoryRepository(slowFirstWriteStore)
        val t1 = Thread { repo.saveSession(record("first", score = 80.0)) }
        val t2 = Thread {
            assertTrue(firstWriteEntered.await(5, TimeUnit.SECONDS))
            repo.saveSession(record("second", score = 90.0))
        }
        t1.start()
        t2.start()
        t1.join(5_000)
        t2.join(5_000)
        assertFalse(t1.isAlive)
        assertFalse(t2.isAlive)

        val reloaded = FormHistoryRepository(slowFirstWriteStore).sessions.value
        assertEquals(repo.sessions.value, reloaded)
        assertEquals(listOf("second", "first"), reloaded.map { it.id })
    }
}
