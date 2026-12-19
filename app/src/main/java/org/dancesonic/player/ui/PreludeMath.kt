package org.dancesonic.player.ui

/** The largest prelude DanceBrainz accepts, in whole seconds. */
internal const val MAX_PRELUDE_SECONDS = 600

/**
 * Maps a horizontal tap in a waveform of [width] pixels to a whole-second prelude for a track of [durationMs].
 * The result is always at least one second, at most [MAX_PRELUDE_SECONDS], and strictly shorter than the track, as
 * DanceBrainz requires. Null when the width or duration cannot make a valid prelude.
 */
internal fun preludeSecondsAt(
    positionPx: Float,
    width: Float,
    durationMs: Long,
): Int? {
    if (width <= 0f || durationMs <= MILLIS_PER_SECOND) return null
    val maxSeconds = minOf(MAX_PRELUDE_SECONDS, ((durationMs - 1L) / MILLIS_PER_SECOND).toInt())
    if (maxSeconds < 1) return null
    val fraction = (positionPx / width).coerceIn(0f, 1f)
    return (fraction * durationMs / MILLIS_PER_SECOND).toInt().coerceIn(1, maxSeconds)
}

private const val MILLIS_PER_SECOND = 1_000L

/**
 * The whole-second prelude for a mark at [positionMs] in a track of [durationMs]: the seconds played so far. Null
 * before the first second, past [MAX_PRELUDE_SECONDS], or when the mark is not shorter than the track, since
 * DanceBrainz accepts none of these.
 */
internal fun preludeSecondsAtPosition(
    positionMs: Long,
    durationMs: Long,
): Int? {
    val seconds = (positionMs / MILLIS_PER_SECOND).toInt()
    val fits = seconds in 1..MAX_PRELUDE_SECONDS && seconds * MILLIS_PER_SECOND < durationMs
    return seconds.takeIf { fits }
}
