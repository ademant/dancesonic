package org.dancesonic.player.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.ParserException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.net.ConnectException

/** A stream whose connection fails is retried for about half a minute before the error reaches the player. */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StreamLoadErrorPolicyTest {
    private val policy = StreamLoadErrorPolicy()

    private fun info(
        exception: IOException,
        errorCount: Int,
    ) = LoadErrorHandlingPolicy.LoadErrorInfo(
        LoadEventInfo(0L, DataSpec(Uri.parse("https://music.example/rest/stream.view?id=1")), 0L),
        MediaLoadData(C.DATA_TYPE_MEDIA),
        exception,
        errorCount,
    )

    @Test
    fun `a failed connection is retried with growing waits, then given up`() {
        val dropped = IOException("connect", ConnectException())

        val delays = (1..6).map { policy.getRetryDelayMsFor(info(dropped, it)) }

        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 15_000L, C.TIME_UNSET), delays)
    }

    @Test
    fun `the loader allows every retry`() {
        assertTrue(policy.getMinimumLoadableRetryCount(C.DATA_TYPE_MEDIA) >= 5)
    }

    @Test
    fun `a broken file still fails at once`() {
        val broken = ParserException.createForMalformedContainer("bad", null)

        assertEquals(C.TIME_UNSET, policy.getRetryDelayMsFor(info(broken, 1)))
    }
}
