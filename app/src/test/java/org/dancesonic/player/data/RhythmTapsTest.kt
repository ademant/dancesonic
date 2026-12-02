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
import org.dancesonic.player.dance.RhythmSegment
import org.dancesonic.player.dance.RhythmTap
import org.dancesonic.player.data.db.DanceLookupEntity
import org.dancesonic.player.data.db.DanceSonicDatabase
import org.dancesonic.player.data.db.EditKind
import org.dancesonic.player.data.db.EditStatus
import org.dancesonic.player.testsupport.TestSubsonicServer
import org.dancesonic.player.testsupport.tokenStoreFor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RhythmTapsTest {
    private val mbid = "5ec2d0c5-03e3-4d8b-9ad2-0c11a6b7a5d1"
    private val now = 1_000_000L
    private lateinit var db: DanceSonicDatabase
    private lateinit var server: TestSubsonicServer

    private val segments =
        listOf(RhythmSegment(15_000, 5, listOf(RhythmTap(15_230, 410, true), RhythmTap(15_890, 90, false))))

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

    private fun rhythm(token: String? = TOKEN): RhythmTaps {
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
        return RhythmTaps(
            database = db,
            tokens = tokens,
            baseUrl = { base },
            flush = { edits.flush() },
            newClients = {
                RhythmClients(
                    DanceBrainzRhythmClient(it, server.plain),
                    DanceBrainzCapabilitiesClient(it, server.plain),
                )
            },
            clock = { now },
        )
    }

    @Test
    fun `refresh stores the patterns and the sessions, and a current list is not read again`() {
        runBlocking { db.danceLookupDao().upsert(DanceLookupEntity(mbid, checkedAt = now, rhythmTapsVersion = "r7")) }
        server.enqueue(json(CAPABILITIES))
        server.enqueue(json(PATTERNS))
        server.enqueue(sessions(version = "r7", etag = "\"e1\""))
        val repo = rhythm()

        runBlocking { repo.refresh(mbid) }

        assertTrue(repo.support.value is RhythmSupport.Supported)
        assertEquals(listOf("1-3", "m123"), runBlocking { repo.observePatternRows().first() }.map { it.name })
        val stored = runBlocking { repo.observeSessions(mbid).first() }.single()
        assertEquals("5,6", stored.tagIds)
        assertEquals(3, stored.tapCount)
        assertTrue(stored.mine)

        runBlocking { repo.refreshSessions(mbid) }
        assertEquals(3, server.server.requestCount)
    }

    @Test
    fun `a new revision from the lookup reads the list again, and 304 keeps it`() {
        runBlocking { db.danceLookupDao().upsert(DanceLookupEntity(mbid, checkedAt = now, rhythmTapsVersion = "r7")) }
        server.enqueue(sessions(version = "r7", etag = "\"e1\""))
        val repo = rhythm()
        runBlocking { repo.refreshSessions(mbid) }
        runBlocking { db.danceLookupDao().upsert(DanceLookupEntity(mbid, checkedAt = now, rhythmTapsVersion = "r8")) }
        server.enqueue(MockResponse.Builder().code(304).build())

        runBlocking { repo.refreshSessions(mbid) }

        server.server.takeRequest()
        assertEquals("\"e1\"", server.server.takeRequest().headers["If-None-Match"])
        assertEquals(1, runBlocking { repo.observeSessions(mbid).first() }.size)
        runBlocking { repo.refreshSessions(mbid) }
        assertEquals(2, server.server.requestCount)
    }

    @Test
    fun `a saved session goes out through the edit queue and the list is read again`() {
        server.enqueue(json("""{"change":{"status":"applied"}}"""))
        server.enqueue(sessions(version = "r8", etag = "\"e2\""))
        val repo = rhythm()

        val outcome = runBlocking { repo.save(mbid, segments) }

        assertEquals(RhythmSaveOutcome.Sent, outcome)
        val post = server.server.takeRequest()
        assertEquals("POST", post.method)
        assertEquals("gzip", post.headers["Content-Encoding"])
        assertTrue(runBlocking { db.editQueueDao().observeAll().first() }.isEmpty())
        assertEquals(1, runBlocking { repo.observeSessions(mbid).first() }.size)
    }

    @Test
    fun `without a sign-in the session waits in the queue with its body`() {
        val repo = rhythm(token = null)

        val outcome = runBlocking { repo.save(mbid, segments) }

        assertEquals(RhythmSaveOutcome.Queued, outcome)
        val queued = runBlocking { db.editQueueDao().withStatus(EditStatus.QUEUED) }.single()
        assertEquals(EditKind.RHYTHM_SESSION, queued.kind)
        assertEquals(segments, DanceBrainzRhythmClient.decodeSession(requireNotNull(queued.payload)))
        assertEquals(0, server.server.requestCount)
    }

    @Test
    fun `a refused session is not sent again and says why`() {
        server.enqueue(json("""{"error":{"code":"pattern_invalid","field":"tag_id","message":"x"}}""", code = 422))
        val repo = rhythm()

        val outcome = runBlocking { repo.save(mbid, segments) }

        assertEquals(RhythmSaveOutcome.Refused, outcome)
        val held = runBlocking { db.editQueueDao().withStatus(EditStatus.CONFLICT) }.single()
        assertNotNull(held.lastError)
        assertTrue(held.lastError.orEmpty().contains("pattern"))
    }

    @Test
    fun `a moderated server holds the session for review`() {
        server.enqueue(json("""{"change":{"status":"pending"}}""", code = 202))

        assertEquals(RhythmSaveOutcome.HeldForReview, runBlocking { rhythm().save(mbid, segments) })
    }

    @Test
    fun `a server without rhythm taps is marked as such`() {
        server.enqueue(json("""{"service":"dancebrainz"}"""))
        val repo = rhythm()

        runBlocking { repo.refresh(mbid) }

        assertEquals(RhythmSupport.Unsupported, repo.support.value)
        assertEquals(1, server.server.requestCount)
    }

    @Test
    fun `signing out forgets the session lists, whose own marks belong to the account`() {
        server.enqueue(sessions(version = "r7", etag = null))
        val repo = rhythm()
        runBlocking { repo.refreshSessions(mbid) }

        runBlocking { repo.forgetAccount() }

        assertTrue(runBlocking { repo.observeSessions(mbid).first() }.isEmpty())
    }

    @Test
    fun `refreshing the patterns keeps when each was last used`() {
        server.enqueue(json(CAPABILITIES))
        server.enqueue(json(PATTERNS))
        server.enqueue(json(CAPABILITIES))
        server.enqueue(json(PATTERNS))
        val repo = rhythm()
        runBlocking { repo.refresh(mbid = null) }
        runBlocking { db.rhythmPatternDao().markUsed(listOf(5L), at = 42L) }

        runBlocking { repo.refresh(mbid = null) }

        val rows = runBlocking { repo.observePatternRows().first() }.associate { it.tagId to it.lastUsedAt }
        assertEquals(mapOf(5L to 42L, 6L to null), rows)
    }

    private fun sessions(
        version: String,
        etag: String?,
    ): MockResponse {
        val builder = MockResponse.Builder().code(200)
        etag?.let { builder.addHeader("ETag", it) }
        return builder
            .body(
                """{"mbid":"$mbid","version":"$version","sessions":[{"id":"0123456789abcdef0123456789abcdef",
                    "segments":[{"start_ms":0,"tag_id":5,"taps":[{"at_ms":10,"hold_ms":400,"long":true}]},
                                {"start_ms":5000,"tag_id":6,"taps":[{"at_ms":5000,"hold_ms":90,"long":false},
                                                                    {"at_ms":5500,"hold_ms":90,"long":false}]}],
                    "mine":true,"created_at":"2026-11-20T12:00:00Z"}]}""",
            ).build()
    }

    private fun json(
        body: String,
        code: Int = 200,
    ): MockResponse =
        MockResponse
            .Builder()
            .code(code)
            .body(body)
            .build()

    private companion object {
        const val TOKEN = "dbz_viewer_token_1234567890"
        const val CAPABILITIES =
            """{"rhythm_taps":{"max_taps":2000,"time_unit":"ms","tag_type":"rhythm","write":true}}"""
        const val PATTERNS =
            """[{"id":5,"name":"m123","taps":["long","short","short","short"]},
                {"id":6,"name":"1-3","taps":["short","short"]}]"""
    }
}
