package org.dancesonic.player.playback

/**
 * What the listener taps: some steps of a bar with [beatsPerBar] beats. A step is a beat, or with [stepsPerBeat] 2 a
 * half beat: step 2*b*−1 is beat *b* and step 2*b* is the offbeat after it (#172). [tapped] lists the tapped steps in
 * order, starting with step 1, for example `[1, 3]` for a polska tapped on 1 and 3 of a 3/4 bar. [EVERY_BEAT] is a
 * one-beat bar, so every tap is a beat, as the tap tempo always worked.
 */
data class TapPattern(
    val beatsPerBar: Int,
    val tapped: List<Int>,
    val stepsPerBeat: Int = 1,
) {
    init {
        require(beatsPerBar in MIN_BEATS_PER_BAR..MAX_BEATS_PER_BAR) { "beatsPerBar out of range" }
        require(stepsPerBeat in 1..MAX_STEPS_PER_BEAT) { "stepsPerBeat out of range" }
        require(tapped.firstOrNull() == 1) { "a pattern starts with step 1" }
        require(tapped.zipWithNext().all { (a, b) -> a < b }) { "tapped steps must ascend" }
        require(tapped.last() <= stepsPerBar) { "a tapped step lies outside the bar" }
    }

    /** The number of steps in a bar: its beats, or twice as many with half-beat steps. */
    val stepsPerBar: Int
        get() = beatsPerBar * stepsPerBeat

    /** The number of taps per bar, and so the number of gaps that repeat. */
    val tapsPerBar: Int
        get() = tapped.size

    /** True when the taps show where beats fall inside the bar, which needs two or more tapped beats. */
    val hasShape: Boolean
        get() = tapped.size >= 2

    /** The number of steps between tap [index] of a bar and the tap after it, wrapping into the next bar. */
    fun stepsAfter(index: Int): Int {
        val from = tapped[index % tapsPerBar]
        val next = tapped[(index + 1) % tapsPerBar]
        return if (next > from) next - from else next + stepsPerBar - from
    }

    /** Where each tapped step after the first falls in an even bar, as a fraction of the bar. */
    fun evenPositions(): List<Double> = tapped.drop(1).map { (it - 1).toDouble() / stepsPerBar }

    /** Whether [step] is an offbeat: the half beat after a beat, never a beat itself. */
    fun isOffbeat(step: Int): Boolean = stepsPerBeat > 1 && (step - 1) % stepsPerBeat != 0

    /** How [step] is named: the beat number, or the beat before it with "½" for an offbeat ("3½"). */
    fun stepName(step: Int): String {
        val beat = (step - 1) / stepsPerBeat + 1
        return if (isOffbeat(step)) "$beat½" else "$beat"
    }

    companion object {
        const val MIN_BEATS_PER_BAR = 1
        const val MAX_BEATS_PER_BAR = 12

        /** Half beats at most; triplets and finer steps are out of scope (#172). */
        const val MAX_STEPS_PER_BEAT = 2

        private const val GAVOTTE_BEATS = 8
        private const val HALF = 2

        /** Every tap is a beat. */
        val EVERY_BEAT = TapPattern(1, listOf(1))

        /** A polska and other 3/4 dances tapped on beats 1 and 3. */
        val ONE_AND_THREE_IN_THREE = TapPattern(3, listOf(1, 3))

        /** Bars of 3/4, tapped on beat 1 only. */
        val BARS_OF_THREE = TapPattern(3, listOf(1))

        /** A Breton gavotte over 8 beats: every beat, plus the offbeat between beats 3 and 4. */
        val GAVOTTE_THREE_AND_HALF = TapPattern(GAVOTTE_BEATS, listOf(1, 3, 5, 6, 7, 9, 11, 13, 15), HALF)

        /** A Breton gavotte over 8 beats: every beat, plus the offbeat between beats 4 and 5. */
        val GAVOTTE_FOUR_AND_HALF = TapPattern(GAVOTTE_BEATS, listOf(1, 3, 5, 7, 8, 9, 11, 13, 15), HALF)

        /** The patterns the tap area offers, the usual one first. */
        val OFFERED =
            listOf(EVERY_BEAT, ONE_AND_THREE_IN_THREE, BARS_OF_THREE, GAVOTTE_THREE_AND_HALF, GAVOTTE_FOUR_AND_HALF)

        /** The pattern, or null when the values do not form a valid one. A null [stepsPerBeat] means whole beats. */
        fun of(
            beatsPerBar: Int,
            tapped: List<Int>,
            stepsPerBeat: Int? = null,
        ): TapPattern? =
            try {
                TapPattern(beatsPerBar, tapped, stepsPerBeat ?: 1)
            } catch (_: IllegalArgumentException) {
                null
            }
    }
}
