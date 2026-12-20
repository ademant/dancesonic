package org.dancesonic.player.data.db

/**
 * Moves what the device holds under one recording id to another (#188), as when DanceBrainz links a local recording to
 * its MBID and moves its data there. Cached rows move unless the new id already has its own, which is then kept, as the
 * server does. The lookup is made due, so the merged data is read again. Rhythm sessions are dropped and read again
 * with their list. Edits not sent yet, and other songs resolved to the same id, follow the recording.
 *
 * Call it inside a transaction. Every value is bound, never written into the SQL.
 */
internal fun DanceSonicDatabase.rekeyRecording(
    from: String,
    to: String,
) {
    val db = openHelper.writableDatabase
    MOVED_TABLES.forEach { table ->
        db.execSQL("UPDATE OR IGNORE `$table` SET mbid = ? WHERE mbid = ?", arrayOf(to, from))
        db.execSQL("DELETE FROM `$table` WHERE mbid = ?", arrayOf(from))
    }
    db.execSQL("UPDATE dance_lookup SET checkedAt = 0 WHERE mbid = ?", arrayOf(to))
    // Deleting the list deletes its sessions.
    db.execSQL("DELETE FROM rhythm_session_list WHERE mbid = ?", arrayOf(from))
    db.execSQL("UPDATE edit_queue SET mbid = ? WHERE mbid = ?", arrayOf(to, from))
    db.execSQL("UPDATE track SET recordingId = ? WHERE recordingId = ?", arrayOf(to, from))
}

/** The caches keyed by recording id whose rows move with it. Fixed names, not input. */
private val MOVED_TABLES = listOf("dance_metadata", "dance_lookup", "chapter", "prelude", "shoes_rating")
