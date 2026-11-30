package org.dancesonic.player.subsonic

import kotlinx.serialization.SerializationException
import okhttp3.OkHttpClient
import org.dancesonic.player.playback.BarShape
import retrofit2.HttpException
import retrofit2.http.GET
import retrofit2.http.Query
import retrofit2.http.QueryMap
import java.io.IOException

/**
 * Saves the listener's own tempo and its tap spread to folksonic with `setUserBpm`. The values are personal to the
 * account; they are not the library tempo and never write to the song itself. Like [PlayReporter], it has its own
 * endpoint and makes one attempt: a failed save stays visible to the caller, which can try again.
 */
class UserBpmReporter(
    settings: ServerSettings,
    client: OkHttpClient,
) {
    private val service: UserBpmService =
        SubsonicHttp.retrofit(settings.baseUrl, client).create(UserBpmService::class.java)

    /**
     * Stores [bpm] and the spread of its taps for [songId], or clears both when [bpm] is null. [barShape] is sent with
     * the tempo only when given; pass it only to a server that advertises [PATTERN_EXTENSION], because folksonic
     * clears a stored shape that a request leaves out. Throws [SubsonicException] on failure.
     */
    suspend fun set(
        songId: String,
        bpm: Int?,
        deviation: Double? = null,
        barShape: BarShape? = null,
    ) {
        val spread = deviation?.takeIf { it in 0.0..MAX_USER_BPM_DEVIATION }
        val shape = barShape?.takeIf { bpm != null }
        val envelope =
            try {
                service.setUserBpm(
                    songId,
                    bpm ?: 0,
                    if (bpm ==
                        null
                    ) {
                        null
                    } else {
                        spread
                    },
                    shape?.let(::patternQuery).orEmpty(),
                )
            } catch (e: HttpException) {
                throw SubsonicException(null, "Server returned HTTP ${e.code()}", e)
            } catch (e: SerializationException) {
                throw SubsonicException(null, "Unexpected response from server", e)
            } catch (e: IOException) {
                throw SubsonicException(null, "Could not reach server", e)
            }
        unwrap(envelope.response)
    }

    companion object {
        /** The folksonic extension that stores a bar shape with the personal tempo (folksonic#228). */
        const val PATTERN_EXTENSION = "tinysonicUserBpmPattern"
    }
}

/** The one Subsonic endpoint [UserBpmReporter] uses. */
internal interface UserBpmService {
    @GET("rest/setUserBpm.view")
    suspend fun setUserBpm(
        @Query("id") id: String,
        @Query("bpm") bpm: Int,
        @Query("deviation") deviation: Double?,
        @QueryMap pattern: Map<String, String> = emptyMap(),
    ): SubsonicEnvelope
}

/** The `setUserBpm` parameters of `tinysonicUserBpmPattern` for [shape] (folksonic#228). */
internal fun patternQuery(shape: BarShape): Map<String, String> =
    mapOf(
        "beatsPerBar" to shape.pattern.beatsPerBar.toString(),
        "tapped" to shape.tappedText(),
        "positions" to shape.positionsText(),
        "positionDeviations" to shape.positionDeviationsText(),
    )
