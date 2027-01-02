package org.dancesonic.player.data

import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.dancesonic.player.data.db.DanceSonicDatabase
import org.dancesonic.player.playback.BarShape
import org.dancesonic.player.playback.PlaybackMath
import org.dancesonic.player.playback.TempoEstimate
import org.dancesonic.player.subsonic.ServerSettings
import org.dancesonic.player.subsonic.SubsonicException
import org.dancesonic.player.subsonic.UserBpmReporter

internal const val USER_BPM_LOCAL_ONLY = "Saved on this phone; not sent to the server"
internal const val USER_BPM_CLEARED = "Personal tempo removed"

internal fun userBpmSaved(bpm: Int): String = "Personal tempo $bpm BPM saved"

/** The tempo reached the account, but the server cannot store where the tapped beats fell in the bar. */
internal fun userBpmSavedShapeLocal(bpm: Int): String = "${userBpmSaved(bpm)}; bar shape kept on this phone"

/**
 * Writes the listener's own tempo, tap spread and bar shape. The phone is updated first, so playback and the Library
 * change at once; the same values are then sent to folksonic, where they stay with the account rather than with the
 * song's library tempo. The bar shape is sent only when [sendsBarShape] says the server can store that shape: a
 * half-beat shape needs a newer pattern extension than a whole-beat one (#172).
 */
class UserBpmEditor(
    private val database: DanceSonicDatabase,
    private val currentServer: () -> ServerSettings?,
    private val reporterFor: (ServerSettings) -> UserBpmReporter,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val sendsBarShape: suspend (ServerSettings, BarShape) -> Boolean = { _, _ -> false },
) {
    private val _message = MutableStateFlow<String?>(null)

    /** The outcome of the last change, for the detail view. Null when there is nothing to say. */
    val message: StateFlow<String?> = _message.asStateFlow()

    /** Stores [estimate] and its tap spread; the BPM is limited to the range the player bar offers. */
    fun set(
        trackId: String,
        estimate: TempoEstimate,
    ) = write(
        trackId,
        estimate.copy(bpm = estimate.bpm.coerceIn(PlaybackMath.MIN_TARGET_BPM, PlaybackMath.MAX_TARGET_BPM)),
    )

    /** Removes the listener's tempo, so the library's own tempo is used again. */
    fun clear(trackId: String) = write(trackId, null)

    fun clearMessage() {
        _message.value = null
    }

    private fun write(
        trackId: String,
        estimate: TempoEstimate?,
    ) {
        scope.launch {
            withContext(io) {
                val shape = estimate?.barShape
                database.withTransaction {
                    val dao = database.trackDao()
                    dao.setUserBpm(trackId, estimate?.bpm, estimate?.deviationBpm)
                    dao.setUserBarShape(
                        trackId,
                        shape?.pattern?.beatsPerBar,
                        shape?.tappedText(),
                        shape?.positionsText(),
                        shape?.positionDeviationsText(),
                        shape?.stepsPerBeatOrNull(),
                    )
                }
            }
            val settings = currentServer()
            if (settings == null) {
                _message.value = USER_BPM_LOCAL_ONLY
                return@launch
            }
            _message.value =
                try {
                    val shapeSent =
                        withContext(io) {
                            val shape = estimate?.barShape?.takeIf { sendsBarShape(settings, it) }
                            reporterFor(settings).set(trackId, estimate?.bpm, estimate?.deviationBpm, shape)
                            shape != null
                        }
                    when {
                        estimate == null -> USER_BPM_CLEARED
                        estimate.barShape != null && !shapeSent -> userBpmSavedShapeLocal(estimate.bpm)
                        else -> userBpmSaved(estimate.bpm)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SubsonicException) {
                    "$USER_BPM_LOCAL_ONLY: ${e.message ?: "the server refused it"}"
                }
        }
    }
}
