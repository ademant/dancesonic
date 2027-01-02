package org.dancesonic.player.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Adds the DanceBrainz lookup record. Existing playlists and cached metadata are kept. */
val MIGRATION_1_2 =
    object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `dance_lookup` " +
                    "(`mbid` TEXT NOT NULL, `checkedAt` INTEGER NOT NULL, PRIMARY KEY(`mbid`))",
            )
        }
    }

/** Stores the public tempo and its report count with each lookup. Existing lookups get no tempo until refreshed. */
val MIGRATION_2_3 =
    object : Migration(FROM_VERSION, TO_VERSION) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `dance_lookup` ADD COLUMN `bpm` INTEGER")
            db.execSQL("ALTER TABLE `dance_lookup` ADD COLUMN `raters` INTEGER")
        }
    }

/** Adds the server's tempo to each track. Existing tracks get it on the next full listing. */
val MIGRATION_3_4 =
    object : Migration(FROM_3, TO_4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `track` ADD COLUMN `bpm` INTEGER")
        }
    }

private const val FROM_VERSION = 2
private const val TO_VERSION = 3
private const val FROM_3 = 3
private const val TO_4 = 4
private const val FROM_4 = 4
private const val TO_5 = 5

/** Adds the server's ReplayGain track values to each track. Existing tracks get them on the next full listing. */
val MIGRATION_4_5 =
    object : Migration(FROM_4, TO_5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `track` ADD COLUMN `trackGain` REAL")
            db.execSQL("ALTER TABLE `track` ADD COLUMN `trackPeak` REAL")
        }
    }

/**
 * Adds the file size of each track. The audio cache needs it to recognise a complete file. Existing tracks get
 * none until a full rebuild.
 */
val MIGRATION_5_6 =
    object : Migration(FROM_5, TO_6) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `track` ADD COLUMN `sizeBytes` INTEGER")
        }
    }

private const val FROM_5 = 5
private const val TO_6 = 6

/**
 * Adds the shoes ratings read from DanceBrainz and the queue of shoes changes not yet sent. Nothing existing
 * changes.
 */
val MIGRATION_6_7 =
    object : Migration(FROM_6, TO_7) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `shoes_rating` " +
                    "(`mbid` TEXT NOT NULL, `myShoes` INTEGER, `median` REAL, `raters` INTEGER NOT NULL, " +
                    "`checkedAt` INTEGER NOT NULL, PRIMARY KEY(`mbid`))",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `shoes_edit` " +
                    "(`mbid` TEXT NOT NULL, `value` INTEGER, `queuedAt` INTEGER NOT NULL, `lastError` TEXT, " +
                    "PRIMARY KEY(`mbid`))",
            )
        }
    }

private const val FROM_6 = 6
private const val TO_7 = 7

/**
 * Replaces the shoes-only queue with one queue for every DanceBrainz change, so shoes ratings and dance tags share
 * a queue. Queued shoes changes are carried over.
 */
val MIGRATION_7_8 =
    object : Migration(FROM_7, TO_8) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `edit_queue` " +
                    "(`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `kind` TEXT NOT NULL, `mbid` TEXT NOT NULL, " +
                    "`value` INTEGER, `danceName` TEXT, `path` TEXT, `qualifier` TEXT, `expectedDances` TEXT, " +
                    "`status` TEXT NOT NULL, `queuedAt` INTEGER NOT NULL, `lastError` TEXT)",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_edit_queue_mbid` ON `edit_queue` (`mbid`)")
            db.execSQL(
                "INSERT INTO `edit_queue` (`kind`, `mbid`, `value`, `status`, `queuedAt`, `lastError`) " +
                    "SELECT 'shoes', `mbid`, `value`, 'queued', `queuedAt`, `lastError` FROM `shoes_edit`",
            )
            db.execSQL("DROP TABLE `shoes_edit`")
        }
    }

private const val FROM_7 = 7
private const val TO_8 = 8

/** Adds the albums and playlists the user keeps on the phone. Nothing existing changes. */
val MIGRATION_8_9 =
    object : Migration(FROM_8, TO_9) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `kept_collection` " +
                    "(`kind` TEXT NOT NULL, `refId` TEXT NOT NULL, `keptAt` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`kind`, `refId`))",
            )
        }
    }

private const val FROM_8 = 8
private const val TO_9 = 9

/** Adds the chapter marks of a recording and the chapters version each lookup returns. Nothing existing changes. */
val MIGRATION_9_10 =
    object : Migration(FROM_9, TO_10) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `chapter` " +
                    "(`mbid` TEXT NOT NULL, `startMs` INTEGER NOT NULL, `endMs` INTEGER, `title` TEXT, " +
                    "`danceTagId` INTEGER, `danceName` TEXT, PRIMARY KEY(`mbid`, `startMs`))",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_chapter_mbid` ON `chapter` (`mbid`)")
            db.execSQL("ALTER TABLE `dance_lookup` ADD COLUMN `chaptersVersion` TEXT")
        }
    }

