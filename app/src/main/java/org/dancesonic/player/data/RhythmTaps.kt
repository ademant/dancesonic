package org.dancesonic.player.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import okhttp3.HttpUrl
import org.dancesonic.player.dance.DanceBrainzCapabilitiesClient
import org.dancesonic.player.dance.DanceBrainzException
import org.dancesonic.player.dance.DanceBrainzRhythmClient
import org.dancesonic.player.dance.DanceBrainzTokenStore
import org.dancesonic.player.dance.RhythmPattern
import org.dancesonic.player.dance.RhythmSegment
import org.dancesonic.player.dance.RhythmSessionsRead
import org.dancesonic.player.dance.RhythmTapKind
import org.dancesonic.player.dance.RhythmTapsCapability
import org.dancesonic.player.data.db.DanceSonicDatabase
import org.dancesonic.player.data.db.EditEntity
import org.dancesonic.player.data.db.EditKind
import org.dancesonic.player.data.db.EditStatus
import org.dancesonic.player.data.db.RhythmPatternEntity
import org.dancesonic.player.data.db.RhythmSessionEntity
import org.dancesonic.player.data.db.RhythmSessionListEntity

/** The two DanceBrainz clients rhythm tapping uses, for one server. */
data class RhythmClients(
    val rhythm: DanceBrainzRhythmClient,
    val capabilities: DanceBrainzCapabilitiesClient,
)

/** Whether the DanceBrainz server takes rhythm taps. */
sealed interface RhythmSupport {
    /** Not asked yet, or the server could not be reached. Stored patterns can still be tapped. */
    data object Unknown : RhythmSupport

    /** The server has no rhythm taps, or does not let clients write them. */
    data object Unsupported : RhythmSupport

    data class Supported(
        val capability: RhythmTapsCapability,
    ) : RhythmSupport
}

/** Where a saved session stands after the first try to send it. */
enum class RhythmSaveOutcome {
    Sent,
    HeldForReview,

    /** Not sent yet (no connection, or not signed in). It stays queued and goes out with the next send. */
    Queued,

    /** DanceBrainz refused it; the queue shows why. */
    Refused,
}

/** The answer to adding a pattern. */
sealed interface AddPatternOutcome {
    data class Added(
        val pattern: RhythmPattern,
    ) : AddPatternOutcome

    /** A moderated server holds the new pattern for review; it can be tapped once it is approved. */
    data object HeldForReview : AddPatternOutcome
}

/**
 * Rhythm tapping on DanceBrainz (#174): the server's patterns, the tap sessions of each recording, and saving a new
 * session. Patterns are stored so a tune can be tapped offline. A saved session waits in the DanceBrainz edit queue,
 * so it is sent when the phone is signed in and online, like a shoes rating.
 */
