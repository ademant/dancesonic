package org.dancesonic.player.dance

import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import retrofit2.HttpException
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Path

/**
 * Reads whether DanceBrainz stores a dance description for a recording. Reading is public and needs no token. The text
 * itself is shown on the DanceBrainz recording page, which the app links to.
 */
class DanceBrainzDescriptionClient internal constructor(
    private val service: DanceBrainzDescriptionService,
) {
    constructor(baseUrl: HttpUrl, client: OkHttpClient = DanceBrainzClient.defaultHttpClient()) : this(
        DanceBrainzClient.retrofitFor(baseUrl, client).create(DanceBrainzDescriptionService::class.java),
    )

    /**
     * True when a description is stored for [mbid], false when none is. Other failures throw [DanceBrainzException], so
     * the caller can keep the last answer.
     */
    suspend fun hasDescription(mbid: String): Boolean = descriptionText(mbid) != null

    /**
     * The description text of [mbid], or null when none is stored. The server answers 204 when it holds the recording
     * but no description (dancebrainz #361) and 404 when it does not hold the recording, which also means none. Other
     * failures throw [DanceBrainzException].
     */
    suspend fun descriptionText(mbid: String): String? =
        danceBrainzCall {
            val response = service.description(mbid)
            when {
                response.code() == NO_CONTENT || response.code() == NOT_FOUND -> null
                !response.isSuccessful -> throw HttpException(response)
                else -> response.body()?.text
            }
        }

    private companion object {
        const val NO_CONTENT = 204
        const val NOT_FOUND = 404
    }
}

/** Retrofit endpoint for the dance description, relative to the DanceBrainz base URL. */
internal interface DanceBrainzDescriptionService {
    @GET("api/v1/recordings/{mbid}/description")
    suspend fun description(
        @Path("mbid") mbid: String,
    ): Response<DescriptionDto>
}

/** The stored description. Only its presence is used; the text is read on the web page. */
@Serializable
internal data class DescriptionDto(
    val recording: String? = null,
    val text: String? = null,
)
