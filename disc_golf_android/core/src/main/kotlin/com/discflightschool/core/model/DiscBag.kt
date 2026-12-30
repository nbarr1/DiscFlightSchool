package com.discflightschool.core.model

import com.discflightschool.core.util.DateTimes
import java.math.BigDecimal
import java.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/** Standard disc categories and flight-number formatting helpers. */
object DiscCategories {
    const val PUTTER = "Putter"
    const val APPROACH = "Approach"
    const val MIDRANGE = "Midrange"
    const val FAIRWAY_DRIVER = "Fairway Driver"
    const val DISTANCE_DRIVER = "Distance Driver"

    val ALL: List<String> = listOf(
        PUTTER,
        APPROACH,
        MIDRANGE,
        FAIRWAY_DRIVER,
        DISTANCE_DRIVER,
    )

    fun fromSpeed(speed: Double): String = when {
        speed <= 3.0 -> PUTTER
        speed <= 4.0 -> APPROACH
        speed <= 5.5 -> MIDRANGE
        speed <= 9.5 -> FAIRWAY_DRIVER
        else -> DISTANCE_DRIVER
    }

    /** Formats e.g. `12.0` -> `"12"`, `-1.5` -> `"-1.5"`, `-0.0` -> `"0"`. */
    fun formatNumber(value: Double): String {
        if (!value.isFinite()) return "0"
        val normalized = if (value == 0.0) 0.0 else value
        return BigDecimal.valueOf(normalized).stripTrailingZeros().toPlainString()
    }

    fun formatFlightNumbers(speed: Double, glide: Double, turn: Double, fade: Double): String =
        "${formatNumber(speed)} | ${formatNumber(glide)} | ${formatNumber(turn)} | ${formatNumber(fade)}"

    /** Coarse stability classification from turn + fade. */
    fun stabilityLabel(turn: Double, fade: Double): String {
        val net = turn + fade
        return when {
            net >= 2.0 -> "Overstable"
            net <= -0.5 -> "Understable"
            else -> "Neutral"
        }
    }
}

/**
 * One read-only reference mold bundled in `assets/data/disc_catalog.json`.
 *
 * Pure factual specs (brand, mold, category, four-number flight ratings) so
 * players can add discs to their personal bag completely offline in one tap.
 */
@Serializable
data class CatalogDisc(
    val id: String,
    val brand: String,
    val mold: String,
    val category: String,
    val speed: Double,
    val glide: Double,
    val turn: Double,
    val fade: Double,
) {
    val displayName: String get() = "$brand $mold"
    val flightNumbersLabel: String get() = DiscCategories.formatFlightNumbers(speed, glide, turn, fade)
    val stabilityLabel: String get() = DiscCategories.stabilityLabel(turn, fade)
}

/** Top-level schema for `assets/data/disc_catalog.json`. */
@Serializable
data class DiscCatalog(
    val version: Int = 1,
    val discs: List<CatalogDisc> = emptyList(),
) {
    /** Distinct manufacturer names sorted alphabetically. */
    val brands: List<String> by lazy {
        discs.map { it.brand }.distinct().sortedBy { it.lowercase() }
    }

    /**
     * Offline search across brand, mold, category, and flight numbers.
     *
     * Every space-separated query token must match somewhere in the disc's
     * brand, mold, or category. Exact mold prefix matches rank first.
     */
    fun search(
        query: String = "",
        category: String? = null,
        brand: String? = null,
    ): List<CatalogDisc> {
        val tokens = query.trim().lowercase().split(WHITESPACE).filter { it.isNotEmpty() }
        val filtered = discs.filter { disc ->
            if (category != null && disc.category != category) return@filter false
            if (brand != null && disc.brand != brand) return@filter false
            if (tokens.isEmpty()) return@filter true
            val haystack = "${disc.brand} ${disc.mold} ${disc.category}".lowercase()
            tokens.all { it in haystack }
        }
        if (tokens.isEmpty()) return filtered
        val joined = tokens.joinToString(" ")
        return filtered.sortedWith(
            compareByDescending<CatalogDisc> { it.mold.lowercase() == joined }
                .thenByDescending { it.mold.lowercase().startsWith(joined) }
                .thenByDescending { it.displayName.lowercase().startsWith(joined) }
                .thenBy { it.speed }
                .thenBy { it.brand.lowercase() }
                .thenBy { it.mold.lowercase() },
        )
    }

    private companion object {
        val WHITESPACE = Regex("\\s+")
    }
}

