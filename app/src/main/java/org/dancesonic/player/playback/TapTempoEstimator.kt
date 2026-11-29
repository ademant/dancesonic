package org.dancesonic.player.playback

import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Estimates a tempo from taps on the beat. Pure Kotlin, so the timing can be tested without a device: the caller
 * supplies the clock, or passes the time of each tap. The median of the recent gaps resists a stray double tap. A
 * pause starts a new sequence instead of averaging an idle gap into the tempo.
 */
class TapTempoEstimator(
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val windowSize: Int = DEFAULT_WINDOW_SIZE,
) {
    private val gaps = ArrayDeque<Long>()
    private var lastTapMs: Long? = null

    init {
        require(windowSize >= 2) { "windowSize must hold at least one gap" }
    }

    /** The number of taps in the current sequence: the gaps held, plus the first tap. */
    val tapCount: Int
        get() = if (lastTapMs == null) 0 else gaps.size + 1

    /** The current estimate, or null until there are enough taps. Limited to the range the player bar offers. */
    val bpm: Int?
        get() {
            if (gaps.size < MIN_TAPS - 1) return null
            val median = medianGap() ?: return null
            return (MILLIS_PER_MINUTE / median.toDouble()).roundToInt().coerceIn(
                PlaybackMath.MIN_TARGET_BPM,
                PlaybackMath.MAX_TARGET_BPM,
            )
        }

    /** Records a tap and returns the estimate after it, or null when the sequence is too short. */
    fun tap(atMs: Long = nowMs()): Int? {
        val previous = lastTapMs
        lastTapMs = atMs
        if (previous == null) return null
        val gap = atMs - previous
        if (gap !in MIN_GAP_MS..MAX_GAP_MS) {
            gaps.clear()
            return null
        }
        gaps.addLast(gap)
        while (gaps.size > windowSize) gaps.removeFirst()
        return bpm
    }

    /** Forgets the current sequence, for example when the listener opens another track. */
    fun reset() {
        gaps.clear()
        lastTapMs = null
    }

    private fun medianGap(): Long? {
        if (gaps.isEmpty()) return null
        val sorted = gaps.sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 0) {
            ((sorted[middle - 1] + sorted[middle]) / 2.0).roundToLong()
        } else {
            sorted[middle]
        }
    }

    companion object {
        /** Three taps give two gaps; that is enough to show something without treating one tap as a tempo. */
        const val MIN_TAPS = 3

        /** At most 300 BPM: a shorter gap is a double tap, not a beat. */
        const val MIN_GAP_MS = 200L

        /** At least 30 BPM: a longer gap is a pause and starts a new sequence. */
        const val MAX_GAP_MS = 2_000L

        const val DEFAULT_WINDOW_SIZE = 8
        private const val MILLIS_PER_MINUTE = 60_000.0
    }
}
