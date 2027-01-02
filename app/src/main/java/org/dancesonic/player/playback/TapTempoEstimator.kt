package org.dancesonic.player.playback

import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Estimates a tempo from taps that follow [pattern]. Pure Kotlin, so the timing can be tested without a device: the
 * caller supplies the clock, or passes the time of each tap.
 *
 * The first tap of a sequence is beat 1 of a bar, and the gaps then repeat once per bar. Each complete bar gives one
 * beat BPM (beats per bar × 60 000 / bar length); the estimate is their arithmetic mean, and
 * [TempoEstimate.deviationBpm] is their sample standard deviation. With [TapPattern.EVERY_BEAT] each gap is a bar,
 * as before patterns existed. With two or more tapped beats per bar, the estimate also carries the [BarShape]: where
 * each later tapped beat fell, as a fraction of its bar, averaged over the bars.
 *
 * A pause or a double tap starts a new sequence instead of skewing the result; the tap that ends it is beat 1 of the
 * next one.
 */
class TapTempoEstimator(
    private val nowMs: () -> Long = System::currentTimeMillis,
    val pattern: TapPattern = TapPattern.EVERY_BEAT,
) {
    private val gaps = ArrayDeque<Long>()
    private var lastTapMs: Long? = null

    /** The number of taps in the current sequence: the gaps held, plus the first tap. */
    val tapCount: Int
        get() = if (lastTapMs == null) 0 else gaps.size + 1

    /** Taps needed before there is an estimate: two full bars, plus the tap that starts the third. */
    val minTaps: Int
        get() = MIN_BARS * pattern.tapsPerBar + 1

    /** The longest gap in this pattern that still counts; a longer one is a pause. */
    val maxGapMs: Long
        get() = (0 until pattern.tapsPerBar).maxOf { maxGapMs(it) }

    /** The current estimate, or null until there are enough taps. Limited to the range the player bar offers. */
    val estimate: TempoEstimate?
        get() = if (tapCount < minTaps) null else estimateOf(gaps)

    /** The mean BPM of the current sequence, or null until there are enough taps. */
    val bpm: Int?
        get() = estimate?.bpm

    /** The sample standard deviation of the current sequence in BPM, or null until there are enough taps. */
    val deviationBpm: Double?
        get() = estimate?.deviationBpm

    /** Records a tap and returns the estimate after it, or null when the sequence is too short. */
    fun tap(atMs: Long = nowMs()): TempoEstimate? {
        val previous = lastTapMs
        lastTapMs = atMs
        if (previous == null) return null
        val gap = atMs - previous
        if (gap !in minGapMs(gaps.size)..maxGapMs(gaps.size)) {
            gaps.clear()
            return null
        }
        gaps.addLast(gap)
        return estimate
    }

    /** Forgets the current sequence, for example when the listener opens another track. */
    fun reset() {
        gaps.clear()
        lastTapMs = null
    }

    /**
     * The longest gap after tap [index] of a bar: [MAX_GAP_MS] per beat it spans, so a gap over two beats may last
     * twice as long before it counts as a pause, and a half-beat gap half as long.
     */
    private fun maxGapMs(index: Int): Long = MAX_GAP_MS * pattern.stepsAfter(index) / pattern.stepsPerBeat

    /**
     * The shortest gap after tap [index] of a bar: [MIN_GAP_MS], or its share for a gap shorter than a beat. At 160
     * BPM a half beat lasts 187 ms, which is a beat and no double tap (#172).
     */
    private fun minGapMs(index: Int): Long =
        MIN_GAP_MS * minOf(pattern.stepsAfter(index), pattern.stepsPerBeat) / pattern.stepsPerBeat

    private fun estimateOf(validGaps: List<Long>): TempoEstimate {
        val bars = validGaps.chunked(pattern.tapsPerBar).filter { it.size == pattern.tapsPerBar }
        val beatBpms = bars.map { bar -> pattern.beatsPerBar * MILLIS_PER_MINUTE / bar.sum().toDouble() }
        val mean = beatBpms.average()
        return TempoEstimate(
            bpm = mean.roundToInt().coerceIn(PlaybackMath.MIN_TARGET_BPM, PlaybackMath.MAX_TARGET_BPM),
            deviationBpm = sampleDeviation(beatBpms),
            barShape = if (pattern.hasShape) shapeOf(bars) else null,
        )
    }

    /** Where each tapped beat after the first fell, as a fraction of its bar, averaged over [bars]. */
    private fun shapeOf(bars: List<List<Long>>): BarShape {
        val perBar =
            bars.map { bar ->
                val length = bar.sum().toDouble()
                bar.runningReduce(Long::plus).dropLast(1).map { it / length }
            }
        val perPosition = (0 until pattern.tapsPerBar - 1).map { index -> perBar.map { it[index] } }
        return BarShape(
            pattern = pattern,
            positions = perPosition.map { it.average() },
            positionDeviations =
                perPosition.map { sampleDeviation(it).coerceAtMost(BarShape.MAX_POSITION_DEVIATION) },
        )
    }

    private fun sampleDeviation(samples: List<Double>): Double {
        val mean = samples.average()
        val squared = samples.sumOf { (it - mean) * (it - mean) }
        return sqrt(squared / (samples.size - 1))
    }

    companion object {
        /** Two bars are enough to show something without treating one bar as a tempo. */
        const val MIN_BARS = 2

        /** At most 300 BPM: a shorter gap is a double tap, not a beat. */
        const val MIN_GAP_MS = 200L

        /** At least 30 BPM: a longer gap per beat is a pause and starts a new sequence. */
        const val MAX_GAP_MS = 2_000L

        private const val MILLIS_PER_MINUTE = 60_000.0
    }
}