/**
 * Immutable snapshot of the disc thrown in a saved throw session.
 *
 * Stored by value on [ThrowSessionSummary] so editing, retiring, or deleting
 * a disc from the user's bag never corrupts historical throw records.
 */
data class DiscSnapshot(
    val bagDiscId: String? = null,
    val brand: String,
    val mold: String,
    val category: String,
    val speed: Double,
    val glide: Double,
    val turn: Double,
    val fade: Double,
    val plastic: String? = null,
    val weightGrams: Int? = null,
) {
    val displayName: String
        get() = listOfNotNull(brand.takeIf { it.isNotBlank() }, mold.takeIf { it.isNotBlank() })
            .joinToString(" ")
            .ifBlank { "Custom disc" }

    val labelWithPlastic: String
        get() = buildString {
            append(displayName)
            plastic?.takeIf { it.isNotBlank() }?.let { append(" ($it)") }
        }

    val flightNumbersLabel: String get() = DiscCategories.formatFlightNumbers(speed, glide, turn, fade)
    val stabilityLabel: String get() = DiscCategories.stabilityLabel(turn, fade)

    fun toJson(): JsonObject = buildJsonObject {
        put("bagDiscId", bagDiscId?.let(::JsonPrimitive) ?: JsonNull)
        put("brand", JsonPrimitive(brand))
        put("mold", JsonPrimitive(mold))
        put("category", JsonPrimitive(category))
        put("speed", JsonPrimitive(speed))
        put("glide", JsonPrimitive(glide))
        put("turn", JsonPrimitive(turn))
        put("fade", JsonPrimitive(fade))
        put("plastic", plastic?.let(::JsonPrimitive) ?: JsonNull)
        put("weightGrams", weightGrams?.let(::JsonPrimitive) ?: JsonNull)
    }

    companion object {
        fun fromJson(json: JsonObject): DiscSnapshot {
            val speed = json["speed"]?.jsonPrimitive?.doubleOrNull?.takeIf { it.isFinite() } ?: 5.0
            return DiscSnapshot(
                bagDiscId = json["bagDiscId"]?.asNonBlankStringOrNull(),
                brand = json["brand"]?.asNonBlankStringOrNull() ?: "",
                mold = json["mold"]?.asNonBlankStringOrNull() ?: "Disc",
                category = json["category"]?.asNonBlankStringOrNull() ?: DiscCategories.fromSpeed(speed),
                speed = speed,
                glide = json["glide"]?.jsonPrimitive?.doubleOrNull?.takeIf { it.isFinite() } ?: 4.0,
                turn = json["turn"]?.jsonPrimitive?.doubleOrNull?.takeIf { it.isFinite() } ?: 0.0,
                fade = json["fade"]?.jsonPrimitive?.doubleOrNull?.takeIf { it.isFinite() } ?: 1.0,
                plastic = json["plastic"]?.asNonBlankStringOrNull(),
                weightGrams = json["weightGrams"]?.jsonPrimitive?.intOrNull?.takeIf { it in 100..200 },
            )
        }
    }
}

