package org.dancesonic.player.data

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.dancesonic.player.data.db.DanceSonicDatabase
import org.dancesonic.player.data.db.TEMPO_RANGE
import org.dancesonic.player.subsonic.MAX_USER_BPM_DEVIATION
import org.dancesonic.player.subsonic.ServerSettings
import org.dancesonic.player.subsonic.SubsonicClient
import org.dancesonic.player.subsonic.SubsonicException
import org.dancesonic.player.subsonic.UserBpmReporter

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
 * account tempo is left alone, so repeating this action is harmless; a song with that tempo but no saved spread is
 * sent once more to add the spread. A different account tempo is never overwritten. Each song is independent:
 * one failure is counted and the rest are still tried.
 */
class UserBpmUploader(
    private val database: DanceSonicDatabase,
    private val clientFor: (ServerSettings) -> SubsonicClient,
    private val reporterFor: (ServerSettings) -> UserBpmReporter,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /** Uploads every stored personal tempo with its tap spread. Cancellation stops the whole pass. */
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
                        val song = client.song(row.id)
                        val accountBpm = song.userBpm?.takeIf { it in TEMPO_RANGE }
                        val accountSpread =
                            song.userBpmDeviation?.takeIf { it in 0.0..MAX_USER_BPM_DEVIATION }
                        val addsSpread =
                            accountBpm == row.bpm && accountSpread == null && row.deviationBpm != null
                        if (accountBpm != null && !addsSpread) {
                            skipped++
                            continue
                        }
                        reporter.set(row.id, row.bpm, row.deviationBpm)
                        sent++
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
}