/** Adds the waveform table: one row per song with its peaks. Existing rows are untouched. */
val MIGRATION_10_11 =
    object : Migration(FROM_10, TO_11) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `waveform` " +
                    "(`songId` TEXT NOT NULL, `peaks` TEXT NOT NULL, `source` TEXT NOT NULL, " +
                    "`computedAt` INTEGER NOT NULL, PRIMARY KEY(`songId`))",
            )
        }
    }

private const val FROM_9 = 9
private const val TO_10 = 10
private const val FROM_10 = 10
private const val TO_11 = 11

/** Meters: each looked-up recording keeps its meter and sub-meter, and a queued meter change keeps its parent meter. */
val MIGRATION_11_12 =
    object : Migration(FROM_11, TO_12) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `dance_lookup` ADD COLUMN `meter` TEXT")
            db.execSQL("ALTER TABLE `dance_lookup` ADD COLUMN `subMeter` TEXT")
            db.execSQL("ALTER TABLE `edit_queue` ADD COLUMN `meterParent` TEXT")
        }
    }

private const val FROM_11 = 11
private const val TO_12 = 12

/** Adds the onsets table: one row per song with where its notes start. Existing rows are untouched. */
val MIGRATION_12_13 =
    object : Migration(FROM_12, TO_13) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `onsets` " +
                    "(`songId` TEXT NOT NULL, `timesMs` TEXT NOT NULL, `strengths` TEXT NOT NULL, " +
                    "`fetchedAt` INTEGER NOT NULL, PRIMARY KEY(`songId`))",
            )
        }
    }

/**
 * Drops DanceBrainz's tempo (`bpm`) and its report count (`raters`) from `dance_lookup` (#82): folksonic is the only
 * tempo source. SQLite on Android 10 has no DROP COLUMN, so the table is rebuilt and every other column is copied.
 */
val MIGRATION_13_14 =
    object : Migration(FROM_13, TO_14) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // A copy left by an attempt that stopped before the rename would make the copy below fail (#138).
            db.execSQL("DROP TABLE IF EXISTS `dance_lookup_new`")
            db.execSQL(
                "CREATE TABLE `dance_lookup_new` " +
                    "(`mbid` TEXT NOT NULL, `checkedAt` INTEGER NOT NULL, `chaptersVersion` TEXT, " +
                    "`meter` TEXT, `subMeter` TEXT, PRIMARY KEY(`mbid`))",
            )
            db.execSQL(
                "INSERT INTO `dance_lookup_new` (`mbid`, `checkedAt`, `chaptersVersion`, `meter`, `subMeter`) " +
                    "SELECT `mbid`, `checkedAt`, `chaptersVersion`, `meter`, `subMeter` FROM `dance_lookup`",
            )
            db.execSQL("DROP TABLE `dance_lookup`")
            db.execSQL("ALTER TABLE `dance_lookup_new` RENAME TO `dance_lookup`")
        }
    }

private const val FROM_12 = 12
private const val TO_13 = 13
private const val FROM_13 = 13
private const val TO_14 = 14

/** Adds the scrobble queue (#89): counted plays waiting to be reported to the server. Existing data is untouched. */
val MIGRATION_14_15 =
    object : Migration(FROM_14, TO_15) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `scrobble_queue` " +
                    "(`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `serverUrl` TEXT NOT NULL, " +
                    "`songId` TEXT NOT NULL, `playedAt` INTEGER NOT NULL)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_scrobble_queue_serverUrl` ON `scrobble_queue` (`serverUrl`)",
            )
        }
    }

private const val FROM_14 = 14
private const val TO_15 = 15

/**
 * Indexes `dance_metadata.danceType` (#138). The Dance view filters and counts by dance type, which was a full scan:
 * the primary key starts with the MBID. Existing data is untouched.
 */
