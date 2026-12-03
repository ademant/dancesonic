package org.dancesonic.player.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.dancesonic.player.dance.DanceBrainzCapabilitiesClient
import org.dancesonic.player.dance.DanceBrainzRatingsClient
import org.dancesonic.player.dance.DanceBrainzRhythmClient
import org.dancesonic.player.dance.DanceBrainzStepClient
import org.dancesonic.player.dance.DanceBrainzTagsClient
import org.dancesonic.player.dance.StepPlayback
import org.dancesonic.player.dance.StepSegment
import org.dancesonic.player.dance.StepSessionDraft
import org.dancesonic.player.dance.StepTap
import org.dancesonic.player.data.db.ChapterEntity
import org.dancesonic.player.data.db.DanceSonicDatabase
import org.dancesonic.player.data.db.EditKind
import org.dancesonic.player.data.db.EditStatus
import org.dancesonic.player.testsupport.TestSubsonicServer
import org.dancesonic.player.testsupport.tokenStoreFor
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
class StepTapsTest {
    private val mbid = "5ec2d0c5-03e3-4d8b-9ad2-0c11a6b7a5d1"
    private val now = 1_000_000L
    private lateinit var db: DanceSonicDatabase
    private lateinit var server: TestSubsonicServer

    private val draft =
        StepSessionDraft(
            taps = listOf(StepTap(1_000, 120), StepTap(1_500, 90)),
            segments = listOf(StepSegment(0, 42)),
            chaptersVersion = "v1",
            playback = StepPlayback(StepPlayback.SPEAKER),
        )

