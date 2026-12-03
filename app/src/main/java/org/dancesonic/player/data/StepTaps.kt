package org.dancesonic.player.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import okhttp3.HttpUrl
import org.dancesonic.player.dance.DanceBrainzCapabilitiesClient
import org.dancesonic.player.dance.DanceBrainzException
import org.dancesonic.player.dance.DanceBrainzStepClient
import org.dancesonic.player.dance.DanceBrainzTagsClient
import org.dancesonic.player.dance.DanceBrainzTokenStore
import org.dancesonic.player.dance.DanceSpan
import org.dancesonic.player.dance.DanceTag
import org.dancesonic.player.dance.StepLabels
import org.dancesonic.player.dance.StepSessionDraft
import org.dancesonic.player.dance.StepSessionSummary
import org.dancesonic.player.dance.StepTapsCapability
import org.dancesonic.player.data.db.DanceSonicDatabase
import org.dancesonic.player.data.db.EditEntity
import org.dancesonic.player.data.db.EditKind
import org.dancesonic.player.data.db.EditStatus

/** The DanceBrainz clients step tapping uses, for one server. */
data class StepClients(
    val steps: DanceBrainzStepClient,
    val tags: DanceBrainzTagsClient,
    val capabilities: DanceBrainzCapabilitiesClient,
)

/** Whether the DanceBrainz server takes dance step taps. */
sealed interface StepSupport {
    /** Not asked yet, or the server could not be reached. Taps can still be saved and are sent later. */
    data object Unknown : StepSupport

    /** The server has no step taps, or does not let clients write them. */
    data object Unsupported : StepSupport

    data class Supported(
        val capability: StepTapsCapability,
    ) : StepSupport
}

/** Where a saved step session stands after the first try to send it. */
enum class StepSaveOutcome {
    Sent,

    /** Not sent yet (no connection, or not signed in). It stays queued and goes out with the next send. */
    Queued,

    /** DanceBrainz refused it; the queue shows why. */
    Refused,
}

/**
 * Dance step tapping on DanceBrainz (#178). Sessions are private to the account, so the list of the account's own
 * sessions is kept in memory only and forgotten on sign-out. The dance of a tap comes from the recording's chapters
 * (stored), or, without chapters, from its single dance tag (read from the server, as the lookup keeps no tag ids).
 * A saved session waits in the DanceBrainz edit queue, so it is sent when the phone is signed in and online.
 */
