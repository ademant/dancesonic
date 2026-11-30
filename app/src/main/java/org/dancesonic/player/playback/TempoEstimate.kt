package org.dancesonic.player.playback

/**
 * A tempo measured from taps and the spread of those taps.
 *
 * [bpm] is the tempo of the beat, whatever pattern was tapped. [deviationBpm] is the sample standard deviation
 * (denominator `n - 1`) of the beat BPM implied by each bar of taps, in BPM units; with every beat tapped, each gap is
 * a bar. An estimate exists only from the second full bar. A small deviation means the taps were steady; a large one
 * means the listener's taps varied. [barShape] says where the tapped beats fell inside the bar when two or more beats
 * of it were tapped, and is null otherwise.
 */
data class TempoEstimate(
    val bpm: Int,
    val deviationBpm: Double,
    val barShape: BarShape? = null,
)
