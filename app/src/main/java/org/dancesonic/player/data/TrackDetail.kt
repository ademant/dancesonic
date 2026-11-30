package org.dancesonic.player.data

import org.dancesonic.player.data.db.TrackEntity
import org.dancesonic.player.playback.BarShape

/**
 * What the app shows about one track: the stored track, its album name, the tempo to use (the listener's own value
 * when there is one, otherwise folksonic's), and its dance types. Read from the local database only.
 */
data class TrackDetail(
    val track: TrackEntity,
    val albumName: String?,
    /** Effective tempo: [userBpm] when set, otherwise the track's library tempo. */
    val bpm: Int?,
    val danceTypes: List<String>,
    /** The listener's own tempo for this track, saved to their account. Null when they have not set one. */
    val userBpm: Int? = null,
    /** Sample standard deviation of the taps behind [userBpm], in BPM. Null when it was not recorded. */
    val userBpmDeviation: Double? = null,
    /** Where the tapped beats behind [userBpm] fell in the bar. Null when every beat was tapped. */
    val userBarShape: BarShape? = null,
)
