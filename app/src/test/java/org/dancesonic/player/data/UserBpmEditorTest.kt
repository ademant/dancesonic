package org.dancesonic.player.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.dancesonic.player.data.db.AlbumEntity
import org.dancesonic.player.data.db.ArtistEntity
import org.dancesonic.player.data.db.DanceSonicDatabase
import org.dancesonic.player.data.db.TrackEntity
import org.dancesonic.player.data.db.userBarShape
import org.dancesonic.player.playback.BarShape
import org.dancesonic.player.playback.TapPattern
import org.dancesonic.player.playback.TempoEstimate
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
class UserBpmEditorTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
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
    fun `a tap is stored locally and saved to the caller's account`() =
        runTest {
            seedTrack()
            server.enqueueJson(OK)
            val editor = editor()
            editor.set("s-1", TempoEstimate(124, 3.25))

            assertEquals(userBpmSaved(124), editor.message.first { it != null })
            assertEquals(124, db.trackDao().get("s-1")?.userBpm)
            assertEquals(3.25, db.trackDao().get("s-1")?.userBpmDeviation ?: -1.0, 0.001)
            val request = server.server.takeRequest()
            assertEquals("124", request.url.queryParameter("bpm"))
            assertEquals("3.25", request.url.queryParameter("deviation"))
        }

    @Test
    fun `clearing sends bpm zero and drops the local value`() =
        runTest {
            seedTrack()
            server.enqueueJson(OK)
            val editor = editor()
            editor.set("s-1", TempoEstimate(132, 1.5))
            editor.message.first { it != null }
            server.server.takeRequest()
            server.enqueueJson(OK)

            editor.clear("s-1")

            assertEquals(USER_BPM_CLEARED, editor.message.first { it == USER_BPM_CLEARED })
            assertEquals(null, db.trackDao().get("s-1")?.userBpm)
            assertEquals(null, db.trackDao().get("s-1")?.userBpmDeviation)
            val request = server.server.takeRequest()
            assertEquals("0", request.url.queryParameter("bpm"))
            assertNull(request.url.queryParameter("deviation"))
        }

    @Test
    fun `without a server the tempo still changes on the phone`() =
        runTest {
            seedTrack()
            val editor =
                UserBpmEditor(
                    db,
                    currentServer = { null },
                    reporterFor = { error("no reporter without a server") },
                    scope = scope,
                    io = dispatcher,
                )
            editor.set("s-1", TempoEstimate(126, 2.5))

            assertEquals(USER_BPM_LOCAL_ONLY, editor.message.first { it != null })
            assertEquals(126, db.trackDao().get("s-1")?.userBpm)
            assertEquals(2.5, db.trackDao().get("s-1")?.userBpmDeviation ?: -1.0, 0.001)
        }

    @Test
    fun `a bar shape is stored with the tempo and sent when the server can keep it`() =
        runTest {
            seedTrack()
            server.advertised = server.advertised + UserBpmReporter.PATTERN_EXTENSION
            server.enqueueJson(OK)
            val editor = editor(sendsBarShape = true)

            editor.set("s-1", TempoEstimate(120, 1.5, POLSKA))

            assertEquals(userBpmSaved(120), editor.message.first { it != null })
            assertEquals(POLSKA, db.trackDao().get("s-1")?.userBarShape())
            val url = server.server.takeRequest().url
            assertEquals("1,3", url.queryParameter("tapped"))
            assertEquals("0.62", url.queryParameter("positions"))
        }

    @Test
    fun `without the extension the bar shape stays on the phone and the tempo is still sent`() =
        runTest {
            seedTrack()
            server.enqueueJson(OK)
            val editor = editor(sendsBarShape = false)

            editor.set("s-1", TempoEstimate(120, 1.5, POLSKA))

            assertEquals(userBpmSavedShapeLocal(120), editor.message.first { it != null })
            assertEquals(POLSKA, db.trackDao().get("s-1")?.userBarShape())
            val url = server.server.takeRequest().url
            assertEquals("120", url.queryParameter("bpm"))
            assertNull(url.queryParameter("tapped"))
        }

    @Test
    fun `forgetting the tempo also forgets its bar shape`() =
        runTest {
            seedTrack()
            server.enqueueJson(OK)
            server.enqueueJson(OK)
            val editor = editor(sendsBarShape = false)
            editor.set("s-1", TempoEstimate(120, 1.5, POLSKA))
            editor.message.first { it != null }

            editor.clear("s-1")

            editor.message.first { it == USER_BPM_CLEARED }
            val row = db.trackDao().get("s-1")
            assertNull(row?.userBarShape())
            assertNull(row?.userTappedBeats)
        }

    @Test
    fun `tapping every beat again replaces a stored bar shape`() =
        runTest {
            seedTrack()
            server.enqueueJson(OK)
            server.enqueueJson(OK)
            val editor = editor(sendsBarShape = false)
            editor.set("s-1", TempoEstimate(120, 1.5, POLSKA))
            editor.message.first { it == userBpmSavedShapeLocal(120) }

            editor.set("s-1", TempoEstimate(124, 2.0))

            editor.message.first { it == userBpmSaved(124) }
            assertNull(db.trackDao().get("s-1")?.userBarShape())
        }

    @Test
    fun `a half-beat shape stays on the phone when the server stores whole-beat patterns only`() =
        runTest {
            seedTrack()
            server.enqueueJson(OK)
            val pattern = TapPattern.GAVOTTE_THREE_AND_HALF
            val gavotte = BarShape(pattern, pattern.evenPositions(), List(8) { 0.01 })
            // A server with pattern version 1 only.
            val editor =
                UserBpmEditor(
                    db,
                    currentServer = { server.settings },
                    reporterFor = { UserBpmReporter(it, server.http) },
                    scope = scope,
                    io = dispatcher,
                    sendsBarShape = { _, shape -> UserBpmReporter.patternVersionFor(shape) == 1 },
                )

            editor.set("s-1", TempoEstimate(120, 1.5, gavotte))

            assertEquals(userBpmSavedShapeLocal(120), editor.message.first { it != null })
            val row = db.trackDao().get("s-1")
            assertEquals(gavotte, row?.userBarShape())
            assertEquals(2, row?.userStepsPerBeat)
            assertEquals(
                gavotte,
                db
                    .trackDao()
                    .storedUserBpms()
                    .single()
                    .barShape(),
            )
            assertNull(
                server.server
                    .takeRequest()
                    .url
                    .queryParameter("tapped"),
            )
        }

    private fun editor(sendsBarShape: Boolean = false): UserBpmEditor =
        UserBpmEditor(
            db,
            currentServer = { server.settings },
            reporterFor = { UserBpmReporter(it, server.http) },
            scope = scope,
            io = dispatcher,
            sendsBarShape = { _, _ -> sendsBarShape },
        )

    private suspend fun seedTrack() {
        db.artistDao().upsertAll(listOf(ArtistEntity("ar-1", "Ada", syncedAt = 1L)))
        db.albumDao().upsertAll(listOf(AlbumEntity("al-1", "ar-1", "Night", 1999, syncedAt = 1L)))
        db.trackDao().upsertAll(
            listOf(
                TrackEntity(
                    id = "s-1",
                    albumId = "al-1",
                    artistName = "Ada",
                    title = "One",
                    trackNumber = 1,
                    durationSec = 200,
                    mbid = null,
                    syncedAt = 1L,
                    bpm = 118,
                ),
            ),
        )
    }

    private companion object {
        const val OK = """{"subsonic-response":{"status":"ok"}}"""
        val POLSKA = BarShape(TapPattern.ONE_AND_THREE_IN_THREE, listOf(0.62), listOf(0.02))
    }
}
