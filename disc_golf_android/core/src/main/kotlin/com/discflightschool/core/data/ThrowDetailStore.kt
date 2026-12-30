package com.discflightschool.core.data

import com.discflightschool.core.model.ThrowSessionDetail

/**
 * Lazy per-throw storage for heavy [ThrowSessionDetail] payloads (pose frames,
 * phase marks, and flight trajectories).
 *
 * Kept separate from [KeyValueStore] so `SharedPreferences` never balloons with
 * megabytes of frame data and startup stays fast.
 */
interface ThrowDetailStore {
    fun save(detail: ThrowSessionDetail)
    fun load(id: String): ThrowSessionDetail?
    fun delete(id: String)
    fun clearAll()
}

/** Pure-JVM in-memory [ThrowDetailStore] for unit tests. */
class InMemoryThrowDetailStore : ThrowDetailStore {
    private val map = LinkedHashMap<String, ThrowSessionDetail>()

    override fun save(detail: ThrowSessionDetail) {
        synchronized(map) { map[detail.id] = detail }
    }

    override fun load(id: String): ThrowSessionDetail? = synchronized(map) { map[id] }

    override fun delete(id: String) {
        synchronized(map) { map.remove(id) }
    }

    override fun clearAll() {
        synchronized(map) { map.clear() }
    }

    fun size(): Int = synchronized(map) { map.size }
}
