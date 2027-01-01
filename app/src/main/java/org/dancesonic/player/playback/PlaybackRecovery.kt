package org.dancesonic.player.playback

import android.util.Log
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** What stopped playback, as far as recovering from it goes. */
internal enum class FailureKind {
    /** The connection failed or timed out: the track is probably fine, so it is worth trying again. */
    NETWORK,

    /** This track cannot be played (an HTTP error, a broken or unknown file): the rest of the queue may be fine. */
    TRACK,

    /** Nothing that points at one track, such as a failing audio output. Left to the listener. */
    OTHER,
}

internal fun PlaybackException.failureKind(): FailureKind =
    when {
        errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
            hasNetworkCause() -> FailureKind.NETWORK
        errorCode in TRACK_ERROR_CODES -> FailureKind.TRACK
        else -> FailureKind.OTHER
    }

/** True when a connection failure is somewhere in the chain of causes. */
internal fun Throwable.hasNetworkCause(): Boolean =
    generateSequence(this) { it.cause }.take(MAX_CAUSES).any {
        it is SocketTimeoutException ||
            it is ConnectException ||
            it is NoRouteToHostException ||
            it is UnknownHostException ||
            it is SocketException
    }

/** What to do after a playback error. */
internal sealed interface RecoveryStep {
    /** Load the same track again after [delayMs], from where it stopped. */
    data class Retry(
        val delayMs: Long,
    ) : RecoveryStep

    /** Go on with the next track in the queue. */
    data object SkipToNext : RecoveryStep

    /** Too many failures in a short time: leave the player stopped until the listener acts. */
    data object Stop : RecoveryStep

    /** Not a failure of a track; nothing to do. */
    data object None : RecoveryStep
}

/**
 * Decides how to recover from playback errors. A network failure retries the same track, [retriesPerTrack] times at
 * most; after that, and for a track that cannot be played, playback moves on to the next track. More than
 * [failureLimit] failures within [windowMs] stop the recovery, so a server that is gone does not make the player run
 * through the whole queue. [recovered] clears the count once a track plays again.
 */
internal class FailureBudget(
    private val now: () -> Long,
    private val windowMs: Long = FAILURE_WINDOW_MS,
    private val retriesPerTrack: Int = RETRIES_PER_TRACK,
    private val failureLimit: Int = FAILURE_LIMIT,
) {
    private val failures = ArrayDeque<Long>()

    fun next(kind: FailureKind): RecoveryStep {
        if (kind == FailureKind.OTHER) return RecoveryStep.None
        val time = now()
        while (failures.isNotEmpty() && time - failures.first() > windowMs) failures.removeFirst()
        failures.addLast(time)
        val count = failures.size
        return when {
            count > failureLimit -> RecoveryStep.Stop
            kind == FailureKind.NETWORK && count <= retriesPerTrack -> RecoveryStep.Retry(RETRY_STEP_MS * count)
            else -> RecoveryStep.SkipToNext
        }
    }

    fun recovered() = failures.clear()

    private companion object {
        const val FAILURE_WINDOW_MS = 60_000L
        const val RETRIES_PER_TRACK = 2
        const val FAILURE_LIMIT = 6
        const val RETRY_STEP_MS = 2_000L
    }
}

/** The player as [ErrorRecovery] drives it. */
internal interface RecoveryTarget {
    /** The player is still stopped on an error; false once anything, such as a new queue, has moved it on. */
    fun stillFailed(): Boolean

    fun hasNext(): Boolean

    /** Loads the failed track again; playback goes on if it was playing. */
    fun retry()

    fun skipToNext()
}

/**
 * Gets playback going again after an error. Media3 stops on any error and stays stopped, so without this a dropped
 * connection left the player silent until the next tap. A pending step is dropped when the player has moved on by
 * the time it runs. [schedule] and [cancel] run work later on the player's thread.
 */
internal class ErrorRecovery(
    private val target: RecoveryTarget,
    private val schedule: (delayMs: Long, Runnable) -> Unit,
    private val cancel: (Runnable) -> Unit,
    private val budget: FailureBudget = FailureBudget(System::currentTimeMillis),
) : Player.Listener {
    private var pending: Runnable? = null

    override fun onPlayerError(error: PlaybackException) {
        val step = budget.next(error.failureKind())
        // The error code name only: the message and causes can hold the stream URL, which carries the API key.
        Log.d(TAG, "Playback error ${error.errorCodeName}: $step")
        when (step) {
            is RecoveryStep.Retry -> later(step.delayMs) { target.retry() }
            RecoveryStep.SkipToNext -> later(0L) { if (target.hasNext()) target.skipToNext() }
            RecoveryStep.Stop, RecoveryStep.None -> Unit
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (isPlaying) budget.recovered()
    }

    /** Drops a step that has not run yet. Called when the player is released. */
    fun release() {
        pending?.let(cancel)
        pending = null
    }

    private fun later(
        delayMs: Long,
        action: () -> Unit,
    ) {
        release()
        val runnable =
            Runnable {
                pending = null
                if (target.stillFailed()) action()
            }
        pending = runnable
        schedule(delayMs, runnable)
    }

    private companion object {
        const val TAG = "ErrorRecovery"
    }
}

/** [RecoveryTarget] over a Media3 [Player]. */
internal class PlayerRecoveryTarget(
    private val player: Player,
) : RecoveryTarget {
    override fun stillFailed(): Boolean = player.playerError != null && player.playbackState == Player.STATE_IDLE

    override fun hasNext(): Boolean = player.hasNextMediaItem()

    override fun retry() = player.prepare()

    override fun skipToNext() {
        player.seekToNextMediaItem()
        player.prepare()
    }
}

/**
 * Errors of one track: input and output (2xxx; the network ones are sorted out first), parsing (3xxx) and decoding
 * (4xxx). Audio output errors (5xxx) and the rest are not about the track.
 */
private const val FIRST_TRACK_ERROR = PlaybackException.ERROR_CODE_IO_UNSPECIFIED
private const val FIRST_AUDIO_OUTPUT_ERROR = PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED
private val TRACK_ERROR_CODES = FIRST_TRACK_ERROR until FIRST_AUDIO_OUTPUT_ERROR

/** Enough to reach the socket error inside Media3's and OkHttp's wrappers, and bounded against a cycle. */
private const val MAX_CAUSES = 10
