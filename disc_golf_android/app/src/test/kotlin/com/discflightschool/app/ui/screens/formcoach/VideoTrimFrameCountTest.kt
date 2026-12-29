package com.discflightschool.app.ui.screens.formcoach

import org.junit.Assert.assertEquals
import org.junit.Test

/** Pure-JVM verification of video trim frame counts, 15-second span clamping, and video size formatting. */
class VideoTrimFrameCountTest {

    @Test
    fun `frameCountFor handles zero, inverted, ceiling, and 300-frame cap`() {
        assertEquals(1, frameCountFor(startMs = 1_000, endMs = 1_000))
        assertEquals(1, frameCountFor(startMs = 2_000, endMs = 1_000))
        assertEquals(1, frameCountFor(startMs = 0, endMs = 50))
        assertEquals(2, frameCountFor(startMs = 0, endMs = 51))
        assertEquals(10, frameCountFor(startMs = 0, endMs = 500))
        assertEquals(120, frameCountFor(startMs = 0, endMs = 6_000))
        assertEquals(300, frameCountFor(startMs = 0, endMs = 15_000))
        assertEquals(300, frameCountFor(startMs = 0, endMs = 30_000))
    }

    @Test
    fun `clampTrimRange leaves selections within 15 seconds untouched`() {
        val result = clampTrimRange(
            previous = 1_000f..6_000f,
            candidate = 1_000f..16_000f,
            durationMs = 30_000f,
        )
        assertEquals(1_000f, result.start, 1e-4f)
        assertEquals(16_000f, result.endInclusive, 1e-4f)
    }

    @Test
    fun `clampTrimRange slides start forward when end handle exceeds 15 second cap`() {
        val result = clampTrimRange(
            previous = 0f..10_000f,
            candidate = 0f..22_000f,
            durationMs = 30_000f,
        )
        assertEquals(7_000f, result.start, 1e-4f)
        assertEquals(22_000f, result.endInclusive, 1e-4f)
        assertEquals(MAX_RANGE_MS.toFloat(), result.endInclusive - result.start, 1e-4f)
    }

    @Test
    fun `clampTrimRange slides end backward when start handle exceeds 15 second cap`() {
        val result = clampTrimRange(
            previous = 15_000f..25_000f,
            candidate = 2_000f..25_000f,
            durationMs = 30_000f,
        )
        assertEquals(2_000f, result.start, 1e-4f)
        assertEquals(17_000f, result.endInclusive, 1e-4f)
        assertEquals(MAX_RANGE_MS.toFloat(), result.endInclusive - result.start, 1e-4f)
    }

    @Test
    fun `formatVideoSize formats zero, kilobytes, and megabytes cleanly`() {
        assertEquals("0 KB", formatVideoSize(0L))
        assertEquals("1 KB", formatVideoSize(512L))
        assertEquals("500 KB", formatVideoSize(500L * 1024L))
        assertEquals("1.0 MB", formatVideoSize(1024L * 1024L))
        assertEquals("12.5 MB", formatVideoSize((12.5 * 1024 * 1024).toLong()))
    }
}
