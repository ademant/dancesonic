package org.dancesonic.player.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import org.dancesonic.player.analysis.PEAK_MAX
import org.dancesonic.player.playback.PlaybackProgress

/**
 * The position in the track now playing, with a slider to move it. The thumb follows playback; while it is dragged, it
 * stays where the finger is, and the seek happens when the finger lifts. Disabled while the length is unknown.
 *
 * When [waveform] has peaks, they are drawn behind the slider, and the part already played is coloured. The viewer's
 * prelude, when there is one, is shaded from the start to its mark; a double tap sets it to the position that was
 * tapped.
 */
@Composable
@Suppress("LongParameterList") // Playback, waveform and prelude each have their own state flow.
internal fun SeekBar(
    playback: StateFlow<PlaybackProgress>,
    onSeek: (Long) -> Unit,
    waveform: StateFlow<List<Int>?>,
    preludeSeconds: StateFlow<Int?>,
    preludeMessage: StateFlow<String?>,
    trackId: String?,
    onSetPrelude: (Int) -> Unit,
    onClearPreludeMessage: () -> Unit,
) {
    val progress by playback.collectAsStateWithLifecycle()
    val peaks by waveform.collectAsStateWithLifecycle()
    val prelude by preludeSeconds.collectAsStateWithLifecycle()
    val message by preludeMessage.collectAsStateWithLifecycle()
    var dragging by remember { mutableStateOf<Float?>(null) }
    val length = progress.durationMs
    val shownMs = dragging?.toLong() ?: progress.positionMs
    LaunchedEffect(trackId) { onClearPreludeMessage() }
    val colors =
        if (peaks == null) {
            SliderDefaults.colors()
        } else {
            // The waveform replaces the slider's own track, so the thumb is all that the slider draws.
            SliderDefaults.colors(activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent)
        }
    Column(Modifier.fillMaxWidth()) {
        BoxWithConstraints(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(SEEK_HEIGHT)
                    .semantics { contentDescription = "Playback waveform" }
                    .pointerInput(trackId, length) {
                        awaitPointerEventScope { observePreludeTaps(length, onSetPrelude) }
                    },
            contentAlignment = Alignment.Center,
        ) {
            peaks?.let { values ->
                val fraction = if (length > 0) shownMs.toFloat() / length.toFloat() else 0f
                WaveformBars(values, fraction, Modifier.matchParentSize())
            }
            Slider(
                value = dragging ?: progress.positionMs.toFloat(),
                onValueChange = { dragging = it },
                onValueChangeFinished = {
                    dragging?.let { onSeek(it.toLong()) }
                    dragging = null
                },
                valueRange = 0f..(if (length > 0) length.toFloat() else 1f),
                enabled = length > 0,
                colors = colors,
            )
            prelude
                ?.takeIf { it * MILLIS_PER_SECOND < length }
                ?.let { seconds ->
                    val fraction = seconds * MILLIS_PER_SECOND.toFloat() / length.toFloat()
                    // The prelude, from the start to the mark, is shaded so its length shows at a glance.
                    Box(
                        Modifier
                            .align(Alignment.CenterStart)
                            .width(maxWidth * fraction)
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.tertiary.copy(alpha = PRELUDE_SHADE_ALPHA))
                            .semantics { contentDescription = "Prelude section" },
                    )
                    Box(
                        Modifier
                            .align(Alignment.CenterStart)
                            .offset(x = maxWidth * fraction)
                            .width(PRELUDE_MARKER_WIDTH)
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.tertiary)
                            .semantics { contentDescription = "Prelude at ${formatLength(seconds)}" },
                    )
                }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatLength((shownMs / MILLIS_PER_SECOND).toInt()), style = MaterialTheme.typography.labelSmall)
            Text(
                if (length > 0) formatLength((length / MILLIS_PER_SECOND).toInt()) else "--:--",
                style = MaterialTheme.typography.labelSmall,
            )
        }
        message?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
        }
    }
}

