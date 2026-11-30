package org.dancesonic.player.data

import kotlinx.coroutines.flow.Flow
import okhttp3.HttpUrl
import org.dancesonic.player.dance.DanceBrainzCredential
import org.dancesonic.player.dance.DanceBrainzException
import org.dancesonic.player.dance.DanceBrainzPreludeClient
import org.dancesonic.player.data.db.DanceSonicDatabase
import org.dancesonic.player.data.db.PreludeEntity

/**
 * The viewer's own prelude on DanceBrainz, cached per recording so the waveform can show it without waiting for the
 * network. A write is sent at once: unlike a shoes rating it cannot be queued, because it means this position in this
 * recording. The local marker changes only after DanceBrainz accepts the write, so a refusal never leaves a value
 * that looks saved.
 */
class PreludeEdits(
    private val database: DanceSonicDatabase,
    private val credential: suspend () -> DanceBrainzCredential?,
    private val baseUrl: () -> HttpUrl,
    private val newClient: (HttpUrl) -> DanceBrainzPreludeClient = { DanceBrainzPreludeClient(it) },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** The cached prelude of [mbid] in whole seconds, or null when the viewer has none. */
    fun observe(mbid: String): Flow<Int?> = database.preludeDao().observe(mbid)

    /** Reads the viewer's prelude from DanceBrainz, replacing the cached value. A read needs no sign-in. */
    suspend fun refresh(mbid: String) {
        val seconds = newClient(baseUrl()).read(mbid, credential()).mineSeconds
        store(mbid, seconds)
    }

    /** Removes the cached preludes of the account being signed out, so another viewer never sees its markers. */
    suspend fun forgetAccount() {
        database.preludeDao().deleteAll()
    }

    /** Sets the viewer's prelude to [seconds] whole seconds and caches it only after the server accepts it. */
    suspend fun set(
        mbid: String,
        seconds: Int,
    ) {
        val signedIn = credential() ?: throw DanceBrainzException(NOT_SIGNED_IN)
        newClient(baseUrl()).set(mbid, seconds, signedIn)
        store(mbid, seconds)
    }

    private suspend fun store(
        mbid: String,
        seconds: Int?,
    ) {
        if (seconds == null) {
            database.preludeDao().delete(mbid)
        } else {
            database.preludeDao().upsert(PreludeEntity(mbid, seconds, clock()))
        }
    }

    private companion object {
        const val NOT_SIGNED_IN = "Sign in to DanceBrainz to save a prelude"
    }
}
