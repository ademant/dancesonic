package org.dancesonic.player.data

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.dancesonic.player.data.db.DanceSonicDatabase
import org.dancesonic.player.data.db.StoredUserBpm
import org.dancesonic.player.data.db.TEMPO_RANGE
import org.dancesonic.player.playback.BarShape
import org.dancesonic.player.subsonic.MAX_USER_BPM_DEVIATION
import org.dancesonic.player.subsonic.ServerSettings
import org.dancesonic.player.subsonic.SubsonicClient
import org.dancesonic.player.subsonic.SubsonicException
import org.dancesonic.player.subsonic.UserBpmReporter
import org.dancesonic.player.subsonic.supports

private const val TAG = "DanceSonicUserBpm"

/** What a one-time upload did. Counts are per stored personal tempo. */
data class UserBpmUploadResult(
    val sent: Int,
    val skipped: Int,
    val failed: Int,
) {
    /** A one-line outcome for the Config screen. */
    fun summary(): String =
        if (sent + skipped + failed == 0) {
            "No personal tempos are stored on this phone."
        } else {
            buildString {
                append("Uploaded ${tempoCount(sent)}")
                if (skipped > 0) append("; $skipped already on the account")
                if (failed > 0) append("; $failed failed")
                append('.')
            }
        }

    private fun tempoCount(count: Int): String = "$count ${if (count == 1) "tempo" else "tempos"}"
}

/**
 * Sends personal tempos tapped on this phone to the caller's folksonic account. A song that already has the same
 * account tempo is left alone, so repeating this action is harmless; a song with that tempo but no saved spread, or
 * no bar shape where this phone has one, is sent once more to add it. A different account tempo is never
 * overwritten. Each song is independent: one failure is counted and the rest are still tried.
 */
class UserBpmUploader(
    private val database: DanceSonicDatabase,
    private val clientFor: (ServerSettings) -> SubsonicClient,
    private val reporterFor: (ServerSettings) -> UserBpmReporter,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /**
     * Uploads every stored personal tempo with its tap spread, and its bar shape when the server advertises
     * [UserBpmReporter.PATTERN_EXTENSION] at the version that shape needs. Cancellation stops the whole pass.
     */
    suspend fun upload(settings: ServerSettings): UserBpmUploadResult =
        withContext(io) {
            val stored = database.trackDao().storedUserBpms()
            if (stored.isEmpty()) {
                UserBpmUploadResult(sent = 0, skipped = 0, failed = 0)
            } else {
                val client = clientFor(settings)
                val reporter = reporterFor(settings)
                var sent = 0
                var skipped = 0
                var failed = 0
                for (row in stored) {
                    try {
                        val upload = uploadFor(row, client)
                        if (upload == null) {
                            skipped++
                        } else {
                            reporter.set(row.id, row.bpm, upload.deviation, upload.shape)
                            sent++
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: SubsonicException) {
                        Log.d(TAG, "Personal tempo upload failed for ${row.id} (${e.javaClass.simpleName})")
                        failed++
                    }
                }
                UserBpmUploadResult(sent = sent, skipped = skipped, failed = failed)
            }
        }

    /** What to send for [row], or null when the account already holds it or holds another tempo. */
    private suspend fun uploadFor(
        row: StoredUserBpm,
        client: SubsonicClient,
    ): Upload? {
        val song = client.song(row.id)
        val accountBpm = song.userBpm?.takeIf { it in TEMPO_RANGE }
        if (accountBpm == null) {
            return Upload(row.deviationBpm, client.storable(row.barShape()))
        }
        if (accountBpm != row.bpm) return null
        val accountSpread = song.userBpmDeviation?.takeIf { it in 0.0..MAX_USER_BPM_DEVIATION }
        val accountShape = song.userBpmPattern?.toBarShape()
        val localShape = client.storable(row.barShape())
        val addsSpread = accountSpread == null && row.deviationBpm != null
        val addsShape = accountShape == null && localShape != null
        // Adding one value to the account's tempo must not clear the other: keep what the account has.
        return if (addsSpread || addsShape) {
            Upload(row.deviationBpm ?: accountSpread, localShape ?: accountShape)
        } else {
            null
        }
    }

    /** [shape], or null when it is null or this server cannot store it. */
    private suspend fun SubsonicClient.storable(shape: BarShape?): BarShape? =
        shape?.takeIf {
            supports(UserBpmReporter.PATTERN_EXTENSION, UserBpmReporter.patternVersionFor(it))
        }

    /** The spread and bar shape to send with a stored tempo. */
    private data class Upload(
        val deviation: Double?,
        val shape: BarShape?,
    )
}
