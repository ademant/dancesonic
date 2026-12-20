package org.dancesonic.player.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.dancesonic.player.analysis.AudioFingerprint
import org.dancesonic.player.dance.DanceBrainzCredential
import org.dancesonic.player.dance.DanceBrainzException
import org.dancesonic.player.dance.RecordingQuery
import org.dancesonic.player.dance.RecordingResolveSource
import org.dancesonic.player.dance.ResolvedRecording
import org.dancesonic.player.data.db.AlbumEntity
import org.dancesonic.player.data.db.ArtistEntity
import org.dancesonic.player.data.db.DanceLookupEntity
import org.dancesonic.player.data.db.DanceSonicDatabase
import org.dancesonic.player.data.db.EditEntity
import org.dancesonic.player.data.db.EditKind
import org.dancesonic.player.data.db.EditStatus
import org.dancesonic.player.data.db.TrackEntity
import org.dancesonic.player.data.db.isLocalRecordingId
import org.dancesonic.player.data.db.recordingKey
import org.dancesonic.player.testsupport.tokenCredential
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecordingResolverTest {
    private lateinit var db: DanceSonicDatabase
    private var now = 10_000_000_000L
    private var credential: DanceBrainzCredential? = tokenCredential("tok-1")

    /** Fingerprints the music server holds, by song id. A song not listed has none yet. */
    private val fingerprints = mutableMapOf<String, AudioFingerprint>()
    private val fingerprintReads = mutableListOf<String>()

    /** What the fake DanceBrainz answers, by fingerprint value; a value not listed is unreachable. */
    private val answers = mutableMapOf<String, () -> ResolvedRecording>()
    private val resolveCalls = mutableListOf<RecordingQuery>()

    @Before
    fun setUp() {
        db =
            Room
                .inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), DanceSonicDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        runBlocking {
            db.artistDao().upsertAll(listOf(ArtistEntity("ar-1", "Duo", 1)))
            db.albumDao().upsertAll(listOf(AlbumEntity("al-1", "ar-1", "Album", null, 1)))
        }
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun resolver(): RecordingResolver =
        RecordingResolver(
            db,
            credential = { credential },
            source = {
                RecordingResolveSource { query, _ ->
                    resolveCalls += query
                    val answer = answers[query.fingerprint.value] ?: throw DanceBrainzException("no answer")
                    answer()
                }
            },
            clock = { now },
        )

    private fun run(): RecordingResolveRun =
        runBlocking {
            resolver().resolveDue { songId ->
                fingerprintReads += songId
                fingerprints[songId]
            }
        }

    private fun song(
        id: String,
        mbid: String? = null,
        sizeBytes: Long? = 1000,
    ) = TrackEntity(
        id = id,
        albumId = "al-1",
        artistName = "Duo",
        title = "Tune $id",
        trackNumber = 1,
        durationSec = 125,
        mbid = mbid,
        syncedAt = 1,
        sizeBytes = sizeBytes,
    )

    private fun store(vararg songs: TrackEntity) = runBlocking { db.trackDao().upsertAll(songs.toList()) }

    private fun stored(id: String): TrackEntity = runBlocking { db.trackDao().get(id) } ?: error("No track $id")

    @Test
    fun `a song with an MBID keeps it and is never resolved`() {
        store(song("s-1", mbid = MBID))
        fingerprints["s-1"] = FINGERPRINT

        val outcome = run()

        assertEquals(0, outcome.checked)
        assertTrue(fingerprintReads.isEmpty())
        assertTrue(resolveCalls.isEmpty())
        assertEquals(MBID, stored("s-1").recordingKey)
        assertNull(stored("s-1").recordingId)
    }

    @Test
    fun `a song without an MBID gets the recording DanceBrainz resolves its fingerprint to`() {
        store(song("s-1"))
        fingerprints["s-1"] = FINGERPRINT
        answers[FINGERPRINT.value] = { ResolvedRecording(LOCAL_ID, local = true) }

        val outcome = run()

        assertEquals(1, outcome.resolved)
        val query = resolveCalls.single()
        assertEquals("Tune s-1", query.title)
        assertEquals("Duo", query.artist)
        assertEquals(125, query.durationSec)
        val track = stored("s-1")
        assertNull(track.mbid)
        assertEquals(LOCAL_ID, track.recordingId)
        assertEquals(LOCAL_ID, track.recordingKey)
        assertEquals(listOf(LOCAL_ID), runBlocking { db.trackDao().allMbids() })
    }

    @Test
    fun `a song without a fingerprint yet is not resolved by its tags and is tried again later`() {
        store(song("s-1"))

        run()

        assertTrue(resolveCalls.isEmpty())
        assertNull(stored("s-1").recordingId)

        // Not asked again at once, but after the retry interval, by when the server has analysed it.
        fingerprintReads.clear()
        run()
        assertTrue(fingerprintReads.isEmpty())

        now += RecordingResolver.UNRESOLVED_RETRY_MILLIS + 1
        fingerprints["s-1"] = FINGERPRINT
        answers[FINGERPRINT.value] = { ResolvedRecording(LOCAL_ID, local = true) }
        run()
        assertEquals(LOCAL_ID, stored("s-1").recordingId)
    }

    @Test
    fun `without a DanceBrainz sign-in nothing is read or resolved`() {
        credential = null
        store(song("s-1"))
        fingerprints["s-1"] = FINGERPRINT

        val outcome = run()

        assertEquals(0, outcome.checked)
        assertTrue(fingerprintReads.isEmpty())
        assertTrue(resolveCalls.isEmpty())
        assertNull(stored("s-1").recordingCheckedAt)
    }

    @Test
    fun `a local id linked to an MBID later moves the cached data and unsent edits to the MBID`() {
        store(song("s-1"))
        fingerprints["s-1"] = FINGERPRINT
        answers[FINGERPRINT.value] = { ResolvedRecording(LOCAL_ID, local = true) }
        run()
        runBlocking {
            db.danceMetadataDao().replaceDances(LOCAL_ID, listOf("bourrée"), emptyList(), fetchedAt = 5)
            db.danceLookupDao().upsert(DanceLookupEntity(LOCAL_ID, checkedAt = now))
            db.editQueueDao().insert(EditEntity(kind = EditKind.SHOES, mbid = LOCAL_ID, value = 3, queuedAt = now))
        }

        // Not due again within the week.
        resolveCalls.clear()
        now += RecordingResolver.LOCAL_RECHECK_MILLIS - 1
        run()
        assertTrue(resolveCalls.isEmpty())

        now += 2
        answers[FINGERPRINT.value] = { ResolvedRecording(MBID, local = false) }
        run()

        assertEquals(MBID, stored("s-1").recordingKey)
        runBlocking {
            assertEquals(listOf("bourrée"), db.danceMetadataDao().danceTypesFor(MBID))
            assertTrue(db.danceMetadataDao().danceTypesFor(LOCAL_ID).isEmpty())
            // The lookup moved and is due, so the data DanceBrainz merged under the MBID is read again.
            assertTrue(db.danceLookupDao().checkedSince(listOf(MBID), since = 1).isEmpty())
            assertEquals(
                MBID,
                db
                    .editQueueDao()
                    .withStatus(EditStatus.QUEUED)
                    .single()
                    .mbid,
            )
        }
    }

    @Test
    fun `a song resolved to an MBID is not resolved again while its file is unchanged`() {
        store(song("s-1"))
        fingerprints["s-1"] = FINGERPRINT
        answers[FINGERPRINT.value] = { ResolvedRecording(MBID, local = false) }
        run()
        resolveCalls.clear()

        now += RecordingResolver.LOCAL_RECHECK_MILLIS * 10
        run()

        assertTrue(resolveCalls.isEmpty())
    }

    @Test
    fun `a song whose file changed is resolved again by its new fingerprint`() {
        store(song("s-1"))
        fingerprints["s-1"] = FINGERPRINT
        answers[FINGERPRINT.value] = { ResolvedRecording(MBID, local = false) }
        run()

        // The sync writes the song again with a new size, as after the file was replaced.
        val synced = song("s-1", sizeBytes = 2000).withStoredLocalState(stored("s-1"))
        store(synced)
        assertEquals(MBID, stored("s-1").recordingId)
        fingerprints["s-1"] = OTHER_FINGERPRINT
        answers[OTHER_FINGERPRINT.value] = { ResolvedRecording(LOCAL_ID, local = true) }
        run()

        assertEquals(LOCAL_ID, stored("s-1").recordingId)
    }

    @Test
    fun `a sync keeps the resolved recording, and drops it once the file has an MBID`() {
        store(song("s-1"))
        fingerprints["s-1"] = FINGERPRINT
        answers[FINGERPRINT.value] = { ResolvedRecording(LOCAL_ID, local = true) }
        run()
        val resolved = stored("s-1")

        val same = song("s-1").withStoredLocalState(resolved)
        assertEquals(resolved, same)

        val tagged = song("s-1", mbid = MBID).withStoredLocalState(resolved)
        assertNull(tagged.recordingId)
        assertEquals(MBID, tagged.recordingKey)
    }

    @Test
    fun `a song DanceBrainz refuses is skipped and the others are still resolved`() {
        store(song("s-1"), song("s-2"))
        fingerprints["s-1"] = FINGERPRINT
        fingerprints["s-2"] = OTHER_FINGERPRINT
        answers[FINGERPRINT.value] = { throw DanceBrainzException("bad value", httpCode = 422) }
        answers[OTHER_FINGERPRINT.value] = { ResolvedRecording(LOCAL_ID, local = true) }

        val outcome = run()

        assertEquals(1, outcome.failed)
        assertEquals(1, outcome.resolved)
        assertNull(stored("s-1").recordingId)
        assertNotNull(stored("s-1").recordingCheckedAt)
        assertEquals(LOCAL_ID, stored("s-2").recordingId)
    }

    @Test
    fun `a refused sign-in or an unreachable server ends the run and leaves the songs due`() {
        store(song("s-1"), song("s-2"))
        fingerprints["s-1"] = FINGERPRINT
        fingerprints["s-2"] = OTHER_FINGERPRINT
        answers[FINGERPRINT.value] = { throw DanceBrainzException("revoked", httpCode = 401) }

        val outcome = run()

        assertEquals(1, outcome.checked)
        assertEquals(1, resolveCalls.size)
        assertNull(stored("s-1").recordingCheckedAt)
        assertNull(stored("s-2").recordingCheckedAt)
    }

    @Test
    fun `a music server that cannot be reached ends the run`() {
        store(song("s-1"))

        val outcome =
            runBlocking { resolver().resolveDue { throw IOException("offline") } }

        assertEquals(1, outcome.failed)
        assertTrue(resolveCalls.isEmpty())
        assertNull(stored("s-1").recordingCheckedAt)
    }

    @Test
    fun `an answer that is not a recording id is not stored`() {
        store(song("s-1"))
        fingerprints["s-1"] = FINGERPRINT
        answers[FINGERPRINT.value] = { ResolvedRecording("../etc", local = true) }

        run()

        assertNull(stored("s-1").recordingId)
    }

    @Test
    fun `a local id is told apart from an MBID, so it is never linked to musicbrainz org`() {
        assertTrue(isLocalRecordingId(LOCAL_ID))
        assertFalse(isLocalRecordingId(MBID))
        assertFalse(isLocalRecordingId("not-an-id"))
    }

    private companion object {
        const val MBID = "7f9c2a1e-0d3b-4c5a-9e8f-1a2b3c4d5e6f"
        const val LOCAL_ID = "0192f3a4-5b6c-8d7e-8f90-a1b2c3d4e5f6"
        val FINGERPRINT = AudioFingerprint("chromaprint", "AQADtE", 120)
        val OTHER_FINGERPRINT = AudioFingerprint("chromaprint", "AQADzz", 120)
    }
}
