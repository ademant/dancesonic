package org.dancesonic.player.playback

/**
 * A tempo measured from taps and the spread of those taps.
 *
 * [deviationBpm] is the sample standard deviation (denominator `n - 1`) of the BPM implied by each consecutive pair
 * of taps, in BPM units. An estimate exists only from the third tap, when there are two gaps. A small deviation means
 * the taps were steady; a large one means the listener's taps varied.
 */
data class TempoEstimate(
    val bpm: Int,
    val deviationBpm: Double,
)
