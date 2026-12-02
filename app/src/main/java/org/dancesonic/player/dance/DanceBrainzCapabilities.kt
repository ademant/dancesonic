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

/**
 * What a DanceBrainz server allows for dance step tap sessions (dancebrainz #351). [routes] are the playback routes a
 * session may name.
 */
data class StepTapsCapability(
    val maxTaps: Int,
    val maxSegments: Int,
    val routes: List<String>,
    val write: Boolean,
)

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

    /**
     * The server's step tap support, or null when it has none, counts time in a unit other than milliseconds, or
     * segments steps by something other than dances.
     */
    suspend fun stepTaps(): StepTapsCapability? {
        val steps = danceBrainzCall { service.capabilities() }.stepTaps ?: return null
        if (steps.timeUnit != TIME_UNIT_MS || steps.maxTaps <= 0 || steps.tagType != DANCE_TAG_TYPE) return null
        return StepTapsCapability(
            maxTaps = steps.maxTaps,
            maxSegments = steps.maxSegments?.takeIf { it > 0 } ?: RhythmTapsCapability.DEFAULT_MAX_SEGMENTS,
            routes = steps.playbackRoutes,
            write = steps.write,
        )
    }

    private companion object {
        const val TIME_UNIT_MS = "ms"
        const val DANCE_TAG_TYPE = "dance"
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
    @SerialName("step_taps") val stepTaps: StepTapsCapabilityDto? = null,
)

@Serializable
internal data class RhythmTapsCapabilityDto(
    @SerialName("max_taps") val maxTaps: Int = 0,
    @SerialName("max_segments") val maxSegments: Int? = null,
    @SerialName("time_unit") val timeUnit: String = "",
    @SerialName("tag_type") val tagType: String = "",
    val write: Boolean = false,
)

@Serializable
internal data class StepTapsCapabilityDto(
    @SerialName("max_taps") val maxTaps: Int = 0,
    @SerialName("max_segments") val maxSegments: Int? = null,
    @SerialName("time_unit") val timeUnit: String = "",
    @SerialName("tag_type") val tagType: String = "",
    @SerialName("playback_routes") val playbackRoutes: List<String> = emptyList(),
    val write: Boolean = false,
)
