package org.dancesonic.player.dance

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import retrofit2.http.GET

/**
 * What a DanceBrainz server allows for rhythm tap sessions. [maxSegments] comes from the server when it publishes it
 * (dancebrainz #349); until then the server's current limit is used.
 */
data class RhythmTapsCapability(
    val maxTaps: Int,
    val maxSegments: Int,
    val tagType: String,
    val write: Boolean,
) {
    companion object {
        /** The segment limit of DanceBrainz #346, for servers that do not publish it. */
        const val DEFAULT_MAX_SEGMENTS = 50
    }
}

/** Reads `GET /api/v1/capabilities`, which is public. */
class DanceBrainzCapabilitiesClient internal constructor(
    private val service: DanceBrainzCapabilitiesService,
) {
    constructor(baseUrl: HttpUrl, client: OkHttpClient = DanceBrainzClient.defaultHttpClient()) : this(
        DanceBrainzClient.retrofitFor(baseUrl, client).create(DanceBrainzCapabilitiesService::class.java),
    )

    /**
     * The server's rhythm tap support, or null when it has none: an older server, or one that counts time in a unit
     * other than milliseconds, which the app does not send.
     */
    suspend fun rhythmTaps(): RhythmTapsCapability? {
        val rhythm = danceBrainzCall { service.capabilities() }.rhythmTaps ?: return null
        if (rhythm.timeUnit != TIME_UNIT_MS || rhythm.maxTaps <= 0 || rhythm.tagType.isBlank()) return null
        return RhythmTapsCapability(
            maxTaps = rhythm.maxTaps,
            maxSegments =
                rhythm.maxSegments?.takeIf { it > 0 } ?: RhythmTapsCapability.DEFAULT_MAX_SEGMENTS,
            tagType = rhythm.tagType,
            write = rhythm.write,
        )
    }

    private companion object {
        const val TIME_UNIT_MS = "ms"
    }
}

internal interface DanceBrainzCapabilitiesService {
    @GET("api/v1/capabilities")
    suspend fun capabilities(): CapabilitiesDto
}

/** The parts of the capability document the app reads. Other sections are ignored. */
@Serializable
internal data class CapabilitiesDto(
    @SerialName("rhythm_taps") val rhythmTaps: RhythmTapsCapabilityDto? = null,
)

@Serializable
internal data class RhythmTapsCapabilityDto(
    @SerialName("max_taps") val maxTaps: Int = 0,
    @SerialName("max_segments") val maxSegments: Int? = null,
    @SerialName("time_unit") val timeUnit: String = "",
    @SerialName("tag_type") val tagType: String = "",
    val write: Boolean = false,
)