/**
 * Watches for two taps close together in time and place, without consuming pointer events. The initial pass sees each
 * event before the slider, so seeking by dragging is unchanged.
 */
private suspend fun AwaitPointerEventScope.observePreludeTaps(
    lengthMs: Long,
    onSet: (Int) -> Unit,
) {
    val tracker = PreludeTapTracker()
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        tracker.update(event, size.width.toFloat(), lengthMs, onSet)
    }
}

/** The press in progress and the last tap, kept across pointer events in one waveform. */
private class PreludeTapTracker {
    private var pressedAt: Offset? = null
    private var moved = false
    private var lastTap: Pair<Long, Offset>? = null

    fun update(
        event: PointerEvent,
        width: Float,
        lengthMs: Long,
        onSet: (Int) -> Unit,
    ) {
        event.changes.forEach { change ->
            when {
                change.pressed && !change.previousPressed -> down(change.position)
                change.pressed && change.previousPressed -> move(change.position)
                !change.pressed && change.previousPressed -> up(change.position, width, lengthMs, onSet)
            }
        }
    }

    private fun down(position: Offset) {
        pressedAt = position
        moved = false
    }

    private fun move(position: Offset) {
        pressedAt?.let { start ->
            if ((position - start).getDistance() > TAP_SLOP_PX) moved = true
        }
    }

    private fun up(
        position: Offset,
        width: Float,
        lengthMs: Long,
        onSet: (Int) -> Unit,
    ) {
        if (!moved) {
            lastTap = rememberTap(lastTap, position, width, lengthMs, onSet)
        }
        pressedAt = null
        moved = false
    }
}

/** Returns the tap to compare with the next one, or null when [position] completed a double tap and set a prelude. */
private fun rememberTap(
    lastTap: Pair<Long, Offset>?,
    position: Offset,
    width: Float,
    lengthMs: Long,
    onSet: (Int) -> Unit,
): Pair<Long, Offset>? {
    val now = System.currentTimeMillis()
    val previous = lastTap
    return if (
        previous != null &&
        now - previous.first <= DOUBLE_TAP_TIMEOUT_MS &&
        (position - previous.second).getDistance() <= TAP_SLOP_PX
    ) {
        preludeSecondsAt(position.x, width, lengthMs)?.let(onSet)
        null
    } else {
        now to position
    }
}

/** One bar per peak, centred on the middle line. Bars before [fraction] of the track are drawn as played. */
@Composable
private fun WaveformBars(
    peaks: List<Int>,
    fraction: Float,
    modifier: Modifier,
) {
    val playedColor = MaterialTheme.colorScheme.primary
    val restColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = REST_ALPHA)
    Canvas(modifier) {
        if (peaks.isEmpty()) return@Canvas
        val slot = size.width / peaks.size
        val barWidth = slot * BAR_SHARE
        val middle = size.height / 2f
        peaks.forEachIndexed { index, peak ->
            val height = maxOf(MIN_BAR_PX, peak.toFloat() / PEAK_MAX * size.height)
            val played = (index + HALF_SLOT) / peaks.size <= fraction
            drawRect(
                color = if (played) playedColor else restColor,
                topLeft = Offset(index * slot + (slot - barWidth) / 2f, middle - height / 2f),
                size = Size(barWidth, height),
            )
        }
    }
}

private const val MILLIS_PER_SECOND = 1_000L
private const val BAR_SHARE = 0.6f
private const val REST_ALPHA = 0.38f
private const val MIN_BAR_PX = 2f
private const val HALF_SLOT = 0.5f
private val SEEK_HEIGHT = 40.dp
private val PRELUDE_MARKER_WIDTH = 2.dp
private const val PRELUDE_SHADE_ALPHA = 0.25f
private const val DOUBLE_TAP_TIMEOUT_MS = 400L
private const val TAP_SLOP_PX = 48f
