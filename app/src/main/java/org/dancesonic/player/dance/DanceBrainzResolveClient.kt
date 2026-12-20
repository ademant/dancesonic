package org.dancesonic.player.dance

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import org.dancesonic.player.analysis.AudioFingerprint
import retrofit2.http.Body
import retrofit2.http.HeaderMap
import retrofit2.http.POST

/** The recording DanceBrainz holds for a fingerprint: an MBID, or a local id when [local] (#188). */
data class ResolvedRecording(
    val id: String,
    val local: Boolean,
)

/** What a song without an MBID is resolved by: its fingerprint, and the tags it would be created with. */
data class RecordingQuery(
    val fingerprint: AudioFingerprint,
    val title: String,
    val artist: String?,
    val durationSec: Int?,
)

/** Finds the DanceBrainz recording of a song by its fingerprint (#188). A seam, so tests need no server. */
fun interface RecordingResolveSource {
    /** The recording [query] belongs to. Throws [DanceBrainzException] when DanceBrainz cannot answer. */
    suspend fun resolve(
        query: RecordingQuery,
        credential: DanceBrainzCredential,
    ): ResolvedRecording
}

/**
 * `POST /api/v1/recordings/resolve`: the recording that already has exactly this fingerprint, preferring an MBID, or
 * a new local recording created from the title, artist and length sent. Creating one is an edit, so it needs an
 * account that may edit. Strings are cut to the server's limit of 1000 characters.
 */
class DanceBrainzResolveClient internal constructor(
    private val service: DanceBrainzResolveService,
) : RecordingResolveSource {
    constructor(baseUrl: HttpUrl, client: OkHttpClient = DanceBrainzClient.defaultHttpClient()) : this(
        DanceBrainzClient.retrofitFor(baseUrl, client).create(DanceBrainzResolveService::class.java),
    )

    override suspend fun resolve(
        query: RecordingQuery,
        credential: DanceBrainzCredential,
    ): ResolvedRecording {
        val body =
            ResolveRequestDto(
                fingerprint =
                    ResolveFingerprintDto(
                        algorithm = query.fingerprint.algorithm,
                        value = query.fingerprint.value,
                        duration = query.fingerprint.durationSec,
                    ),
                title = query.title.take(MAX_TEXT),
                artist = query.artist?.take(MAX_TEXT),
                lengthMs =
                    query.durationSec?.takeIf { it > 0 }?.let {
                        (it * MS_PER_SECOND).coerceAtMost(
                            MAX_LENGTH_MS,
                        )
                    },
            )
        val dto = danceBrainzCall { service.resolve(body, credential.authHeaders()) }
        return ResolvedRecording(dto.id, dto.local)
    }

    private companion object {
        const val MAX_TEXT = 1000
        const val MS_PER_SECOND = 1000L
        const val MAX_LENGTH_MS = 86_400_000L
    }
}

/** Retrofit endpoint, relative to the DanceBrainz base URL. */
internal interface DanceBrainzResolveService {
    @POST("api/v1/recordings/resolve")
    suspend fun resolve(
        @Body body: ResolveRequestDto,
        @HeaderMap auth: Map<String, String>,
    ): ResolveResponseDto
}

@Serializable
internal data class ResolveRequestDto(
    val fingerprint: ResolveFingerprintDto,
    val title: String,
    val artist: String? = null,
    @SerialName("length_ms") val lengthMs: Long? = null,
)

@Serializable
internal data class ResolveFingerprintDto(
    val algorithm: String,
    val value: String,
    val duration: Int,
)

@Serializable
internal data class ResolveResponseDto(
    val id: String,
    val local: Boolean = false,
)
