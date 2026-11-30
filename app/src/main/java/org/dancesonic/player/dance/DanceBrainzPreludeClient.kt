package org.dancesonic.player.dance

import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.HeaderMap
import retrofit2.http.PUT
import retrofit2.http.Path

/** The public prelude summary, plus the viewer's own value when a credential was sent and they set one. */
data class RecordingPrelude(
    val mineSeconds: Int?,
)

/**
 * Preludes on DanceBrainz. The API counts whole seconds, from the start of the recording. A read works anonymously,
 * but only an authenticated read includes the viewer's own value. A write needs an active account and is refused when
 * the value is outside 1..600 seconds or not shorter than the recording known to DanceBrainz.
 */
class DanceBrainzPreludeClient internal constructor(
    private val service: DanceBrainzPreludeService,
) {
    constructor(baseUrl: HttpUrl, client: OkHttpClient = DanceBrainzClient.defaultHttpClient()) : this(
        DanceBrainzClient.retrofitFor(baseUrl, client).create(DanceBrainzPreludeService::class.java),
    )

    /** The viewer's prelude of [mbid], or null when none was sent or none is stored. */
    suspend fun read(
        mbid: String,
        credential: DanceBrainzCredential?,
    ): RecordingPrelude {
        val dto = danceBrainzCall { service.read(mbid, credential.authHeaders()) }
        return RecordingPrelude(mineSeconds = dto.mine)
    }

    /** Sets the viewer's prelude of [mbid] to [seconds]. */
    suspend fun set(
        mbid: String,
        seconds: Int,
        credential: DanceBrainzCredential,
    ) {
        require(seconds in SECONDS_RANGE) { "A prelude is from 1 to 600 whole seconds" }
        danceBrainzCall { service.set(mbid, PreludeSecondsDto(seconds), credential.authHeaders()) }
    }

    private companion object {
        val SECONDS_RANGE = 1..600
    }
}

/** Retrofit endpoints of the prelude of one recording, relative to the DanceBrainz base URL. */
internal interface DanceBrainzPreludeService {
    @GET("api/v1/recordings/{mbid}/prelude")
    suspend fun read(
        @Path("mbid") mbid: String,
        @HeaderMap auth: Map<String, String>,
    ): PreludeDto

    @PUT("api/v1/recordings/{mbid}/prelude")
    suspend fun set(
        @Path("mbid") mbid: String,
        @Body body: PreludeSecondsDto,
        @HeaderMap auth: Map<String, String>,
    )
}

@Serializable
internal data class PreludeDto(
    val mean: Double? = null,
    val raters: Int = 0,
    val mine: Int? = null,
)

@Serializable
internal data class PreludeSecondsDto(
    val seconds: Int,
)
