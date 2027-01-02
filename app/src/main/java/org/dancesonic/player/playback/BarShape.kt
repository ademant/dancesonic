package org.dancesonic.player.playback

import kotlin.math.roundToLong

/**
 * Where the tapped beats of [pattern] fall inside the bar, measured from the listener's taps. [positions] holds one
 * value per tapped beat after the first, as a fraction of the bar (beat 1 is at 0); [positionDeviations] is the
 * sample standard deviation of each, in the same unit. In an even bar the positions equal
 * [TapPattern.evenPositions]; a polska with a short or long first beat moves beat 3 away from 0.67.
 */
data class BarShape(
    val pattern: TapPattern,
    val positions: List<Double>,
    val positionDeviations: List<Double>,
) {
    init {
        require(pattern.hasShape) { "a bar shape needs two or more tapped beats" }
        require(positions.size == pattern.tapsPerBar - 1) { "one position per tapped beat after the first" }
        require(positionDeviations.size == positions.size) { "one deviation per position" }
        require(positions.all { it > 0.0 && it < 1.0 }) { "positions lie inside the bar" }
        require(positions.zipWithNext().all { (a, b) -> a < b }) { "positions must ascend" }
        require(positionDeviations.all { it in 0.0..MAX_POSITION_DEVIATION }) { "deviation out of range" }
    }

    /** The tapped steps as stored and sent to folksonic: `1,3`. */
    fun tappedText(): String = pattern.tapped.joinToString(",")

    /** The steps per beat as stored and sent: null for whole beats, which folksonic and v1 clients assume. */
    fun stepsPerBeatOrNull(): Int? = pattern.stepsPerBeat.takeIf { it != 1 }

    /** The positions as stored and sent: `0.62`, rounded to [DECIMALS] places. */
    fun positionsText(): String = positions.joinToString(",") { rounded(it).toString() }

    /** The position spreads as stored and sent, rounded like [positionsText]. */
    fun positionDeviationsText(): String = positionDeviations.joinToString(",") { rounded(it).toString() }

    companion object {
        /** The largest spread folksonic accepts for a position: half a bar. */
        const val MAX_POSITION_DEVIATION = 0.5

        /** Decimal places kept when stored or sent; finer than any tap can be. */
        const val DECIMALS = 4

        private const val SCALE = 10_000.0

        private fun rounded(value: Double): Double = (value * SCALE).roundToLong() / SCALE

        /** The shape from its parts, or null when they do not form a valid one. A null [stepsPerBeat] means 1. */
        fun of(
            beatsPerBar: Int?,
            tapped: List<Int>?,
            positions: List<Double>?,
            positionDeviations: List<Double>?,
            stepsPerBeat: Int? = null,
        ): BarShape? {
            if (positions == null || positionDeviations == null) return null
            val pattern =
                beatsPerBar?.let { beats -> tapped?.let { TapPattern.of(beats, it, stepsPerBeat) } } ?: return null
            return try {
                BarShape(pattern, positions, positionDeviations)
            } catch (_: IllegalArgumentException) {
                null
            }
        }

        /**
         * The shape from its stored columns, or null when any is missing or malformed. A null [stepsPerBeat] means 1.
         */
        fun decode(
            beatsPerBar: Int?,
            tapped: String?,
            positions: String?,
            positionDeviations: String?,
            stepsPerBeat: Int? = null,
        ): BarShape? =
            of(
                beatsPerBar,
                tapped?.let { text -> numbers(text) { it.toIntOrNull() } },
                positions?.let { text -> numbers(text) { it.toDoubleOrNull() } },
                positionDeviations?.let { text -> numbers(text) { it.toDoubleOrNull() } },
                stepsPerBeat,
            )

        /** Comma-separated values, or null when any of them does not parse. */
        private fun <T : Any> numbers(
            text: String,
            parse: (String) -> T?,
        ): List<T>? {
            val parts = text.split(',').map { it.trim() }
            val values = parts.mapNotNull(parse)
            return values.takeIf { it.size == parts.size }
        }
    }
}