val MIGRATION_15_16 =
    object : Migration(FROM_15, TO_16) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_dance_metadata_danceType` ON `dance_metadata` (`danceType`)",
            )
        }
    }

private const val FROM_15 = 15
private const val TO_16 = 16

/** Adds the listener's own tempo to each track. Existing tracks have none until one is tapped. */
val MIGRATION_16_17 =
    object : Migration(FROM_16, TO_17) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `track` ADD COLUMN `userBpm` INTEGER")
        }
    }

private const val FROM_16 = 16
private const val TO_17 = 17

/**
 * Adds the spread of the listener's tapped tempo (#162) and a local cache of DanceBrainz preludes (#160). Existing
 * personal tempos stay readable with a null spread; the prelude cache starts empty.
 */
val MIGRATION_17_18 =
    object : Migration(FROM_17, TO_18) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `track` ADD COLUMN `userBpmDeviation` REAL")
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `prelude` " +
                    "(`mbid` TEXT NOT NULL, `seconds` INTEGER NOT NULL, `checkedAt` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`mbid`))",
            )
        }
    }

private const val FROM_17 = 17
private const val TO_18 = 18

/**
 * Adds where the listener's tapped beats fall in the bar (#170), stored with the personal tempo. Existing personal
 * tempos were tapped on every beat and keep no bar shape.
 */
val MIGRATION_18_19 =
    object : Migration(FROM_18, TO_19) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `track` ADD COLUMN `userBeatsPerBar` INTEGER")
            db.execSQL("ALTER TABLE `track` ADD COLUMN `userTappedBeats` TEXT")
            db.execSQL("ALTER TABLE `track` ADD COLUMN `userBeatPositions` TEXT")
            db.execSQL("ALTER TABLE `track` ADD COLUMN `userBeatPositionDeviations` TEXT")
        }
    }

private const val FROM_18 = 18
private const val TO_19 = 19

/**
 * Adds rhythm tapping (#174): the patterns of the DanceBrainz server, the tap session lists read per recording, the
 * lookup's revision of those sessions, and a payload column so a tap session can wait in the edit queue. Existing
 * queued changes keep a null payload; the new tables start empty and fill on the next read.
 */
val MIGRATION_19_20 =
    object : Migration(FROM_19, TO_20) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `edit_queue` ADD COLUMN `payload` TEXT")
            db.execSQL("ALTER TABLE `dance_lookup` ADD COLUMN `rhythmTapsVersion` TEXT")
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `rhythm_pattern` (`tagId` INTEGER NOT NULL, `name` TEXT NOT NULL, " +
                    "`taps` TEXT NOT NULL, `lastUsedAt` INTEGER, PRIMARY KEY(`tagId`))",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `rhythm_session_list` (`mbid` TEXT NOT NULL, `version` TEXT, " +
                    "`etag` TEXT, `fetchedAt` INTEGER NOT NULL, PRIMARY KEY(`mbid`))",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `rhythm_session` (`id` TEXT NOT NULL, `mbid` TEXT NOT NULL, " +
                    "`mine` INTEGER NOT NULL, `createdAt` INTEGER, `tagIds` TEXT NOT NULL, " +
                    "`tapCount` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`mbid`) " +
                    "REFERENCES `rhythm_session_list`(`mbid`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_rhythm_session_mbid` ON `rhythm_session` (`mbid`)")
        }
    }

private const val FROM_19 = 19
private const val TO_20 = 20

/**
 * Keeps each recording's dance by its DanceBrainz tag id and caches the dance tree, so the Dance tab can browse a
 * dance's parts (#182). The table is rebuilt because two tags with the same name may now share a recording. Existing
 * rows keep their names with an unknown id, and every lookup is made due, so the next sync fills in the ids.
 */
val MIGRATION_20_21 =
    object : Migration(FROM_20, TO_21) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `dance_metadata_new` (`mbid` TEXT NOT NULL, `danceType` TEXT NOT NULL, " +
                    "`fetchedAt` INTEGER NOT NULL, `danceTagId` INTEGER NOT NULL DEFAULT 0, " +
                    "PRIMARY KEY(`mbid`, `danceType`, `danceTagId`))",
            )
            db.execSQL(
                "INSERT INTO `dance_metadata_new` (mbid, danceType, fetchedAt, danceTagId) " +
                    "SELECT mbid, danceType, fetchedAt, 0 FROM `dance_metadata`",
            )
            db.execSQL("DROP TABLE `dance_metadata`")
            db.execSQL("ALTER TABLE `dance_metadata_new` RENAME TO `dance_metadata`")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_dance_metadata_danceType` ON `dance_metadata` (`danceType`)")
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_dance_metadata_danceTagId` ON `dance_metadata` (`danceTagId`)",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `dance_tag` (`id` INTEGER NOT NULL, `name` TEXT NOT NULL, " +
                    "`parentId` INTEGER, PRIMARY KEY(`id`))",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_dance_tag_parentId` ON `dance_tag` (`parentId`)")
            db.execSQL("UPDATE `dance_lookup` SET checkedAt = 0")
        }
    }

private const val FROM_20 = 20
private const val TO_21 = 21

/**
 * Adds the DanceBrainz recording a song without an MBID resolved to (#188), with the fingerprint it came from and when
 * that was checked. Every song starts unresolved; the next sync resolves those it can.
 */
val MIGRATION_21_22 =
    object : Migration(FROM_21, TO_22) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `track` ADD COLUMN `recordingId` TEXT")
            db.execSQL("ALTER TABLE `track` ADD COLUMN `recordingFingerprint` TEXT")
            db.execSQL("ALTER TABLE `track` ADD COLUMN `recordingCheckedAt` INTEGER")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_track_recordingId` ON `track` (`recordingId`)")
        }
    }

private const val FROM_21 = 21
private const val TO_22 = 22

/**
 * Adds the steps per beat of a tapped bar shape (#172): 2 when its tapped values are half-beat steps, as for a
 * gavotte's offbeat. Every stored shape counts whole beats, so the column starts null, which means 1.
 */
val MIGRATION_22_23 =
    object : Migration(FROM_22, TO_23) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `track` ADD COLUMN `userStepsPerBeat` INTEGER")
        }
    }

private const val FROM_22 = 22
private const val TO_23 = 23
