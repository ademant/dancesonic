package org.dancesonic.player.dance

import kotlinx.serialization.SerializationException
import org.dancesonic.player.account.refusalCodeOf
import retrofit2.HttpException
import java.io.IOException

/**
 * Runs one DanceBrainz call and turns its failures into [DanceBrainzException], with a message for the user. A refusal
 * that names its reason, such as a removed device, gets that reason's message (see [refusalMessage]).
 * Cancellation is not caught: it is not an IOException.
 */
internal suspend fun <T> danceBrainzCall(block: suspend () -> T): T =
    try {
        block()
    } catch (e: IOException) {
        throw DanceBrainzException("Could not reach DanceBrainz: ${e.message ?: "no answer"}", e)
    } catch (e: HttpException) {
        val reason = refusalMessage(refusalCodeOf(e.response()?.errorBody()?.string()))
        throw DanceBrainzException(reason ?: messageFor(e.code()), e, httpCode = e.code())
    } catch (e: SerializationException) {
        throw DanceBrainzException("DanceBrainz answered in a form the app does not know", e)
    }

/**
 * The message for a DanceBrainz refusal code the app understands, or null for any other code. This covers this
 * phone's sign-in (#69), the reasons a prelude can be refused (#160), and why rhythm taps (#174) and dance step taps
 * (#178) can be refused.
 */
internal fun refusalMessage(code: String?): String? =
    when (code) {
        "pairing_pending" -> "This phone is not approved yet. Approve it on the DanceBrainz account page."
        "device_unknown" -> "This phone was removed on the DanceBrainz account page. Pair it again."
        "proof_invalid" -> "This phone's key was refused. Pair the phone again."
        "proof_replayed" -> "DanceBrainz refused a repeated request. Try again."
        "account_inactive" -> "Verify your DanceBrainz account before saving a prelude."
        "invalid_prelude" -> "A prelude must be a whole number of seconds from 1 to 600."
        "prelude_too_long" -> "The prelude must be shorter than the recording."
        "invalid_mbid" -> "DanceBrainz does not know this recording."
        else -> rhythmRefusalMessage(code)
    }

/** The message for a refusal of rhythm taps (#174), or null for any other code. */
private fun rhythmRefusalMessage(code: String?): String? =
    when (code) {
        "segments_unordered" -> "The parts of these taps overlap or are out of order."
        "tap_outside_segment" -> "A tap lies outside its rhythm part."
        "taps_unordered" -> "The taps are out of order."
        "tap_past_end" -> "A tap lies past the end of the recording."
        "too_many_taps" -> "These are more taps than DanceBrainz takes in one session."
        "pattern_invalid" -> "DanceBrainz does not know this rhythm pattern, or cannot read it."
        "unsupported_content_encoding", "bad_content_encoding" ->
            "This DanceBrainz server does not take compressed uploads."
        else -> stepRefusalMessage(code)
    }

/** The message for a refusal of dance step taps (#178), or null for any other code. */
private fun stepRefusalMessage(code: String?): String? =
    when (code) {
        "no_taps" -> "A session needs at least one tap."
        "no_segments" -> "A session needs at least one dance."
        "too_many_segments" -> "These taps cover more chapters than DanceBrainz takes in one session."
        "tag_not_dance" -> "DanceBrainz does not know the dance of a chapter. Choose the chapter's dance again."
        "invalid_playback" -> "DanceBrainz did not accept how the sound was played."
        else -> null
    }

private fun messageFor(code: Int): String =
    when (code) {
        UNAUTHORIZED -> "The code or token was not accepted. It may be wrong, expired or revoked."
        FORBIDDEN -> "This account is not allowed to do that."
        PRECONDITION_FAILED -> "The chapters changed on DanceBrainz since they were shown. Try again."
        else -> "DanceBrainz answered with HTTP $code"
    }

private const val UNAUTHORIZED = 401
private const val FORBIDDEN = 403
private const val PRECONDITION_FAILED = 412
