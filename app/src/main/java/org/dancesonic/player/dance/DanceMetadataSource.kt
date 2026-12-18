package org.dancesonic.player.dance

/** What DanceBrainz says about one recording. Tempo is not taken from DanceBrainz: folksonic measures it. */
data class RecordingDance(
    /** Names of the recording's dance tags. Empty when the recording has none. */
    val danceTypes: List<String>,
    /** The recording's dance tags with their place in the dance tree (#182). A tag sent without an id is left out. */
    val dances: List<DancePath> = emptyList(),
    /** The recording's chapter marks, in order. Empty when it has none. */
    val chapters: List<DanceChapter> = emptyList(),
    /** The meter tag's name, such as `8/4`, or null when the recording has none. */
    val meter: String? = null,
    /** The sub-meter under [meter], such as `3+3+2`, or null when none is set. */
    val subMeter: String? = null,
    /** Version of the chapters; a chapter write sends it back as `If-Match`. Null when the server has no chapters. */
    val chaptersVersion: String? = null,
    /** Revision of the recording's rhythm tap sessions; when it changes, the session list is read again (#174). */
    val rhythmTapsVersion: String? = null,
)

/** One value of the DanceBrainz dance tree: its tag id and its name. */
data class DancePathItem(
    val id: Long,
    val name: String,
)

/**
 * A dance tag and where it sits in the tree: [items] runs from the top value down to the tag itself, so a part such as
 * `Gavotte / Gavotte des Montagnes / ton simple` has three items and a top dance has one.
 */
data class DancePath(
    val items: List<DancePathItem>,
) {
    init {
        require(items.isNotEmpty()) { "A dance path holds at least the dance itself" }
    }

    /** The dance itself. */
    val tag: DancePathItem get() = items.last()
}

/**
 * One chapter mark of a recording: a part of the track that starts at [startMs]. It ends at the next chapter's
 * start, or at [endMs] for the last one (null when the recording's length is not known). [title] and the dance
 * are null until someone sets them.
 */
data class DanceChapter(
    val startMs: Long,
    val endMs: Long?,
    val title: String?,
    val danceTagId: Long?,
    val danceName: String?,
)

/**
 * Source of DanceBrainz metadata for recording MusicBrainz IDs.
 *
 * Implementations throw on transport errors, so the caller can count the failure and keep the cached
 * values. A recording the source did not answer for is absent from the result; it is not an error.
 */
interface DanceMetadataSource {
    /**
     * Identifies where the lookups come from. When it changes, the stored lookups are dropped, so data from
     * another server, or from the placeholder source, is not kept.
     */
    val sourceKey: String
        get() = NO_SOURCE_KEY

    /** Looks up [mbids] in one request. The caller keeps each request within [MAX_BATCH_SIZE]. */
    suspend fun lookup(mbids: List<String>): Map<String, RecordingDance>

    companion object {
        /** Largest number of recordings one lookup request may carry (the DanceBrainz batch limit). */
        const val MAX_BATCH_SIZE = 500

        const val NO_SOURCE_KEY = "none"
    }
}

/**
 * Used when no DanceBrainz server is configured. Nothing is answered, so the Dance view stays empty and the
 * Library keeps working.
 */
object NoDanceMetadataSource : DanceMetadataSource {
    override suspend fun lookup(mbids: List<String>): Map<String, RecordingDance> = emptyMap()
}
