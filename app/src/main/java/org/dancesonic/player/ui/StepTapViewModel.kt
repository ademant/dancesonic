package org.dancesonic.player.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.dancesonic.player.AppContainer
import org.dancesonic.player.dance.DanceBrainzException
import org.dancesonic.player.dance.StepLabels
import org.dancesonic.player.dance.StepRun
import org.dancesonic.player.dance.StepSessionDraft
import org.dancesonic.player.dance.StepSessionSummary
import org.dancesonic.player.dance.StepTapOutcome
import org.dancesonic.player.data.StepSaveOutcome
import org.dancesonic.player.data.StepSupport

/** A run of step taps and the tune it belongs to. [lastOutcome] is what happened to the latest tap, for feedback. */
data class StepRunState(
    val mbid: String,
    val title: String,
    val run: StepRun,
    val lastOutcome: StepTapOutcome? = null,
)

/**
 * The dance step tap field of the player (#178). As for rhythm taps, a run belongs to its tune: when the track changes
 * or playback pauses, the run ends but its taps stay until they are saved or discarded.
 */
class StepTapViewModel(
    private val container: AppContainer,
) : ViewModel() {
    private val steps = container.stepTaps

    val support: StateFlow<StepSupport> = steps.support

    val signedIn: StateFlow<Boolean> =
        container.danceBrainzTokens.credential
            .map { it != null }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), false)

    private val _run = MutableStateFlow<StepRunState?>(null)

    /** The run being tapped or waiting to be saved, or null when there is none. */
    val run: StateFlow<StepRunState?> = _run.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)

    /** What the last save, deletion or read did, in words. Null when there is nothing to say. */
    val message: StateFlow<String?> = _message.asStateFlow()

    /** The account's own sessions of [mbid] as last read. */
    fun sessions(mbid: String): Flow<List<StepSessionSummary>> = steps.observeSessions(mbid)

    /** Where the dance of each part of [mbid] comes from. */
    fun labels(mbid: String): Flow<StepLabels> = steps.observeLabels(mbid)

    /** Reads the server's support, the dance tags and the account's sessions of [mbid]. */
    fun open(mbid: String) {
        viewModelScope.launch {
            try {
                steps.refresh(mbid)
            } catch (_: DanceBrainzException) {
                // Taps can still be made offline from the stored chapters; they are sent later.
            }
        }
    }

    /** Records a press at [atMs] in the recording, held for [holdMs], on the tune [mbid] titled [title]. */
    fun tap(
        mbid: String,
        title: String,
        atMs: Long,
        holdMs: Long,
    ) {
        val state = _run.value
        if (state != null && state.mbid != mbid) {
            _message.value = "Save or discard the step taps of ${state.title} first."
            return
        }
        val run = if (state == null || (state.run.ended && state.run.taps.isEmpty())) StepRun() else state.run
        val (next, outcome) = run.tap(atMs, holdMs, maxTaps())
        _run.value = StepRunState(mbid, title, next, outcome)
    }

    /** Ends the run when its tune is no longer the one playing, or playback stopped. Its taps are kept. */
    fun playbackChanged(
        mbid: String?,
        playing: Boolean,
    ) {
        _run.update { state ->
            val stillTapping = state?.mbid == mbid && playing
            if (state == null || stillTapping) state else state.copy(run = state.run.end())
        }
    }

    /**
     * Saves the run to DanceBrainz, or queues it when the phone cannot send it now. Each tap takes the dance of its
     * chapter; taps where no dance is known are left out, and the message says how many.
     */
    fun save() {
        val state = _run.value ?: return
        viewModelScope.launch {
            val labels = labelsForSave(state.mbid) ?: return@launch
            val split = labels.split(state.run.taps)
            val limit = maxSegments()
            when {
                split.taps.isEmpty() -> {
                    _message.value = NO_DANCE
                    return@launch
                }
                split.segments.size > limit -> {
                    _message.value = "These taps cover more than $limit chapters. Save a shorter run."
                    return@launch
                }
            }
            _run.value = null
            val draft =
                StepSessionDraft(
                    taps = split.taps,
                    segments = split.segments,
                    chaptersVersion = steps.chaptersVersion(state.mbid),
                    playback = container.playbackRoute.current(),
                )
            val left = if (split.unlabeled > 0) " ${split.unlabeled} taps without a dance were left out." else ""
            _message.value =
                try {
                    when (steps.save(state.mbid, draft)) {
                        StepSaveOutcome.Sent -> "Dance steps saved on DanceBrainz.$left"
                        StepSaveOutcome.Queued -> "Dance steps saved on this phone. They are sent when online.$left"
                        StepSaveOutcome.Refused -> "DanceBrainz refused the dance steps. The track's changes say why."
                    }
                } catch (e: DanceBrainzException) {
                    e.message
                }
        }
    }

    /**
     * The labels to split a run with. A recording without chapters takes its dance from its tags; when they could not
     * be read on opening, they are read now. Null, with a message, when that fails again.
     */
    private suspend fun labelsForSave(mbid: String): StepLabels? {
        val labels = steps.observeLabels(mbid).first()
        if (!labels.waitingForDances) return labels
        try {
            steps.readDances(mbid)
        } catch (e: DanceBrainzException) {
            _message.value = "$DANCE_NOT_READ ${e.message.orEmpty()}".trim()
            return null
        }
        return steps.observeLabels(mbid).first()
    }

    /** Throws the run away. */
    fun discard() {
        _run.value = null
    }

    /** Deletes the account's session [id] of [mbid] on DanceBrainz. */
    fun delete(
        mbid: String,
        id: String,
    ) {
        viewModelScope.launch {
            _message.value =
                try {
                    steps.delete(mbid, id)
                    "Session deleted."
                } catch (e: DanceBrainzException) {
                    e.message
                }
        }
    }

    fun clearMessage() {
        _message.value = null
    }

    private fun capability() = (support.value as? StepSupport.Supported)?.capability

    private fun maxTaps(): Int = capability()?.maxTaps ?: DEFAULT_MAX_TAPS

    private fun maxSegments(): Int = capability()?.maxSegments ?: DEFAULT_MAX_SEGMENTS

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L

        /** The limits of DanceBrainz #351, used offline before the server was asked. The server checks them again. */
        const val DEFAULT_MAX_TAPS = 2000
        const val DEFAULT_MAX_SEGMENTS = 50
        const val DANCE_NOT_READ = "Could not read this track's dance from DanceBrainz. Your taps are kept; save again."
        const val NO_DANCE =
            "None of these taps lies in a part with a known dance. Set the dance of the chapters, then tap again."
    }
}
