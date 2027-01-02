package org.dancesonic.player.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.dancesonic.player.data.db.DanceSonicDatabase
import org.dancesonic.player.data.db.MIGRATION_22_23
import org.dancesonic.player.data.db.userBarShape
import org.dancesonic.player.playback.TapPattern
import org.dancesonic.player.testsupport.createFromExportedSchema
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StepsPerBeatMigrationTest {
    @Test
    fun `migration 22 to 23 keeps saved whole-beat shapes and stores half-beat ones`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-22-23.db"
        context.deleteDatabase(name)
        createFromExportedSchema(context, name, VERSION_22) { db ->
            db.execSQL("INSERT INTO artist (id, name, syncedAt) VALUES ('ar-1', 'Duo', 1)")
            db.execSQL("INSERT INTO album (id, artistId, name, syncedAt) VALUES ('al-1', 'ar-1', 'Album', 1)")
            db.execSQL(
                "INSERT INTO track (id, albumId, artistName, title, syncedAt, userBpm, userBeatsPerBar, " +
                    "userTappedBeats, userBeatPositions, userBeatPositionDeviations) VALUES " +
                    "('s-1', 'al-1', 'Duo', 'Polska', 1, 120, 3, '1,3', '0.62', '0.02'), " +
                    "('s-2', 'al-1', 'Duo', 'Gavotte', 1, NULL, NULL, NULL, NULL, NULL)",
            )
        }

        val room =
            Room
                .databaseBuilder(context, DanceSonicDatabase::class.java, name)
                .addMigrations(MIGRATION_22_23)
                .allowMainThreadQueries()
                .build()
        try {
            runBlocking {
                val dao = room.trackDao()
                val polska = dao.get("s-1")
                assertNull(polska?.userStepsPerBeat)
                assertEquals(TapPattern.ONE_AND_THREE_IN_THREE, polska?.userBarShape()?.pattern)

                val gavotte = TapPattern.GAVOTTE_FOUR_AND_HALF
                dao.setUserBpm("s-2", 120, 1.0)
                dao.setUserBarShape(
                    "s-2",
                    8,
                    "1,3,5,7,8,9,11,13,15",
                    "0.125,0.25,0.375,0.4375,0.5,0.625,0.75,0.875",
                    "0,0,0,0,0,0,0,0",
                    2,
                )
                assertEquals(gavotte, dao.get("s-2")?.userBarShape()?.pattern)
                assertEquals(
                    gavotte,
                    dao
                        .storedUserBpms()
                        .single { it.id == "s-2" }
                        .barShape()
                        ?.pattern,
                )
            }
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }

    private companion object {
        const val VERSION_22 = 22
    }
}
