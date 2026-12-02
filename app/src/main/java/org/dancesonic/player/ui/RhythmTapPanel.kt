package org.dancesonic.player.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import org.dancesonic.player.dance.RhythmNotation
import org.dancesonic.player.dance.RhythmPattern
import org.dancesonic.player.dance.RhythmTapKind
import org.dancesonic.player.dance.TapOutcome
import org.dancesonic.player.data.RhythmSupport
import org.dancesonic.player.data.db.RhythmSessionEntity
import java.text.DateFormat
import java.util.Date

/** The tap target's description, read by TalkBack and used by the UI tests to find it. */
internal const val RHYTHM_TAP_DESCRIPTION = "Tap the rhythm of this tune. Hold for a long tap."

private const val MESSAGE_SHOWN_MS = 6_000L
private val TAP_TARGET_HEIGHT = 96.dp

/**
 * The rhythm tap field of the player (#174): choose a pattern, tap along the tune (hold for a long tap), and save the
 * run to DanceBrainz. Choosing another pattern while tapping starts a new part, for a tune that changes its rhythm.
 * [positionNow] reads the player's position at the moment of a press.
 */
@Composable
internal fun RhythmTapPanel(
    mbid: String,
    title: String,
    playing: Boolean,
    positionNow: () -> Long?,
    vm: RhythmTapViewModel,
) {
    val signedIn by vm.signedIn.collectAsStateWithLifecycle()
    val support by vm.support.collectAsStateWithLifecycle()
    val rows by vm.patterns.collectAsStateWithLifecycle()
    val sessions by remember(mbid) { vm.sessions(mbid) }.collectAsStateWithLifecycle(emptyList())
    val selected by vm.selected.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val patterns = remember(rows, sessions) { pickerOrder(rows, sessions) }

    LaunchedEffect(mbid) { vm.open(mbid) }
    LaunchedEffect(mbid, playing) { vm.playbackChanged(mbid, playing) }
    LaunchedEffect(patterns, selected) {
        if (selected == null) patterns.firstOrNull()?.let { vm.select(it, mbid, positionMs = null) }
    }
    message?.let {
        LaunchedEffect(it) {
            delay(MESSAGE_SHOWN_MS)
            vm.clearMessage()
        }
    }

    Column(Modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Rhythm", style = MaterialTheme.typography.titleSmall)
        val blocked =
            when {
                !signedIn -> "Sign in to DanceBrainz under Config to tap a tune's rhythm."
                support == RhythmSupport.Unsupported -> "This DanceBrainz server does not take rhythm taps."
                else -> null
            }
        if (blocked != null) {
            Text(blocked, style = MaterialTheme.typography.bodySmall)
        } else {
            RhythmTapControls(RhythmTune(mbid, title), playing, positionNow, patterns, vm)
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        SessionList(
            sessions = sessions,
            names = rows.associate { it.tagId to it.name },
            canDelete = signedIn,
            onDelete = { vm.delete(mbid, it) },
        )
    }
}

/** The tune the rhythm field is for: its recording MBID and the title shown for unsaved taps. */
private data class RhythmTune(
    val mbid: String,
    val title: String,
)

/** The picker, the pattern's taps, the tap target and the run's status, once tapping is possible. */
@Composable
private fun RhythmTapControls(
    tune: RhythmTune,
    playing: Boolean,
    positionNow: () -> Long?,
    patterns: List<RhythmPattern>,
    vm: RhythmTapViewModel,
) {
    val mbid = tune.mbid
    val selected by vm.selected.collectAsStateWithLifecycle()
    val runState by vm.run.collectAsStateWithLifecycle()
    val other = runState?.takeIf { it.mbid != mbid && it.run.tapCount > 0 }
    if (other != null) {
        Text(
            "${other.run.tapCount} unsaved taps for ${other.title}.",
            style = MaterialTheme.typography.bodySmall,
        )
        SaveRow(onSave = vm::save, onDiscard = vm::discard)
    }
    val own = runState?.takeIf { it.mbid == mbid }
    val pattern = own?.run?.current?.pattern ?: selected
    PatternPicker(
        patterns = patterns,
        selected = pattern,
        onSelect = { vm.select(it, mbid, positionNow()) },
        onAdd = { vm.addPattern(mbid, it) },
    )
    if (patterns.isEmpty()) {
        Text(
            "No rhythm patterns loaded yet. Connect to DanceBrainz, or add one such as m123.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
    if (pattern != null) {
        PatternTokens(pattern, next = own?.run?.current?.expectedIndex ?: 0)
        RhythmTapTarget(
            enabled = playing,
            positionNow = positionNow,
            onTap = { atMs, holdMs -> vm.tap(mbid, tune.title, atMs, holdMs) },
        )
    }
    own?.let { RunStatus(it) }
    if (own != null && own.run.tapCount > 0) SaveRow(onSave = vm::save, onDiscard = vm::discard)
}

/** The chosen pattern, and a menu of the others plus "New pattern". */
@Composable
private fun PatternPicker(
    patterns: List<RhythmPattern>,
    selected: RhythmPattern?,
    onSelect: (RhythmPattern) -> Unit,
    onAdd: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box {
            OutlinedButton(onClick = { open = true }) { Text(selected?.name ?: "Choose a pattern") }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                patterns.forEach { pattern ->
                    DropdownMenuItem(
                        text = { Text(pattern.name) },
                        onClick = {
                            open = false
                            onSelect(pattern)
                        },
                    )
                }
                DropdownMenuItem(
                    text = { Text("New pattern…") },
                    onClick = {
                        open = false
                        adding = true
                    },
                )
            }
        }
        Text(
            "Choosing another pattern while tapping starts a new part.",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
        )
    }
    if (adding) {
        NewPatternDialog(
            onAdd = {
                adding = false
                onAdd(it)
            },
            onDismiss = { adding = false },
        )
    }
}

/** Asks for a new pattern's notation and checks it while it is typed. */
@Composable
private fun NewPatternDialog(
    onAdd: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by rememberSaveable { mutableStateOf("") }
    val tokens = RhythmNotation.parse(text.trim())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New rhythm pattern") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    label = { Text("Pattern, such as mm123123") },
                )
                Text(
                    if (tokens != null) {
                        tokens.joinToString(" ") { if (it.kind == RhythmTapKind.Long) "long" else "short" }
                    } else {
                        "Digits are beats, et is an offbeat after a beat, m is a long tap, - separates groups."
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onAdd(text.trim()) }, enabled = tokens != null) { Text("Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** The pattern's taps as labels, the one expected next in bold and underlined by color. Long taps show as `m`. */
@Composable
private fun PatternTokens(
    pattern: RhythmPattern,
    next: Int,
) {
    val labels =
        RhythmNotation.parse(pattern.name)?.takeIf { it.size == pattern.taps.size }?.map { it.label }
            ?: pattern.taps.map { if (it == RhythmTapKind.Long) "m" else "•" }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        labels.forEachIndexed { index, label ->
            val expected = index == next
            Text(
                label,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (expected) FontWeight.Bold else FontWeight.Normal,
                color = if (expected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** What a tap target says: while tapping is possible ([active]), while it is not ([idle]), and to TalkBack. */
internal data class TapTargetLabels(
    val active: String,
    val idle: String,
    val description: String,
)

private val RHYTHM_TARGET_LABELS =
    TapTargetLabels(
        active = "Tap the rhythm · hold for m",
        idle = "Play the tune to tap its rhythm",
        description = RHYTHM_TAP_DESCRIPTION,
    )

/**
 * The large press target, shared by the rhythm and dance step fields. A press reads the position when the finger
 * goes down and reports how long it stayed down when it comes up; a press the sheet takes over for scrolling is
 * dropped.
 */
@Composable
internal fun RhythmTapTarget(
    enabled: Boolean,
    positionNow: () -> Long?,
    onTap: (atMs: Long, holdMs: Long) -> Unit,
    labels: TapTargetLabels = RHYTHM_TARGET_LABELS,
) {
    val currentOnTap by rememberUpdatedState(onTap)
    val currentPosition by rememberUpdatedState(positionNow)
    val currentEnabled by rememberUpdatedState(enabled)
    var pressed by remember { mutableStateOf(false) }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color =
            when {
                !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = DISABLED_ALPHA)
                pressed -> MaterialTheme.colorScheme.primaryContainer
                else -> MaterialTheme.colorScheme.surfaceVariant
            },
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = TAP_TARGET_HEIGHT)
                .semantics { contentDescription = labels.description }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val atMs = if (currentEnabled) currentPosition() else null
                        pressed = true
                        val up = waitForUpOrCancellation()
                        pressed = false
                        if (up != null && atMs != null) currentOnTap(atMs, up.uptimeMillis - down.uptimeMillis)
                    }
                },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                if (enabled) labels.active else labels.idle,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

private const val DISABLED_ALPHA = 0.5f

/** How many taps and parts the run has, how many did not match, and what happened to the last tap. */
@Composable
private fun RunStatus(state: RhythmRunState) {
    val run = state.run
    val mismatches = run.segments.sumOf { it.mismatches }
    val parts = if (run.segments.size == 1) "1 part" else "${run.segments.size} parts"
    val line =
        buildString {
            append("${run.tapCount} taps, $parts")
            if (mismatches > 0) append(", $mismatches not as the pattern expects")
        }
    Text(line, style = MaterialTheme.typography.bodySmall)
    val note =
        when (state.lastOutcome) {
            TapOutcome.Mismatched -> "That tap was ${if (lastWasLong(
                    state,
                )
            ) {
                "long"
            } else {
                "short"
            }}; the pattern expects the other."
            TapOutcome.Ended -> "This run has ended (paused, moved or the next track). Save or discard it."
            TapOutcome.Full -> "This run holds as many taps as DanceBrainz takes. Save it."
            TapOutcome.Matched, null ->
                if (run.ended &&
                    run.tapCount > 0
                ) {
                    "This run has ended. Save or discard it."
                } else {
                    null
                }
        }
    note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
}

private fun lastWasLong(state: RhythmRunState): Boolean =
    state.run.segments
        .lastOrNull { it.taps.isNotEmpty() }
        ?.taps
        ?.last()
        ?.long == true

@Composable
private fun SaveRow(
    onSave: () -> Unit,
    onDiscard: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onSave) { Text("Save") }
        TextButton(onClick = onDiscard) { Text("Discard") }
    }
}

