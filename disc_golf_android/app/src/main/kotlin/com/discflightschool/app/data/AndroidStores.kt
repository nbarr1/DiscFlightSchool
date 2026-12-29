package com.discflightschool.app.data

import android.content.SharedPreferences
import androidx.core.content.edit
import com.discflightschool.core.data.KeyValueStore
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
     * and every history list here is ordered newest-first.
     */
    override fun getStringList(key: String): List<String>? {
        val raw = prefs.getString(listKey(key), null) ?: return null
        if (raw.isEmpty()) return emptyList()
        return runCatching {
            storeJson.decodeFromString(stringListSerializer, raw)
        }.getOrNull()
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
        val storeJson = Json
        val stringListSerializer = ListSerializer(String.serializer())
    }
}
