package org.dancesonic.player.dance

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import retrofit2.HttpException
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.HeaderMap
import retrofit2.http.POST
import retrofit2.http.Path
import java.time.Instant
import java.time.format.DateTimeParseException

/** One step: [atMs] is the position in the recording when the finger went down, [holdMs] how long it stayed down. */
data class StepTap(
    val atMs: Long,
    val holdMs: Long,
)

/** From [startMs] on, until the next segment starts, the dance [danceTagId] was danced. */
data class StepSegment(
    val startMs: Long,
    val danceTagId: Long,
)

/**
 * How the phone played the sound while the steps were tapped, so the analysis can allow for the output delay.
 * [route] is one of [ROUTES]; [latencyMs] is the phone's own estimate of that delay, null when it has none.
 */
data class StepPlayback(
    val route: String,
    val latencyMs: Long? = null,
) {
    companion object {
        const val BLUETOOTH = "bluetooth"
        const val WIRED = "wired"
        const val SPEAKER = "speaker"
        const val OTHER = "other"
        const val UNKNOWN = "unknown"
        val ROUTES = listOf(BLUETOOTH, WIRED, SPEAKER, OTHER, UNKNOWN)
    }
}

/** A step tap session to add: the taps, the dances they were danced as, and how it was played. */
data class StepSessionDraft(
    val taps: List<StepTap>,
    val segments: List<StepSegment>,
    val chaptersVersion: String?,
    val playback: StepPlayback?,
)

/** One of the account's own step sessions, as the list in the player shows it. */
data class StepSessionSummary(
    val id: String,
    val tapCount: Int,
    /** The dances of its segments in order, as they were when the session was saved. */
    val danceNames: List<String>,
    val createdAtMs: Long?,
)

/**
 * Dance step tap sessions on DanceBrainz (dancebrainz #351). They are private: every call needs a token, and the
 * server only ever shows the caller's own sessions. Writes are not moderated. A session is sent gzip-compressed.
 */
class DanceBrainzStepClient internal constructor(
    private val service: DanceBrainzStepService,
) {
    constructor(baseUrl: HttpUrl, client: OkHttpClient = DanceBrainzClient.defaultHttpClient()) : this(
        DanceBrainzClient.retrofitFor(baseUrl, client).create(DanceBrainzStepService::class.java),
    )

    /** The account's own step sessions of [mbid], oldest first. */
    suspend fun sessions(
        mbid: String,
        credential: DanceBrainzCredential,
    ): List<StepSessionSummary> =
        danceBrainzCall { service.sessions(mbid, credential.authHeaders()) }.sessions.map { it.toSummary() }

    /** Adds [draft] as a session of [mbid]. The body is compressed with gzip. */
    suspend fun add(
        mbid: String,
        draft: StepSessionDraft,
        credential: DanceBrainzCredential,
    ) {
        val body = gzipJsonBody(encodeSession(draft))
        danceBrainzCall {
            // The answer's body is not read: a session that was stored must not be resent because of its shape.
            val response = service.add(mbid, body, GZIP_ENCODING, credential.authHeaders())
            if (!response.isSuccessful) throw HttpException(response)
        }
    }

    /** Deletes the account's session [id] of [mbid]. */
    suspend fun delete(
        mbid: String,
        id: String,
        credential: DanceBrainzCredential,
    ) {
        danceBrainzCall {
            val response = service.delete(mbid, id, credential.authHeaders())
            if (!response.isSuccessful) throw HttpException(response)
        }
    }

    companion object {
        /**
         * The server refuses unknown fields, so only the documented ones are written. A missing `chapters_version`,
         * `playback` or `latency_ms` is left out rather than sent as null.
         */
        private val bodyJson =
            Json(DanceBrainzClient.json) {
                encodeDefaults = true
                explicitNulls = false
            }

        /** The POST body for [draft] as JSON. */
        fun encodeSession(draft: StepSessionDraft): String =
            bodyJson.encodeToString(StepSessionBody.serializer(), draft.toBody())

        /** Reads a body made by [encodeSession] back, or null when it is not one. */
        fun decodeSession(json: String): StepSessionDraft? =
            runCatching { DanceBrainzClient.json.decodeFromString(StepSessionBody.serializer(), json) }
                .getOrNull()
                ?.toDraft()
    }
}

