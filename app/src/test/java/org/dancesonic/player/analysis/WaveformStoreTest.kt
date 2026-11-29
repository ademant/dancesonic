package org.dancesonic.player.analysis

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.dancesonic.player.data.db.DanceSonicDatabase
import org.dancesonic.player.data.db.OnsetsEntity
import org.dancesonic.player.data.db.WaveformEntity
import org.dancesonic.player.playback.AudioCache
import org.dancesonic.player.testsupport.TestSubsonicServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WaveformStoreTest {
    private lateinit var db: DanceSonicDatabase
    private lateinit var server: TestSubsonicServer
    private lateinit var store: WaveformStore
    private var supported = true

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db =
            Room
                .inMemoryDatabaseBuilder(context, DanceSonicDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        server = TestSubsonicServer()
        store =
            WaveformStore(
                dao = db.waveformDao(),
                tracks = db.trackDao(),
                audio = AudioCache(context),
                settingsProvider = { server.settings },
                analysisFor = { AnalysisClient(it, server.http) },
                serverSupportsAnalysis = { supported },
            )
    }

    @After
    fun tearDown() {
        server.close()
        db.close()
    }

    @Test
    fun `a stored server waveform is saved with its source and time`() =
        runBlocking {
            server.enqueue(MockResponse.Builder().body(WAVEFORM_123).build())

            store.loadFromServer(SONG)

            val row = db.waveformDao().get(SONG)
            assertEquals("server", row?.source)
            assertEquals("1,2,3", row?.peaks)
            assertTrue(row != null && row.computedAt > 0)
        }

    @Test
    fun `a song the server is still working on is asked again after its wait`() =
        runBlocking {
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(202)
                    .setHeader("Retry-After", "1")
                    .body("{}")
                    .build(),
            )
            server.enqueue(MockResponse.Builder().body(WAVEFORM_123).build())

            store.loadFromServer(SONG)

            assertEquals(2, server.server.requestCount)
            assertEquals("1,2,3", db.waveformDao().get(SONG)?.peaks)
        }

    @Test
    fun `nothing is requested when the server does not advertise the analysis`() =
        runBlocking {
            supported = false

            store.loadFromServer(SONG)

            assertEquals(0, server.server.requestCount)
            assertNull(db.waveformDao().get(SONG))
        }

    @Test
    fun `a stored server waveform with its onsets is not requested again or replaced`() =
        runBlocking {
            db.waveformDao().upsert(WaveformEntity(SONG, "9", "server", 1L))
            db.waveformDao().upsertOnsets(OnsetsEntity(SONG, "10", "200", 1L))

            store.loadFromServer(SONG)

            assertEquals(0, server.server.requestCount)
            assertEquals("9", db.waveformDao().get(SONG)?.peaks)
        }

    @Test
    fun `onsets are stored with the waveform and read back`() =
        runBlocking {
            server.enqueue(MockResponse.Builder().body(WITH_ONSETS).build())

            store.loadFromServer(SONG)

            val onsets = store.onsets(SONG)
            assertEquals(listOf(120, 480), onsets?.timesMs?.toList())
            assertEquals(listOf(200, 60), onsets?.strengths?.toList())
            assertEquals("1,2,3", db.waveformDao().get(SONG)?.peaks)
        }

    @Test
    fun `a server waveform stored before onsets existed is asked once more for them`() =
        runBlocking {
            db.waveformDao().upsert(WaveformEntity(SONG, "9", "server", 1L))
            server.enqueue(MockResponse.Builder().body(WITH_ONSETS).build())

            store.loadFromServer(SONG)

            assertEquals(1, server.server.requestCount)
            assertEquals(2, store.onsets(SONG)?.size)
        }

    @Test
    fun `a server without onsets is not asked again at once`() =
        runBlocking {
            server.enqueue(MockResponse.Builder().body(WAVEFORM_123).build())
            store.loadFromServer(SONG)
            assertNull(store.onsets(SONG))

            store.loadFromServer(SONG)

            assertEquals(1, server.server.requestCount)
        }

    @Test
    fun `a day after the server had no onsets, it is asked again`() =
        runBlocking {
            val dayAgo = System.currentTimeMillis() - WaveformStore.ONSETS_RECHECK_MS - 1
            db.waveformDao().upsert(WaveformEntity(SONG, "9", "server", 1L))
            db.waveformDao().upsertOnsets(OnsetsEntity(SONG, "", "", dayAgo))
            server.enqueue(MockResponse.Builder().body(WITH_ONSETS).build())

            store.loadFromServer(SONG)

            assertEquals(1, server.server.requestCount)
            assertEquals(2, store.onsets(SONG)?.size)
        }

    @Test
    fun `clear removes the onsets too`() =
        runBlocking {
            server.enqueue(MockResponse.Builder().body(WITH_ONSETS).build())
            store.loadFromServer(SONG)

            store.clear()

            assertNull(store.onsets(SONG))
            assertNull(db.waveformDao().get(SONG))
        }

    @Test
    fun `a server with no waveform and no pending work stores nothing`() =
        runBlocking {
            server.enqueue(MockResponse.Builder().body("""{"id":"$SONG","waveform":null}""").build())

            store.loadFromServer(SONG)

            assertNull(db.waveformDao().get(SONG))
        }

    @Test
    fun `a failed request stores nothing and does not throw`() =
        runBlocking {
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(500)
                    .body("{}")
                    .build(),
            )

            store.loadFromServer(SONG)

            assertNull(db.waveformDao().get(SONG))
        }

    @Test
    fun `observe gives the stored peaks`() =
        runBlocking {
            db.waveformDao().upsert(WaveformEntity(SONG, "4,5", "local", 1L))

            assertEquals(listOf(4, 5), store.observe(SONG).first())
            assertNull(store.observe("other").first())
        }

    @Test
    fun `local analysis does nothing when the track is not whole in the cache`() =
        runBlocking {
            // No track row exists, so nothing is decoded and nothing is stored.
            store.analyseCached(SONG, sizeBytes = 1_000L)

            assertNull(db.waveformDao().get(SONG))
        }

    private companion object {
        const val SONG = "so-1"
        const val WAVEFORM_123 = """{"id":"so-1","waveform":{"bins":3,"peaks":[1,2,3]}}"""
        const val WITH_ONSETS =
            """{"id":"so-1","waveform":{"bins":3,"peaks":[1,2,3]},""" +
                """"onsets":{"timesMs":[480,120],"strengths":[60,200]}}"""
    }
}
