package org.dancesonic.player.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PreludeMathTest {
    @Test
    fun `a tap maps to a whole number of seconds from the start`() {
        assertEquals(15, preludeSecondsAt(positionPx = 150f, width = 1_000f, durationMs = 100_000L))
        // Rounding is down: a tap inside the sixteenth second is still a prelude of fifteen seconds.
        assertEquals(15, preludeSecondsAt(positionPx = 159f, width = 1_000f, durationMs = 100_000L))
    }

    @Test
    fun `a tap at the end never makes a prelude as long as the track`() {
        assertEquals(239, preludeSecondsAt(positionPx = 1_000f, width = 1_000f, durationMs = 240_000L))
        assertEquals(1, preludeSecondsAt(positionPx = 0f, width = 1_000f, durationMs = 240_000L))
    }

    @Test
    fun `a long track is capped at the server maximum`() {
        assertEquals(600, preludeSecondsAt(positionPx = 1_000f, width = 1_000f, durationMs = 3_600_000L))
    }

    @Test
    fun `an unknown width or a track too short for a prelude has no marker`() {
        assertNull(preludeSecondsAt(positionPx = 100f, width = 0f, durationMs = 100_000L))
        assertNull(preludeSecondsAt(positionPx = 100f, width = 1_000f, durationMs = 1_000L))
    }

    @Test
    fun `a mark at the playing position takes the whole seconds played`() {
        assertEquals(15, preludeSecondsAtPosition(positionMs = 15_900L, durationMs = 240_000L))
        assertEquals(1, preludeSecondsAtPosition(positionMs = 1_000L, durationMs = 240_000L))
    }

    @Test
    fun `no mark before the first second, past the server maximum, or at the very end`() {
        assertNull(preludeSecondsAtPosition(positionMs = 999L, durationMs = 240_000L))
        assertNull(preludeSecondsAtPosition(positionMs = 601_000L, durationMs = 3_600_000L))
        assertNull(preludeSecondsAtPosition(positionMs = 240_000L, durationMs = 240_000L))
        assertNull(preludeSecondsAtPosition(positionMs = 5_000L, durationMs = 0L))
    }
}
