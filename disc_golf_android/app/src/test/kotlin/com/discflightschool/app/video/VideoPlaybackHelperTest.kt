package com.discflightschool.app.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** Pure-JVM verification of video aspect ratio helper and PlaybackState defaults. */
class VideoPlaybackHelperTest {

    @Test
    fun `videoSizeAspectRatio computes landscape, portrait, and anamorphic ratios accurately`() {
        assertEquals(16f / 9f, videoSizeAspectRatio(1920, 1080, 1f)!!, 1e-4f)
        assertEquals(9f / 16f, videoSizeAspectRatio(1080, 1920, 1f)!!, 1e-4f)
        // Anamorphic pixel ratio 1.5x stretches 720x480 to 1080x480 (2.25)
        assertEquals(2.25f, videoSizeAspectRatio(720, 480, 1.5f)!!, 1e-4f)
    }

    @Test
    fun `videoSizeAspectRatio returns null for zero, negative, or non-finite inputs`() {
        assertNull(videoSizeAspectRatio(0, 1080, 1f))
        assertNull(videoSizeAspectRatio(1920, 0, 1f))
        assertNull(videoSizeAspectRatio(-100, 1080, 1f))
        assertNull(videoSizeAspectRatio(1920, 1080, 0f))
        assertNull(videoSizeAspectRatio(1920, 1080, -1f))
        assertNull(videoSizeAspectRatio(1920, 1080, Float.NaN))
        assertNull(videoSizeAspectRatio(1920, 1080, Float.POSITIVE_INFINITY))
    }

    @Test
    fun `PlaybackState defaults to idle with no error`() {
        val state = PlaybackState()
        assertEquals(0L, state.positionMs)
        assertEquals(0L, state.durationMs)
        assertFalse(state.isPlaying)
        assertFalse(state.isReady)
        assertNull(state.errorMessage)
    }
}
