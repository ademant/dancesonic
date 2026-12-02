package org.dancesonic.player.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.dancesonic.player.AppContainer
import org.dancesonic.player.playback.PlaybackMath
import org.dancesonic.player.playback.PlaybackSettings
import org.dancesonic.player.playback.TempoMode

/** The playback choices on the config page and the player bar. Each change is saved and applied at once. */
class PlaybackSettingsViewModel(
    private val container: AppContainer,
) : ViewModel() {
    val settings: StateFlow<PlaybackSettings> =
        container.playbackSettingsStore.settings
            .stateIn(viewModelScope, SharingStarted.Eagerly, PlaybackSettings())

    fun setReplayGain(enabled: Boolean) = update { it.copy(replayGain = enabled) }

    fun setTempoMode(mode: TempoMode) = update { it.copy(tempoMode = mode) }

    fun setMultiplier(multiplier: Float) = update { it.copy(multiplier = multiplier) }

    fun setTargetBpm(bpm: Int) = update { it.copy(targetBpm = bpm) }

    /** Shows or hides the rhythm tap field in the player. Playback itself is not affected. */
    fun setShowRhythmTaps(show: Boolean) = update(applyToPlayback = false) { it.copy(showRhythmTaps = show) }

    /** Shows or hides the BPM tap field in the player. A saved personal BPM is kept. */
    fun setShowTapBpm(show: Boolean) = update(applyToPlayback = false) { it.copy(showTapBpm = show) }

    /** Shows or hides the dance step tap field in the player. Playback itself is not affected. */
    fun setShowStepTaps(show: Boolean) = update(applyToPlayback = false) { it.copy(showStepTaps = show) }

    /**
     * Uses [bpm] as the playback target and switches to BPM mode without retiming the track now playing. A tap is a
     * measurement of the beat the listener hears, not a request to change the current speed.
     */
    fun applyTappedBpm(bpm: Int) =
        update(applyToPlayback = false) {
            it.copy(
                tempoMode = TempoMode.Bpm,
                targetBpm = bpm.coerceIn(PlaybackMath.MIN_TARGET_BPM, PlaybackMath.MAX_TARGET_BPM),
            )
        }

    fun setKeepTempoForNextTrack(keep: Boolean) = update { it.copy(keepTempoForNextTrack = keep) }

    private fun update(
        applyToPlayback: Boolean = true,
        change: (PlaybackSettings) -> PlaybackSettings,
    ) {
        viewModelScope.launch {
            val next = change(container.currentPlaybackSettings)
            if (applyToPlayback) {
                container.playbackSettingsStore.save(next)
            } else {
                container.playbackSettingsStore.saveWithoutPlaybackChange(next)
            }
        }
    }
}
