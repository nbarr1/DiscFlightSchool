package com.discflightschool.core.data

import com.discflightschool.core.model.RouletteResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** Disc Roulette spins, newest first, capped at [MAX_ENTRIES]. */
class RouletteHistoryRepository(
    private val store: KeyValueStore,
    autoLoad: Boolean = true,
) {

    private val writeLock = Any()

    private val _history = MutableStateFlow<List<RouletteResult>>(emptyList())
    val history: StateFlow<List<RouletteResult>> = _history.asStateFlow()

    init {
        if (autoLoad) reload()
    }

    /** Reload saved roulette spins from the underlying store. */
    fun reload() {
        synchronized(writeLock) {
            _history.value = load()
        }
    }

    fun addResult(result: RouletteResult) {
        synchronized(writeLock) {
            val updated = _history.updateAndGet { current ->
                (listOf(result) + current).take(MAX_ENTRIES)
            }
            persist(updated)
        }
    }

    fun clearHistory() {
        synchronized(writeLock) {
            val updated = _history.updateAndGet { emptyList() }
            persist(updated)
        }
    }

    private fun persist(entries: List<RouletteResult>) {
        store.putString(KEY, JsonArray(entries.map { it.toJson() }).toString())
    }

    private fun load(): List<RouletteResult> {
        val raw = store.getString(KEY) ?: return emptyList()
        val array = runCatching { json.parseToJsonElement(raw).jsonArray }.getOrNull()
            ?: return emptyList()
        return array.mapNotNull { element ->
            runCatching { RouletteResult.fromJson(element.jsonObject) }.getOrNull()
        }
    }

    companion object {
        const val KEY = "roulette_spin_history"
        const val MAX_ENTRIES = 200
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    }
}
