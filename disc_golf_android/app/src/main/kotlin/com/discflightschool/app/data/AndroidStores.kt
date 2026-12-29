package com.discflightschool.app.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import android.util.Log
import androidx.core.content.edit
import com.discflightschool.core.data.FlutterPreferences
import com.discflightschool.core.data.KeyValueStore
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.ObjectInputStream
import java.io.ObjectStreamClass
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** [KeyValueStore] backed by `SharedPreferences`. */
class SharedPreferencesStore(private val prefs: SharedPreferences) : KeyValueStore {

    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String) {
        prefs.edit { putString(key, value) }
    }

    /**
     * Stored as a JSON array rather than a `StringSet`: a set has no order,
     * and every history list here is ordered newest-first. Falls back to the
     * legacy ASCII record-separator format so upgrades keep existing history.
     */
    override fun getStringList(key: String): List<String>? {
        val raw = prefs.getString(listKey(key), null) ?: return null
        if (raw.isEmpty()) return emptyList()
        return runCatching {
            storeJson.decodeFromString(stringListSerializer, raw)
        }.getOrElse {
            raw.split(LEGACY_LIST_SEPARATOR)
        }
    }

    override fun putStringList(key: String, value: List<String>) {
        prefs.edit { putString(listKey(key), storeJson.encodeToString(stringListSerializer, value)) }
    }

    override fun getBoolean(key: String): Boolean? =
        if (prefs.contains(key)) prefs.getBoolean(key, false) else null

    override fun putBoolean(key: String, value: Boolean) {
        prefs.edit { putBoolean(key, value) }
    }

    override fun getDouble(key: String): Double? =
        if (prefs.contains(key)) {
            java.lang.Double.longBitsToDouble(prefs.getLong(key, 0L))
        } else {
            null
        }

    override fun putDouble(key: String, value: Double) {
        prefs.edit { putLong(key, java.lang.Double.doubleToRawLongBits(value)) }
    }

    override fun remove(key: String) {
        prefs.edit { remove(key).remove(listKey(key)) }
    }

    private fun listKey(key: String) = "$key.list"

    private companion object {
        const val LEGACY_LIST_SEPARATOR = "\u001E"
        val storeJson = Json
        val stringListSerializer = ListSerializer(String.serializer())
    }
}

/**
 * Carry an earlier Flutter install's preferences into [store], once.
 *
 * Runs before any repository reads the store, because the first read is what
 * decides whether onboarding is shown and what history exists. The marker is
 * written even when the legacy file is empty, so a fresh install pays the cost
 * exactly once rather than on every launch.
 */
fun migrateFlutterPreferences(context: Context, store: KeyValueStore) {
    if (store.getBoolean(FLUTTER_MIGRATION_KEY) == true) return

    runCatching {
        val legacy = context.getSharedPreferences(
            FlutterPreferences.FILE_NAME,
            Context.MODE_PRIVATE,
        )
        val entries = legacy.all
        if (entries.isNotEmpty()) {
            val copied = FlutterPreferences.migrate(
                legacy = entries,
                into = store,
                platformListDecoder = ::decodeSerializedStringList,
            )
            Log.i(STORE_TAG, "Carried $copied preferences over from the Flutter install")
        }
    }.onFailure { error ->
        Log.w(STORE_TAG, "Could not read the Flutter preferences file", error)
    }

    store.putBoolean(FLUTTER_MIGRATION_KEY, true)
}

/**
 * Decode the older base64 list form, which is a serialized `ArrayList<String>`.
 *
 * Deserialization is restricted to the two classes that form can legitimately
 * contain. The file is the app's own, but a decoder that will instantiate
 * whatever it is handed is not worth keeping around for a legacy format.
 */
private fun decodeSerializedStringList(encoded: String): List<String>? {
    if (encoded.length > MAX_LEGACY_LIST_BASE64_CHARS) return null
    return runCatching {
        val bytes = Base64.decode(encoded, Base64.DEFAULT)
        if (bytes.size > MAX_LEGACY_LIST_BYTES) return@runCatching null
        StringListObjectInputStream(ByteArrayInputStream(bytes)).use { stream ->
            (stream.readObject() as? List<*>)?.filterIsInstance<String>()
        }
    }.getOrNull()
}

private const val MAX_LEGACY_LIST_BASE64_CHARS = 2 * 1024 * 1024
private const val MAX_LEGACY_LIST_BYTES = 1536 * 1024

private class StringListObjectInputStream(source: InputStream) : ObjectInputStream(source) {
    override fun resolveClass(description: ObjectStreamClass): Class<*> =
        when (description.name) {
            ArrayList::class.java.name -> ArrayList::class.java
            String::class.java.name -> String::class.java
            else -> throw java.io.InvalidClassException(
                description.name,
                "Not part of a stored string list",
            )
        }
}

private const val FLUTTER_MIGRATION_KEY = "flutter_preferences_migrated"
private const val STORE_TAG = "AndroidStores"
