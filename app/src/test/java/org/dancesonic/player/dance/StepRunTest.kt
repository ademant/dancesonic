package org.dancesonic.player.dance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StepRunTest {
    private val anDro = DanceSpan(startMs = 0, danceTagId = 42, danceName = "An Dro")
    private val hanterDro = DanceSpan(startMs = 60_000, danceTagId = 57, danceName = "Hanter Dro")

    private fun taps(vararg at: Long) = at.map { StepTap(it, HOLD) }

    @Test
    fun `taps are kept in recording time with their raw hold`() {
        var run = StepRun()
        listOf(1_000L to 120L, 1_500L to 80L, 2_000L to -5L).forEach { (at, hold) ->
            val (next, outcome) = run.tap(at, hold, maxTaps = 10)
            assertEquals(StepTapOutcome.Recorded, outcome)
            run = next
        }

        assertEquals(listOf(StepTap(1_000, 120), StepTap(1_500, 80), StepTap(2_000, 0)), run.taps)
        assertFalse(run.ended)
    }

    @Test
    fun `a position that goes back ends the run and drops the tap`() {
        val (run, _) = StepRun().tap(5_000, HOLD, maxTaps = 10)

        val (moved, outcome) = run.tap(4_000, HOLD, maxTaps = 10)

        assertEquals(StepTapOutcome.Ended, outcome)
        assertTrue(moved.ended)
        assertEquals(1, moved.taps.size)
        assertEquals(StepTapOutcome.Ended, moved.tap(6_000, HOLD, maxTaps = 10).second)
    }

    @Test
    fun `a full run takes no more taps`() {
        val (run, _) = StepRun().tap(1_000, HOLD, maxTaps = 1)

        assertEquals(StepTapOutcome.Full, run.tap(2_000, HOLD, maxTaps = 1).second)
    }

    @Test
    fun `taps over two chapters take each chapter's dance`() {
        val labels = StepLabels(listOf(hanterDro, anDro), emptyList())

        val split = labels.split(taps(1_000, 30_000, 61_000, 90_000))

        assertEquals(4, split.taps.size)
        assertEquals(listOf(StepSegment(0, 42), StepSegment(60_000, 57)), split.segments)
        assertEquals(0, split.unlabeled)
    }

    @Test
    fun `only the chapters between the first and the last tap become segments`() {
        val third = DanceSpan(startMs = 120_000, danceTagId = 42, danceName = "An Dro")
        val labels = StepLabels(listOf(anDro, hanterDro, third), emptyList())

        val split = labels.split(taps(61_000, 62_000))

        assertEquals(listOf(StepSegment(60_000, 57)), split.segments)
    }

    @Test
    fun `taps in a chapter without a dance or before the first chapter are left out`() {
        val intro = DanceSpan(startMs = 10_000, danceTagId = null, danceName = null)
        val dance = DanceSpan(startMs = 20_000, danceTagId = 42, danceName = "An Dro")
        val labels = StepLabels(listOf(intro, dance), emptyList())

        val split = labels.split(taps(5_000, 12_000, 21_000, 22_000))

        assertEquals(taps(21_000, 22_000), split.taps)
        assertEquals(listOf(StepSegment(20_000, 42)), split.segments)
        assertEquals(2, split.unlabeled)
    }

    @Test
    fun `without chapters the recording's single dance covers the whole tune`() {
        val labels = StepLabels(emptyList(), listOf(DanceTag(42, "An Dro"), DanceTag(42, "An Dro")))

        val split = labels.split(taps(1_000, 2_000))

        assertEquals(2, split.taps.size)
        assertEquals(listOf(StepSegment(0, 42)), split.segments)
        assertEquals("An Dro", labels.danceAt(1_000))
    }

    @Test
    fun `without chapters and with several dances nothing is labelled`() {
        val labels = StepLabels(emptyList(), listOf(DanceTag(42, "An Dro"), DanceTag(57, "Hanter Dro")))

        val split = labels.split(taps(1_000, 2_000))

        assertTrue(split.taps.isEmpty())
        assertTrue(split.segments.isEmpty())
        assertEquals(2, split.unlabeled)
        assertNull(labels.danceAt(1_000))
    }

    @Test
    fun `without chapters the dance waits for the recording's tags to be read`() {
        val unread = StepLabels(emptyList(), emptyList(), dancesRead = false)

        assertTrue(unread.waitingForDances)
        assertEquals(1, unread.split(taps(1_000)).unlabeled)
        assertFalse(StepLabels(listOf(anDro), emptyList(), dancesRead = false).waitingForDances)
        assertFalse(StepLabels(emptyList(), emptyList(), dancesRead = true).waitingForDances)
    }

    @Test
    fun `the dance at a position follows the chapters`() {
        val intro = DanceSpan(startMs = 0, danceTagId = null, danceName = null)
        val labels = StepLabels(listOf(intro, hanterDro), listOf(DanceTag(42, "An Dro")))

        assertNull(labels.danceAt(1_000))
        assertEquals("Hanter Dro", labels.danceAt(60_000))
    }

    private companion object {
        const val HOLD = 100L
    }
}
