package org.dancesonic.player.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TapTempoEstimatorTest {
    @Test
    fun `one or two taps are not enough for a tempo`() {
        val estimator = TapTempoEstimator()

        assertNull(estimator.tap(0L))
        assertNull(estimator.tap(500L))
        assertEquals(2, estimator.tapCount)
        assertNull(estimator.bpm)
    }

    @Test
    fun `three even taps give the tempo in beats per minute`() {
        val estimator = TapTempoEstimator()

        assertNull(estimator.tap(0L))
        assertNull(estimator.tap(500L))
        assertEquals(120, estimator.tap(1_000L))
        assertEquals(120, estimator.bpm)
    }

    @Test
    fun `a double tap starts a new sequence instead of doubling the tempo`() {
        val estimator = TapTempoEstimator()

        assertNull(estimator.tap(0L))
        assertNull(estimator.tap(100L))
        assertNull(estimator.tap(600L))
        assertEquals(120, estimator.tap(1_100L))
    }

    @Test
    fun `a pause clears the old gaps and the next beats start again`() {
        val estimator = TapTempoEstimator()

        estimator.tap(0L)
        estimator.tap(500L)
        assertEquals(120, estimator.tap(1_000L))

        assertNull(estimator.tap(4_000L))
        assertNull(estimator.bpm)
        assertNull(estimator.tap(4_500L))
        assertEquals(120, estimator.tap(5_000L))
    }

    @Test
    fun `the estimate is rounded and limited to the player bar range`() {
        val rounded = TapTempoEstimator()
        rounded.tap(0L)
        rounded.tap(430L)
        assertEquals(140, rounded.tap(860L))

        val fast = TapTempoEstimator()
        fast.tap(0L)
        fast.tap(250L)
        assertEquals(PlaybackMath.MAX_TARGET_BPM, fast.tap(500L))
    }

    @Test
    fun `reset forgets every tap`() {
        val estimator = TapTempoEstimator()
        estimator.tap(0L)
        estimator.tap(500L)
        estimator.tap(1_000L)

        estimator.reset()

        assertEquals(0, estimator.tapCount)
        assertNull(estimator.bpm)
        assertNull(estimator.tap(2_000L))
    }
}
