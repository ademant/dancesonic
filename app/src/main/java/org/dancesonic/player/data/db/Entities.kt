package org.dancesonic.player.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import org.dancesonic.player.playback.BarShape

/** Catalog rows mirror the Subsonic server. `syncedAt` marks the last sync run that changed the row. */

@Entity(tableName = "artist")
data class ArtistEntity(
    @PrimaryKey val id: String,
    val name: String,
    val syncedAt: Long,
)

@Entity(
    tableName = "album",
    foreignKeys = [
        ForeignKey(
            entity = ArtistEntity::class,
            parentColumns = ["id"],
            childColumns = ["artistId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("artistId")],
)
data class AlbumEntity(
    @PrimaryKey val id: String,
    val artistId: String,
    val name: String,
    val year: Int?,
    val syncedAt: Long,
)

@Entity(
    tableName = "track",
    foreignKeys = [
        ForeignKey(
            entity = AlbumEntity::class,
            parentColumns = ["id"],
            childColumns = ["albumId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("albumId"), Index("mbid"), Index("recordingId")],
)
data class TrackEntity(
    @PrimaryKey val id: String,
    val albumId: String,
    val artistName: String,
    val title: String,
    val trackNumber: Int?,
    val durationSec: Int?,
    /** Recording MusicBrainz ID from the file's tags. Null when unknown; see [recordingKey]. */
    val mbid: String?,
    val syncedAt: Long,
    /** Tempo from the server's own library (folksonic). Null when the file has none; DanceBrainz is the fallback. */
    val bpm: Int? = null,
    /** Tempo tapped by the listener and saved to their account. Takes precedence over [bpm] for playback. */
    val userBpm: Int? = null,
    /**
     * Sample standard deviation, in BPM, of the taps that produced [userBpm]. Null for an older saved tempo whose
     * spread was not recorded, or after the account reports a tempo set on another device.
     */
    val userBpmDeviation: Double? = null,
    /**
     * The bar the listener tapped [userBpm] in (#170): beats per bar, the tapped beats (`1,3`), where the later tapped
     * beats fell as fractions of the bar (`0.62`), and their spreads. All four are set together, or all are null when
     * every beat was tapped. Read them through [userBarShape]. [userStepsPerBeat] is 2 when the tapped values are
     * half-beat steps (#172), and null for whole beats.
     */
    val userBeatsPerBar: Int? = null,
    val userTappedBeats: String? = null,
    val userBeatPositions: String? = null,
    val userBeatPositionDeviations: String? = null,
    val userStepsPerBeat: Int? = null,
    /** ReplayGain track gain in dB, from the server. Null when the file has none. */
    val trackGain: Double? = null,
    /** ReplayGain track peak, linear. Null when the file has none. */
    val trackPeak: Double? = null,
    /** Size of the audio file in bytes, from the server. Null when unknown; the cache then cannot tell a full file. */
    val sizeBytes: Long? = null,
    /**
     * The DanceBrainz recording a song without an [mbid] resolved to by its fingerprint (#188): an MBID, or a local id
     * (see [isLocalRecordingId]). Null while unresolved. Kept on the device: the server never reports it.
     */
    val recordingId: String? = null,
    /** SHA-256 of the fingerprint [recordingId] was resolved from, so a changed fingerprint is resolved again. */
    val recordingFingerprint: String? = null,
    /** When the fingerprint was last checked for [recordingId], in epoch milliseconds. Null when it is due now. */
    val recordingCheckedAt: Long? = null,
)

/**
 * The id DanceBrainz knows this track's recording by: the MBID from the file's tags, or else the id it resolved to
 * (#188). Null when the track has neither, and then nothing of it can be read from or sent to DanceBrainz.
 */
val TrackEntity.recordingKey: String?
    get() = mbid ?: recordingId

/**
 * True for a DanceBrainz local recording id: a version 8 UUID, which is never an MBID (MusicBrainz issues version 4).
 * Such an id must not be linked to musicbrainz.org.
 */
fun isLocalRecordingId(id: String): Boolean = id.length == UUID_LENGTH && id[UUID_VERSION_INDEX] == '8'

private const val UUID_LENGTH = 36
private const val UUID_VERSION_INDEX = 14

/** Tempos outside this range are not stored. DanceBrainz accepts exactly this range. */
internal val TEMPO_RANGE = MIN_TEMPO_BPM..MAX_TEMPO_BPM

private const val MIN_TEMPO_BPM = 1
private const val MAX_TEMPO_BPM = 400

/**
 * DanceBrainz enrichment, keyed by recording MBID. One row per dance tag a recording has. Two tags with the same name
 * in different branches of the tree, such as two dances' "ton simple", are two rows (#182).
 */
@Entity(
    tableName = "dance_metadata",
    primaryKeys = ["mbid", "danceType", "danceTagId"],
    // The Dance view filters and counts by dance type and by tag; the primary key starts with the MBID (#138).
    indices = [Index("danceType"), Index("danceTagId")],
)
data class DanceMetadataEntity(
    val mbid: String,
    val danceType: String,
    val fetchedAt: Long,
    /** The DanceBrainz tag id, or [UNKNOWN_DANCE_TAG] for a row stored before ids were kept, until the next lookup. */
    @ColumnInfo(defaultValue = "0") val danceTagId: Long = UNKNOWN_DANCE_TAG,
)

/** The [DanceMetadataEntity.danceTagId] of a dance whose tag id is not known yet. DanceBrainz ids start at 1. */
const val UNKNOWN_DANCE_TAG = 0L

/**
 * One value of the DanceBrainz dance tree, as the lookups have shown it (#182). [parentId] is null for a top dance.
 * Values are added as recordings are looked up; a value no track uses any longer is simply not shown.
 */
@Entity(tableName = "dance_tag", indices = [Index("parentId")])
data class DanceTagEntity(
    @PrimaryKey val id: Long,
    val name: String,
    val parentId: Long?,
)

/**
 * When each recording was last looked up in DanceBrainz, including lookups that found nothing. Tempo is not kept here:
 * folksonic is the only tempo source (see [TrackEntity.bpm]).
 */
@Entity(tableName = "dance_lookup")
data class DanceLookupEntity(
    @PrimaryKey val mbid: String,
    val checkedAt: Long,
    /** The version of the recording's chapters when last looked up; a chapter write sends it as `If-Match`. */
    val chaptersVersion: String? = null,
    /** The meter of the recording, such as `8/4`, and its sub-meter, such as `3+3+2`. Both null when none is set. */
    val meter: String? = null,
    val subMeter: String? = null,
    /** The revision of the recording's rhythm tap sessions when last looked up, null when unknown (#174). */
    val rhythmTapsVersion: String? = null,
)

/**
 * A chapter mark of a recording, from the last lookup or read. It runs from [startMs] to [endMs] (null when
 * DanceBrainz does not know the recording's length). The dance is the tag id and name, null when not set.
 */
@Entity(
    tableName = "chapter",
    primaryKeys = ["mbid", "startMs"],
    indices = [Index("mbid")],
)
data class ChapterEntity(
    val mbid: String,
    val startMs: Long,
    val endMs: Long?,
    val title: String?,
    val danceTagId: Long?,
    val danceName: String?,
)

/**
 * The DanceBrainz shoes ratings last read for a recording: the signed-in viewer's own value ([myShoes], null when
 * unrated or signed out) and the public median. [checkedAt] is when they were read.
 */
@Entity(tableName = "shoes_rating")
data class ShoesRatingEntity(
    @PrimaryKey val mbid: String,
    val myShoes: Int?,
    val median: Double?,
    val raters: Int,
    val checkedAt: Long,
)

/**
 * The viewer's own prelude last read from or written to DanceBrainz, in whole seconds from the start of the recording.
 * No row means the viewer has no prelude, so the waveform shows no marker.
 */
@Entity(tableName = "prelude")
data class PreludeEntity(
    @PrimaryKey val mbid: String,
    val seconds: Int,
    val checkedAt: Long,
)

/** The kinds of change in [EditEntity.kind]. */
object EditKind {
    /** A shoes rating set, or cleared when [EditEntity.value] is null. */
    const val SHOES = "shoes"

    /** A dance added to a recording, at [EditEntity.path] with [EditEntity.qualifier]. */
    const val DANCE_ADD = "dance_add"

    /** A dance removed from a recording, named [EditEntity.danceName]. */
    const val DANCE_REMOVE = "dance_remove"

    /** The meter set to [EditEntity.path], with [EditEntity.meterParent] above it when it is a sub-meter. */
    const val METER = "meter"

    /** A rhythm tap session to add, as the JSON in [EditEntity.payload] (#174). */
    const val RHYTHM_SESSION = "rhythm_session"

    /** A dance step tap session to add, as the JSON in [EditEntity.payload] (#178). */
    const val STEP_SESSION = "step_session"
}

/** The states in [EditEntity.status]. */
object EditStatus {
    /** Waiting to be sent. */
    const val QUEUED = "queued"

    /** Sent, and held for review by a moderated DanceBrainz server. Not sent again. */
    const val PENDING_REVIEW = "pending_review"

    /** The track changed on DanceBrainz since the phone showed it, so nothing was sent. Not sent again. */
    const val CONFLICT = "conflict"
}

/**
 * A change the phone has made to DanceBrainz, queued until it is sent. Only the fields of its [kind] are set.
 * A shoes change replaces an older queued shoes change of the same recording. [expectedDances] is the JSON list of
 * dance names the phone showed when a removal was queued; a send checks it against DanceBrainz first.
 * [lastError] is the message of the last failed send.
 */
@Entity(
    tableName = "edit_queue",
    indices = [Index("mbid")],
)
data class EditEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String,
    val mbid: String,
    val value: Int? = null,
    val danceName: String? = null,
    val path: String? = null,
    val qualifier: String? = null,
    val expectedDances: String? = null,
    /** For a meter change: the meter above a sub-meter, or null when [path] is the meter itself. */
    val meterParent: String? = null,
    val status: String = EditStatus.QUEUED,
    val queuedAt: Long,
    val lastError: String? = null,
    /** For a rhythm tap session: the JSON body to send (see `DanceBrainzRhythmClient.encodeSession`). */
    val payload: String? = null,
)

@Entity(tableName = "playlist")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
)

/** A track inside a course playlist, placed in a dance-type group (null = ungrouped). */
@Entity(
    tableName = "playlist_item",
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["id"],
            childColumns = ["playlistId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("playlistId")],
)
data class PlaylistItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    /** Not a foreign key: a track may disappear from the server, and the entry should survive. */
    val trackId: String,
    val danceType: String?,
    val position: Int,
)

/**
 * The waveform of a song for the seek bar: [peaks] is the comma-separated 0..255 values, [source] is `server`
 * (folksonic's stored analysis) or `local` (decoded from the audio cache), and [computedAt] is epoch milliseconds.
 * Keyed by the server's song id, so it survives a re-sync. No foreign key: a sync rewrites track rows, and a waveform
 * does not depend on the row.
 */
@Entity(tableName = "waveform")
data class WaveformEntity(
    @PrimaryKey val songId: String,
    val peaks: String,
    val source: String,
    val computedAt: Long,
)

/**
 * Where notes start in a song, from folksonic's analysis, for the time-stretch: [timesMs] and [strengths] are
 * comma-separated values at matching positions (see `Onsets`). Both empty means the server was asked at
 * [fetchedAt] (epoch milliseconds) and had none. Keyed by the server's song id like [WaveformEntity], with no
 * foreign key for the same reason.
 */
@Entity(tableName = "onsets")
data class OnsetsEntity(
    @PrimaryKey val songId: String,
    val timesMs: String,
    val strengths: String,
    val fetchedAt: Long,
)

/** Where the listener's tapped beats fell in the bar, or null when none is stored or the stored values are invalid. */
fun TrackEntity.userBarShape(): BarShape? =
    BarShape.decode(userBeatsPerBar, userTappedBeats, userBeatPositions, userBeatPositionDeviations, userStepsPerBeat)

/** This row with [shape] as its bar shape, or with none when [shape] is null. */
fun TrackEntity.withUserBarShape(shape: BarShape?): TrackEntity =
    copy(
        userBeatsPerBar = shape?.pattern?.beatsPerBar,
        userTappedBeats = shape?.tappedText(),
        userBeatPositions = shape?.positionsText(),
        userBeatPositionDeviations = shape?.positionDeviationsText(),
        userStepsPerBeat = shape?.stepsPerBeatOrNull(),
    )
