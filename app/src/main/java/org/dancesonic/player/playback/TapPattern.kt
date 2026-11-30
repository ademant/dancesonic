package org.dancesonic.player.playback

/**
 * What the listener taps: some beats of a bar with [beatsPerBar] beats. [tapped] lists the tapped beats in order,
 * starting with beat 1, for example `[1, 3]` for a polska tapped on 1 and 3 of a 3/4 bar. [EVERY_BEAT] is a one-beat
 * bar, so every tap is a beat, as the tap tempo always worked.
 */
data class TapPattern(
    val beatsPerBar: Int,
    val tapped: List<Int>,
) {
    init {
        require(beatsPerBar in MIN_BEATS_PER_BAR..MAX_BEATS_PER_BAR) { "beatsPerBar out of range" }
        require(tapped.firstOrNull() == 1) { "a pattern starts with beat 1" }
        require(tapped.zipWithNext().all { (a, b) -> a < b }) { "tapped beats must ascend" }
        require(tapped.last() <= beatsPerBar) { "a tapped beat lies outside the bar" }
    }

    /** The number of taps per bar, and so the number of gaps that repeat. */
    val tapsPerBar: Int
        get() = tapped.size

    /** True when the taps show where beats fall inside the bar, which needs two or more tapped beats. */
    val hasShape: Boolean
        get() = tapped.size >= 2

    /** The number of beats between tap [index] of a bar and the tap after it, wrapping into the next bar. */
    fun beatsAfter(index: Int): Int {
        val from = tapped[index % tapsPerBar]
        val next = tapped[(index + 1) % tapsPerBar]
        return if (next > from) next - from else next + beatsPerBar - from
    }

    /** Where each tapped beat after the first falls in an even bar, as a fraction of the bar. */
    fun evenPositions(): List<Double> = tapped.drop(1).map { (it - 1).toDouble() / beatsPerBar }

    companion object {
        const val MIN_BEATS_PER_BAR = 1
        const val MAX_BEATS_PER_BAR = 12

        /** Every tap is a beat. */
        val EVERY_BEAT = TapPattern(1, listOf(1))

        /** A polska and other 3/4 dances tapped on beats 1 and 3. */
        val ONE_AND_THREE_IN_THREE = TapPattern(3, listOf(1, 3))

        /** Bars of 3/4, tapped on beat 1 only. */
        val BARS_OF_THREE = TapPattern(3, listOf(1))

        /** The patterns the tap area offers, the usual one first. */
        val OFFERED = listOf(EVERY_BEAT, ONE_AND_THREE_IN_THREE, BARS_OF_THREE)

        /** The pattern, or null when the values do not form a valid one. */
        fun of(
            beatsPerBar: Int,
            tapped: List<Int>,
        ): TapPattern? =
            try {
                TapPattern(beatsPerBar, tapped)
            } catch (_: IllegalArgumentException) {
                null
            }
    }
}
