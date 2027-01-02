package org.dancesonic.player.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.dancesonic.player.data.db.DanceSonicDatabase
import org.dancesonic.player.data.db.MIGRATION_21_22
import org.dancesonic.player.data.db.MIGRATION_22_23
import org.dancesonic.player.data.db.recordingKey
import org.dancesonic.player.testsupport.createFromExportedSchema
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecordingIdMigrationTest {
    /**
     * Builds a version 21 database from its exported schema, migrates it, and lets Room open it: Room checks that the
     * migrated tables match the version 22 schema and refuses to open them otherwise.
     */
    @Test
    fun `migration 21 to 22 adds an empty recording id and keeps every track`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-21-22.db"
        context.deleteDatabase(name)
        createFromExportedSchema(context, name, VERSION_21) { db ->
            db.execSQL("INSERT INTO artist (id, name, syncedAt) VALUES ('ar-1', 'Duo', 1)")
            db.execSQL("INSERT INTO album (id, artistId, name, syncedAt) VALUES ('al-1', 'ar-1', 'Album', 1)")
            db.execSQL(
                "INSERT INTO track (id, albumId, artistName, title, mbid, syncedAt) VALUES " +
                    "('s-1', 'al-1', 'Duo', 'Tagged', '$MBID', 1), ('s-2', 'al-1', 'Duo', 'Untagged', NULL, 1)",
            )
        }

        val room =
            Room
                .databaseBuilder(context, DanceSonicDatabase::class.java, name)
                .addMigrations(MIGRATION_21_22, MIGRATION_22_23)
                .allowMainThreadQueries()
                .build()
        try {
            runBlocking {
                val tagged = room.trackDao().get("s-1")
                val untagged = room.trackDao().get("s-2")
                assertEquals(MBID, tagged?.recordingKey)
                assertNull(untagged?.recordingId)
                assertNull(untagged?.recordingKey)
                assertNull(untagged?.recordingCheckedAt)
                assertEquals(listOf(MBID), room.trackDao().allMbids())
            }
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }

    private companion object {
        const val MBID = "7f9c2a1e-0d3b-4c5a-9e8f-1a2b3c4d5e6f"
        const val VERSION_21 = 21
    }
}
