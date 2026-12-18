package org.dancesonic.player.data

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import org.dancesonic.player.data.db.MIGRATION_20_21
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DanceHierarchyMigrationTest {
    @Test
    fun `migration 20 to 21 keeps the dances by name, adds the tree and makes every lookup due`() {
        val config =
            SupportSQLiteOpenHelper.Configuration
                .builder(ApplicationProvider.getApplicationContext())
                .name(null)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(20) {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            db.execSQL(
                                "CREATE TABLE `dance_metadata` (`mbid` TEXT NOT NULL, `danceType` TEXT NOT NULL, " +
                                    "`fetchedAt` INTEGER NOT NULL, PRIMARY KEY(`mbid`, `danceType`))",
                            )
                            db.execSQL(
                                "CREATE INDEX `index_dance_metadata_danceType` ON `dance_metadata` (`danceType`)",
                            )
                            db.execSQL(
                                "CREATE TABLE `dance_lookup` (`mbid` TEXT NOT NULL, `checkedAt` INTEGER NOT NULL, " +
                                    "`chaptersVersion` TEXT, `meter` TEXT, `subMeter` TEXT, " +
                                    "`rhythmTapsVersion` TEXT, PRIMARY KEY(`mbid`))",
                            )
                            db.execSQL("INSERT INTO dance_metadata VALUES ('m-1', 'ton simple', 5)")
                            db.execSQL("INSERT INTO dance_lookup (mbid, checkedAt, meter) VALUES ('m-1', 7, '2/4')")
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
            MIGRATION_20_21.migrate(db)

            db.query("SELECT mbid, danceType, fetchedAt, danceTagId FROM dance_metadata").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("ton simple", cursor.getString(1))
                assertEquals(5, cursor.getLong(2))
                assertEquals(0, cursor.getLong(3))
            }
            db.query("SELECT checkedAt, meter FROM dance_lookup").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getLong(0))
                assertEquals("2/4", cursor.getString(1))
            }
            // Two tags with the same name may now share a recording.
            db.execSQL("INSERT INTO dance_metadata VALUES ('m-1', 'ton simple', 9, 24)")
            db.execSQL("INSERT INTO dance_metadata VALUES ('m-1', 'ton simple', 9, 211)")
            db.execSQL("INSERT INTO dance_tag (id, name, parentId) VALUES (24, 'ton simple', 23)")
            db.query("SELECT COUNT(*) FROM dance_metadata").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(3, cursor.getInt(0))
            }
        }
    }
}
