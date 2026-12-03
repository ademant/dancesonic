package org.dancesonic.player.dance

/** What happened to one step tap. */
enum class StepTapOutcome {
    Recorded,

    /** Not recorded: the run has ended (playback paused, the track changed, or the position went back). */
    Ended,

    /** Not recorded: the run holds as many taps as DanceBrainz takes in one session. */
    Full,
}

/**
 * One run of tapping dance steps along a recording (#178). There is one kind of tap: no feet, no long or short. The
 * hold time is kept raw for the analysis. Positions are in recording time, so the tempo set on the player does not
 * change them. Immutable: every change returns a new run.
 */
data class StepRun(
    val taps: List<StepTap> = emptyList(),
    val ended: Boolean = false,
) {
    /**
     * Adds a tap pressed at [atMs] and held for [holdMs]. A position that is not after the last tap means playback
     * was moved back, so the run ends there and the tap is dropped.
     */
    fun tap(
        atMs: Long,
        holdMs: Long,
        maxTaps: Int,
    ): Pair<StepRun, StepTapOutcome> {
        val last = taps.lastOrNull()?.atMs
        return when {
            ended -> this to StepTapOutcome.Ended
            taps.size >= maxTaps -> this to StepTapOutcome.Full
            atMs < 0 || (last != null && atMs <= last) -> copy(ended = true) to StepTapOutcome.Ended
            else -> copy(taps = taps + StepTap(atMs, holdMs.coerceAtLeast(0))) to StepTapOutcome.Recorded
        }
    }

    /** The run with no further taps accepted. Its taps can still be saved. */
    fun end(): StepRun = if (ended) this else copy(ended = true)
}

/** A part of a recording with the dance danced there: a chapter from [startMs] to the next chapter's start. */
data class DanceSpan(
    val startMs: Long,
    val danceTagId: Long?,
    val danceName: String?,
)

/** A dance tag of a recording, used when it has no chapters. */
data class DanceTag(
    val tagId: Long,
    val name: String,
)

/** The taps that can be sent, the dances they were danced as, and how many taps were left out for lack of a dance. */
data class StepSplit(
    val taps: List<StepTap>,
    val segments: List<StepSegment>,
    val unlabeled: Int,
)

/**
 * Where a recording's dance comes from: its chapters, or, without chapters, its single dance tag. The rules live
 * here so the field's hint and the saved session agree.
 */
data class StepLabels(
    val spans: List<DanceSpan>,
    val recordingDances: List<DanceTag>,
    /** Whether [recordingDances] were read from the server. They are not stored, so they can be missing offline. */
    val dancesRead: Boolean = true,
) {
    private val sorted = spans.sortedBy { it.startMs }

    /** True when the dance can only come from the recording's dance tags, and those have not been read yet. */
    val waitingForDances: Boolean get() = sorted.isEmpty() && !dancesRead

    /** The recording's one dance when it has no chapters, or null (none, or several to choose from). */
    private val onlyDance: DanceTag? =
        recordingDances.distinctBy { it.tagId }.singleOrNull().takeIf { sorted.isEmpty() }

    /** The dance at [positionMs], or null when that part has none. */
    fun danceAt(positionMs: Long): String? =
        if (sorted.isEmpty()) {
            onlyDance?.name
        } else {
            spanIndex(positionMs)
                ?.let { sorted[it] }
                ?.takeIf { it.danceTagId != null }
                ?.let { it.danceName ?: "#${it.danceTagId}" }
        }

    /**
     * Splits [taps] by dance. With chapters, each tap takes its chapter's dance, and taps in a chapter without a
     * dance (or before the first chapter) are left out. The segments are the chapters with a dance from the first
     * kept tap's chapter to the last one's. Without chapters, the recording's single dance covers the whole tune.
     */
    fun split(taps: List<StepTap>): StepSplit {
        val dance = onlyDance
        return when {
            sorted.isNotEmpty() -> splitByChapter(taps)
            dance != null -> StepSplit(taps, listOf(StepSegment(0, dance.tagId)), 0)
            else -> StepSplit(emptyList(), emptyList(), taps.size)
        }
    }

    private fun splitByChapter(taps: List<StepTap>): StepSplit {
        val kept = taps.filter { tap -> spanIndex(tap.atMs)?.let { sorted[it].danceTagId } != null }
        val first = kept.firstOrNull()?.let { spanIndex(it.atMs) }
        val last = kept.lastOrNull()?.let { spanIndex(it.atMs) }
        val segments =
            if (first == null || last == null) {
                emptyList()
            } else {
                sorted.subList(first, last + 1).mapNotNull { span ->
                    span.danceTagId?.let { StepSegment(span.startMs, it) }
                }
            }
        return StepSplit(kept, segments, taps.size - kept.size)
    }

    private fun spanIndex(positionMs: Long): Int? = sorted.indexOfLast { it.startMs <= positionMs }.takeIf { it >= 0 }
}
