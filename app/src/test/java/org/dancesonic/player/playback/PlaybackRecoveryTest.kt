package org.dancesonic.player.playback

import android.net.Uri
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Recovery after a playback error. Media3 stops on any error and stays stopped, so a dropped connection once left the
 * player silent until the next tap.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlaybackRecoveryTest {
    private var clock = 0L
    private val budget = FailureBudget(now = { clock })

    private fun error(
        code: Int,
        cause: Throwable? = null,
    ) = PlaybackException("failed", cause, code)

    private val networkError =
        error(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, IOException("read", SocketTimeoutException()))
    private val badTrack = error(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)

    @Test
    fun `errors are sorted into network, track and other failures`() {
        assertEquals(
            FailureKind.NETWORK,
            error(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED).failureKind(),
        )
        assertEquals(FailureKind.NETWORK, networkError.failureKind())
        val wrapped =
            HttpDataSource.HttpDataSourceException(
                UnknownHostException(),
                DataSpec(Uri.parse("https://music.example/rest/stream.view?id=1")),
                PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN,
            )
        assertEquals(FailureKind.NETWORK, error(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, wrapped).failureKind())
        assertEquals(FailureKind.TRACK, badTrack.failureKind())
        assertEquals(FailureKind.TRACK, error(PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED).failureKind())
        assertEquals(FailureKind.TRACK, error(PlaybackException.ERROR_CODE_DECODING_FAILED).failureKind())
        assertEquals(FailureKind.OTHER, error(PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED).failureKind())
    }

    @Test
    fun `a network failure retries the track twice, with a longer wait each time, then moves on`() {
        assertEquals(RecoveryStep.Retry(2_000L), budget.next(FailureKind.NETWORK))
        assertEquals(RecoveryStep.Retry(4_000L), budget.next(FailureKind.NETWORK))
        assertEquals(RecoveryStep.SkipToNext, budget.next(FailureKind.NETWORK))
    }

    @Test
    fun `a track that cannot be played is skipped at once`() {
        assertEquals(RecoveryStep.SkipToNext, budget.next(FailureKind.TRACK))
    }

    @Test
    fun `too many failures in a minute stop the recovery, and old ones are forgotten`() {
        repeat(6) { budget.next(FailureKind.TRACK) }
        assertEquals(RecoveryStep.Stop, budget.next(FailureKind.TRACK))

        clock += 61_000L
        assertEquals(RecoveryStep.SkipToNext, budget.next(FailureKind.TRACK))
    }

    @Test
    fun `playing again clears the count, so a later drop is retried again`() {
        val recovery = recovery(FakeTarget())
        recovery.onPlayerError(networkError)
        recovery.onPlayerError(networkError)
        recovery.onIsPlayingChanged(true)

        recovery.onPlayerError(networkError)

        assertEquals(2_000L, scheduled.last().first)
    }

    @Test
    fun `after a network failure the player loads the same track again`() {
        val target = FakeTarget()
        recovery(target).onPlayerError(networkError)

        runScheduled()

        assertEquals(listOf("retry"), target.calls)
    }

    @Test
    fun `after a broken track the player goes on with the next one, and stays put at the end of the queue`() {
        val target = FakeTarget()
        val recovery = recovery(target)
        recovery.onPlayerError(badTrack)
        runScheduled()
        target.next = false
        recovery.onPlayerError(badTrack)
        runScheduled()

        assertEquals(listOf("skip"), target.calls)
    }

    @Test
    fun `a step is dropped when the player has moved on before it runs`() {
        val target = FakeTarget()
        recovery(target).onPlayerError(networkError)
        // The listener started a new queue in the meantime.
        target.failed = false

        runScheduled()

        assertTrue(target.calls.isEmpty())
    }

    @Test
    fun `a new error replaces the step still waiting, and release cancels it`() {
        val recovery = recovery(FakeTarget())
        recovery.onPlayerError(networkError)
        recovery.onPlayerError(networkError)
        assertEquals(1, cancelled.size)

        recovery.release()

        assertEquals(2, cancelled.size)
    }

    @Test
    fun `an error that is not about a track is left alone`() {
        recovery(FakeTarget()).onPlayerError(error(PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED))

        assertTrue(scheduled.isEmpty())
    }

    private val scheduled = mutableListOf<Pair<Long, Runnable>>()
    private val cancelled = mutableListOf<Runnable>()

    private fun recovery(target: RecoveryTarget) =
        ErrorRecovery(target, schedule = { delay, r -> scheduled += delay to r }, cancel = { cancelled += it }, budget)

    /** Runs the step scheduled last, as the player's thread would once its delay has passed. */
    private fun runScheduled() = scheduled.last().second.run()

    private class FakeTarget : RecoveryTarget {
        val calls = mutableListOf<String>()
        var failed = true
        var next = true

        override fun stillFailed() = failed

        override fun hasNext() = next

        override fun retry() {
            calls += "retry"
        }

        override fun skipToNext() {
            calls += "skip"
        }
    }
}
