package org.dancesonic.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import okhttp3.HttpUrl
import org.dancesonic.player.BuildConfig
import org.dancesonic.player.account.ConnectionUri
import org.dancesonic.player.playback.TempoMode
import org.dancesonic.player.subsonic.ServerSettings

private const val MASKED_KEY = "••••••••"
private const val QR_PIXELS = 768
private val QR_SIZE = 240.dp

/**
 * App version, the stored connection and the DanceBrainz server. The API key stays masked until the user
 * reveals it. A connection can be re-entered by hand or by scanning; both are checked with the server
 * before they replace the stored one. The QR code carries the DanceBrainz server as well.
 */
@Composable
@Suppress("LongParameterList") // one view model per section; the screen is the only caller
fun ConfigScreen(
    vm: ConnectViewModel,
    danceVm: DanceBrainzViewModel,
    playbackVm: PlaybackSettingsViewModel,
    offlineVm: OfflineViewModel,
    studioVm: StudioViewModel,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val settings by vm.settings.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val danceUrl by danceVm.baseUrl.collectAsStateWithLifecycle()
    val danceState by danceVm.state.collectAsStateWithLifecycle()
    val allowCleartext by vm.allowCleartext.collectAsStateWithLifecycle()
    val summaries = configSummaries(vm, playbackVm, offlineVm, studioVm, danceVm)

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("Back") }
            Text("Config", style = MaterialTheme.typography.headlineSmall)
        }

        ConfigSection("App", attention = false, summary = "Version ${BuildConfig.VERSION_NAME}") {
            Text("DanceSonic ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})")
        }

        ConfigSection(
            "Subsonic connection",
            attention = connectionNeedsAttention(state),
            summary = summaries.connection,
        ) {
            val current = settings
            if (current == null) {
                Text("Not connected to a server.")
            } else {
                Text("Server: ${current.baseUrl}")
                if (current.isCleartext) {
                    Text(
                        "This connection uses plain http and is not encrypted. " +
                            "Switch the server to https when you can.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                SubsonicKeySection(current, danceUrl)
                Text("Library", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.sync() }, enabled = !state.busy) { Text("Refresh") }
                    OutlinedButton(onClick = { vm.sync(full = true) }, enabled = !state.busy) { Text("Full rebuild") }
                }
                OutlinedButton(
                    onClick = { vm.uploadPersonalTempos() },
                    enabled = !state.busy && !state.uploadingPersonalTempos,
                ) { Text("Upload personal tempos") }
                Text(
                    "Sends tempos tapped on this phone to your account. Tempos already there are left alone.",
                    style = MaterialTheme.typography.bodySmall,
                )
                state.personalTempoUpload?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = { vm.disconnect() }) { Text("Disconnect") }
                if (state.busy) {
                    val progress = state.syncProgress
                    Text(
                        if (progress == null || progress.total == 0) {
                            "Syncing…"
                        } else {
                            "Syncing ${progress.done} of ${progress.total} albums…"
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            ReenterConnection(vm, state, allowCleartext)
        }

        ConfigSection("Playback", attention = false, summary = summaries.playback) { PlaybackSection(playbackVm) }

        ConfigSection("Offline", attention = false, summary = summaries.offline) { OfflineSection(offlineVm) }

        ConfigSection("Studio", attention = false, summary = summaries.studio) { StudioSection(studioVm) }

        ConfigSection(
            "DanceBrainz",
            attention = danceState.busy || danceState.error != null,
            summary = summaries.danceBrainz,
        ) {
            DanceBrainzSection(danceVm)
        }
    }
}

/** Opens the connection section whenever it has a result or needs a decision the user could otherwise miss. */
internal fun connectionNeedsAttention(state: ConnectUiState): Boolean =
    state.busy ||
        state.error != null ||
        state.uploadingPersonalTempos ||
        state.personalTempoUpload != null ||
        state.verificationCode != null ||
        state.certificateFingerprint != null ||
        state.replacement != null

/**
 * Replaces the stored connection by a scanned code or a typed key. The server is checked first; a server on the local
 * network asks for that permission, and a self-signed certificate is shown to be confirmed before the key is sent.
 */
@Composable
private fun ColumnScope.ReenterConnection(
    vm: ConnectViewModel,
    state: ConnectUiState,
    allowCleartext: Boolean,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val localNetwork = rememberLocalNetworkRequest()
    var address by rememberSaveable {
        mutableStateOf(
            vm.settings.value
                ?.baseUrl
                ?.toString() ?: "https://",
        )
    }
    // Not saved: the typed key never reaches the saved-instance state.
    var apiKey by remember { mutableStateOf("") }

    Text("Re-enter connection", style = MaterialTheme.typography.titleMedium)
    Text(
        "The server is checked before the new connection replaces the stored one. " +
            "A different server address clears the synced library and the queue; playlists stay.",
        style = MaterialTheme.typography.bodySmall,
    )
    Button(
        onClick = { scope.launch { vm.scanAndConnect(context, localNetwork) } },
        enabled = !state.busy,
        modifier = Modifier.fillMaxWidth(),
    ) { Text("Scan code") }
    ServerAddressField(address) { address = it }
    OutlinedTextField(
        value = apiKey,
        onValueChange = { apiKey = it },
        label = { Text("API key") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedButton(
        onClick = {
            val typed = apiKey
            apiKey = ""
            scope.launch {
                localNetwork.ensureFor(typedServer(address, allowCleartext))
                vm.connectWithApiKey(address, typed)
            }
        },
        enabled = !state.busy,
        modifier = Modifier.fillMaxWidth(),
    ) { Text("Connect with this key") }
    CleartextOptIn(allowCleartext, vm::setAllowCleartext)

    state.lastSync?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    ConnectFeedback(state, vm, localNetwork)
}

/**
 * A group of settings under a tappable title. It starts collapsed; [attention] opens it, for example while a
 * connection or sign-in is running or has failed, so its status is never hidden.
 */
@Composable
internal fun ConfigSection(
    title: String,
    attention: Boolean,
    summary: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(attention) {
        if (attention) expanded = true
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                // The current state while collapsed (#108), so a section need not be opened just to read it.
                if (!expanded && summary != null) {
                    Text(
                        summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(if (expanded) "▾" else "▸", style = MaterialTheme.typography.titleMedium)
        }
        if (expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
        }
    }
}

/** ReplayGain, the tempo control and the rhythm tap field. Each choice is saved and applied to the player at once. */
@Composable
private fun PlaybackSection(playbackVm: PlaybackSettingsViewModel) {
    val settings by playbackVm.settings.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable { playbackVm.setReplayGain(!settings.replayGain) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = settings.replayGain, onCheckedChange = null)
            Text("Use ReplayGain when the track has it")
        }
        Text(
            "ReplayGain lowers loud tracks to a common level. It never raises quiet ones, " +
                "and the phone volume stays under your control.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text("Tempo control", style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = settings.tempoMode == TempoMode.Multiplier,
                onClick = { playbackVm.setTempoMode(TempoMode.Multiplier) },
                label = { Text("Multiplier") },
            )
            FilterChip(
                selected = settings.tempoMode == TempoMode.Bpm,
                onClick = { playbackVm.setTempoMode(TempoMode.Bpm) },
                label = { Text("BPM") },
            )
        }
        Text(
            if (settings.tempoMode == TempoMode.Bpm) {
                "The player bar sets a target BPM. A track with a known tempo plays at that BPM; " +
                    "a track without one plays at the last multiplier."
            } else {
                "The player bar sets a multiplier. Every track plays at that speed."
            },
            style = MaterialTheme.typography.bodySmall,
        )
        Row(
            Modifier.fillMaxWidth().clickable { playbackVm.setShowTapBpm(!settings.showTapBpm) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = settings.showTapBpm, onCheckedChange = null)
            Text("Show the BPM tap field in the player")
        }
        Text(
            "Tap along to measure your own BPM for a track. Hiding the field keeps a BPM you saved.",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(
            Modifier.fillMaxWidth().clickable { playbackVm.setShowRhythmTaps(!settings.showRhythmTaps) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = settings.showRhythmTaps, onCheckedChange = null)
            Text("Show the rhythm tap field in the player")
        }
        Text(
            "Tap a tune's rhythm, such as m123 for a mazurka, and share it on DanceBrainz. " +
                "Needs a DanceBrainz sign-in.",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(
            Modifier.fillMaxWidth().clickable { playbackVm.setShowStepTaps(!settings.showStepTaps) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = settings.showStepTaps, onCheckedChange = null)
            Text("Show the dance step tap field in the player")
        }
        Text(
            "Tap each step of the dance and store it on DanceBrainz for research on telling dances apart. " +
                "The dance comes from the track's chapters. Your sessions stay private to your account. " +
                "Needs a DanceBrainz sign-in.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** The DanceBrainz server: its address is checked, then saved, and the dance data is refreshed from it. */
@Composable
private fun DanceBrainzSection(danceVm: DanceBrainzViewModel) {
    val url by danceVm.baseUrl.collectAsStateWithLifecycle()
    val state by danceVm.state.collectAsStateWithLifecycle()
    val signedIn by danceVm.signedIn.collectAsStateWithLifecycle()
    var address by rememberSaveable { mutableStateOf(danceVm.baseUrl.value.toString()) }
    // Not saved: the pasted token never reaches the saved-instance state.
    var token by remember { mutableStateOf("") }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Server: $url")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { danceVm.refreshDance(full = false) }, enabled = !state.busy) { Text("Refresh") }
            OutlinedButton(onClick = { danceVm.refreshDance(full = true) }, enabled = !state.busy) {
                Text("Full rebuild")
            }
        }
        Text(
            "Refresh checks dance data that is more than a day old. Full rebuild checks every recording. " +
                "Old data stays until DanceBrainz answers.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "Dance types are looked up anonymously. No key is sent to DanceBrainz. " +
                "Saving a different server replaces the dance data with the new server's.",
            style = MaterialTheme.typography.bodySmall,
        )
        ServerAddressField(address) { address = it }
        Button(
            onClick = { danceVm.save(address) },
            enabled = !state.busy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Save DanceBrainz server") }
        OutlinedButton(
            onClick = { danceVm.useDefault() },
            enabled = !state.busy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Use the public server") }
        Text("Account", style = MaterialTheme.typography.titleSmall)
        if (signedIn) {
            Text(
                "Signed in. Edits you make are sent with this phone's token.",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedButton(
                onClick = { danceVm.signOut() },
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Sign out of DanceBrainz") }
        } else {
            Text(
                "Sign in to edit dances and shoes ratings. Scan the pairing code from the DanceBrainz account page, " +
                    "or paste a token from it.",
                style = MaterialTheme.typography.bodySmall,
            )
            Button(
                onClick = {
                    scope.launch { danceVm.scanAndSignIn(context) }
                },
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Scan pairing code") }
            OutlinedTextField(
                value = token,
                onValueChange = { token = it },
                label = { Text("Token (dbz_…)") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(
                onClick = {
                    danceVm.signInWithToken(token)
                    token = ""
                },
                enabled = !state.busy && token.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Sign in with token") }
        }
        state.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (state.busy) {
            CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
        }
    }
}

/** The connection as a QR code, rendered in memory for as long as it is composed. */
@Composable
private fun ConnectionQr(
    settings: ServerSettings,
    danceUrl: HttpUrl,
) {
    val bitmap =
        remember(settings, danceUrl) {
            QrCodes.bitmap(ConnectionUri.build(settings, danceUrl), QR_PIXELS).asImageBitmap()
        }
    Image(
        bitmap = bitmap,
        contentDescription = "QR code with the server address, API key and DanceBrainz address",
        modifier = Modifier.size(QR_SIZE),
    )
}

/** The stored API key, masked until asked for, and the QR code that carries it. A paired device has no key to show. */
@Composable
private fun SubsonicKeySection(
    current: ServerSettings,
    danceUrl: HttpUrl,
) {
    var revealKey by rememberSaveable { mutableStateOf(false) }
    var showQr by remember { mutableStateOf(false) }
    val key = current.apiKey
    if (key == null) {
        Text("Paired device: this app holds no API key. Its signing key stays in the Android Keystore.")
    } else {
        Text("API key: ${if (revealKey) key else MASKED_KEY}")
        TextButton(onClick = { revealKey = !revealKey }) { Text(if (revealKey) "Hide key" else "Show key") }
        OutlinedButton(onClick = { showQr = !showQr }) {
            Text(if (showQr) "Hide QR code" else "Show as QR code")
        }
        if (showQr) {
            Text(
                "This code contains your API key. Anyone who scans it can use your server. " +
                    "Show it only to a device you own, and hide it afterwards.",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
            ConnectionQr(current, danceUrl)
        }
    }
}
