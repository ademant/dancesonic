package org.dancesonic.player.testsupport

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.dancesonic.player.AppContainer
import org.dancesonic.player.data.db.AlbumEntity
import org.dancesonic.player.data.db.ArtistEntity
import org.dancesonic.player.data.db.DanceSonicDatabase
import org.dancesonic.player.data.db.TrackEntity
import java.io.File
import java.util.UUID

/**
 * A real [AppContainer] for Robolectric tests: Room in memory and DataStore in a unique file, both private to each
 * call. A shared database file let a container a test left open lock the file for the next test, which failed with
 * SQLITE_BUSY or an uncaught exception reported before a later test. Android Keystore is not available under
 * Robolectric, so tests here never save server settings.
 */
internal fun newTestContainer(): AppContainer {
    val context: Context = ApplicationProvider.getApplicationContext()
    val dataStore =
        PreferenceDataStoreFactory.create(
            produceFile = { File(context.cacheDir, "test-${UUID.randomUUID()}.preferences_pb") },
        )
    // WorkManager is not set up in unit tests; downloads are tested through OfflineDownloads directly.
    return AppContainer(context, dataStore, downloadScheduler = {}) {
        Room.inMemoryDatabaseBuilder(it, DanceSonicDatabase::class.java).build()
    }
}

/** Stops the container's background work and closes its database, at the end of a test. */
internal fun AppContainer.closeForTest() = runBlocking { close() }

/** Empties every table. Room's clearAllTables is blocking, so it runs off the test thread. */
internal suspend fun AppContainer.resetDatabase() {
    withContext(Dispatchers.IO) { database.clearAllTables() }
}

/** One artist, one album and one track with a DanceBrainz-matchable recording ID. */
internal suspend fun AppContainer.seedOneAlbum() {
    database.artistDao().upsertAll(listOf(ArtistEntity(id = "ar-1", name = "Ada", syncedAt = 1L)))
    database.albumDao().upsertAll(
        listOf(AlbumEntity(id = "al-1", artistId = "ar-1", name = "Night", year = 1999, syncedAt = 1L)),
    )
    database.trackDao().upsertAll(
        listOf(
            TrackEntity(
                id = "s-1",
                albumId = "al-1",
                artistName = "Ada",
                title = "One",
                trackNumber = 1,
                durationSec = 200,
                mbid = "rec-1",
                syncedAt = 1L,
            ),
        ),
    )
}
