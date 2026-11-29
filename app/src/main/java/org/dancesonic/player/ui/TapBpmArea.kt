package org.dancesonic.player.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import org.dancesonic.player.playback.TapTempoEstimator

private const val TAP_DESCRIPTION = "Tap the beat to guess this track's tempo"
private const val RESET_GRACE_MS = 100L

/**
 * A large tap target that guesses a tempo from the gaps between taps. The estimate is only a guess until [onSet] is
 * pressed, so a stray tap cannot overwrite a saved value.
 */
@Composable
@Suppress("LongParameterList") // The clock is injected so the tempo can be tested without a device.
internal fun TapBpmArea(
    trackId: String,
    savedBpm: Int?,
    onSet: (Int) -> Unit,
    onClear: () -> Unit,
    message: String?,
    nowMs: () -> Long = System::currentTimeMillis,
) {
    val estimator = remember(trackId) { TapTempoEstimator(nowMs) }
    var estimate by remember(trackId) { mutableStateOf<Int?>(null) }
    var taps by remember(trackId) { mutableStateOf(0) }
    var lastTapAt by remember(trackId) { mutableLongStateOf(0L) }

    // A pause leaves the estimate on screen briefly, then clears it so the next tap starts a fresh sequence.
    LaunchedEffect(lastTapAt) {
        if (lastTapAt == 0L) return@LaunchedEffect
        delay(TapTempoEstimator.MAX_GAP_MS + RESET_GRACE_MS)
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
            Text(
                estimate?.let { "$it BPM" } ?: "Tap the beat",
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                if (taps < TapTempoEstimator.MIN_TAPS) {
                    "Tap ${TapTempoEstimator.MIN_TAPS - taps} more times"
                } else {
                    "$taps taps"
                },
                style = MaterialTheme.typography.bodySmall,
            )
            savedBpm?.let { Text("My BPM: $it", style = MaterialTheme.typography.bodySmall) }
            Row(horizontalArrangement = Arrangement.Center) {
                TextButton(onClick = { estimate?.let(onSet) }, enabled = estimate != null) { Text("Set my BPM") }
                if (savedBpm != null) {
                    TextButton(onClick = onClear) { Text("Forget") }
                }
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

private val TAP_AREA_MIN_HEIGHT = 112.dp
