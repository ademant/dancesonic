package org.dancesonic.player.data

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import org.dancesonic.player.data.db.MIGRATION_19_20
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RhythmTapsMigrationTest {
    @Test
    fun `migration 19 to 20 keeps queued changes and lookups and adds the rhythm tables`() {
        val config =
            SupportSQLiteOpenHelper.Configuration
                .builder(ApplicationProvider.getApplicationContext())
                .name(null)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(19) {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            db.execSQL(
                                "CREATE TABLE `edit_queue` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                                    "`kind` TEXT NOT NULL, `mbid` TEXT NOT NULL, `value` INTEGER, `danceName` TEXT, " +
                                    "`path` TEXT, `qualifier` TEXT, `expectedDances` TEXT, `meterParent` TEXT, " +
                                    "`status` TEXT NOT NULL, `queuedAt` INTEGER NOT NULL, `lastError` TEXT)",
                            )
                            db.execSQL(
                                "CREATE TABLE `dance_lookup` (`mbid` TEXT NOT NULL, `checkedAt` INTEGER NOT NULL, " +
                                    "`chaptersVersion` TEXT, `meter` TEXT, `subMeter` TEXT, PRIMARY KEY(`mbid`))",
                            )
                            db.execSQL(
                                "INSERT INTO edit_queue (kind, mbid, value, status, queuedAt) " +
                                    "VALUES ('shoes', 'm-1', 4, 'queued', 5)",
                            )
                            db.execSQL("INSERT INTO dance_lookup (mbid, checkedAt, meter) VALUES ('m-1', 7, '3/4')")
                        }

                        override fun onUpgrade(
                            db: SupportSQLiteDatabase,
                            oldVersion: Int,
                            newVersion: Int,
                        ) = Unit
                    },
                ).build()
        FrameworkSQLiteOpenHelperFactory().create(config).use { helper ->
            val db = helper.writableDatabase
            MIGRATION_19_20.migrate(db)
            db.execSQL("PRAGMA foreign_keys = ON")

            db.query("SELECT kind, value, payload FROM edit_queue").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("shoes", cursor.getString(0))
                assertEquals(4, cursor.getInt(1))
                assertTrue(cursor.isNull(2))
            }
            db.query("SELECT meter, rhythmTapsVersion FROM dance_lookup").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("3/4", cursor.getString(0))
                assertTrue(cursor.isNull(1))
            }
            db.execSQL("INSERT INTO rhythm_pattern (tagId, name, taps) VALUES (5, 'm123', 'LSSS')")
            db.execSQL("INSERT INTO rhythm_session_list (mbid, version, etag, fetchedAt) VALUES ('m-1', 'r1', NULL, 9)")
            db.execSQL(
                "INSERT INTO rhythm_session (id, mbid, mine, createdAt, tagIds, tapCount) " +
                    "VALUES ('s-1', 'm-1', 1, NULL, '5', 4)",
            )
            // A session belongs to its list: deleting the list deletes it.
            db.execSQL("DELETE FROM rhythm_session_list")
            db.query("SELECT COUNT(*) FROM rhythm_session").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(0))
            }
        }
    }
}