/** One disc owned by the user in their personal bag or shelf. */
data class BagDisc(
    val id: String,
    val catalogId: String? = null,
    val brand: String,
    val mold: String,
    val category: String,
    val speed: Double,
    val glide: Double,
    val turn: Double,
    val fade: Double,
    val plastic: String? = null,
    val weightGrams: Int? = null,
    val color: String? = null,
    val notes: String? = null,
    /** True when the disc is currently carried in the player's active bag. */
    val inBag: Boolean = true,
    val addedAt: Instant = Instant.now(),
) {
    val displayName: String
        get() = listOfNotNull(brand.takeIf { it.isNotBlank() }, mold.takeIf { it.isNotBlank() })
            .joinToString(" ")
            .ifBlank { "Custom disc" }

    val labelWithPlastic: String
        get() = buildString {
            append(displayName)
            plastic?.takeIf { it.isNotBlank() }?.let { append(" ($it)") }
        }

    val flightNumbersLabel: String get() = DiscCategories.formatFlightNumbers(speed, glide, turn, fade)
    val stabilityLabel: String get() = DiscCategories.stabilityLabel(turn, fade)

    fun toSnapshot(): DiscSnapshot = DiscSnapshot(
        bagDiscId = id,
        brand = brand,
        mold = mold,
        category = category,
        speed = speed,
        glide = glide,
        turn = turn,
        fade = fade,
        plastic = plastic,
        weightGrams = weightGrams,
    )

    fun toJson(): JsonObject = buildJsonObject {
        put("id", JsonPrimitive(id))
        put("catalogId", catalogId?.let(::JsonPrimitive) ?: JsonNull)
        put("brand", JsonPrimitive(brand))
        put("mold", JsonPrimitive(mold))
        put("category", JsonPrimitive(category))
        put("speed", JsonPrimitive(speed))
        put("glide", JsonPrimitive(glide))
        put("turn", JsonPrimitive(turn))
        put("fade", JsonPrimitive(fade))
        put("plastic", plastic?.let(::JsonPrimitive) ?: JsonNull)
        put("weightGrams", weightGrams?.let(::JsonPrimitive) ?: JsonNull)
        put("color", color?.let(::JsonPrimitive) ?: JsonNull)
        put("notes", notes?.let(::JsonPrimitive) ?: JsonNull)
        put("inBag", JsonPrimitive(inBag))
        put("addedAt", JsonPrimitive(DateTimes.format(addedAt)))
    }

    companion object {
        fun fromJson(json: JsonObject): BagDisc {
            val speed = json["speed"]?.jsonPrimitive?.doubleOrNull?.takeIf { it.isFinite() } ?: 5.0
            return BagDisc(
                id = json.getValue("id").jsonPrimitive.content,
                catalogId = json["catalogId"]?.asNonBlankStringOrNull(),
                brand = json["brand"]?.asNonBlankStringOrNull() ?: "",
                mold = json.getValue("mold").jsonPrimitive.content,
                category = json["category"]?.asNonBlankStringOrNull() ?: DiscCategories.fromSpeed(speed),
                speed = speed,
                glide = json["glide"]?.jsonPrimitive?.doubleOrNull?.takeIf { it.isFinite() } ?: 4.0,
                turn = json["turn"]?.jsonPrimitive?.doubleOrNull?.takeIf { it.isFinite() } ?: 0.0,
                fade = json["fade"]?.jsonPrimitive?.doubleOrNull?.takeIf { it.isFinite() } ?: 1.0,
                plastic = json["plastic"]?.asNonBlankStringOrNull(),
                weightGrams = json["weightGrams"]?.jsonPrimitive?.intOrNull?.takeIf { it in 100..200 },
                color = json["color"]?.asNonBlankStringOrNull(),
                notes = json["notes"]?.asNonBlankStringOrNull(),
                inBag = json["inBag"]?.jsonPrimitive?.booleanOrNull ?: true,
                addedAt = json["addedAt"]?.asNonBlankStringOrNull()
                    ?.let { runCatching { DateTimes.parse(it) }.getOrNull() }
                    ?: Instant.EPOCH,
            )
        }
    }
}

private fun kotlinx.serialization.json.JsonElement.asNonBlankStringOrNull(): String? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull || !primitive.isString) return null
    return primitive.content.trim().takeIf { it.isNotEmpty() }
}
