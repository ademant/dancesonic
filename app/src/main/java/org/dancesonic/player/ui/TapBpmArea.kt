package org.dancesonic.player.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.dancesonic.player.playback.BarShape
import org.dancesonic.player.playback.TapPattern
import org.dancesonic.player.playback.TapTempoEstimator
import org.dancesonic.player.playback.TempoEstimate
import java.util.Locale

private const val TAP_DESCRIPTION = "Tap the beat to guess this track's tempo"
private const val RESET_GRACE_MS = 100L

/** The spread of the taps next to a BPM, in BPM units. US formatting keeps the decimal point stable. */
private fun deviationText(deviation: Double): String = "±${String.format(Locale.US, "%.1f", deviation)} BPM"

/** A fraction of the bar, as it is shown: two decimals, US formatting. */
private fun fraction(value: Double): String = String.format(Locale.US, "%.2f", value)

/** How a pattern is named in the chooser: "Every beat", "Beats 1 and 3 in 3/4" or "Beat 1 in 3/4". */
internal fun patternLabel(pattern: TapPattern): String =
    when {
        pattern == TapPattern.EVERY_BEAT -> "Every beat"
        pattern.tapsPerBar == 1 -> "Beat 1 in ${pattern.beatsPerBar}/4"
        else -> {
            val beats = pattern.tapped
            "Beats ${beats.dropLast(1).joinToString(", ")} and ${beats.last()} in ${pattern.beatsPerBar}/4"
        }
    }

/**
 * One line per tapped beat after the first: where it fell in the bar, next to where it falls in an even bar, with the
 * spread of the taps. For example "Beat 3 at 0.62 of the bar (even 0.67) ±0.02".
 */
internal fun shapeLines(shape: BarShape): List<String> {
    val even = shape.pattern.evenPositions()
    return shape.positions.indices.map { index ->
        val beat = shape.pattern.tapped[index + 1]
        "Beat $beat at ${fraction(shape.positions[index])} of the bar (even ${fraction(even[index])}) " +
            "±${fraction(shape.positionDeviations[index])}"
    }
}

/**
 * A large tap target that guesses a tempo from the gaps between taps. The listener chooses what to tap: every beat,
 * or a pattern such as beats 1 and 3 of a 3/4 bar for a polska, which also measures where beat 3 falls in the bar.
 * The estimate is only a guess until [onSet] is pressed, so a stray tap cannot overwrite a saved value.
 */
@Composable
@Suppress("LongParameterList") // The clock is injected so the tempo can be tested without a device.
internal fun TapBpmArea(
    trackId: String,
    savedBpm: Int?,
    savedDeviation: Double? = null,
    savedShape: BarShape? = null,
    onSet: (TempoEstimate) -> Unit,
    onClear: () -> Unit,
    message: String?,
    nowMs: () -> Long = System::currentTimeMillis,
) {
    // A saved bar shape was tapped in its pattern; offering that pattern again keeps a re-tap comparable.
    var pattern by remember(trackId) { mutableStateOf(savedShape?.pattern ?: TapPattern.EVERY_BEAT) }
    val estimator = remember(trackId, pattern) { TapTempoEstimator(nowMs, pattern) }
    var estimate by remember(trackId, pattern) { mutableStateOf<TempoEstimate?>(null) }
    var taps by remember(trackId, pattern) { mutableStateOf(0) }
    var lastTapAt by remember(trackId, pattern) { mutableLongStateOf(0L) }

    // A pause leaves the estimate on screen briefly, then clears it so the next tap starts a fresh sequence.
    LaunchedEffect(lastTapAt) {
        if (lastTapAt == 0L) return@LaunchedEffect
        delay(estimator.maxGapMs + RESET_GRACE_MS)
        estimator.reset()
        estimate = null
        taps = 0
    }

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = TAP_AREA_MIN_HEIGHT)
                .clickable {
                    val now = nowMs()
                    estimate = estimator.tap(now)
                    taps = estimator.tapCount
                    lastTapAt = now
                }.semantics {
                    contentDescription = TAP_DESCRIPTION
                    role = Role.Button
                },
    ) {
        Column(
            Modifier.padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Tap tempo", style = MaterialTheme.typography.labelMedium)
            PatternChooser(pattern, onChoose = { pattern = it })
            TapReading(estimator, estimate, taps)
            savedBpm?.let { bpm ->
                val spread = savedDeviation?.let { " ${deviationText(it)}" }.orEmpty()
                Text("My BPM: $bpm$spread", style = MaterialTheme.typography.bodySmall)
                savedShape?.let { shape ->
                    shapeLines(shape).forEach { Text("Mine: $it", style = MaterialTheme.typography.bodySmall) }
                }
            }
            // One button per row: beside each other they squeeze "Forget" into a one-character column on a phone.
            TextButton(onClick = { estimate?.let(onSet) }, enabled = estimate != null) { Text("Set my BPM") }
            if (savedBpm != null) {
                TextButton(onClick = onClear) { Text("Forget") }
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

/** The current guess: the BPM, its spread, the bar shape for a pattern, and how many taps are still needed. */
@Composable
private fun TapReading(
    estimator: TapTempoEstimator,
    estimate: TempoEstimate?,
    taps: Int,
) {
    Text(
        estimate?.let { "${it.bpm} BPM" } ?: "Tap the beat",
        style = MaterialTheme.typography.headlineSmall,
    )
    estimate?.let { Text(deviationText(it.deviationBpm), style = MaterialTheme.typography.bodySmall) }
    estimate?.barShape?.let { shape ->
        shapeLines(shape).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
    Text(
        when {
            taps >= estimator.minTaps -> "$taps taps"
            taps == 0 && estimator.pattern != TapPattern.EVERY_BEAT ->
                "Start on beat 1; tap ${estimator.minTaps} times"
            else -> "Tap ${estimator.minTaps - taps} more times"
        },
        style = MaterialTheme.typography.bodySmall,
    )
}

/** Chooses what the listener taps; changing it starts a new sequence. */
@Composable
private fun PatternChooser(
    pattern: TapPattern,
    onChoose: (TapPattern) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text("Tapping: ${patternLabel(pattern)}") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            TapPattern.OFFERED.forEach { option ->
                DropdownMenuItem(
                    text = { Text(patternLabel(option)) },
                    onClick = {
                        open = false
                        onChoose(option)
                    },
                )
            }
        }
    }
}

private val TAP_AREA_MIN_HEIGHT = 112.dp
