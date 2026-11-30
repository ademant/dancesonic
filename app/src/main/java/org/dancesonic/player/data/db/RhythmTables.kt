package org.dancesonic.player.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * A rhythm pattern of the DanceBrainz server, kept so a tune can be tapped without a connection (#174). [taps] holds
 * one letter per tap, `L` for long and `S` for short, as the server derived them. [lastUsedAt] is when this phone last
 * saved a session with the pattern (epoch milliseconds), null when never; the picker lists recent ones first.
 */
@Entity(tableName = "rhythm_pattern")
data class RhythmPatternEntity(
    @PrimaryKey val tagId: Long,
    val name: String,
    val taps: String,
    val lastUsedAt: Long? = null,
)

/**
 * The tap session list of one recording as last read from DanceBrainz. [version] is the server's revision, compared
 * with the lookup's `rhythm_taps_version` to tell whether the list is stale; [etag] is sent as `If-None-Match`.
 */
@Entity(tableName = "rhythm_session_list")
data class RhythmSessionListEntity(
    @PrimaryKey val mbid: String,
    val version: String?,
    val etag: String?,
    val fetchedAt: Long,
)

/**
 * A summary of one tap session on DanceBrainz, for the list in the player. [tagIds] are the patterns of its segments,
 * comma-separated in order; [mine] is true for the signed-in account's own sessions. [createdAt] is epoch
 * milliseconds, null when the server's time could not be read.
 */
@Entity(
    tableName = "rhythm_session",
    foreignKeys = [
        ForeignKey(
            entity = RhythmSessionListEntity::class,
            parentColumns = ["mbid"],
            childColumns = ["mbid"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("mbid")],
)
data class RhythmSessionEntity(
    @PrimaryKey val id: String,
    val mbid: String,
    val mine: Boolean,
    val createdAt: Long?,
    val tagIds: String,
    val tapCount: Int,
)

@Dao
interface RhythmPatternDao {
    @Query("SELECT * FROM rhythm_pattern ORDER BY name")
    fun observeAll(): Flow<List<RhythmPatternEntity>>

    @Query("SELECT * FROM rhythm_pattern ORDER BY name")
    suspend fun all(): List<RhythmPatternEntity>

    @Insert
    suspend fun insertAll(patterns: List<RhythmPatternEntity>)

    @Query("DELETE FROM rhythm_pattern")
    suspend fun deleteAll()

    /** Replaces the stored patterns with [patterns], keeping when each pattern that is still there was last used. */
    @Transaction
    suspend fun replaceAll(patterns: List<RhythmPatternEntity>) {
        val used = all().associate { it.tagId to it.lastUsedAt }
        deleteAll()
        insertAll(patterns.map { it.copy(lastUsedAt = used[it.tagId]) })
    }

    @Query("UPDATE rhythm_pattern SET lastUsedAt = :at WHERE tagId IN (:tagIds)")
    suspend fun markUsed(
        tagIds: List<Long>,
        at: Long,
    )
}

@Dao
interface RhythmSessionDao {
    @Query("SELECT * FROM rhythm_session WHERE mbid = :mbid ORDER BY createdAt DESC, id")
    fun observeFor(mbid: String): Flow<List<RhythmSessionEntity>>

    @Query("SELECT * FROM rhythm_session_list WHERE mbid = :mbid")
    suspend fun listFor(mbid: String): RhythmSessionListEntity?

    @Upsert
    suspend fun upsertList(list: RhythmSessionListEntity)

    @Insert
    suspend fun insertSessions(sessions: List<RhythmSessionEntity>)

    @Query("DELETE FROM rhythm_session WHERE mbid = :mbid")
    suspend fun deleteSessionsFor(mbid: String)

    /** Stores [list] and replaces the sessions of its recording with [sessions]. */
    @Transaction
    suspend fun replace(
        list: RhythmSessionListEntity,
        sessions: List<RhythmSessionEntity>,
    ) {
        upsertList(list)
        deleteSessionsFor(list.mbid)
        insertSessions(sessions)
    }

    /** Marks the list of [mbid] as stale, so the next read fetches it whatever its version. */
    @Query("UPDATE rhythm_session_list SET version = NULL, etag = NULL WHERE mbid = :mbid")
    suspend fun invalidate(mbid: String)

    /** Forgets every list and session; their `mine` marks belong to the account that read them. */
    @Query("DELETE FROM rhythm_session_list")
    suspend fun deleteAll()
}
