package org.dancesonic.player.ui

import org.dancesonic.player.data.ShoesView
import org.dancesonic.player.data.db.TrackWithTempo
import org.dancesonic.player.data.db.recordingKey
import kotlin.random.Random

/**
 * How the tracks of a dance are ordered on the Dance tab. [ARTIST_TITLE] is the order the library gives: artist, then
 * title. [RANDOM] shuffles them. BPM orders use the tempo shown in the row: the listener's own value when there is one,
 * otherwise the value from folksonic. [SHOES] puts the highest rating first, using the listener's own rating when
 * there is one and the DanceBrainz median otherwise.
 */
internal enum class TrackSort(
    val label: String,
) {
    ARTIST_TITLE("Artist"),
    LENGTH_ASC("Length asc"),
    LENGTH_DESC("Length desc"),
    BPM_ASC("BPM asc"),
    BPM_DESC("BPM desc"),
    SHOES("Shoes"),
    RANDOM("Randomize"),
}

/**
 * The tracks in [sort] order. Tracks with no known value for the sort key come last in every order, and tracks with
 * the same value keep the order they came in. [TrackSort.RANDOM] shuffles with [seed], so the same seed gives the same
 * order: the list keeps its order while it is shown, and a new seed gives a new one.
 */
internal fun sortTracks(
    tracks: List<TrackWithTempo>,
    sort: TrackSort,
    seed: Long = 0L,
    shoes: Map<String, ShoesView> = emptyMap(),
): List<TrackWithTempo> =
    when (sort) {
        TrackSort.ARTIST_TITLE -> tracks
        TrackSort.LENGTH_ASC ->
            tracks.sortedWith(
                compareBy<TrackWithTempo> { it.track.durationSec == null }.thenBy { it.track.durationSec },
            )
        TrackSort.LENGTH_DESC ->
            tracks.sortedWith(
                compareBy<TrackWithTempo> { it.track.durationSec == null }.thenByDescending { it.track.durationSec },
            )
        TrackSort.BPM_ASC ->
            tracks.sortedWith(
                compareBy<TrackWithTempo> { it.tempoBpm == null }.thenBy { it.tempoBpm },
            )
        TrackSort.BPM_DESC ->
            tracks.sortedWith(
                compareBy<TrackWithTempo> { it.tempoBpm == null }.thenByDescending { it.tempoBpm },
            )
        TrackSort.SHOES ->
            tracks.sortedWith(
                compareBy<TrackWithTempo> { shoesKey(it, shoes) == null }.thenByDescending { shoesKey(it, shoes) },
            )
        TrackSort.RANDOM -> tracks.shuffled(Random(seed))
    }

/** The shoes value to sort by: the listener's own rating, or the public median when they have none. */
private fun shoesKey(
    row: TrackWithTempo,
    shoes: Map<String, ShoesView>,
): Double? {
    val mbid = row.track.recordingKey ?: return null
    val view = shoes[mbid] ?: return null
    return view.mine?.toDouble() ?: view.median
}