class RhythmTaps(
    private val database: DanceSonicDatabase,
    private val tokens: DanceBrainzTokenStore,
    private val baseUrl: () -> HttpUrl,
    /** Sends the edit queue; the app passes `DanceBrainzEdits.flush`. */
    private val flush: suspend () -> Unit,
    private val newClients: (HttpUrl) -> RhythmClients = {
        RhythmClients(DanceBrainzRhythmClient(it), DanceBrainzCapabilitiesClient(it))
    },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val patterns = database.rhythmPatternDao()
    private val sessions = database.rhythmSessionDao()
    private val _support = MutableStateFlow<RhythmSupport>(RhythmSupport.Unknown)
    private var supportOf: HttpUrl? = null

    /** What the current DanceBrainz server allows. Asked again by [refresh]. */
    val support: StateFlow<RhythmSupport> = _support.asStateFlow()

    /** The pattern rows, with when this phone last used each one, for ordering the picker. */
    fun observePatternRows(): Flow<List<RhythmPatternEntity>> = patterns.observeAll()

    /** The tap sessions of [mbid] as last read, newest first. */
    fun observeSessions(mbid: String): Flow<List<RhythmSessionEntity>> = sessions.observeFor(mbid)

    /**
     * Asks the server what it supports, then reads its patterns and the sessions of [mbid] when it takes rhythm taps.
     * Throws [DanceBrainzException] when the server cannot be reached; what was stored stays.
     */
    suspend fun refresh(mbid: String?) {
        val url = baseUrl()
        if (supportOf != url) _support.value = RhythmSupport.Unknown
        val clients = newClients(url)
        val capability =
            try {
                clients.capabilities.rhythmTaps()
            } catch (e: DanceBrainzException) {
                // An answer that is not a capability document is a server without them; no answer says nothing.
                if (e.httpCode != null) markUnsupported(url)
                throw e
            }
        if (capability == null) {
            markUnsupported(url)
            return
        }
        supportOf = url
        _support.value = RhythmSupport.Supported(capability)
        patterns.replaceAll(clients.rhythm.patterns(capability.tagType).map { it.toEntity() })
        if (mbid != null) refreshSessions(mbid)
    }

    /**
     * Reads the sessions of [mbid] when the stored list is older than the lookup's revision, or when [force] is set.
     * An unchanged list answers 304 and is kept.
     */
    suspend fun refreshSessions(
        mbid: String,
        force: Boolean = false,
    ) {
        val stored = sessions.listFor(mbid)
        val lookedUp = database.danceLookupDao().rhythmTapsVersionFor(mbid)
        val current = stored != null && stored.version != null && stored.version == lookedUp
        if (current && !force) return
        val read = newClients(baseUrl()).rhythm.sessions(mbid, stored?.etag, tokens.credential.first())
        when (read) {
            RhythmSessionsRead.NotModified ->
                stored?.let { sessions.upsertList(it.copy(version = lookedUp ?: it.version, fetchedAt = clock())) }
            is RhythmSessionsRead.Fresh ->
                sessions.replace(
                    RhythmSessionListEntity(mbid, read.version, read.etag, clock()),
                    read.sessions.map { session ->
                        RhythmSessionEntity(
                            id = session.id,
                            mbid = mbid,
                            mine = session.mine,
                            createdAt = session.createdAtMs,
                            tagIds = session.segments.joinToString(",") { it.tagId.toString() },
                            tapCount = session.segments.sumOf { it.taps.size },
                        )
                    },
                )
        }
    }

    /**
     * Queues a session of [segments] for [mbid] and tries to send it at once. The patterns used move to the top of
     * the picker. The session list is read again after a send, so the new session shows.
     */
    suspend fun save(
        mbid: String,
        segments: List<RhythmSegment>,
    ): RhythmSaveOutcome {
        require(segments.isNotEmpty() && segments.any { it.taps.isNotEmpty() }) { "A session needs at least one tap" }
        val queue = database.editQueueDao()
        val id =
            queue.insert(
                EditEntity(
                    kind = EditKind.RHYTHM_SESSION,
                    mbid = mbid,
                    payload = DanceBrainzRhythmClient.encodeSession(segments),
                    queuedAt = clock(),
                ),
            )
        patterns.markUsed(segments.map { it.tagId }.distinct(), clock())
        flush()
        val outcome =
            when {
                queue.withStatus(EditStatus.QUEUED).any { it.id == id } -> RhythmSaveOutcome.Queued
                queue.withStatus(EditStatus.PENDING_REVIEW).any { it.id == id } -> RhythmSaveOutcome.HeldForReview
                queue.withStatus(EditStatus.CONFLICT).any { it.id == id } -> RhythmSaveOutcome.Refused
                else -> RhythmSaveOutcome.Sent
            }
        if (outcome == RhythmSaveOutcome.Sent) refreshQuietly(mbid)
        return outcome
    }

    /** Deletes the session [id] of [mbid] on DanceBrainz. Returns true when a moderated server holds the deletion. */
    suspend fun delete(
        mbid: String,
        id: String,
    ): Boolean {
        val credential = tokens.credential.first() ?: throw DanceBrainzException(NOT_SIGNED_IN)
        val result = newClients(baseUrl()).rhythm.delete(mbid, id, credential)
        refreshQuietly(mbid)
        return result.pending
    }

    /**
     * Adds the pattern [notation] by tagging [mbid] with it, which creates it on DanceBrainz when it is new, and reads
     * the patterns again. The caller has checked the notation with `RhythmNotation.parse`.
     */
    suspend fun addPattern(
        mbid: String,
        notation: String,
    ): AddPatternOutcome {
        val credential = tokens.credential.first() ?: throw DanceBrainzException(NOT_SIGNED_IN)
        val capability =
            (support.value as? RhythmSupport.Supported)?.capability ?: throw DanceBrainzException(NOT_SUPPORTED)
        val clients = newClients(baseUrl())
        val result = clients.rhythm.addPattern(mbid, capability.tagType, notation, credential)
        patterns.replaceAll(clients.rhythm.patterns(capability.tagType).map { it.toEntity() })
        val added = patterns.all().firstOrNull { it.name == notation }?.toDomain()
        return when {
            added != null -> AddPatternOutcome.Added(added)
            result.pending -> AddPatternOutcome.HeldForReview
            else -> throw DanceBrainzException(NOT_LISTED)
        }
    }

    /** Forgets the session lists, whose `mine` marks belong to the account being signed out. Patterns are public. */
    suspend fun forgetAccount() {
        sessions.deleteAll()
    }

    private fun markUnsupported(url: HttpUrl) {
        supportOf = url
        _support.value = RhythmSupport.Unsupported
    }

    /** Reads the sessions again after a change. A failure only leaves the old list; the change itself went through. */
    private suspend fun refreshQuietly(mbid: String) {
        sessions.invalidate(mbid)
        try {
            refreshSessions(mbid, force = true)
        } catch (_: DanceBrainzException) {
            // The list is marked stale and is read again the next time the track is opened.
        }
    }

    private companion object {
        const val NOT_SIGNED_IN = "Sign in to DanceBrainz to change rhythm taps"
        const val NOT_SUPPORTED = "This DanceBrainz server does not take rhythm taps"
        const val NOT_LISTED = "DanceBrainz took the pattern but does not list it yet. Try again later."
    }
}

private const val LONG_LETTER = 'L'
private const val SHORT_LETTER = 'S'

private fun RhythmPattern.toEntity(): RhythmPatternEntity =
    RhythmPatternEntity(
        tagId = tagId,
        name = name,
        taps = taps.joinToString("") { if (it == RhythmTapKind.Long) "$LONG_LETTER" else "$SHORT_LETTER" },
    )

/** The stored pattern, or null when its tap letters cannot be read. */
internal fun RhythmPatternEntity.toDomain(): RhythmPattern? {
    val kinds =
        taps.map {
            when (it) {
                LONG_LETTER -> RhythmTapKind.Long
                SHORT_LETTER -> RhythmTapKind.Short
                else -> return null
            }
        }
    return kinds.takeIf { it.isNotEmpty() }?.let { RhythmPattern(tagId = tagId, name = name, taps = it) }
}
