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
        assertNull(estimator.deviationBpm)
    }

    @Test
    fun `three even taps give the tempo in beats per minute`() {
        val estimator = TapTempoEstimator()

        assertNull(estimator.tap(0L))
        assertNull(estimator.tap(500L))
        val estimate = estimator.tap(1_000L)

        assertEquals(120, estimate?.bpm)
        assertEquals(120, estimator.bpm)
        assertEquals(0.0, estimator.deviationBpm ?: -1.0, 0.001)
    }

    @Test
    fun `a double tap starts a new sequence instead of doubling the tempo`() {
        val estimator = TapTempoEstimator()

        assertNull(estimator.tap(0L))
        assertNull(estimator.tap(100L))
        assertNull(estimator.tap(600L))
        assertEquals(120, estimator.tap(1_100L)?.bpm)
    }

    @Test
    fun `a pause clears the old gaps and the next beats start again`() {
        val estimator = TapTempoEstimator()

        estimator.tap(0L)
        estimator.tap(500L)
        assertEquals(120, estimator.tap(1_000L)?.bpm)

        assertNull(estimator.tap(4_000L))
        assertNull(estimator.bpm)
        assertNull(estimator.tap(4_500L))
        assertEquals(120, estimator.tap(5_000L)?.bpm)
    }

    @Test
    fun `the estimate is rounded and limited to the player bar range`() {
        val rounded = TapTempoEstimator()
        rounded.tap(0L)
        rounded.tap(430L)
        assertEquals(140, rounded.tap(860L)?.bpm)

        val fast = TapTempoEstimator()
        fast.tap(0L)
        fast.tap(200L)
        assertEquals(PlaybackMath.MAX_TARGET_BPM, fast.tap(400L)?.bpm)
    }

    @Test
    fun `taps beyond the old eight gap window still change the mean`() {
        val estimator = TapTempoEstimator()
        // Ten beats at 120 BPM, then two at 60 BPM. A window of eight gaps would say 105 BPM.
        repeat(11) { index -> estimator.tap(index * 500L) }
        estimator.tap(6_000L)
        estimator.tap(7_000L)

        assertEquals(110, estimator.bpm)
        assertEquals(23.35, estimator.deviationBpm ?: -1.0, 0.01)
    }

    @Test
    fun `uneven taps report their spread as a sample standard deviation`() {
        val estimator = TapTempoEstimator()
        estimator.tap(0L)
        estimator.tap(500L)
        estimator.tap(1_500L)
        estimator.tap(2_000L)

        assertEquals(100, estimator.bpm)
        // Samples 120, 60, 120 BPM: sqrt((400 + 1600 + 400) / 2).
        assertEquals(34.64, estimator.deviationBpm ?: -1.0, 0.01)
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
        assertNull(estimator.deviationBpm)
        assertNull(estimator.tap(2_000L))
    }
}
