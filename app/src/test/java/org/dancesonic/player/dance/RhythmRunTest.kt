package org.dancesonic.player.dance

import org.dancesonic.player.dance.RhythmTapKind.Long
import org.dancesonic.player.dance.RhythmTapKind.Short
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RhythmRunTest {
    private val m123 = RhythmPattern(tagId = 1, name = "m123", taps = listOf(Long, Short, Short, Short))
    private val mm123123 = RhythmPattern(tagId = 2, name = "mm123123", taps = listOf(Long, Long) + List(6) { Short })
    private val polsko = RhythmPattern(tagId = 3, name = "1-3", taps = listOf(Short, Short))

    /** Taps [holds] at 500 ms intervals from [fromMs], in [pattern] when the run has not started. */
    private fun RhythmRun.taps(
        pattern: RhythmPattern,
        fromMs: Long,
        vararg holds: Long,
    ): Pair<RhythmRun, List<TapOutcome>> {
        var run = this
        val outcomes =
            holds.mapIndexed { i, hold ->
                val (next, outcome) = run.tap(pattern, fromMs + i * STEP_MS, hold, MAX_TAPS)
                run = next
                outcome
            }
        return run to outcomes
    }

    @Test
    fun `a press is long from the threshold on`() {
        val (run, _) = RhythmRun().taps(m123, 1_000, RhythmRun.LONG_PRESS_MS - 1, RhythmRun.LONG_PRESS_MS)
        assertEquals(
            listOf(false, true),
            run.segments
                .single()
                .taps
                .map { it.long },
        )
    }

    @Test
    fun `taps are compared with the pattern, which repeats`() {
        val (run, outcomes) = RhythmRun().taps(m123, 1_000, 400, 90, 90, 90, 400, 400)
        assertEquals(
            listOf(
                TapOutcome.Matched,
                TapOutcome.Matched,
                TapOutcome.Matched,
                TapOutcome.Matched,
                TapOutcome.Matched,
                TapOutcome.Mismatched,
            ),
            outcomes,
        )
        assertEquals(1, run.segments.single().mismatches)
        assertEquals(2, run.current?.expectedIndex)
    }

    @Test
    fun `the first segment starts at the first tap`() {
        val (run, _) = RhythmRun().taps(polsko, 15_230, 90)
        assertEquals(15_230, run.segments.single().startMs)
    }

    @Test
    fun `a mazurka that changes from m123 to mm123123 is sent as two segments`() {
        val (first, _) = RhythmRun().taps(m123, 10_000, 400, 90, 90, 90)
        val changed = first.changePattern(mm123123, atMs = 12_500, maxSegments = 50)
        requireNotNull(changed)
        val (run, outcomes) = changed.taps(mm123123, 12_600, 400, 400, 90)

        assertTrue(outcomes.all { it == TapOutcome.Matched })
        val segments = run.toSegments()
        assertEquals(listOf(10_000L, 12_500L), segments.map { it.startMs })
        assertEquals(listOf(1L, 2L), segments.map { it.tagId })
        assertEquals(listOf(4, 3), segments.map { it.taps.size })
        // Every tap lies between its segment's start and the next one's.
        assertTrue(segments[0].taps.all { it.atMs < segments[1].startMs })
        assertTrue(segments[1].taps.all { it.atMs >= segments[1].startMs })
    }

    @Test
    fun `a new segment starts after the last tap even when the position reads earlier`() {
        val (first, _) = RhythmRun().taps(m123, 10_000, 400, 90)
        val changed = requireNotNull(first.changePattern(polsko, atMs = 10_200, maxSegments = 50))
        assertEquals(10_501L, changed.current?.startMs)
    }

    @Test
    fun `choosing a pattern before the first tap or in an empty segment starts no segment`() {
        val empty = RhythmRun()
        assertSame(empty, empty.changePattern(polsko, atMs = 1_000, maxSegments = 50))

        val (first, _) = RhythmRun().taps(m123, 10_000, 400)
        val opened = requireNotNull(first.changePattern(polsko, atMs = 11_000, maxSegments = 50))
        val again = requireNotNull(opened.changePattern(mm123123, atMs = 11_500, maxSegments = 50))
        assertEquals(listOf(m123, mm123123), again.segments.map { it.pattern })
        assertEquals(11_000L, again.current?.startMs)
    }

    @Test
    fun `the segment limit is kept`() {
        val (first, _) = RhythmRun().taps(m123, 10_000, 400)
        assertNull(first.changePattern(polsko, atMs = 11_000, maxSegments = 1))
    }

    @Test
    fun `a position that goes back ends the run and drops the tap`() {
        val (run, _) = RhythmRun().taps(polsko, 10_000, 90, 90)
        val (ended, outcome) = run.tap(polsko, atMs = 9_000, holdMs = 90, maxTaps = MAX_TAPS)
        assertEquals(TapOutcome.Ended, outcome)
        assertTrue(ended.ended)
        assertEquals(2, ended.tapCount)
        assertEquals(TapOutcome.Ended, ended.tap(polsko, 20_000, 90, MAX_TAPS).second)
    }

    @Test
    fun `a full run takes no more taps`() {
        val (run, _) = RhythmRun().taps(polsko, 10_000, 90, 90)
        val (same, outcome) = run.tap(polsko, atMs = 20_000, holdMs = 90, maxTaps = 2)
        assertEquals(TapOutcome.Full, outcome)
        assertEquals(2, same.tapCount)
        assertFalse(same.ended)
    }

    @Test
    fun `a last segment without taps is not sent`() {
        val (first, _) = RhythmRun().taps(m123, 10_000, 400, 90)
        val changed = requireNotNull(first.changePattern(polsko, atMs = 12_000, maxSegments = 50))
        assertEquals(1, changed.toSegments().size)
    }

    private companion object {
        const val STEP_MS = 500L
        const val MAX_TAPS = 2000
    }
}
