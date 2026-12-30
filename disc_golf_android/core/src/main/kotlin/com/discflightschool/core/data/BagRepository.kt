package com.discflightschool.core.data

import com.discflightschool.core.model.BagDisc
import com.discflightschool.core.model.CatalogDisc
import com.discflightschool.core.model.DiscCategories
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/**
 * Offline persistence for the player's personal disc bag and shelf.
 *
 * Keeps a compact list of user-owned discs (typically 10-50 entries) in
 * [KeyValueStore], sorted active-bag first and then by speed/mold.
 */
class BagRepository(
    private val store: KeyValueStore,
    autoLoad: Boolean = true,
) {
    private val writeLock = Any()

    private val _discs = MutableStateFlow<List<BagDisc>>(emptyList())
    val discs: StateFlow<List<BagDisc>> = _discs.asStateFlow()

    val activeBag: List<BagDisc>
        get() = _discs.value.filter { it.inBag }

    init {
        if (autoLoad) reload()
    }

    fun reload() {
        synchronized(writeLock) {
            _discs.value = sortDiscs(load())
        }
    }

    fun addFromCatalog(
        catalogDisc: CatalogDisc,
        plastic: String? = null,
        weightGrams: Int? = null,
        color: String? = null,
        notes: String? = null,
        inBag: Boolean = true,
        now: Instant = Instant.now(),
        id: String = UUID.randomUUID().toString(),
    ): BagDisc {
        val disc = BagDisc(
            id = id,
            catalogId = catalogDisc.id,
            brand = catalogDisc.brand,
            mold = catalogDisc.mold,
            category = catalogDisc.category,
            speed = catalogDisc.speed,
            glide = catalogDisc.glide,
            turn = catalogDisc.turn,
            fade = catalogDisc.fade,
            plastic = plastic?.trim()?.takeIf { it.isNotEmpty() },
            weightGrams = weightGrams?.takeIf { it in MIN_WEIGHT_GRAMS..MAX_WEIGHT_GRAMS },
            color = color?.trim()?.takeIf { it.isNotEmpty() },
            notes = notes?.trim()?.takeIf { it.isNotEmpty() },
            inBag = inBag,
            addedAt = now,
        )
        upsertDisc(disc)
        return disc
    }

    fun addCustom(
        brand: String,
        mold: String,
        category: String? = null,
        speed: Double,
        glide: Double,
        turn: Double,
        fade: Double,
        plastic: String? = null,
        weightGrams: Int? = null,
        color: String? = null,
        notes: String? = null,
        inBag: Boolean = true,
        now: Instant = Instant.now(),
        id: String = UUID.randomUUID().toString(),
    ): BagDisc {
        val cleanSpeed = speed.coerceIn(1.0, 15.0)
        val disc = BagDisc(
            id = id,
            catalogId = null,
            brand = brand.trim(),
            mold = mold.trim().ifEmpty { "Custom disc" },
            category = category?.takeIf { it in DiscCategories.ALL } ?: DiscCategories.fromSpeed(cleanSpeed),
            speed = cleanSpeed,
            glide = glide.coerceIn(1.0, 7.0),
            turn = turn.coerceIn(-5.0, 2.0),
            fade = fade.coerceIn(0.0, 6.0),
            plastic = plastic?.trim()?.takeIf { it.isNotEmpty() },
            weightGrams = weightGrams?.takeIf { it in MIN_WEIGHT_GRAMS..MAX_WEIGHT_GRAMS },
            color = color?.trim()?.takeIf { it.isNotEmpty() },
            notes = notes?.trim()?.takeIf { it.isNotEmpty() },
            inBag = inBag,
            addedAt = now,
        )
        upsertDisc(disc)
        return disc
    }

    fun upsertDisc(disc: BagDisc) {
        synchronized(writeLock) {
            val updated = _discs.updateAndGet { current ->
                val index = current.indexOfFirst { it.id == disc.id }
                val next = if (index >= 0) {
                    current.toMutableList().apply { set(index, disc) }
                } else {
                    current + disc
                }
                sortDiscs(next)
            }
            persist(updated)
        }
    }

    fun setInBag(id: String, inBag: Boolean): Boolean = synchronized(writeLock) {
        var found = false
        val updated = _discs.updateAndGet { current ->
            found = false
            sortDiscs(
                current.map { disc ->
                    if (disc.id == id) {
                        found = true
                        disc.copy(inBag = inBag)
                    } else {
                        disc
                    }
                },
            )
        }
        if (found) persist(updated)
        found
    }

    fun deleteDisc(id: String) {
        synchronized(writeLock) {
            val remaining = _discs.updateAndGet { list -> list.filterNot { it.id == id } }
            persist(remaining)
        }
    }

    fun clearBag() {
        synchronized(writeLock) {
            _discs.updateAndGet { emptyList() }
            store.remove(KEY)
        }
    }

    fun discById(id: String): BagDisc? = _discs.value.firstOrNull { it.id == id }

    /**
     * Disc names from the player's active bag suitable for Disc Roulette.
     *
     * Returns an empty list when the bag has no matching active discs so the
     * caller can fall back cleanly to generic [com.discflightschool.core.model.DiscLists].
     */
    fun rouletteDiscNames(isPutting: Boolean, scoringRound: Boolean = false): List<String> {
        val active = activeBag
        if (active.isEmpty()) return emptyList()
        val matching = when {
            isPutting -> active.filter {
                it.category == DiscCategories.PUTTER || it.speed <= 3.0
            }
            scoringRound -> active.filter {
                it.category in SCORING_ROUND_CATEGORIES || it.speed <= 5.5
            }
            else -> active
        }
        return matching.map { it.labelWithPlastic }.distinct()
    }

    private fun persist(items: List<BagDisc>) {
        store.putStringList(KEY, items.map { it.toJson().toString() })
    }

    private fun load(): List<BagDisc> {
        val stored = store.getStringList(KEY) ?: return emptyList()
        return stored.mapNotNull { entry ->
            runCatching {
                BagDisc.fromJson(json.parseToJsonElement(entry).jsonObject)
            }.getOrNull()
        }
    }

    companion object {
        const val KEY = "personal_bag"
        const val MIN_WEIGHT_GRAMS = 100
        const val MAX_WEIGHT_GRAMS = 200

        private val SCORING_ROUND_CATEGORIES = setOf(
            DiscCategories.PUTTER,
            DiscCategories.APPROACH,
            DiscCategories.MIDRANGE,
        )

        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        private fun sortDiscs(discs: List<BagDisc>): List<BagDisc> = discs.sortedWith(
            compareByDescending<BagDisc> { it.inBag }
                .thenBy { it.speed }
                .thenBy { it.brand.lowercase() }
                .thenBy { it.mold.lowercase() },
        )
    }
}
