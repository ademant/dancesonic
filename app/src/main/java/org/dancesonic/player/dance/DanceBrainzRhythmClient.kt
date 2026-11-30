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

/** A rhythm pattern of DanceBrainz: a value of the `rhythm` tag type, named by its notation, with its taps. */
data class RhythmPattern(
    val tagId: Long,
    val name: String,
    val taps: List<RhythmTapKind>,
)

/** One finger press: [atMs] is the position in the recording, [holdMs] how long the finger stayed down. */
data class RhythmTap(
    val atMs: Long,
    val holdMs: Long,
    val long: Boolean,
)

/** A part of a tap session with one pattern. It runs from [startMs] to the next segment's start. */
data class RhythmSegment(
    val startMs: Long,
    val tagId: Long,
    val taps: List<RhythmTap>,
)

/** One run of tapping along a recording. [mine] is true for the signed-in account's own sessions. */
data class RhythmSession(
    val id: String,
    val segments: List<RhythmSegment>,
    val mine: Boolean,
    val createdAtMs: Long?,
)

/** The answer to a read of a recording's tap sessions. */
sealed interface RhythmSessionsRead {
    /** The list is unchanged since the read that gave the ETag sent. */
    data object NotModified : RhythmSessionsRead

    /** The current list. [etag] is what the next read sends back as `If-None-Match`. */
    data class Fresh(
        val version: String?,
        val etag: String?,
        val sessions: List<RhythmSession>,
    ) : RhythmSessionsRead
}

/**
 * Rhythm patterns and timecoded tap sessions on DanceBrainz (dancebrainz #346). Reading is public; a token adds the
 * caller's `mine` marks. Adding and deleting sessions need a token, and a moderated server holds them for review.
 * A session is sent gzip-compressed.
 */
class DanceBrainzRhythmClient internal constructor(
    private val service: DanceBrainzRhythmService,
) {
    constructor(baseUrl: HttpUrl, client: OkHttpClient = DanceBrainzClient.defaultHttpClient()) : this(
        DanceBrainzClient.retrofitFor(baseUrl, client).create(DanceBrainzRhythmService::class.java),
    )

    /** Every pattern of the [tagType] tag type with its taps. A value without a valid tap list is left out. */
    suspend fun patterns(tagType: String): List<RhythmPattern> =
        danceBrainzCall { service.patterns(tagType) }.mapNotNull { it.toDomain() }

    /** The tap sessions of [mbid]. With [etag], an unchanged list answers [RhythmSessionsRead.NotModified]. */
    suspend fun sessions(
        mbid: String,
        etag: String?,
        credential: DanceBrainzCredential?,
    ): RhythmSessionsRead =
        danceBrainzCall {
            val response = service.sessions(mbid, etag, credential.authHeaders())
            when {
                response.code() == NOT_MODIFIED -> RhythmSessionsRead.NotModified
                !response.isSuccessful -> throw HttpException(response)
                else -> {
                    val body = response.body() ?: RhythmSessionsDto()
                    RhythmSessionsRead.Fresh(
                        version = body.version,
                        etag = response.headers()[ETAG],
                        sessions = body.sessions.map { it.toDomain() },
                    )
                }
            }
        }

    /** Adds one session of [segments] to [mbid]. The body is compressed with gzip. */
    suspend fun add(
        mbid: String,
        segments: List<RhythmSegment>,
        credential: DanceBrainzCredential,
    ): TagWriteResult {
        val body = gzipJsonBody(encodeSession(segments))
        val outcome = danceBrainzCall { service.add(mbid, body, GZIP_ENCODING, credential.authHeaders()) }
        return TagWriteResult(pending = outcome.change.status == PENDING)
    }

    /** Deletes the session [id] of [mbid]. Only the caller's own sessions can be deleted, unless a moderator. */
    suspend fun delete(
        mbid: String,
        id: String,
        credential: DanceBrainzCredential,
    ): TagWriteResult {
        val outcome = danceBrainzCall { service.delete(mbid, id, credential.authHeaders()) }
        return TagWriteResult(pending = outcome.change.status == PENDING)
    }

    /**
     * Tags [mbid] with the pattern [notation] of [tagType]. The type is open, so a pattern DanceBrainz does not have
     * yet is created; the server refuses notation it cannot read.
     */
    suspend fun addPattern(
        mbid: String,
        tagType: String,
        notation: String,
        credential: DanceBrainzCredential,
    ): TagWriteResult {
        val body = AddPatternBody(listOf(AddPatternDto(type = tagType, path = notation)))
        val outcome = danceBrainzCall { service.addPattern(mbid, body, credential.authHeaders()) }
        return TagWriteResult(pending = outcome.change.status == PENDING)
    }

    companion object {
        private const val PENDING = "pending"
        private const val NOT_MODIFIED = 304
        private const val ETAG = "ETag"

        /** Writes every field, so a segment without taps still sends `"taps": []`. */
        private val bodyJson = Json(DanceBrainzClient.json) { encodeDefaults = true }

        /** The POST body for [segments] as JSON. Only the fields the server reads, which refuses any other. */
        fun encodeSession(segments: List<RhythmSegment>): String =
            bodyJson.encodeToString(
                RhythmSessionBody.serializer(),
                RhythmSessionBody(segments.map { it.toDto() }),
            )

        /** Reads a body made by [encodeSession] back, or null when it is not one. */
        fun decodeSession(json: String): List<RhythmSegment>? =
            runCatching { DanceBrainzClient.json.decodeFromString(RhythmSessionBody.serializer(), json) }
                .getOrNull()
                ?.segments
                ?.map { it.toDomain() }
    }
}

