package org.dancesonic.player.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.dancesonic.player.data.TrackDetail
import org.dancesonic.player.data.db.recordingKey
import org.dancesonic.player.playback.PlayerController
import org.dancesonic.player.playback.TempoEstimate

/** A track length as `m:ss`, or `h:mm:ss` from an hour. */
internal fun formatLength(seconds: Int): String {
    val hours = seconds / SECONDS_PER_HOUR
    val minutes = (seconds % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
    val rest = seconds % SECONDS_PER_MINUTE
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, rest)
    } else {
        "%d:%02d".format(minutes, rest)
    }
}

/** What saving or clearing a tapped tempo does. Null when the tap area must not be shown. */
internal data class TapBpmActions(
    val onSet: (TempoEstimate) -> Unit,
    val onClear: () -> Unit,
)

/**
 * The fixed facts of a track, at the top of its detail view: the cover, title, release and artist. When [tapBpm] is
 * given, the listener's tap tempo is added; it sits to the right of the cover when there is room, and follows the
 * cover on a narrow screen so it never squeezes the text. Only the expanded player should pass it: the Info dialog
 * can describe a track other than the one playing.
 */
@Composable
internal fun TrackHeader(
    detail: TrackDetail,
    libraryVm: LibraryViewModel,
    coverSize: Dp,
    tapBpm: TapBpmActions? = null,
) {
    val track = detail.track
    val bpmMessage by libraryVm.bpmMessage.collectAsStateWithLifecycle()
    // A result belongs to the track that was tapped, not to the next one opened in the same dialog.
    if (tapBpm != null) {
        LaunchedEffect(track.id) { libraryVm.clearBpmMessage() }
    }
    val tapArea =
        @Composable {
            tapBpm?.let { actions ->
                Spacer(Modifier.height(8.dp))
                TapBpmArea(
                    trackId = track.id,
                    savedBpm = detail.userBpm,
                    savedDeviation = detail.userBpmDeviation,
                    savedShape = detail.userBarShape,
                    onSet = actions.onSet,
                    onClear = actions.onClear,
                    message = bpmMessage,
                )
            }
        }
    val names =
        @Composable {
            Text(track.title, style = MaterialTheme.typography.titleMedium)
            detail.albumName?.let { Text("Release: $it", style = MaterialTheme.typography.bodyLarge) }
            Text("Artist: ${track.artistName}", style = MaterialTheme.typography.bodyLarge)
        }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= coverSize + TAP_AREA_MIN_WIDTH + HEADER_GAP) {
            Row {
                CoverImage(
                    url = libraryVm.coverUrl(track.albumId, COVER_PX_LARGE),
                    contentDescription = detail.albumName,
                    size = coverSize,
                )
                Spacer(Modifier.width(HEADER_GAP))
                Column(Modifier.weight(1f)) {
                    names()
                    tapArea()
                }
            }
        } else {
            Column {
                CoverImage(
                    url = libraryVm.coverUrl(track.albumId, COVER_PX_LARGE),
                    contentDescription = detail.albumName,
                    size = coverSize,
                )
                Column(Modifier.padding(top = 8.dp)) {
                    names()
                    tapArea()
                }
            }
        }
    }
}

/** The length and tempo of a track, the fixed facts under its header. */
@Composable
internal fun TrackFacts(detail: TrackDetail) {
    val track = detail.track
    val tempo =
        detail.bpm?.let { bpm ->
            if (detail.userBpm != null) "Tempo $bpm BPM (mine)" else "Tempo $bpm BPM"
        } ?: "Tempo unknown"
    Column(Modifier.fillMaxWidth()) {
        Text(
            track.durationSec?.let { "Length ${formatLength(it)}" } ?: "Length unknown",
            style = MaterialTheme.typography.bodyLarge,
        )
        Text(tempo, style = MaterialTheme.typography.bodyLarge)
    }
}

/** The editable entries of a track, or a note why it cannot be edited (no MusicBrainz ID and no resolved recording). */
@Composable
internal fun TrackEntries(
    detail: TrackDetail,
    libraryVm: LibraryViewModel,
) {
    val mbid = detail.track.recordingKey
    if (mbid == null) {
        Text("Cannot be edited: no MusicBrainz ID or DanceBrainz match", style = MaterialTheme.typography.bodyLarge)
    } else {
        TrackDetailEditor(mbid, libraryVm)
    }
}

