package org.dancesonic.player.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import org.dancesonic.player.dance.StepLabels
import org.dancesonic.player.dance.StepSessionSummary
import org.dancesonic.player.dance.StepTapOutcome
import org.dancesonic.player.data.StepSupport
import java.text.DateFormat
import java.util.Date

/** The step tap target's description, read by TalkBack and used by the UI tests to find it. */
internal const val STEP_TAP_DESCRIPTION = "Tap each dance step of this tune."

private const val STEP_MESSAGE_SHOWN_MS = 6_000L

private val STEP_TARGET_LABELS =
    TapTargetLabels(
        active = "Tap each step",
        idle = "Play the tune to tap its dance steps",
        description = STEP_TAP_DESCRIPTION,
    )

/** The tune the step field is for: its recording MBID, the title shown for unsaved taps, and the playing position. */
internal data class StepTune(
    val mbid: String,
    val title: String,
    val positionMs: Long,
)

/**
 * The dance step tap field of the player (#178): tap each step while the tune plays, then save the run to DanceBrainz
 * for research. There is one kind of tap. The dance of each tap comes from the chapter it falls in, so the field
 * shows the dance at the playing position. [positionNow] reads the player's position at the moment of a press.
 */
@Composable
internal fun StepTapPanel(
    tune: StepTune,
    playing: Boolean,
    positionNow: () -> Long?,
    vm: StepTapViewModel,
) {
    val mbid = tune.mbid
    val signedIn by vm.signedIn.collectAsStateWithLifecycle()
    val support by vm.support.collectAsStateWithLifecycle()
    val sessions by remember(mbid) { vm.sessions(mbid) }.collectAsStateWithLifecycle(emptyList())
    val labels by remember(mbid) { vm.labels(mbid) }
        .collectAsStateWithLifecycle(StepLabels(emptyList(), emptyList()))
    val message by vm.message.collectAsStateWithLifecycle()

    LaunchedEffect(mbid, signedIn) { vm.open(mbid) }
    LaunchedEffect(mbid, playing) { vm.playbackChanged(mbid, playing) }
    message?.let {
        LaunchedEffect(it) {
            delay(STEP_MESSAGE_SHOWN_MS)
            vm.clearMessage()
        }
    }

    Column(Modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Dance steps", style = MaterialTheme.typography.titleSmall)
        val blocked =
            when {
                !signedIn -> "Sign in to DanceBrainz under Config to tap dance steps."
                support == StepSupport.Unsupported -> "This DanceBrainz server does not take dance step taps."
                else -> null
            }
        if (blocked != null) {
            Text(blocked, style = MaterialTheme.typography.bodySmall)
        } else {
            val dance = StepDance(labels.danceAt(tune.positionMs), labels.waitingForDances)
            StepTapControls(tune, dance, playing, positionNow, vm)
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        StepSessionList(sessions, onDelete = { vm.delete(mbid, it) })
    }
}

/** The dance at the playing position, the tap target, and the run's status, once tapping is possible. */
@Composable
private fun StepTapControls(
    tune: StepTune,
    dance: StepDance,
    playing: Boolean,
    positionNow: () -> Long?,
    vm: StepTapViewModel,
) {
    val runState by vm.run.collectAsStateWithLifecycle()
    val other = runState?.takeIf { it.mbid != tune.mbid && it.run.taps.isNotEmpty() }
    if (other != null) {
        Text("${other.run.taps.size} unsaved step taps for ${other.title}.", style = MaterialTheme.typography.bodySmall)
        StepSaveRow(onSave = vm::save, onDiscard = vm::discard)
    }
    StepDanceLine(dance.name, dance.waiting)
    StepTapTarget(
        enabled = playing,
        positionNow = positionNow,
        onTap = { atMs, holdMs -> vm.tap(tune.mbid, tune.title, atMs, holdMs) },
    )
    val own = runState?.takeIf { it.mbid == tune.mbid } ?: return
    val count = own.run.taps.size
    Text("$count ${if (count == 1) "tap" else "taps"}", style = MaterialTheme.typography.bodySmall)
    val note =
        when {
            own.lastOutcome == StepTapOutcome.Full -> "This run holds as many taps as DanceBrainz takes. Save it."
            own.run.ended && count > 0 -> "This run has ended (paused, moved or the next track). Save or discard it."
            else -> null
        }
    note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    if (count > 0) StepSaveRow(onSave = vm::save, onDiscard = vm::discard)
}

/** The dance at the playing position, or null; [waiting] is true while the track's dance tags are not read. */
internal data class StepDance(
    val name: String?,
    val waiting: Boolean,
)

/** The dance at the playing position, or a warning that taps here have no dance and are not sent. */
@Composable
internal fun StepDanceLine(
    dance: String?,
    waiting: Boolean = false,
) {
    val text =
        when {
            dance != null -> "Dance here: $dance"
            waiting -> DANCE_NOT_READ_YET
            else -> NO_DANCE_HERE
        }
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = if (dance == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
    )
}

/** The press target of the step field: the rhythm field's target with its own words. */
@Composable
internal fun StepTapTarget(
    enabled: Boolean,
    positionNow: () -> Long?,
    onTap: (atMs: Long, holdMs: Long) -> Unit,
) = RhythmTapTarget(enabled, positionNow, onTap, STEP_TARGET_LABELS)

@Composable
private fun StepSaveRow(
    onSave: () -> Unit,
    onDiscard: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onSave) { Text("Save") }
        TextButton(onClick = onDiscard) { Text("Discard") }
    }
}

/** The account's own step sessions of this tune, each with a delete. Nobody else can see them. */
@Composable
private fun StepSessionList(
    sessions: List<StepSessionSummary>,
    onDelete: (String) -> Unit,
) {
    if (sessions.isEmpty()) return
    Text(
        "Your sessions on DanceBrainz (private): ${sessions.size}",
        style = MaterialTheme.typography.bodySmall,
    )
    var confirm by remember { mutableStateOf<StepSessionSummary?>(null) }
    sessions.forEach { session ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stepSessionLine(session), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { confirm = session }) { Text("Delete") }
        }
    }
    confirm?.let { session ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Delete this session?") },
            text = { Text(stepSessionLine(session)) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    onDelete(session.id)
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Keep") } },
        )
    }
}

/** A session as one line: its dances in order without repeats, its taps and when it was made. */
internal fun stepSessionLine(session: StepSessionSummary): String {
    val dances =
        session.danceNames
            .fold(emptyList<String>()) { acc, name -> if (acc.lastOrNull() == name) acc else acc + name }
            .joinToString(" → ")
            .ifEmpty { null }
    val date = session.createdAtMs?.let { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it)) }
    return listOfNotNull(dances, "${session.tapCount} taps", date).joinToString(" · ")
}

internal const val DANCE_NOT_READ_YET =
    "This track's dance has not been read from DanceBrainz yet. Tap on; Save reads it again."

internal const val NO_DANCE_HERE =
    "No dance is known for this part. Mark a chapter and set its dance above; taps here are not sent."