/** Retrofit endpoints of the rhythm patterns and tap sessions, relative to the DanceBrainz base URL. */
internal interface DanceBrainzRhythmService {
    @GET("api/v1/tag-types/{type}/tags")
    suspend fun patterns(
        @Path("type") type: String,
    ): List<RhythmPatternDto>

    @GET("api/v1/recordings/{mbid}/rhythm-taps")
    suspend fun sessions(
        @Path("mbid") mbid: String,
        @Header("If-None-Match") ifNoneMatch: String?,
        @HeaderMap auth: Map<String, String>,
    ): Response<RhythmSessionsDto>

    @POST("api/v1/recordings/{mbid}/rhythm-taps")
    suspend fun add(
        @Path("mbid") mbid: String,
        @Body body: RequestBody,
        @Header("Content-Encoding") contentEncoding: String,
        @HeaderMap auth: Map<String, String>,
    ): TagChangeDto

    @DELETE("api/v1/recordings/{mbid}/rhythm-taps/{id}")
    suspend fun delete(
        @Path("mbid") mbid: String,
        @Path("id") id: String,
        @HeaderMap auth: Map<String, String>,
    ): TagChangeDto

    @POST("api/v1/recordings/{mbid}/tags")
    suspend fun addPattern(
        @Path("mbid") mbid: String,
        @Body body: AddPatternBody,
        @HeaderMap auth: Map<String, String>,
    ): TagChangeDto
}

/** A rhythm value as the tag listing sends it. [taps] is `short` or `long` per tap. */
@Serializable
internal data class RhythmPatternDto(
    val id: Long = 0,
    val name: String = "",
    val taps: List<String> = emptyList(),
) {
    fun toDomain(): RhythmPattern? {
        val kinds = taps.map { tapKindOf(it) ?: return null }
        if (id <= 0 || name.isBlank() || kinds.isEmpty()) return null
        return RhythmPattern(tagId = id, name = name, taps = kinds)
    }
}

private fun tapKindOf(name: String): RhythmTapKind? =
    when (name) {
        "short" -> RhythmTapKind.Short
        "long" -> RhythmTapKind.Long
        else -> null
    }

@Serializable
internal data class RhythmSessionsDto(
    val version: String? = null,
    val sessions: List<RhythmSessionDto> = emptyList(),
)

@Serializable
internal data class RhythmSessionDto(
    val id: String = "",
    val segments: List<RhythmSegmentDto> = emptyList(),
    val mine: Boolean = false,
    @SerialName("created_at") val createdAt: String? = null,
) {
    fun toDomain(): RhythmSession =
        RhythmSession(
            id = id,
            segments = segments.map { it.toDomain() },
            mine = mine,
            createdAtMs = createdAt?.let(::epochMillisOrNull),
        )
}

private fun epochMillisOrNull(text: String): Long? =
    try {
        Instant.parse(text).toEpochMilli()
    } catch (_: DateTimeParseException) {
        null
    }

@Serializable
internal data class RhythmSessionBody(
    val segments: List<RhythmSegmentDto>,
)

@Serializable
internal data class RhythmSegmentDto(
    @SerialName("start_ms") val startMs: Long,
    @SerialName("tag_id") val tagId: Long,
    val taps: List<RhythmTapDto> = emptyList(),
) {
    fun toDomain(): RhythmSegment = RhythmSegment(startMs, tagId, taps.map { RhythmTap(it.atMs, it.holdMs, it.long) })
}

@Serializable
internal data class RhythmTapDto(
    @SerialName("at_ms") val atMs: Long,
    @SerialName("hold_ms") val holdMs: Long,
    val long: Boolean,
)

private fun RhythmSegment.toDto(): RhythmSegmentDto =
    RhythmSegmentDto(startMs, tagId, taps.map { RhythmTapDto(it.atMs, it.holdMs, it.long) })

@Serializable
internal data class AddPatternBody(
    val tags: List<AddPatternDto>,
)

/** A rhythm tag to add. It has no qualifier: only dances take one. */
@Serializable
internal data class AddPatternDto(
    val type: String,
    val path: String,
)
