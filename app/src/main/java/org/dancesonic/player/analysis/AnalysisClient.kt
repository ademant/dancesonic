package org.dancesonic.player.analysis

import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import org.dancesonic.player.subsonic.DeviceProofInterceptor
import org.dancesonic.player.subsonic.Memo
import org.dancesonic.player.subsonic.ServerSettings
import org.dancesonic.player.subsonic.SubsonicException
import org.dancesonic.player.subsonic.SubsonicHttp
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Query

/**
 * What folksonic holds for one song. [peaks] is the waveform, or null while the server has none. [onsets] are where
 * notes start, or null when the server does not serve them (older folksonic, or not analysed). [retryAfterSeconds]
 * is set when the server is still working on it, and says how long to wait before asking again.
 */
data class ServerAnalysis(
    val peaks: List<Int>?,
    val retryAfterSeconds: Int?,
    val onsets: Onsets? = null,
    /** The song's audio fingerprint, or null while the server has none (#188). */
    val fingerprint: AudioFingerprint? = null,
)

/** An audio fingerprint as folksonic stores it: the algorithm (`chromaprint`), base64 value, and seconds covered. */
data class AudioFingerprint(
    val algorithm: String,
    val value: String,
    val durationSec: Int,
)

/**
 * Reads folksonic's stored analysis of a song: `GET api/analysis?id=`. The API key goes in the `X-Api-Key` header,
 * never in the URL. It is used only when the server advertises `tinysonicAnalysis`; the caller checks that.
 *
 * The client does not use the Subsonic client's interceptors. Its `Prefer` header asks for minimal responses, which
 * could drop the waveform, and the Subsonic key interceptor only covers `rest/` paths.
 */
class AnalysisClient internal constructor(
    private val service: AnalysisService,
    private val apiKey: String?,
) {
    constructor(settings: ServerSettings, client: OkHttpClient = clients[settings]) : this(
        SubsonicHttp.retrofit(settings.baseUrl, client).create(AnalysisService::class.java),
        settings.apiKey,
    )

    /**
     * The stored analysis of [songId]. A song the server does not know gives no peaks and no wait. Other failures throw
     * [SubsonicException] or an IOException, and never include the API key or the URL.
     */
    suspend fun fetch(songId: String): ServerAnalysis {
        val response = service.analysis(songId, apiKey)
        if (response.code() == HTTP_NOT_FOUND) return ServerAnalysis(peaks = null, retryAfterSeconds = null)
        if (!response.isSuccessful) {
            throw SubsonicException(response.code(), "Analysis request failed with HTTP ${response.code()}")
        }
        val body = response.body()
        val peaks =
            body
                ?.waveform
                ?.peaks
                ?.takeIf { it.isNotEmpty() }
                ?.map { it.coerceIn(0, PEAK_MAX) }
        val retryAfter =
            if (response.code() == HTTP_ACCEPTED) {
                response.headers()["Retry-After"]?.toIntOrNull()?.coerceAtLeast(1) ?: DEFAULT_RETRY_SECONDS
            } else {
                null
            }
        val onsets = body?.onsets?.let { Onsets.of(it.timesMs, it.strengths) }
        return ServerAnalysis(peaks, retryAfter, onsets, body?.fingerprint?.toFingerprint())
    }

    companion object {
        /** The extension folksonic advertises for this endpoint in `getOpenSubsonicExtensions`. */
        const val EXTENSION = "tinysonicAnalysis"

        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_ACCEPTED = 202
        private const val DEFAULT_RETRY_SECONDS = 30

        private const val SERVERS_KEPT = 4

        /** One client per server, derived from the shared one, with only the device proof added (#134). */
        private val clients =
            Memo<ServerSettings, OkHttpClient>(SERVERS_KEPT) { settings ->
                SubsonicHttp.base
                    .newBuilder()
                    .addInterceptor(DeviceProofInterceptor({ settings }))
                    .build()
            }
    }
}

/** Retrofit endpoint, relative to the server base URL. */
internal interface AnalysisService {
    @GET("api/analysis")
    suspend fun analysis(
        @Query("id") id: String,
        // Null for a paired device: Retrofit leaves the header out, and the DPoP proof authenticates the request.
        @Header("X-Api-Key") apiKey: String?,
    ): Response<AnalysisDto>
}

@Serializable
internal data class AnalysisDto(
    val waveform: WaveformDto? = null,
    val onsets: OnsetsDto? = null,
    val fingerprint: FingerprintDto? = null,
)

@Serializable
internal data class FingerprintDto(
    val algorithm: String? = null,
    val value: String? = null,
    val durationSec: Int? = null,
) {
    /** The fingerprint, or null when a part is missing: a partial one cannot be matched. */
    fun toFingerprint(): AudioFingerprint? {
        val duration = durationSec?.takeIf { it > 0 } ?: return null
        if (algorithm.isNullOrBlank() || value.isNullOrBlank()) return null
        return AudioFingerprint(algorithm, value, duration)
    }
}

@Serializable
internal data class WaveformDto(
    val bins: Int? = null,
    val peaks: List<Int> = emptyList(),
)

@Serializable
internal data class OnsetsDto(
    val timesMs: List<Long> = emptyList(),
    val strengths: List<Int> = emptyList(),
)
