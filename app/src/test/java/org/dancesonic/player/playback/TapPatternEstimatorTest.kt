package org.dancesonic.player.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Tap patterns (#170): a polska tapped on beats 1 and 3, and bars tapped on beat 1 only. */
class TapPatternEstimatorTest {
    private fun polska() = TapTempoEstimator(pattern = TapPattern.ONE_AND_THREE_IN_THREE)

    private fun TapTempoEstimator.tapAll(vararg times: Long): TempoEstimate? = times.map { tap(it) }.last()

    @Test
    fun `taps on 1 and 3 give the beat tempo, not the mean of the uneven gaps`() {
        // 120 beats per minute: beat 1 to beat 3 lasts two beats (1000 ms), beat 3 to the next 1 one beat (500 ms).
        val estimate = polska().tapAll(0, 1_000, 1_500, 2_500, 3_000)

        assertEquals(120, estimate?.bpm)
        assertEquals(0.0, estimate?.deviationBpm ?: -1.0, 0.001)
    }

    @Test
    fun `an even 3-4 bar puts beat 3 at two thirds of the bar`() {
        val shape = polska().tapAll(0, 1_000, 1_500, 2_500, 3_000)?.barShape

        assertNotNull(shape)
        assertEquals(TapPattern.ONE_AND_THREE_IN_THREE, shape?.pattern)
        assertEquals(listOf(2.0 / 3), TapPattern.ONE_AND_THREE_IN_THREE.evenPositions())
        assertEquals(2.0 / 3, shape?.positions?.single() ?: -1.0, 0.001)
        assertEquals(0.0, shape?.positionDeviations?.single() ?: -1.0, 0.001)
    }

    @Test
    fun `an uneven polska bar shows where beat 3 really falls`() {
        val early = polska().tapAll(0, 900, 1_500, 2_400, 3_000)
        val late = polska().tapAll(0, 1_080, 1_500, 2_580, 3_000)

        assertEquals(120, early?.bpm)
        assertEquals(0.60, early?.barShape?.positions?.single() ?: -1.0, 0.001)
        assertEquals(120, late?.bpm)
        assertEquals(0.72, late?.barShape?.positions?.single() ?: -1.0, 0.001)
    }

    @Test
    fun `uneven taps show in the spread of the position`() {
        // Beat 3 at 0.60, then at 0.67 of a bar of the same length.
        val shape = polska().tapAll(0, 900, 1_500, 2_500, 3_000)?.barShape

        assertEquals(0.6333, shape?.positions?.single() ?: -1.0, 0.001)
        assertEquals(0.0471, shape?.positionDeviations?.single() ?: -1.0, 0.001)
    }

    @Test
    fun `two full bars are needed before there is an estimate`() {
        val estimator = polska()

        assertEquals(5, estimator.minTaps)
        assertNull(estimator.tapAll(0, 1_000, 1_500, 2_500))
        assertEquals(4, estimator.tapCount)
        assertNotNull(estimator.tap(3_000))
    }

    @Test
    fun `a two-beat gap may last twice as long as a one-beat gap`() {
        // 60 beats per minute with a late beat 3: 2400 ms from 1 to 3 is longer than one beat may be, but not a pause.
        val estimate = polska().tapAll(0, 2_400, 3_000, 5_400, 6_000)

        assertEquals(60, estimate?.bpm)
        assertEquals(0.8, estimate?.barShape?.positions?.single() ?: -1.0, 0.001)
    }

    @Test
    fun `a pause starts a new sequence and its last tap is beat 1`() {
        val estimator = polska()
        estimator.tapAll(0, 1_000)

        // 2500 ms after beat 3 is too long for its one-beat gap.
        assertNull(estimator.tap(3_500))
        assertEquals(1, estimator.tapCount)
        val estimate = estimator.tapAll(4_400, 5_000, 5_900, 6_500)

        assertEquals(120, estimate?.bpm)
        assertEquals(0.60, estimate?.barShape?.positions?.single() ?: -1.0, 0.001)
    }

    @Test
    fun `bars tapped on beat 1 give the beat tempo and no shape`() {
        val estimator = TapTempoEstimator(pattern = TapPattern.BARS_OF_THREE)

        val estimate = estimator.tapAll(0, 1_500, 3_000)

        assertEquals(3, estimator.minTaps)
        assertEquals(6_000L, estimator.maxGapMs)
        assertEquals(120, estimate?.bpm)
        assertNull(estimate?.barShape)
    }

    @Test
    fun `every beat keeps its old reading and gives no shape`() {
        val estimator = TapTempoEstimator()

        val estimate = estimator.tapAll(0, 500, 1_000)

        assertEquals(3, estimator.minTaps)
        assertEquals(TapTempoEstimator.MAX_GAP_MS, estimator.maxGapMs)
        assertEquals(120, estimate?.bpm)
        assertNull(estimate?.barShape)
    }
}
