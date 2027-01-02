package org.dancesonic.player.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Half-beat tap patterns (#172): a Breton gavotte tapped on every beat of an 8-beat bar plus one offbeat. */
class HalfBeatPatternTest {
    private fun gavotte(pattern: TapPattern = TapPattern.GAVOTTE_THREE_AND_HALF) = TapTempoEstimator(pattern = pattern)

    /** Taps two bars of [pattern] and the beat 1 after them, with [stepMs] per half beat and [offbeatShiftMs]. */
    private fun TapTempoEstimator.tapBars(
        stepMs: Long,
        bars: Int = 2,
        offbeatShiftMs: Long = 0,
    ): TempoEstimate? {
        val barMs = stepMs * pattern.stepsPerBar
        val times =
            (0 until bars).flatMap { bar ->
                pattern.tapped.map { step ->
                    val shift = if (pattern.isOffbeat(step)) offbeatShiftMs else 0
                    bar * barMs + (step - 1) * stepMs + shift
                }
            } + bars * barMs
        return times.map { tap(it) }.last()
    }

    @Test
    fun `an even gavotte at 120 BPM gives the beat tempo and the offbeat at 3 and a half`() {
        // 120 BPM: a beat lasts 500 ms, a half beat 250 ms.
        val estimate = gavotte().tapBars(stepMs = 250)

        assertEquals(120, estimate?.bpm)
        assertEquals(0.0, estimate?.deviationBpm ?: -1.0, 0.001)
        val shape = estimate?.barShape
        assertNotNull(shape)
        // Steps 3, 5, 6, 7, 9, 11, 13, 15 of 16: the offbeat is step 6, at 5/16 of the bar.
        assertEquals(0.3125, shape?.positions?.get(2) ?: -1.0, 0.0001)
        assertEquals(TapPattern.GAVOTTE_THREE_AND_HALF.evenPositions(), shape?.positions)
    }

    @Test
    fun `an early or late offbeat shows its own position`() {
        val early = gavotte().tapBars(stepMs = 250, offbeatShiftMs = -100)
        val late = gavotte().tapBars(stepMs = 250, offbeatShiftMs = 50)

        // A bar lasts 4000 ms: the offbeat at 1150 ms is 0.2875, at 1300 ms 0.325.
        assertEquals(120, early?.bpm)
        assertEquals(0.2875, early?.barShape?.positions?.get(2) ?: -1.0, 0.0001)
        assertEquals(120, late?.bpm)
        assertEquals(0.325, late?.barShape?.positions?.get(2) ?: -1.0, 0.0001)
    }

    @Test
    fun `half-beat gaps at 160 BPM are taps, not double taps`() {
        // 160 BPM: a beat lasts 375 ms, a half beat 187 ms, below the 200 ms of a whole-beat gap.
        val estimate = gavotte().tapBars(stepMs = 187)

        assertEquals(160, estimate?.bpm)
    }

    @Test
    fun `a real double tap still starts a new sequence`() {
        val estimator = gavotte()
        estimator.tap(0)
        estimator.tap(500)
        estimator.tap(1_000)

        // 90 ms before the offbeat would be a double tap even for a half-beat gap.
        assertNull(estimator.tap(1_090))
        assertEquals(1, estimator.tapCount)
    }

    @Test
    fun `a pause ends the sequence after half as long for a half-beat gap`() {
        val estimator = gavotte()
        estimator.tap(0)
        estimator.tap(500)
        estimator.tap(1_000)

        // The gap from beat 3 to the offbeat spans half a beat: 1000 ms may pass, 1100 ms is a pause. The longest
        // gap, a whole beat, may last 2000 ms, as when every beat is tapped.
        assertEquals(2_000L, estimator.maxGapMs)
        assertNull(estimator.tap(2_100))
        assertEquals(1, estimator.tapCount)
    }

    @Test
    fun `nine taps a bar need two bars and the next beat 1 before there is an estimate`() {
        val estimator = gavotte()

        assertEquals(19, estimator.minTaps)
        assertNull(estimator.tapBars(stepMs = 250, bars = 1))
        assertEquals(10, estimator.tapCount)
    }

    @Test
    fun `the second gavotte has its offbeat at 4 and a half`() {
        val shape = gavotte(TapPattern.GAVOTTE_FOUR_AND_HALF).tapBars(stepMs = 250)?.barShape

        // Steps 3, 5, 7, 8, ...: the offbeat is step 8, at 7/16 of the bar.
        assertEquals(0.4375, shape?.positions?.get(3) ?: -1.0, 0.0001)
    }

    @Test
    fun `half-beat steps name their offbeats and stay inside the bar`() {
        val pattern = TapPattern.GAVOTTE_THREE_AND_HALF

        assertEquals(16, pattern.stepsPerBar)
        assertEquals(listOf("1", "2", "3", "3½", "4"), listOf(1, 3, 5, 6, 7).map(pattern::stepName))
        assertTrue(pattern.isOffbeat(6))
        assertFalse(pattern.isOffbeat(7))
        assertEquals(1, pattern.stepsAfter(2))
        assertEquals(2, pattern.stepsAfter(8))
        assertNull(TapPattern.of(8, listOf(1, 17), 2))
        assertNull(TapPattern.of(8, listOf(1, 3), 3))
        assertEquals(TapPattern(8, listOf(1, 16), 2), TapPattern.of(8, listOf(1, 16), 2))
    }

    @Test
    fun `a half-beat shape keeps its steps per beat in the stored text forms`() {
        val shape = gavotte().tapBars(stepMs = 250)?.barShape ?: error("no shape")

        assertEquals("1,3,5,6,7,9,11,13,15", shape.tappedText())
        assertEquals("0.125,0.25,0.3125,0.375,0.5,0.625,0.75,0.875", shape.positionsText())
        assertEquals(2, shape.stepsPerBeatOrNull())
        val decoded = BarShape.decode(8, shape.tappedText(), shape.positionsText(), shape.positionDeviationsText(), 2)
        assertEquals(shape.pattern, decoded?.pattern)
    }

    @Test
    fun `a half-beat shape read as whole beats is dropped, not misread`() {
        val shape = gavotte().tapBars(stepMs = 250)?.barShape ?: error("no shape")

        // A client or row without the steps per beat sees step 15 in an 8-beat bar, which is invalid.
        assertNull(BarShape.decode(8, shape.tappedText(), shape.positionsText(), shape.positionDeviationsText()))
        val polska = BarShape(TapPattern.ONE_AND_THREE_IN_THREE, listOf(0.62), listOf(0.02))
        assertNull(polska.stepsPerBeatOrNull())
    }
}