/** The tune's sessions on DanceBrainz: a count, and the account's own ones with their patterns and a delete. */
@Composable
private fun SessionList(
    sessions: List<RhythmSessionEntity>,
    names: Map<Long, String>,
    canDelete: Boolean,
    onDelete: (String) -> Unit,
) {
    if (sessions.isEmpty()) return
    val mine = sessions.filter { it.mine }
    Text(
        "On DanceBrainz: ${sessions.size} tapped ${if (sessions.size == 1) "run" else "runs"}, ${mine.size} yours.",
        style = MaterialTheme.typography.bodySmall,
    )
    var confirm by remember { mutableStateOf<RhythmSessionEntity?>(null) }
    mine.forEach { session ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(sessionLine(session, names), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            if (canDelete) TextButton(onClick = { confirm = session }) { Text("Delete") }
        }
    }
    confirm?.let { session ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Delete this run?") },
            text = { Text(sessionLine(session, names)) },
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

/** A session as one line: its patterns in order, its taps and when it was made. */
internal fun sessionLine(
    session: RhythmSessionEntity,
    names: Map<Long, String>,
): String {
    val patterns =
        session.tagIds
            .split(",")
            .mapNotNull { it.toLongOrNull() }
            .map { names[it] ?: "#$it" }
            .fold(emptyList<String>()) { acc, name -> if (acc.lastOrNull() == name) acc else acc + name }
            .joinToString(" → ")
    val date = session.createdAt?.let { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it)) }
    return listOfNotNull(patterns, "${session.tapCount} taps", date).joinToString(" · ")
}
