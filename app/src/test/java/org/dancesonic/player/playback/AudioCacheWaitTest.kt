package org.dancesonic.player.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * A track whose download the prefetch has begun starts playing once its first block is on disk. The prefetch once
 * wrote the whole track as one file, and the player, waiting for it, did not start until the whole track had arrived.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AudioCacheWaitTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun `the player reads a track the prefetch is still downloading`() {
        val size = 4L * 1024 * 1024
        // The server sends the first two blocks at once, then nothing until the test lets it go on.
        val upstream = GatedSource(size = size, gateAt = 2 * AudioCache.WRITE_BLOCK_BYTES)
        val cache = AudioCache(context)
        val uri = Uri.parse("https://music.example/rest/stream.view?id=song-1")
        val prefetch = thread { runBlocking { cache.prefetch("song-1", uri, size, { upstream }) } }
        try {
            assertTrue("download started", upstream.reachedGate.await(WAIT_SECONDS, TimeUnit.SECONDS))

            val player = cache.dataSourceFactory { upstream }.createDataSource()
            val reader = Executors.newSingleThreadExecutor()
            val firstBytes =
                reader.submit<Int> {
                    player.open(
                        DataSpec
                            .Builder()
                            .setUri(uri)
                            .setKey("song-1")
                            .build(),
                    )
                    player.read(ByteArray(READ_BYTES), 0, READ_BYTES)
                }

            assertEquals(READ_BYTES, firstBytes.get(WAIT_SECONDS, TimeUnit.SECONDS))
            assertEquals("one download for both readers", 1, upstream.opens)
            upstream.release.countDown()
            reader.submit { player.close() }.get(WAIT_SECONDS, TimeUnit.SECONDS)
            reader.shutdown()
        } finally {
            upstream.release.countDown()
            prefetch.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS))
        }
    }

    /** Serves [size] zero bytes, and stops after [gateAt] of them until [release] opens. */
    private class GatedSource(
        private val size: Long,
        private val gateAt: Long,
    ) : DataSource {
        val reachedGate = CountDownLatch(1)
        val release = CountDownLatch(1)

        @Volatile
        var opens = 0
            private set

        private var position = 0L
        private var uri: Uri? = null

        override fun addTransferListener(transferListener: TransferListener) = Unit

        override fun open(dataSpec: DataSpec): Long {
            opens++
            uri = dataSpec.uri
            position = dataSpec.position
            return size - position
        }

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            if (position >= size) return C.RESULT_END_OF_INPUT
            if (position >= gateAt) {
                reachedGate.countDown()
                release.await()
            }
            val limit = if (position < gateAt) gateAt else size
            val n = minOf(length.toLong(), limit - position).toInt()
            position += n
            return n
        }

        override fun getUri(): Uri? = uri

        override fun close() = Unit
    }

    private companion object {
        const val READ_BYTES = 1024
        const val WAIT_SECONDS = 10L
    }
}
