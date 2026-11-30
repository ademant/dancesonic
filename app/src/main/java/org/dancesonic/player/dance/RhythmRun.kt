package org.dancesonic.player.dance

/** One part of a run with one pattern: it starts at [startMs] and holds the taps made until the rhythm changes. */
data class RunSegment(
    val startMs: Long,
    val pattern: RhythmPattern,
    val taps: List<RhythmTap> = emptyList(),
) {
    /** Which tap of the pattern comes next, counting from 0; the pattern repeats. */
    val expectedIndex: Int get() = taps.size % pattern.taps.size

    /** How many taps were long where the pattern has a short tap, or the other way round. */
    val mismatches: Int
        get() = taps.withIndex().count { (i, tap) -> tap.long != (pattern.taps[i % pattern.taps.size].isLong) }
}

private val RhythmTapKind.isLong: Boolean get() = this == RhythmTapKind.Long

/** What happened to one tap. */
enum class TapOutcome {
    /** Recorded, and of the kind the pattern expects. */
    Matched,

    /** Recorded, but long where the pattern expects short or the other way round. */
    Mismatched,

    /** Not recorded: the run has ended (playback paused, the track changed, or the position went back). */
    Ended,

    /** Not recorded: the run holds as many taps as DanceBrainz takes in one session. */
    Full,
}

/**
 * One run of tapping the rhythm along a recording (#174). A run is split into segments, one per pattern, because a
 * tune can change its rhythm partway through. Positions are in recording time, so the tempo set on the player does
 * not change them. Immutable: every change returns a new run.
 */
data class RhythmRun(
    val segments: List<RunSegment> = emptyList(),
    val ended: Boolean = false,
) {
    val tapCount: Int get() = segments.sumOf { it.taps.size }

    val current: RunSegment? get() = segments.lastOrNull()

    private val lastTapAt: Long? get() =
        segments
            .lastOrNull { it.taps.isNotEmpty() }
            ?.taps
            ?.last()
            ?.atMs

    /**
     * Adds a tap pressed at [atMs] and held for [holdMs], in [pattern] when the run has not started yet. A position
     * that is not after the last tap means playback was moved back, so the run ends there and the tap is dropped.
     */
    fun tap(
        pattern: RhythmPattern,
        atMs: Long,
        holdMs: Long,
        maxTaps: Int,
    ): Pair<RhythmRun, TapOutcome> {
        refusal(atMs, maxTaps)?.let { return it }
        val tap = RhythmTap(atMs = atMs, holdMs = holdMs.coerceAtLeast(0), long = holdMs >= LONG_PRESS_MS)
        val segment = current ?: RunSegment(startMs = atMs, pattern = pattern)
        val expected = segment.pattern.taps[segment.expectedIndex]
        val updated = segment.copy(taps = segment.taps + tap)
        val outcome = if (tap.long == expected.isLong) TapOutcome.Matched else TapOutcome.Mismatched
        return copy(segments = segments.dropLast(if (current == null) 0 else 1) + updated) to outcome
    }

    /**
     * Starts a new segment in [pattern] at [atMs]: the rhythm changes here. Before the first tap this only chooses
     * the pattern, and a segment without taps just takes the new pattern. Returns null when the run already has
     * [maxSegments] segments.
     */
    fun changePattern(
        pattern: RhythmPattern,
        atMs: Long,
        maxSegments: Int,
    ): RhythmRun? {
        val segment = current
        return when {
            ended || segment == null || segment.pattern == pattern -> this
            segment.taps.isEmpty() -> copy(segments = segments.dropLast(1) + segment.copy(pattern = pattern))
            segments.size >= maxSegments -> null
            else -> {
                // Each tap must lie before the next segment's start, and starts must ascend.
                val start = maxOf(atMs, segment.taps.last().atMs + 1)
                copy(segments = segments + RunSegment(startMs = start, pattern = pattern))
            }
        }
    }

    /** Why a tap at [atMs] is not recorded, with the run as it is after it, or null when it is recorded. */
    private fun refusal(
        atMs: Long,
        maxTaps: Int,
    ): Pair<RhythmRun, TapOutcome>? {
        val last = lastTapAt
        return when {
            ended -> this to TapOutcome.Ended
            tapCount >= maxTaps -> this to TapOutcome.Full
            atMs < 0 || (last != null && atMs <= last) -> copy(ended = true) to TapOutcome.Ended
            else -> null
        }
    }

    /** The run with no further taps accepted. Its taps can still be saved. */
    fun end(): RhythmRun = if (ended) this else copy(ended = true)

    /** The segments to send. A last segment without taps is dropped: no rhythm was tapped there. */
    fun toSegments(): List<RhythmSegment> =
        segments
            .dropLastWhile { it.taps.isEmpty() }
            .map { RhythmSegment(startMs = it.startMs, tagId = it.pattern.tagId, taps = it.taps) }

    companion object {
        /** A press held at least this long is a long tap (the `m` of a mazurka pattern). */
        const val LONG_PRESS_MS = 250L
    }
}