    @Before
    fun setUp() {
        db =
            Room
                .inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), DanceSonicDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        server = TestSubsonicServer()
    }

    @After
    fun tearDown() {
        server.close()
        db.close()
    }

    private fun steps(token: String? = TOKEN): StepTaps {
        val base =
            server.server
                .url("/")
                .toString()
                .toHttpUrl()
        val tokens = tokenStoreFor(token)
        val edits =
            DanceBrainzEdits(
                database = db,
                tokens = tokens,
                baseUrl = { base },
                newClients = {
                    DanceBrainzClients(
                        DanceBrainzRatingsClient(it, server.plain),
                        DanceBrainzTagsClient(it, server.plain),
                        DanceBrainzRhythmClient(it, server.plain),
                        DanceBrainzStepClient(it, server.plain),
                    )
                },
                clock = { now },
            )
        return StepTaps(
            database = db,
            tokens = tokens,
            baseUrl = { base },
            flush = { edits.flush() },
            newClients = {
                StepClients(
                    DanceBrainzStepClient(it, server.plain),
                    DanceBrainzTagsClient(it, server.plain),
                    DanceBrainzCapabilitiesClient(it, server.plain),
                )
            },
            clock = { now },
        )
    }

    @Test
    fun `refresh reads the support, the recording's dances and the own sessions`() {
        server.enqueue(json(DANCE_TAGS))
        server.enqueue(json(CAPABILITIES))
        server.enqueue(json(SESSIONS))
        val repo = steps()

        runBlocking { repo.refresh(mbid) }

        assertTrue(repo.support.value is StepSupport.Supported)
        val labels = runBlocking { repo.observeLabels(mbid).first() }
        assertEquals("An Dro", labels.danceAt(5_000))
        assertEquals(listOf("s1"), runBlocking { repo.observeSessions(mbid).first() }.map { it.id })
    }

    @Test
    fun `chapters give the dance where they are set`() {
        runBlocking {
            db.chapterDao().replaceFor(
                mbid,
                listOf(
                    ChapterEntity(mbid, 0, null, null, 42, "An Dro"),
                    ChapterEntity(mbid, 60_000, null, null, 57, "Hanter Dro"),
                ),
            )
        }

        val labels = runBlocking { steps().observeLabels(mbid).first() }

        assertEquals("Hanter Dro", labels.danceAt(61_000))
    }

    @Test
    fun `without a sign-in the own sessions are not read`() {
        server.enqueue(json(DANCE_TAGS))
        server.enqueue(json(CAPABILITIES))
        val repo = steps(token = null)

        runBlocking { repo.refresh(mbid) }

        assertEquals(2, server.server.requestCount)
    }

    @Test
    fun `a saved session goes out through the edit queue and the list is read again`() {
        server.enqueue(json("""{"id":"s2"}""", code = 201))
        server.enqueue(json(SESSIONS))
        val repo = steps()

        val outcome = runBlocking { repo.save(mbid, draft) }

        assertEquals(StepSaveOutcome.Sent, outcome)
        val post = server.server.takeRequest()
        assertEquals("POST", post.method)
        assertEquals("/api/v1/recordings/$mbid/step-taps", post.url.encodedPath)
        assertTrue(runBlocking { db.editQueueDao().observeAll().first() }.isEmpty())
        assertEquals(1, runBlocking { repo.observeSessions(mbid).first() }.size)
    }

    @Test
    fun `without a sign-in the session waits in the queue with its body`() {
        val repo = steps(token = null)

        val outcome = runBlocking { repo.save(mbid, draft) }

        assertEquals(StepSaveOutcome.Queued, outcome)
        val queued = runBlocking { db.editQueueDao().withStatus(EditStatus.QUEUED) }.single()
        assertEquals(EditKind.STEP_SESSION, queued.kind)
        assertEquals(draft, DanceBrainzStepClient.decodeSession(requireNotNull(queued.payload)))
        assertEquals(0, server.server.requestCount)
    }

    @Test
    fun `a refused session is not sent again and says why`() {
        server.enqueue(json("""{"error":{"code":"tag_not_dance","field":"dance_tag_id","message":"x"}}""", 422))
        val repo = steps()

        val outcome = runBlocking { repo.save(mbid, draft) }

        assertEquals(StepSaveOutcome.Refused, outcome)
        val held = runBlocking { db.editQueueDao().withStatus(EditStatus.CONFLICT) }.single()
        assertTrue(held.lastError.orEmpty().contains("dance"))
    }

    @Test
    fun `a server without step taps is marked as such`() {
        server.enqueue(json(DANCE_TAGS))
        server.enqueue(json("""{"service":"dancebrainz"}"""))
        val repo = steps()

        runBlocking { repo.refresh(mbid) }

        assertEquals(StepSupport.Unsupported, repo.support.value)
        assertEquals(2, server.server.requestCount)
    }

    @Test
    fun `a track's dance is read first and without the credential, so a failed support check keeps it`() {
        server.enqueue(json(DANCE_TAGS))
        server.enqueue(json("""{"error":{"code":"x","message":"x"}}""", code = 503))
        val repo = steps()
        assertTrue(runBlocking { repo.observeLabels(mbid).first() }.waitingForDances)

        val failed = runCatching { runBlocking { repo.refresh(mbid) } }

        assertTrue(failed.isFailure)
        val labels = runBlocking { repo.observeLabels(mbid).first() }
        assertEquals("An Dro", labels.danceAt(0))
        assertNull(server.server.takeRequest().headers["Authorization"])
    }

    @Test
    fun `reading the dances again labels a track whose first read failed`() {
        server.enqueue(MockResponse.Builder().code(503).build())
        server.enqueue(json(DANCE_TAGS))
        val repo = steps()
        runCatching { runBlocking { repo.refresh(mbid) } }
        assertTrue(runBlocking { repo.observeLabels(mbid).first() }.waitingForDances)

        runBlocking { repo.readDances(mbid) }

        val labels = runBlocking { repo.observeLabels(mbid).first() }
        assertEquals(listOf(StepSegment(0, 42)), labels.split(draft.taps).segments)
    }

    @Test
    fun `deleting removes the session from the list, and signing out forgets the rest`() {
        server.enqueue(json(DANCE_TAGS))
        server.enqueue(json(CAPABILITIES))
        server.enqueue(json(SESSIONS))
        server.enqueue(MockResponse.Builder().code(204).build())
        server.enqueue(json("""{"mbid":"$mbid","sessions":[]}"""))
        val repo = steps()
        runBlocking { repo.refresh(mbid) }

        runBlocking { repo.delete(mbid, "s1") }

        assertTrue(runBlocking { repo.observeSessions(mbid).first() }.isEmpty())
        repo.forgetAccount()
        assertTrue(runBlocking { repo.observeSessions(mbid).first() }.isEmpty())
        assertNull(runBlocking { repo.chaptersVersion(mbid) })
    }

    private fun json(
        body: String,
        code: Int = 200,
    ): MockResponse =
        MockResponse
            .Builder()
            .code(code)
            .addHeader("Content-Type", "application/json")
            .body(body)
            .build()

    private companion object {
        const val TOKEN = "dbz_viewer_token_1234567890"
        const val CAPABILITIES =
            """{"step_taps":{"max_taps":2000,"max_segments":50,"time_unit":"ms","tag_type":"dance",
                "playback_routes":["bluetooth","wired","speaker","other","unknown"],"write":true}}"""
        const val DANCE_TAGS =
            """{"tags":[{"tag":{"id":42,"type":"dance","name":"An Dro"},"qualifier":"both"},
                        {"tag":{"id":7,"type":"meter","name":"4/4"}}]}"""
        const val SESSIONS =
            """{"mbid":"5ec2d0c5-03e3-4d8b-9ad2-0c11a6b7a5d1","sessions":[{"id":"s1",
                "taps":[{"at_ms":1000,"hold_ms":120}],
                "segments":[{"start_ms":0,"dance_tag_id":42,"dance":{"name":"An Dro","path":["An Dro"]}}],
                "created_at":"2026-11-20T12:00:00Z"}]}"""
    }
}
