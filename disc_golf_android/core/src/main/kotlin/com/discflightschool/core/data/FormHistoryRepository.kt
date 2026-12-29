package com.discflightschool.core.data

import com.discflightschool.core.model.FormSessionRecord
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** Saved form analysis sessions, newest first. */
class FormHistoryRepository(
    private val store: KeyValueStore,
    autoLoad: Boolean = true,
) {

    private val writeLock = Any()

    private val _sessions = MutableStateFlow<List<FormSessionRecord>>(emptyList())
    val sessions: StateFlow<List<FormSessionRecord>> = _sessions.asStateFlow()

    init {
        if (autoLoad) reload()
    }

    /** Reload saved sessions from the underlying store. */
    fun reload() {
        synchronized(writeLock) {
            _sessions.value = load()
        }
    }

    /**
     * Save a session record. If a session with the same [FormSessionRecord.id]
     * already exists it is replaced in place; otherwise the record is prepended
     * and the list is capped at [MAX_RECORDS].
     */
    fun upsertSession(record: FormSessionRecord) {
        synchronized(writeLock) {
            val updated = _sessions.updateAndGet { current ->
                val index = current.indexOfFirst { it.id == record.id }
                if (index >= 0) {
                    current.toMutableList().apply { set(index, record) }
                } else {
                    (listOf(record) + current).take(MAX_RECORDS)
                }
            }
            persist(updated)
        }
    }

    fun saveSession(record: FormSessionRecord) = upsertSession(record)

    /**
     * Atomically transform an existing session by [id] in place and persist if
     * found. Returns false when no session has that [id].
     */
    fun updateSession(
        id: String,
        transform: (FormSessionRecord) -> FormSessionRecord,
    ): Boolean = synchronized(writeLock) {
        var found = false
        val updated = _sessions.updateAndGet { current ->
            found = false
            current.map { record ->
                if (record.id == id) {
                    found = true
                    transform(record)
                } else {
                    record
                }
            }
        }
        if (found) persist(updated)
        found
    }

    /**
     * Record, change, or clear (with null) the distance the player reported
     * for a saved session. Returns false when no session has that [id].
     *
     * A distance that isn't a positive, finite number is stored as null.
     */
    fun setDistance(id: String, distanceFeet: Double?): Boolean {
        val clean = distanceFeet?.takeIf { it.isFinite() && it > 0.0 }
        return updateSession(id) { it.copy(distanceFeet = clean) }
    }

    fun clearHistory() {
        synchronized(writeLock) {
            _sessions.updateAndGet { emptyList() }
            store.remove(KEY)
        }
    }

    /**
     * The last [n] scored sessions for a throw type, oldest first, for trend charting.
     */
    fun trend(throwType: String, n: Int = 10): List<FormSessionRecord> =
        trendOf(_sessions.value, throwType, n)

    private fun persist(records: List<FormSessionRecord>) {
        store.putStringList(KEY, records.map { it.toJson().toString() })
    }

    private fun load(): List<FormSessionRecord> {
        val stored = store.getStringList(KEY) ?: return emptyList()
        return stored.mapNotNull { entry ->
            runCatching {
                FormSessionRecord.fromJson(json.parseToJsonElement(entry).jsonObject)
            }.getOrNull()
        }
    }

    companion object {
        const val KEY = "form_session_history"
        const val MAX_RECORDS = 50
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        /**
         * Pure helper returning the last [n] scored sessions (`score != null`)
         * for [throwType], ordered oldest first for trend charting.
         */
        fun trendOf(
            sessions: List<FormSessionRecord>,
            throwType: String,
            n: Int = 10,
        ): List<FormSessionRecord> {
            if (n <= 0) return emptyList()
            return sessions.filter { it.throwType == throwType && it.score != null }.take(n).reversed()
        }
    }
}
