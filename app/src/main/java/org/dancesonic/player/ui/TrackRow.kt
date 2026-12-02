package org.dancesonic.player.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.dancesonic.player.data.db.TrackWithTempo

/** The three dots that open a track's menu. */
private const val MORE_ACTIONS = "\u22EE"

/**
 * A track row. The Dance tab lays the details out as three columns under the title — artist, BPM and length — so a
 * dance's tracks can be compared at a glance. The Library keeps the older one-line form.
 */
@Composable
internal fun TrackRow(
    row: TrackWithTempo,
    shoes: TrackShoes,
    actions: TrackRowActions,
    tabularDetails: Boolean = false,
) {
    val track = row.track
    val colors = MaterialTheme.colorScheme
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = actions.onPlay).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                track.title,
                style =
                    if (tabularDetails) {
                        MaterialTheme.typography.titleMedium
                    } else {
                        MaterialTheme.typography.bodyLarge
                    },
                maxLines = if (tabularDetails) 1 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
            )
            if (tabularDetails) {
                Row(Modifier.fillMaxWidth()) {
                    Text(
                        track.artistName,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(2f),
                    )
                    Text(
                        row.tempoBpm?.let { "$it BPM" }.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = bpmColor(track.userBpm, colors),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        track.durationSec?.let { formatLength(it) }.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                val tempo = row.tempoBpm?.let { " · $it BPM" }.orEmpty()
                val length = track.durationSec?.let { " · ${formatLength(it)}" }.orEmpty()
                Text(track.artistName + tempo + length, style = MaterialTheme.typography.bodySmall)
            }
            shoes.line?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        Box {
            IconButton(
                onClick = { menuOpen = true },
                modifier = Modifier.semantics { contentDescription = "More actions for ${track.title}" },
            ) {
                Text(MORE_ACTIONS, style = MaterialTheme.typography.titleMedium)
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("Info") },
                    onClick = {
                        menuOpen = false
                        actions.onInfo()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Add to playlist") },
                    onClick = {
                        menuOpen = false
                        actions.onAddToPlaylist()
                    },
                )
            }
        }
    }
    HorizontalDivider()
}

/**
 * A listener's own BPM is an override, so it is accented; a BPM read from the server stays in the normal text
 * color.
 */
internal fun bpmColor(
    userBpm: Int?,
    colors: ColorScheme,
): Color = if (userBpm == null) colors.onSurfaceVariant else colors.primary
