package org.dancesonic.player.data

import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import org.dancesonic.player.data.db.MIGRATION_10_11
import org.dancesonic.player.data.db.MIGRATION_16_17
import org.dancesonic.player.data.db.MIGRATION_17_18
import org.dancesonic.player.data.db.MIGRATION_18_19
import org.dancesonic.player.data.db.MIGRATION_1_2
import org.dancesonic.player.data.db.MIGRATION_2_3
import org.dancesonic.player.data.db.MIGRATION_3_4
import org.dancesonic.player.data.db.MIGRATION_4_5
import org.dancesonic.player.data.db.MIGRATION_5_6
import org.dancesonic.player.data.db.MIGRATION_9_10
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DanceSonicMigrationTest {
    @Test
    fun `migration 1 to 2 creates the dance lookup table and keeps its rows usable`() {
        val config =
            SupportSQLiteOpenHelper.Configuration
                .builder(ApplicationProvider.getApplicationContext())
                .name(null)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(1) {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) = Unit

                        override fun onUpgrade(
                            db: androidx.sqlite.db.SupportSQLiteDatabase,
                            oldVersion: Int,
                            newVersion: Int,
                        ) = Unit
                    },
                ).build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        helper.use {
            val db = it.writableDatabase
            MIGRATION_1_2.migrate(db)

            db.execSQL("INSERT INTO dance_lookup (mbid, checkedAt) VALUES ('rec-1', 5)")
            db.query("SELECT checkedAt FROM dance_lookup WHERE mbid = 'rec-1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(5L, cursor.getLong(0))
            }
        }
    }

    @Test
    fun `migration 2 to 3 adds tempo columns and keeps existing lookups`() {
        val config =
            SupportSQLiteOpenHelper.Configuration
                .builder(ApplicationProvider.getApplicationContext())
                .name(null)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(1) {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) = Unit

                        override fun onUpgrade(
                            db: androidx.sqlite.db.SupportSQLiteDatabase,
                            oldVersion: Int,
                            newVersion: Int,
                        ) = Unit
                    },
                ).build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        helper.use {
            val db = it.writableDatabase
            MIGRATION_1_2.migrate(db)
            db.execSQL("INSERT INTO dance_lookup (mbid, checkedAt) VALUES ('rec-1', 5)")

            MIGRATION_2_3.migrate(db)

            db.query("SELECT checkedAt, bpm FROM dance_lookup WHERE mbid = 'rec-1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(5L, cursor.getLong(0))
                assertTrue(cursor.isNull(1))
            }
            db.execSQL("UPDATE dance_lookup SET bpm = 118, raters = 4 WHERE mbid = 'rec-1'")
            db.query("SELECT bpm FROM dance_lookup WHERE mbid = 'rec-1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(118, cursor.getInt(0))
            }
        }
    }

    @Test
    fun `migration 3 to 4 adds the server tempo to tracks`() {
        val config =
            SupportSQLiteOpenHelper.Configuration
                .builder(ApplicationProvider.getApplicationContext())
                .name(null)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(1) {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) = Unit

                        override fun onUpgrade(
                            db: androidx.sqlite.db.SupportSQLiteDatabase,
                            oldVersion: Int,
                            newVersion: Int,
                        ) = Unit
                    },
                ).build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        helper.use {
            val db = it.writableDatabase
            db.execSQL("CREATE TABLE `track` (`id` TEXT NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("INSERT INTO track (id) VALUES ('s-1')")

            MIGRATION_3_4.migrate(db)

            db.execSQL("UPDATE track SET bpm = 118 WHERE id = 's-1'")
            db.query("SELECT bpm FROM track WHERE id = 's-1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(118, cursor.getInt(0))
            }
        }
    }

    @Test
    fun `migration 4 to 5 adds the ReplayGain columns to tracks`() {
        val config =
            SupportSQLiteOpenHelper.Configuration
                .builder(ApplicationProvider.getApplicationContext())
                .name(null)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(1) {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) = Unit

                        override fun onUpgrade(
                            db: androidx.sqlite.db.SupportSQLiteDatabase,
                            oldVersion: Int,
                            newVersion: Int,
                        ) = Unit
                    },
                ).build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        helper.use {
            val db = it.writableDatabase
            db.execSQL("CREATE TABLE `track` (`id` TEXT NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("INSERT INTO track (id) VALUES ('s-1')")

            MIGRATION_4_5.migrate(db)

            db.execSQL("UPDATE track SET trackGain = -5.5, trackPeak = 0.97 WHERE id = 's-1'")
            db.query("SELECT trackGain, trackPeak FROM track WHERE id = 's-1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(-5.5, cursor.getDouble(0), 1e-9)
                assertEquals(0.97, cursor.getDouble(1), 1e-9)
            }
        }
    }

    @Test
    fun `migration 5 to 6 adds the file size to tracks`() {
        val config =
            SupportSQLiteOpenHelper.Configuration
                .builder(ApplicationProvider.getApplicationContext())
                .name(null)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(1) {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) = Unit

                        override fun onUpgrade(
                            db: androidx.sqlite.db.SupportSQLiteDatabase,
                            oldVersion: Int,
                            newVersion: Int,
                        ) = Unit
                    },
                ).build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        helper.use {
            val db = it.writableDatabase
            db.execSQL("CREATE TABLE `track` (`id` TEXT NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("INSERT INTO track (id) VALUES ('s-1')")

            MIGRATION_5_6.migrate(db)

            db.execSQL("UPDATE track SET sizeBytes = 1731234 WHERE id = 's-1'")
            db.query("SELECT sizeBytes FROM track WHERE id = 's-1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(1731234L, cursor.getLong(0))
            }
        }
    }

    @Test
    fun `migration 9 to 10 adds the chapter table and the version column, and keeps existing lookups`() {
        val config =
            SupportSQLiteOpenHelper.Configuration
                .builder(ApplicationProvider.getApplicationContext())
                .name(null)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(1) {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) = Unit

                        override fun onUpgrade(
                            db: androidx.sqlite.db.SupportSQLiteDatabase,
                            oldVersion: Int,
                            newVersion: Int,
                        ) = Unit
                    },
                ).build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        helper.use {
            val db = it.writableDatabase
            db.execSQL(
                "CREATE TABLE `dance_lookup` (`mbid` TEXT NOT NULL, `checkedAt` INTEGER NOT NULL, " +
                    "`bpm` INTEGER, `raters` INTEGER, PRIMARY KEY(`mbid`))",
            )
            db.execSQL("INSERT INTO dance_lookup (mbid, checkedAt, bpm) VALUES ('rec-1', 5, 120)")

            MIGRATION_9_10.migrate(db)

            db.query("SELECT bpm, chaptersVersion FROM dance_lookup WHERE mbid = 'rec-1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(120, cursor.getInt(0))
                assertTrue(cursor.isNull(1))
            }
            db.execSQL(
                "INSERT INTO chapter (mbid, startMs, endMs, title, danceTagId, danceName) " +
                    "VALUES ('rec-1', 0, 1000, NULL, NULL, NULL)",
            )
            db.query("SELECT COUNT(*) FROM chapter").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(1, cursor.getInt(0))
            }
        }
    }

    @Test
    fun `migration 10 to 11 adds the waveform table and keeps existing chapters`() {
        val config =
            SupportSQLiteOpenHelper.Configuration
                .builder(ApplicationProvider.getApplicationContext())
                .name(null)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(1) {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) = Unit

                        override fun onUpgrade(
                            db: androidx.sqlite.db.SupportSQLiteDatabase,
                            oldVersion: Int,
                            newVersion: Int,
                        ) = Unit
                    },
                ).build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        helper.use {
            val db = it.writableDatabase
            db.execSQL(
                "CREATE TABLE `chapter` (`mbid` TEXT NOT NULL, `startMs` INTEGER NOT NULL, `endMs` INTEGER, " +
                    "`title` TEXT, `danceTagId` INTEGER, `danceName` TEXT, PRIMARY KEY(`mbid`, `startMs`))",
            )
            db.execSQL(
                "INSERT INTO chapter (mbid, startMs, endMs, title, danceTagId, danceName) " +
                    "VALUES ('rec-1', 0, 1000, NULL, NULL, NULL)",
            )

            MIGRATION_10_11.migrate(db)

            db.query("SELECT COUNT(*) FROM chapter").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(1, cursor.getInt(0))
            }
            db.execSQL("INSERT INTO waveform (songId, peaks, source, computedAt) VALUES ('so-1', '1,2', 'server', 5)")
            db.query("SELECT peaks, source FROM waveform WHERE songId = 'so-1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("1,2", cursor.getString(0))
                assertEquals("server", cursor.getString(1))
            }
        }
    }

    @Test
    fun `migration 16 to 17 adds a personal tempo and keeps the library tempo`() {
        val config =
            SupportSQLiteOpenHelper.Configuration
                .builder(ApplicationProvider.getApplicationContext())
                .name(null)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(1) {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) = Unit

                        override fun onUpgrade(
                            db: androidx.sqlite.db.SupportSQLiteDatabase,
                            oldVersion: Int,
                            newVersion: Int,
                        ) = Unit
                    },
                ).build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        helper.use {
            val db = it.writableDatabase
            db.execSQL("CREATE TABLE `track` (`id` TEXT NOT NULL, `bpm` INTEGER, PRIMARY KEY(`id`))")
            db.execSQL("INSERT INTO track (id, bpm) VALUES ('s-1', 118)")

            MIGRATION_16_17.migrate(db)

            db.query("SELECT bpm, userBpm FROM track WHERE id = 's-1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(118, cursor.getInt(0))
                assertTrue(cursor.isNull(1))
            }
            db.execSQL("UPDATE track SET userBpm = 132 WHERE id = 's-1'")
            db.query("SELECT userBpm FROM track WHERE id = 's-1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(132, cursor.getInt(0))
            }
        }
    }

    @Test
    fun `migration 17 to 18 keeps saved tempos and starts the prelude cache empty`() {
        val config =
            SupportSQLiteOpenHelper.Configuration
                .builder(ApplicationProvider.getApplicationContext())
                .name(null)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(1) {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) = Unit

                        override fun onUpgrade(
                            db: androidx.sqlite.db.SupportSQLiteDatabase,
                            oldVersion: Int,
                            newVersion: Int,
                        ) = Unit
                    },
                ).build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        helper.use {
            val db = it.writableDatabase
            db.execSQL(
                "CREATE TABLE `track` (`id` TEXT NOT NULL, `bpm` INTEGER, `userBpm` INTEGER, PRIMARY KEY(`id`))",
            )
            db.execSQL("INSERT INTO track (id, bpm, userBpm) VALUES ('s-1', 118, 132)")

            MIGRATION_17_18.migrate(db)

            db.query("SELECT bpm, userBpm, userBpmDeviation FROM track WHERE id = 's-1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(118, cursor.getInt(0))
                assertEquals(132, cursor.getInt(1))
                assertTrue(cursor.isNull(2))
            }
            db.execSQL("UPDATE track SET userBpmDeviation = 3.5 WHERE id = 's-1'")
            db.query("SELECT userBpmDeviation FROM track WHERE id = 's-1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(3.5, cursor.getDouble(0), 0.001)
            }
            db.query("SELECT COUNT(*) FROM prelude").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(0))
            }
        }
    }

    @Test
    fun `migration 18 to 19 keeps saved tempos and adds an empty bar shape`() {
        val config =
            SupportSQLiteOpenHelper.Configuration
                .builder(ApplicationProvider.getApplicationContext())
                .name(null)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(1) {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) = Unit

                        override fun onUpgrade(
                            db: androidx.sqlite.db.SupportSQLiteDatabase,
                            oldVersion: Int,
                            newVersion: Int,
                        ) = Unit
                    },
                ).build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        helper.use {
            val db = it.writableDatabase
            db.execSQL(
                "CREATE TABLE `track` (`id` TEXT NOT NULL, `bpm` INTEGER, `userBpm` INTEGER, " +
                    "`userBpmDeviation` REAL, PRIMARY KEY(`id`))",
            )
            db.execSQL("INSERT INTO track (id, bpm, userBpm, userBpmDeviation) VALUES ('s-1', 118, 132, 2.5)")

            MIGRATION_18_19.migrate(db)

            db
                .query(
                    "SELECT userBpm, userBpmDeviation, userBeatsPerBar, userTappedBeats, userBeatPositions, " +
                        "userBeatPositionDeviations FROM track WHERE id = 's-1'",
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(132, cursor.getInt(0))
                    assertEquals(2.5, cursor.getDouble(1), 0.001)
                    (2..5).forEach { column -> assertTrue(cursor.isNull(column)) }
                }
            db.execSQL(
                "UPDATE track SET userBeatsPerBar = 3, userTappedBeats = '1,3', userBeatPositions = '0.62', " +
                    "userBeatPositionDeviations = '0.02' WHERE id = 's-1'",
            )
            db.query("SELECT userBeatsPerBar, userTappedBeats FROM track WHERE id = 's-1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(3, cursor.getInt(0))
                assertEquals("1,3", cursor.getString(1))
            }
        }
    }
}
