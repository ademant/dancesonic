package org.dancesonic.player.data

import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.dancesonic.player.analysis.AudioFingerprint
import org.dancesonic.player.dance.DanceBrainzCredential
import org.dancesonic.player.dance.DanceBrainzException
import org.dancesonic.player.dance.RecordingQuery
import org.dancesonic.player.dance.RecordingResolveSource
import org.dancesonic.player.data.db.DanceSonicDatabase
import org.dancesonic.player.data.db.RecordingCandidate
import org.dancesonic.player.data.db.isLocalRecordingId
import org.dancesonic.player.data.db.rekeyRecording
import java.io.IOException
import java.security.MessageDigest

/** Reads a song's audio fingerprint from the music server. Null while the server has none. */
fun interface FingerprintSource {
    /** The fingerprint of [songId], or null. Throws an IOException when the server cannot answer. */
    suspend fun fingerprint(songId: String): AudioFingerprint?
}

/** What one resolve run did: songs looked at, songs that got a new recording id, and songs that failed. */
data class RecordingResolveRun(
    val checked: Int,
    val resolved: Int,
    val failed: Int,
)

/**
 * Gives songs without an MBID the DanceBrainz recording their fingerprint belongs to (#188), so they can be tagged
 * and enriched like any other. A song is resolved by its fingerprint only, never by its tags: one without a
 * fingerprint yet stays unresolved and is tried again later. A song resolved to a local id is resolved again now and
 * then, so that once DanceBrainz links it to an MBID, the device moves what it holds to that MBID.
 *
 * Resolving can create a recording, which is an edit, so it runs only with a DanceBrainz credential.
 */
class RecordingResolver(
    private val db: DanceSonicDatabase,
    private val credential: suspend () -> DanceBrainzCredential?,
    private val source: () -> RecordingResolveSource,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Where database and network work runs. Tests pass their own. */
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /** One run at a time, so two syncs do not resolve the same song twice. */
    private val mutex = Mutex()

    /**
     * Resolves the songs that are due, at most [MAX_PER_RUN] of them. A failure to reach either server ends the run;
     * the songs not reached stay due. A song DanceBrainz refuses is not asked again until it is due again.
     */
    suspend fun resolveDue(fingerprints: FingerprintSource): RecordingResolveRun =
        withContext(io) {
            mutex.withLock {
                val credential = credential() ?: return@withLock RecordingResolveRun(0, 0, 0)
                val now = clock()
                val due =
                    db.trackDao().recordingsDue(
                        unresolvedBefore = now - UNRESOLVED_RETRY_MILLIS,
                        localBefore = now - LOCAL_RECHECK_MILLIS,
                        limit = MAX_PER_RUN,
                    )
                var checked = 0
                var resolved = 0
                var failed = 0
                for (song in due) {
                    val outcome = resolveOne(song, fingerprints, credential, now)
                    checked++
                    when (outcome) {
                        Outcome.Resolved -> resolved++
                        Outcome.Unchanged -> Unit
                        Outcome.Refused -> failed++
                        Outcome.Unreachable -> {
                            failed++
                            break
                        }
                    }
                }
                RecordingResolveRun(checked, resolved, failed)
            }
        }

    private enum class Outcome { Resolved, Unchanged, Refused, Unreachable }

    // One early return per step that ends a song's turn reads more plainly than nesting them.
    @Suppress("ReturnCount")
    private suspend fun resolveOne(
        song: RecordingCandidate,
        fingerprints: FingerprintSource,
        credential: DanceBrainzCredential,
        now: Long,
    ): Outcome {
        val fingerprint =
            try {
                fingerprints.fingerprint(song.id)
            } catch (ignored: IOException) {
                return Outcome.Unreachable
            }
        if (fingerprint == null) {
            db.trackDao().markRecordingChecked(song.id, now)
            return Outcome.Unchanged
        }
        val hash = fingerprintHash(fingerprint)
        val stored = song.recordingId
        if (stored != null && !isLocalRecordingId(stored) && hash == song.recordingFingerprint) {
            db.trackDao().markRecordingChecked(song.id, now)
            return Outcome.Unchanged
        }
        val answer =
            try {
                source().resolve(song.toQuery(fingerprint), credential)
            } catch (e: DanceBrainzException) {
                return if (e.isRefusalOfThisSong()) {
                    db.trackDao().markRecordingChecked(song.id, now)
                    Outcome.Refused
                } else {
                    Outcome.Unreachable
                }
            }
        val id = answer.id.lowercase()
        if (!UUID.matches(id)) {
            db.trackDao().markRecordingChecked(song.id, now)
            return Outcome.Refused
        }
        db.withTransaction {
            if (stored != null && stored != id) db.rekeyRecording(from = stored, to = id)
            db.trackDao().setRecording(song.id, id, hash, now)
        }
        return if (stored == id) Outcome.Unchanged else Outcome.Resolved
    }

    private fun RecordingCandidate.toQuery(fingerprint: AudioFingerprint): RecordingQuery =
        RecordingQuery(
            fingerprint = fingerprint,
            title = title,
            // The stand-in name for a song without an artist is not the artist's name, so it is not sent.
            artist = artistName.takeIf { it != artistName(null) },
            durationSec = durationSec,
        )

    /**
     * True when DanceBrainz refused this song's request for a reason of its own, such as a fingerprint it cannot use.
     * A refused credential, a busy server or no answer at all would fail for every song, and ends the run instead.
     */
    private fun DanceBrainzException.isRefusalOfThisSong(): Boolean {
        val code = httpCode ?: return false
        return code in HTTP_CLIENT_ERRORS && code !in ACCOUNT_REFUSALS
    }

    companion object {
        /** Songs resolved in one run, so a large library is resolved over several syncs, not in one burst. */
        const val MAX_PER_RUN = 200

        /** How long a song without a fingerprint waits before it is asked about again. */
        const val UNRESOLVED_RETRY_MILLIS = 60 * 60 * 1000L

        /** How long a song resolved to a local id waits before it is resolved again, to pick up a link to an MBID. */
        const val LOCAL_RECHECK_MILLIS = 7 * 24 * 60 * 60 * 1000L

        private val HTTP_CLIENT_ERRORS = 400..499

        /** Unauthorised, forbidden, and too many requests: not about the song. */
        private val ACCOUNT_REFUSALS = setOf(401, 403, 429)

        private val UUID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

        /** A short, stable digest of a fingerprint, stored to notice when it changes. */
        internal fun fingerprintHash(fingerprint: AudioFingerprint): String =
            MessageDigest
                .getInstance("SHA-256")
                .digest("${fingerprint.algorithm}:${fingerprint.value}".toByteArray())
                .joinToString("") { "%02x".format(it) }
    }
}
