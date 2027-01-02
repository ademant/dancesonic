package org.dancesonic.player.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.dancesonic.player.data.db.AlbumEntity
import org.dancesonic.player.data.db.ArtistEntity
import org.dancesonic.player.data.db.DanceSonicDatabase
import org.dancesonic.player.data.db.TrackEntity
import org.dancesonic.player.playback.BarShape
import org.dancesonic.player.playback.TapPattern
import org.dancesonic.player.subsonic.UserBpmReporter
import org.dancesonic.player.testsupport.TestSubsonicServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UserBpmUploaderTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private lateinit var db: DanceSonicDatabase
    private lateinit var server: TestSubsonicServer

    @Before
    fun setUp() {
        db =
            Room
                .inMemoryDatabaseBuilder(
                    ApplicationProvider.getApplicationContext(),
                    DanceSonicDatabase::class.java,
                ).allowMainThreadQueries()
                .build()
        server = TestSubsonicServer()
    }

    @After
    fun tearDown() {
        server.close()
        db.close()
    }

    @Test
    fun `a local tempo with no account value is sent with its spread`() =
        runTest {
            seed("s-1", 124, 3.25)
            server.enqueueJson(song("s-1"))
            server.enqueueJson(OK)

            val result = uploader().upload(server.settings)

            assertEquals(UserBpmUploadResult(sent = 1, skipped = 0, failed = 0), result)
            assertEquals("Uploaded 1 tempo.", result.summary())
            val read = server.server.takeRequest()
            assertEquals("/rest/getSong.view", read.url.encodedPath)
            assertEquals("s-1", read.url.queryParameter("id"))
            val written = server.server.takeRequest()
            assertEquals("/rest/setUserBpm.view", written.url.encodedPath)
            assertEquals("124", written.url.queryParameter("bpm"))
            assertEquals("3.25", written.url.queryParameter("deviation"))
        }

    @Test
    fun `a tempo already on the account is left alone`() =
        runTest {
            seed("s-1", 124, 3.25)
            server.enqueueJson(song("s-1", userBpm = 124, deviation = 3.25))

            val result = uploader().upload(server.settings)

            assertEquals(UserBpmUploadResult(sent = 0, skipped = 1, failed = 0), result)
            assertEquals(1, server.server.requestCount)
        }

    @Test
    fun `a different account tempo is never overwritten`() =
        runTest {
            seed("s-1", 124, 3.25)
            server.enqueueJson(song("s-1", userBpm = 132, deviation = 1.0))

            val result = uploader().upload(server.settings)

            assertEquals(UserBpmUploadResult(sent = 0, skipped = 1, failed = 0), result)
            assertEquals(1, server.server.requestCount)
        }

    @Test
    fun `a missing spread is added to a tempo already on the account`() =
        runTest {
            seed("s-1", 124, 3.25)
            server.enqueueJson(song("s-1", userBpm = 124))
            server.enqueueJson(OK)

            val result = uploader().upload(server.settings)

            assertEquals(UserBpmUploadResult(sent = 1, skipped = 0, failed = 0), result)
            server.server.takeRequest()
            assertEquals(
                "3.25",
                server.server
                    .takeRequest()
                    .url
                    .queryParameter("deviation"),
            )
        }

    @Test
    fun `a bar shape is added to the same tempo on the account when the server can keep it`() =
        runTest {
            seed("s-1", 120, 1.5, POLSKA)
            server.advertised = server.advertised + UserBpmReporter.PATTERN_EXTENSION
            server.enqueueJson(song("s-1", userBpm = 120, deviation = 1.5))
            server.enqueueJson(OK)

            val result = uploader().upload(server.settings)

            assertEquals(UserBpmUploadResult(sent = 1, skipped = 0, failed = 0), result)
            val written = takeNonExtensionRequests(2).last().url
            assertEquals("120", written.queryParameter("bpm"))
            assertEquals("1.5", written.queryParameter("deviation"))
            assertEquals("1,3", written.queryParameter("tapped"))
            assertEquals("0.62", written.queryParameter("positions"))
        }

    @Test
    fun `a bar shape already on the account is left alone`() =
        runTest {
            seed("s-1", 120, 1.5, POLSKA)
            server.advertised = server.advertised + UserBpmReporter.PATTERN_EXTENSION
            server.enqueueJson(song("s-1", userBpm = 120, deviation = 1.5, pattern = POLSKA_JSON))

            val result = uploader().upload(server.settings)

            assertEquals(UserBpmUploadResult(sent = 0, skipped = 1, failed = 0), result)
        }

    @Test
    fun `without the extension a bar shape alone is no reason to send`() =
        runTest {
            seed("s-1", 120, 1.5, POLSKA)
            server.enqueueJson(song("s-1", userBpm = 120, deviation = 1.5))

            val result = uploader().upload(server.settings)

            assertEquals(UserBpmUploadResult(sent = 0, skipped = 1, failed = 0), result)
        }

    @Test
    fun `adding a spread keeps the bar shape already on the account`() =
        runTest {
            seed("s-1", 120, 1.5)
            server.advertised = server.advertised + UserBpmReporter.PATTERN_EXTENSION
            server.enqueueJson(song("s-1", userBpm = 120, pattern = POLSKA_JSON))
            server.enqueueJson(OK)

            uploader().upload(server.settings)

            val written = takeNonExtensionRequests(2).last().url
            assertEquals("1.5", written.queryParameter("deviation"))
            assertEquals("1,3", written.queryParameter("tapped"))
        }

    /** The next [count] requests other than the extension check, which a client makes once. */
    private fun takeNonExtensionRequests(count: Int): List<mockwebserver3.RecordedRequest> =
        generateSequence { server.server.takeRequest() }
            .filterNot { it.url.encodedPath.endsWith("getOpenSubsonicExtensions.view") }
            .take(count)
            .toList()

    @Test
    fun `one failed song does not stop the others`() =
        runTest {
            seed("s-1", 124, 3.25)
            seed("s-2", 132, 1.5)
            server.enqueueJson(FAILED)
            server.enqueueJson(song("s-2"))
            server.enqueueJson(OK)

            val result = uploader().upload(server.settings)

            assertEquals(UserBpmUploadResult(sent = 1, skipped = 0, failed = 1), result)
            assertEquals(3, server.server.requestCount)
            server.server.takeRequest() // The failed lookup.
            server.server.takeRequest() // The lookup of s-2.
            val written = server.server.takeRequest()
            assertEquals("s-2", written.url.queryParameter("id"))
        }

    @Test
    fun `without stored tempos nothing is sent`() =
        runTest {
            seed("s-1", bpm = 118)
            val result = uploader().upload(server.settings)

            assertEquals(UserBpmUploadResult(sent = 0, skipped = 0, failed = 0), result)
            assertEquals("No personal tempos are stored on this phone.", result.summary())
            assertEquals(0, server.server.requestCount)
        }

    @Test
    fun `a half-beat shape goes to a server with pattern version 2, with its steps per beat`() =
        runTest {
            seed("s-1", 120, 1.5, GAVOTTE)
            server.advertised = server.advertised + UserBpmReporter.PATTERN_EXTENSION
            server.versions = mapOf(UserBpmReporter.PATTERN_EXTENSION to listOf(1, 2))
            server.enqueueJson(song("s-1"))
            server.enqueueJson(OK)

            val result = uploader().upload(server.settings)

            assertEquals(UserBpmUploadResult(sent = 1, skipped = 0, failed = 0), result)
            val written = takeNonExtensionRequests(2).last().url
            assertEquals("2", written.queryParameter("stepsPerBeat"))
            assertEquals("1,3,5,6,7,9,11,13,15", written.queryParameter("tapped"))
        }

    @Test
    fun `a server with pattern version 1 gets the tempo of a half-beat shape but not the shape`() =
        runTest {
            seed("s-1", 120, 1.5, GAVOTTE)
            server.advertised = server.advertised + UserBpmReporter.PATTERN_EXTENSION
            server.enqueueJson(song("s-1"))
            server.enqueueJson(OK)

            val result = uploader().upload(server.settings)

            assertEquals(UserBpmUploadResult(sent = 1, skipped = 0, failed = 0), result)
            val written = takeNonExtensionRequests(2).last().url
            assertEquals("120", written.queryParameter("bpm"))
            listOf("stepsPerBeat", "beatsPerBar", "tapped", "positions").forEach {
                assertNull(it, written.queryParameter(it))
            }
        }

    @Test
    fun `a half-beat shape read from the account with its steps per beat is left alone`() =
        runTest {
            seed("s-1", 120, 1.5, GAVOTTE)
            server.advertised = server.advertised + UserBpmReporter.PATTERN_EXTENSION
            server.versions = mapOf(UserBpmReporter.PATTERN_EXTENSION to listOf(1, 2))
            server.enqueueJson(song("s-1", userBpm = 120, deviation = 1.5, pattern = GAVOTTE_JSON))

            val result = uploader().upload(server.settings)

            assertEquals(UserBpmUploadResult(sent = 0, skipped = 1, failed = 0), result)
        }

    private fun uploader(): UserBpmUploader =
        UserBpmUploader(
            db,
            clientFor = { server.client },
            reporterFor = { UserBpmReporter(it, server.http) },
            io = dispatcher,
        )

    private suspend fun seed(
        id: String,
        bpm: Int,
        deviation: Double? = null,
        shape: BarShape? = null,
    ) {
        db.artistDao().upsertAll(listOf(ArtistEntity("ar-1", "Ada", syncedAt = 1L)))
        db.albumDao().upsertAll(listOf(AlbumEntity("al-1", "ar-1", "Night", 1999, syncedAt = 1L)))
        db.trackDao().upsertAll(
            listOf(
                TrackEntity(
                    id = id,
                    albumId = "al-1",
                    artistName = "Ada",
                    title = id,
                    trackNumber = 1,
                    durationSec = 200,
                    mbid = null,
                    syncedAt = 1L,
                    bpm = bpm,
                ),
            ),
        )
        if (deviation != null) db.trackDao().setUserBpm(id, bpm, deviation)
        if (shape != null) {
            db.trackDao().setUserBarShape(
                id,
                shape.pattern.beatsPerBar,
                shape.tappedText(),
                shape.positionsText(),
                shape.positionDeviationsText(),
                shape.stepsPerBeatOrNull(),
            )
        }
    }

    private companion object {
        const val OK = """{"subsonic-response":{"status":"ok"}}"""
        const val FAILED =
            """{"subsonic-response":{"status":"failed","error":{"code":70,"message":"not found"}}}"""

        val POLSKA = BarShape(TapPattern.ONE_AND_THREE_IN_THREE, listOf(0.62), listOf(0.02))
        const val POLSKA_JSON =
            """{"beatsPerBar":3,"tapped":[1,3],"positions":[0.62],"positionDeviations":[0.02]}"""

        val GAVOTTE =
            BarShape(
                TapPattern.GAVOTTE_THREE_AND_HALF,
                TapPattern.GAVOTTE_THREE_AND_HALF.evenPositions(),
                List(8) { 0.01 },
            )
        const val GAVOTTE_JSON =
            """{"beatsPerBar":8,"stepsPerBeat":2,"tapped":[1,3,5,6,7,9,11,13,15],""" +
                """"positions":[0.125,0.25,0.3125,0.375,0.5,0.625,0.75,0.875],"positionDeviations":[0.01,0.01,""" +
                """0.01,0.01,0.01,0.01,0.01,0.01]}"""

        fun song(
            id: String,
            userBpm: Int? = null,
            deviation: Double? = null,
            pattern: String? = null,
        ): String {
            val fields =
                listOfNotNull(
                    "\"id\":\"$id\"",
                    userBpm?.let { "\"userBpm\":$it" },
                    deviation?.let { "\"userBpmDeviation\":$it" },
                    pattern?.let { "\"userBpmPattern\":$it" },
                )
            return """{"subsonic-response":{"status":"ok","song":{${fields.joinToString(",")}}}}"""
        }
    }
}