/** Retrofit endpoints of the step tap sessions, relative to the DanceBrainz base URL. */
internal interface DanceBrainzStepService {
    @GET("api/v1/recordings/{mbid}/step-taps")
    suspend fun sessions(
        @Path("mbid") mbid: String,
        @HeaderMap auth: Map<String, String>,
    ): StepSessionsDto

    @POST("api/v1/recordings/{mbid}/step-taps")
    suspend fun add(
        @Path("mbid") mbid: String,
        @Body body: RequestBody,
        @Header("Content-Encoding") contentEncoding: String,
        @HeaderMap auth: Map<String, String>,
    ): Response<Unit>

    @DELETE("api/v1/recordings/{mbid}/step-taps/{id}")
    suspend fun delete(
        @Path("mbid") mbid: String,
        @Path("id") id: String,
        @HeaderMap auth: Map<String, String>,
    ): Response<Unit>
}

@Serializable
internal data class StepSessionsDto(
    val sessions: List<StepSessionDto> = emptyList(),
)

/** A session as the server sends it. Only what the list shows is read. */
@Serializable
internal data class StepSessionDto(
    val id: String = "",
    val taps: List<StepTapDto> = emptyList(),
    val segments: List<StepSegmentReadDto> = emptyList(),
    @SerialName("created_at") val createdAt: String? = null,
) {
    fun toSummary(): StepSessionSummary =
        StepSessionSummary(
            id = id,
            tapCount = taps.size,
            danceNames = segments.map { it.dance?.name ?: "#${it.danceTagId}" },
            createdAtMs = createdAt?.let(::epochMillisOrNull),
        )
}

@Serializable
internal data class StepSegmentReadDto(
    @SerialName("start_ms") val startMs: Long = 0,
    @SerialName("dance_tag_id") val danceTagId: Long = 0,
    val dance: StepDanceDto? = null,
)

@Serializable
internal data class StepDanceDto(
    val name: String = "",
)

private fun epochMillisOrNull(text: String): Long? =
    try {
        Instant.parse(text).toEpochMilli()
    } catch (_: DateTimeParseException) {
        null
    }

@Serializable
internal data class StepSessionBody(
    val taps: List<StepTapDto>,
    val segments: List<StepSegmentDto>,
    @SerialName("chapters_version") val chaptersVersion: String? = null,
    val playback: StepPlaybackDto? = null,
) {
    fun toDraft(): StepSessionDraft =
        StepSessionDraft(
            taps = taps.map { StepTap(it.atMs, it.holdMs) },
            segments = segments.map { StepSegment(it.startMs, it.danceTagId) },
            chaptersVersion = chaptersVersion,
            playback = playback?.let { StepPlayback(it.route, it.latencyMs) },
        )
}

@Serializable
internal data class StepTapDto(
    @SerialName("at_ms") val atMs: Long,
    @SerialName("hold_ms") val holdMs: Long,
)

@Serializable
internal data class StepSegmentDto(
    @SerialName("start_ms") val startMs: Long,
    @SerialName("dance_tag_id") val danceTagId: Long,
)

@Serializable
internal data class StepPlaybackDto(
    val route: String,
    @SerialName("latency_ms") val latencyMs: Long? = null,
)

private fun StepSessionDraft.toBody(): StepSessionBody =
    StepSessionBody(
        taps = taps.map { StepTapDto(it.atMs, it.holdMs) },
        segments = segments.map { StepSegmentDto(it.startMs, it.danceTagId) },
        chaptersVersion = chaptersVersion,
        playback = playback?.let { StepPlaybackDto(it.route, it.latencyMs) },
    )
