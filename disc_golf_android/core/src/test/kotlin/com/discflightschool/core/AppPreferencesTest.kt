package com.discflightschool.core

import com.discflightschool.core.data.AppPreferences
import com.discflightschool.core.data.InMemoryKeyValueStore
import com.discflightschool.core.model.ThrowTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppPreferencesTest {

    @Test
    fun `fresh preferences expose expected defaults`() {
        val prefs = AppPreferences(InMemoryKeyValueStore())

        assertFalse(prefs.onboardingComplete)
        assertFalse(prefs.isLeftHanded)
        assertEquals(ThrowTypes.BACKHAND, prefs.preferredThrowType)
        assertFalse(prefs.rouletteUseBag)
    }

    @Test
    fun `updates persist across instances sharing the same KeyValueStore`() {
        val store = InMemoryKeyValueStore()
        val writer = AppPreferences(store)

        writer.onboardingComplete = true
        writer.isLeftHanded = true
        writer.preferredThrowType = ThrowTypes.FOREHAND
        writer.rouletteUseBag = true

        val reader = AppPreferences(store)
        assertTrue(reader.onboardingComplete)
        assertTrue(reader.isLeftHanded)
        assertEquals(ThrowTypes.FOREHAND, reader.preferredThrowType)
        assertTrue(reader.rouletteUseBag)

        assertEquals(true, store.getBoolean(AppPreferences.ONBOARDING_COMPLETE))
        assertEquals(true, store.getBoolean(AppPreferences.LEFT_HANDED))
        assertEquals(ThrowTypes.FOREHAND, store.getString(AppPreferences.THROW_TYPE))
        assertEquals(true, store.getBoolean(AppPreferences.ROULETTE_USE_BAG))
    }
}
