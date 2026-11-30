package org.dancesonic.player.playback

import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Estimates a tempo from taps on the beat. Pure Kotlin, so the timing can be tested without a device: the caller
 * supplies the clock, or passes the time of each tap. Every valid gap in the current sequence contributes to the
 * estimate: the BPM is the arithmetic mean of the tempo implied by each gap, and [TempoEstimate.deviationBpm] is
 * their sample standard deviation. A pause or a double tap starts a new sequence instead of skewing the result.
 */
class TapTempoEstimator(
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val gaps = ArrayDeque<Long>()
    private var lastTapMs: Long? = null

    /** The number of taps in the current sequence: the gaps held, plus the first tap. */
    val tapCount: Int
        get() = if (lastTapMs == null) 0 else gaps.size + 1

    /** The current estimate, or null until there are enough taps. Limited to the range the player bar offers. */
    val estimate: TempoEstimate?
        get() = if (gaps.size < MIN_TAPS - 1) null else estimateOf(gaps)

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
        if (gap !in MIN_GAP_MS..MAX_GAP_MS) {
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

    private fun estimateOf(validGaps: List<Long>): TempoEstimate {
        val samples = validGaps.map { MILLIS_PER_MINUTE / it.toDouble() }
        val mean = samples.average()
        val squared = samples.sumOf { (it - mean) * (it - mean) }
        val deviation = sqrt(squared / (samples.size - 1))
        return TempoEstimate(
            bpm = mean.roundToInt().coerceIn(PlaybackMath.MIN_TARGET_BPM, PlaybackMath.MAX_TARGET_BPM),
            deviationBpm = deviation,
        )
    }

    companion object {
        /** Three taps give two gaps; that is enough to show something without treating one tap as a tempo. */
        const val MIN_TAPS = 3

        /** At most 300 BPM: a shorter gap is a double tap, not a beat. */
        const val MIN_GAP_MS = 200L

        /** At least 30 BPM: a longer gap is a pause and starts a new sequence. */
        const val MAX_GAP_MS = 2_000L

        private const val MILLIS_PER_MINUTE = 60_000.0
    }
}
