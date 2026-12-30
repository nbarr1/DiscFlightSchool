package com.discflightschool.core.data

import com.discflightschool.core.model.DiscSnapshot
import com.discflightschool.core.model.FormSessionRecord
import com.discflightschool.core.model.ThrowSessionDetail
import com.discflightschool.core.model.ThrowSessionSummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/**
 * Unified repository for saved throw sessions (Form + Flight + Disc).
 *
 * Keeps a compact [ThrowSessionSummary] index in [indexStore] (fast startup,
 * instant filtering and trend charts) while storing heavy per-frame pose and
 * trajectory payloads lazily via [detailStore] (gzipped per-throw files on
 * Android).
 */
class ThrowSessionRepository(
    private val indexStore: KeyValueStore,
    private val detailStore: ThrowDetailStore,
    autoLoad: Boolean = true,
) {
    private val writeLock = Any()

    private val _sessions = MutableStateFlow<List<ThrowSessionSummary>>(emptyList())
    val sessions: StateFlow<List<ThrowSessionSummary>> = _sessions.asStateFlow()

    init {
        if (autoLoad) reload()
    }

    fun reload() {
        synchronized(writeLock) {
            _sessions.value = loadIndex()
        }
    }

    /**
     * One-time idempotent migration of legacy [FormHistoryRepository] sessions
     * into the unified throw index so existing history and self-reported
     * distances are preserved.
     */
    fun migrateLegacyFormHistoryIfNeeded(legacySessions: List<FormSessionRecord>) {
        synchronized(writeLock) {
            if (indexStore.getBoolean(LEGACY_MIGRATED_KEY) == true) return
            if (legacySessions.isNotEmpty()) {
                val existingIds = _sessions.value.mapTo(HashSet()) { it.id }
                val toAdd = legacySessions
                    .filter { it.id !in existingIds }
                    .map { ThrowSessionSummary.fromLegacyFormRecord(it) }
                if (toAdd.isNotEmpty()) {
                    val merged = (_sessions.value + toAdd)
                        .sortedByDescending { it.date }
                        .take(MAX_SESSIONS)
                    _sessions.value = merged
                    persistIndex(merged)
                }
            }
            indexStore.putBoolean(LEGACY_MIGRATED_KEY, true)
        }
    }

    /**
     * Save or update a throw session. When [detail] is supplied, it is written
     * to [detailStore] and [ThrowSessionSummary.hasDetail] is marked `true`.
     * When the index exceeds [MAX_SESSIONS], evicted sessions' detail blobs are
     * deleted automatically so storage stays bounded.
     */
    fun upsertSession(
        summary: ThrowSessionSummary,
        detail: ThrowSessionDetail? = null,
    ) {
        synchronized(writeLock) {
            val effectiveSummary = if (detail != null) {
                detailStore.save(detail)
                summary.copy(hasDetail = true)
            } else {
                summary
            }

            var evicted: List<ThrowSessionSummary> = emptyList()
            val updated = _sessions.updateAndGet { current ->
                val index = current.indexOfFirst { it.id == effectiveSummary.id }
                val next = if (index >= 0) {
                    current.toMutableList().apply { set(index, effectiveSummary) }
                } else {
                    listOf(effectiveSummary) + current
                }
                if (next.size > MAX_SESSIONS) {
                    evicted = next.drop(MAX_SESSIONS)
                    next.take(MAX_SESSIONS)
                } else {
                    evicted = emptyList()
                    next
                }
            }
            evicted.forEach { detailStore.delete(it.id) }
            persistIndex(updated)
        }
    }

    /** Lazily read the per-frame detail payload for [id], or null if none exists. */
    fun loadDetail(id: String): ThrowSessionDetail? = detailStore.load(id)

    fun sessionById(id: String): ThrowSessionSummary? = _sessions.value.firstOrNull { it.id == id }

    fun updateSummary(
        id: String,
        transform: (ThrowSessionSummary) -> ThrowSessionSummary,
    ): Boolean = synchronized(writeLock) {
        var found = false
        val updated = _sessions.updateAndGet { current ->
            found = false
            current.map { item ->
                if (item.id == id) {
                    found = true
                    transform(item)
                } else {
                    item
                }
            }
        }
        if (found) persistIndex(updated)
        found
    }

    fun setDistance(id: String, distanceFeet: Double?): Boolean {
        val clean = distanceFeet?.takeIf { it.isFinite() && it > 0.0 }
        return updateSummary(id) { it.copy(distanceFeet = clean) }
    }

    fun setDisc(id: String, disc: DiscSnapshot?): Boolean =
        updateSummary(id) { it.copy(disc = disc) }

    /**
     * Detach a deleted video file from any saved sessions while keeping their
     * summary metrics, form angles, and flight trajectory intact.
     */
    fun clearVideoPath(videoPath: String) {
        synchronized(writeLock) {
            var changed = false
            val updated = _sessions.updateAndGet { current ->
                changed = false
                current.map { item ->
                    if (item.videoPath == videoPath) {
                        changed = true
                        item.copy(videoPath = null)
                    } else {
                        item
                    }
                }
            }
            if (changed) persistIndex(updated)
        }
    }

    fun deleteSession(id: String) {
        synchronized(writeLock) {
            val remaining = _sessions.updateAndGet { list -> list.filterNot { it.id == id } }
            detailStore.delete(id)
            persistIndex(remaining)
        }
    }

    fun clearAll() {
        synchronized(writeLock) {
            _sessions.updateAndGet { emptyList() }
            detailStore.clearAll()
            indexStore.remove(INDEX_KEY)
        }
    }

    fun filter(
        throwType: String? = null,
        bagDiscId: String? = null,
        flightCurve: String? = null,
    ): List<ThrowSessionSummary> = filterOf(_sessions.value, throwType, bagDiscId, flightCurve)

    fun trend(throwType: String, n: Int = 10): List<ThrowSessionSummary> =
        trendOf(_sessions.value, throwType, n)

    private fun persistIndex(items: List<ThrowSessionSummary>) {
        indexStore.putStringList(INDEX_KEY, items.map { it.toJson().toString() })
    }

    private fun loadIndex(): List<ThrowSessionSummary> {
        val stored = indexStore.getStringList(INDEX_KEY) ?: return emptyList()
        return stored.mapNotNull { entry ->
            runCatching {
                ThrowSessionSummary.fromJson(json.parseToJsonElement(entry).jsonObject)
            }.getOrNull()
        }
    }

    companion object {
        const val INDEX_KEY = "throw_session_index"
        const val LEGACY_MIGRATED_KEY = "throw_session_legacy_migrated"
        const val MAX_SESSIONS = 200

        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        fun filterOf(
            sessions: List<ThrowSessionSummary>,
            throwType: String? = null,
            bagDiscId: String? = null,
            flightCurve: String? = null,
        ): List<ThrowSessionSummary> = sessions.filter { item ->
            (throwType == null || item.throwType == throwType) &&
                (bagDiscId == null || item.disc?.bagDiscId == bagDiscId) &&
                (flightCurve == null || item.flightSummary?.flightCurve == flightCurve)
        }

        fun trendOf(
            sessions: List<ThrowSessionSummary>,
            throwType: String,
            n: Int = 10,
        ): List<ThrowSessionSummary> {
            if (n <= 0) return emptyList()
            return sessions.filter { it.throwType == throwType && it.formScore != null }.take(n).reversed()
        }
    }
}