/** The facts about a track, opened from its Info button. Play starts it, as tapping the row does. */
@Composable
internal fun TrackPreviewDialog(
    trackId: String,
    libraryVm: LibraryViewModel,
    onPlay: () -> Unit,
    onDismiss: () -> Unit,
) {
    val detail by produceState<TrackDetail?>(initialValue = null, trackId) {
        value = libraryVm.trackDetail(trackId)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val current = detail
                if (current == null) {
                    Text("Loading…")
                } else {
                    TrackHeader(detail = current, libraryVm = libraryVm, coverSize = PREVIEW_COVER)
                    TrackFacts(current)
                    TrackEntries(current, libraryVm)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onPlay()
                onDismiss()
            }) {
                Text("Play")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/** The view models of the contributor tap fields in the expanded player: rhythm (#174) and dance steps (#178). */
internal data class TapFieldViewModels(
    val rhythm: RhythmTapViewModel,
    val steps: StepTapViewModel,
)

/**
 * The header of the expanded player. The BPM tap area is shown only when [showTapBpm] is on (#173); hiding it keeps
 * a saved personal BPM.
 */
@Composable
internal fun NowPlayingHeader(
    detail: TrackDetail,
    libraryVm: LibraryViewModel,
    playbackVm: PlaybackSettingsViewModel,
    showTapBpm: Boolean,
) {
    TrackHeader(
        detail = detail,
        libraryVm = libraryVm,
        coverSize = SHEET_COVER,
        tapBpm =
            if (showTapBpm) {
                TapBpmActions(
                    onSet = { estimate ->
                        playbackVm.applyTappedBpm(estimate.bpm)
                        libraryVm.setPersonalBpm(detail.track.id, estimate)
                    },
                    onClear = { libraryVm.clearPersonalBpm(detail.track.id) },
                )
            } else {
                null
            },
    )
}

/**
 * The expanded player: the track now playing, opened from the player bar. Swipe down closes it; playback goes on.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NowPlayingSheet(
    libraryVm: LibraryViewModel,
    player: PlayerController,
    playbackVm: PlaybackSettingsViewModel,
    tapFields: TapFieldViewModels,
    onDismiss: () -> Unit,
) {
    val detail by libraryVm.nowPlaying.collectAsStateWithLifecycle()
    val playback by player.state.collectAsStateWithLifecycle()
    val settings by playbackVm.settings.collectAsStateWithLifecycle()
    val queue by player.queue.collectAsStateWithLifecycle()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.fillMaxHeight(),
    ) {
        // One scrolling list for the track and its queue, so a long queue does not nest a list in a scroll (#129).
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
            item(key = "now-playing") {
                Column {
                    val current = detail
                    if (current == null) {
                        Text("Nothing playing")
                    } else {
                        NowPlayingHeader(current, libraryVm, playbackVm, showTapBpm = settings.showTapBpm)
                        TrackFacts(current)
                        TrackEntries(current, libraryVm)
                        SeekBar(
                            playback = player.progress,
                            onSeek = player::seekTo,
                            waveform = libraryVm.nowPlayingWaveform,
                            preludeSeconds = libraryVm.nowPlayingPreludeSeconds,
                            preludeMessage = libraryVm.preludeMessage,
                            trackId = current.track.id,
                            onSetPrelude = libraryVm::setPrelude,
                            onClearPreludeMessage = libraryVm::clearPreludeMessage,
                        )
                        PreludeMarkButton(player, onSet = libraryVm::setPrelude)
                        TransportRow(player)
                        // The same tempo control as the player bar, so the tempo is at hand while the track is open.
                        TempoRow(playbackVm, playback.trackBpm)
                        val mbid = current.track.recordingKey
                        if (settings.showRhythmTaps && mbid != null) {
                            RhythmTapPanel(
                                mbid = mbid,
                                title = current.track.title,
                                playing = playback.isPlaying && playback.nowPlayingId == current.track.id,
                                positionNow = player::positionNowMs,
                                vm = tapFields.rhythm,
                            )
                        }
                        if (settings.showStepTaps && mbid != null) {
                            val progress by player.progress.collectAsStateWithLifecycle()
                            StepTapPanel(
                                tune = StepTune(mbid, current.track.title, progress.positionMs),
                                playing = playback.isPlaying && playback.nowPlayingId == current.track.id,
                                positionNow = player::positionNowMs,
                                vm = tapFields.steps,
                            )
                        }
                        // Chapters are made and edited less often than the track is played, so they come last.
                        mbid?.let { ChapterPanel(it, player, libraryVm) }
                    }
                    HorizontalDivider()
                }
            }
            playQueueItems(queue, onPlayAt = player::playAt)
        }
    }
}

/**
 * Sets the prelude to the position now playing: the time before the dance starts. It is off before the first second
 * and wherever DanceBrainz would refuse the prelude. The seek bar shades the prelude once it is saved.
 */
@Composable
internal fun PreludeMarkButton(
    player: PlayerController,
    onSet: (Int) -> Unit,
) {
    val progress by player.progress.collectAsStateWithLifecycle()
    val seconds = preludeSecondsAtPosition(progress.positionMs, progress.durationMs)
    TextButton(onClick = { seconds?.let(onSet) }, enabled = seconds != null) {
        Text(if (seconds != null) "Mark prelude here (${formatLength(seconds)})" else "Mark prelude here")
    }
}

private const val SECONDS_PER_MINUTE = 60
private val PREVIEW_COVER = 120.dp
private val SHEET_COVER = 220.dp
private val TAP_AREA_MIN_WIDTH = 140.dp
private val HEADER_GAP = 8.dp
private const val SECONDS_PER_HOUR = 3600