class StepTaps(
    private val database: DanceSonicDatabase,
    private val tokens: DanceBrainzTokenStore,
    private val baseUrl: () -> HttpUrl,
    /** Sends the edit queue; the app passes `DanceBrainzEdits.flush`. */
    private val flush: suspend () -> Unit,
    private val newClients: (HttpUrl) -> StepClients = {
        StepClients(DanceBrainzStepClient(it), DanceBrainzTagsClient(it), DanceBrainzCapabilitiesClient(it))
    },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _support = MutableStateFlow<StepSupport>(StepSupport.Unknown)
    private var supportOf: HttpUrl? = null
    private val sessions = MutableStateFlow<Map<String, List<StepSessionSummary>>>(emptyMap())
    private val recordingDances = MutableStateFlow<Map<String, List<DanceTag>>>(emptyMap())

    /** What the current DanceBrainz server allows. Asked again by [refresh]. */
    val support: StateFlow<StepSupport> = _support.asStateFlow()

    /** The account's own sessions of [mbid] as last read, newest first. */
    fun observeSessions(mbid: String): Flow<List<StepSessionSummary>> = sessions.map { it[mbid].orEmpty() }

    /** Where the dance of each part of [mbid] comes from: its chapters, and its dance tags as last read. */
    fun observeLabels(mbid: String): Flow<StepLabels> =
        combine(database.chapterDao().observeFor(mbid), recordingDances) { rows, dances ->
            StepLabels(
                spans = rows.map { DanceSpan(it.startMs, it.danceTagId, it.danceName) },
                recordingDances = dances[mbid].orEmpty(),
                dancesRead = mbid in dances,
            )
        }

    /**
     * Reads the dance tags of [mbid], asks the server what it supports and, when signed in, reads the account's
     * sessions of it. Throws [DanceBrainzException] when the server cannot be reached; what was read stays.
     */
    suspend fun refresh(mbid: String) {
        val url = baseUrl()
        if (supportOf != url) _support.value = StepSupport.Unknown
        val clients = newClients(url)
        // First, as the field needs them even before the server's support is known.
        readDances(clients, mbid)
        val capability =
            try {
                clients.capabilities.stepTaps()
            } catch (e: DanceBrainzException) {
                // An answer that is not a capability document is a server without them; no answer says nothing.
                if (e.httpCode != null) markUnsupported(url)
                throw e
            }
        supportOf = url
        if (capability == null || !capability.write) {
            _support.value = StepSupport.Unsupported
            return
        }
        _support.value = StepSupport.Supported(capability)
        if (tokens.credential.first() != null) readSessions(clients, mbid)
    }

    /**
     * Reads the dance tags of [mbid] again, for a recording without chapters whose dance could not be read when the
     * field opened. Throws [DanceBrainzException] when the server cannot be reached.
     */
    suspend fun readDances(mbid: String) = readDances(newClients(baseUrl()), mbid)

    /**
     * Queues [draft] for [mbid] and tries to send it at once. The session list is read again after a send, so the
     * new session shows.
     */
    suspend fun save(
        mbid: String,
        draft: StepSessionDraft,
    ): StepSaveOutcome {
        require(draft.taps.isNotEmpty() && draft.segments.isNotEmpty()) { "A session needs taps and a dance" }
        val queue = database.editQueueDao()
        val id =
            queue.insert(
                EditEntity(
                    kind = EditKind.STEP_SESSION,
                    mbid = mbid,
                    payload = DanceBrainzStepClient.encodeSession(draft),
                    queuedAt = clock(),
                ),
            )
        flush()
        val outcome =
            when {
                queue.withStatus(EditStatus.QUEUED).any { it.id == id } -> StepSaveOutcome.Queued
                queue.withStatus(EditStatus.CONFLICT).any { it.id == id } -> StepSaveOutcome.Refused
                else -> StepSaveOutcome.Sent
            }
        if (outcome == StepSaveOutcome.Sent) readSessionsQuietly(mbid)
        return outcome
    }

    /** Deletes the account's session [id] of [mbid] on DanceBrainz. */
    suspend fun delete(
        mbid: String,
        id: String,
    ) {
        val credential = tokens.credential.first() ?: throw DanceBrainzException(NOT_SIGNED_IN)
        newClients(baseUrl()).steps.delete(mbid, id, credential)
        sessions.update { all -> all + (mbid to all[mbid].orEmpty().filterNot { it.id == id }) }
        readSessionsQuietly(mbid)
    }

    /** The chapters version of [mbid] from its last lookup, sent with a session so the analysis can compare. */
    suspend fun chaptersVersion(mbid: String): String? = database.danceLookupDao().chaptersVersionFor(mbid)

    /** Forgets the account's sessions; they are private to the account being signed out. */
    fun forgetAccount() {
        sessions.value = emptyMap()
    }

    private fun markUnsupported(url: HttpUrl) {
        supportOf = url
        _support.value = StepSupport.Unsupported
    }

    /** The tags are public, so they are read without the account's credential: one less way for the read to fail. */
    private suspend fun readDances(
        clients: StepClients,
        mbid: String,
    ) {
        val dances = clients.tags.currentDances(mbid, credential = null).map { DanceTag(it.tagId, it.name) }
        recordingDances.update { it + (mbid to dances) }
    }

    private suspend fun readSessions(
        clients: StepClients,
        mbid: String,
    ) {
        val credential = tokens.credential.first() ?: return
        val read = clients.steps.sessions(mbid, credential).sortedByDescending { it.createdAtMs ?: Long.MIN_VALUE }
        sessions.update { it + (mbid to read) }
    }

    /** Reads the sessions again after a change. A failure only leaves the old list; the change itself went through. */
    private suspend fun readSessionsQuietly(mbid: String) {
        try {
            readSessions(newClients(baseUrl()), mbid)
        } catch (_: DanceBrainzException) {
            // The list is read again the next time the track is opened.
        }
    }

    private companion object {
        const val NOT_SIGNED_IN = "Sign in to DanceBrainz to change dance step taps"
    }
}
