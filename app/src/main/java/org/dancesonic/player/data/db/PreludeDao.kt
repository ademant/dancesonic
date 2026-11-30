package org.dancesonic.player.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** The viewer's own DanceBrainz preludes, cached by recording MBID. */
@Dao
interface PreludeDao {
    /** The prelude of [mbid] in whole seconds, or null when the viewer has none. */
    @Query("SELECT seconds FROM prelude WHERE mbid = :mbid")
    fun observe(mbid: String): Flow<Int?>

    @Upsert
    suspend fun upsert(row: PreludeEntity)

    @Query("DELETE FROM prelude WHERE mbid = :mbid")
    suspend fun delete(mbid: String)

    @Query("DELETE FROM prelude")
    suspend fun deleteAll()
}
