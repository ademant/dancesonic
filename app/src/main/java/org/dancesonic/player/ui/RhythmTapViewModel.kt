package org.dancesonic.player.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.dancesonic.player.AppContainer
import org.dancesonic.player.dance.DanceBrainzException
import org.dancesonic.player.dance.RhythmNotation
import org.dancesonic.player.dance.RhythmPattern
import org.dancesonic.player.dance.RhythmRun
import org.dancesonic.player.dance.RhythmTapsCapability
import org.dancesonic.player.dance.TapOutcome
import org.dancesonic.player.data.AddPatternOutcome
import org.dancesonic.player.data.RhythmSaveOutcome
import org.dancesonic.player.data.RhythmSupport
import org.dancesonic.player.data.db.RhythmPatternEntity
import org.dancesonic.player.data.db.RhythmSessionEntity
import org.dancesonic.player.data.toDomain

/** A run of taps and the tune it belongs to. [lastOutcome] is what happened to the latest tap, for feedback. */
data class RhythmRunState(
    val mbid: String,
    val title: String,
    val run: RhythmRun,
    val lastOutcome: TapOutcome? = null,
)

/**
 * The rhythm tap field of the player (#174). A run belongs to its tune: when the track changes or playback pauses,
 * the run ends but its taps stay until they are saved or discarded, so a tune tapped to its last bar is not lost
 * when the next track starts.
 */
class RhythmTapViewModel(
    private val container: AppContainer,
) : ViewModel() {
    private val rhythm = container.rhythmTaps

    val support: StateFlow<RhythmSupport> = rhythm.support

    val signedIn: StateFlow<Boolean> =
        container.danceBrainzTokens.credential
            .map { it != null }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), false)

    /** The stored patterns, with when each was last used here. */
    val patterns: StateFlow<List<RhythmPatternEntity>> =
        rhythm
            .observePatternRows()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), emptyList())

    private val _selected = MutableStateFlow<RhythmPattern?>(null)

    /** The pattern the next tap uses when no run has started, and the one shown in the picker. */
    val selected: StateFlow<RhythmPattern?> = _selected.asStateFlow()

    private val _run = MutableStateFlow<RhythmRunState?>(null)

    /** The run being tapped or waiting to be saved, or null when there is none. */
    val run: StateFlow<RhythmRunState?> = _run.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)

    /** What the last save, deletion or read did, in words. Null when there is nothing to say. */
    val message: StateFlow<String?> = _message.asStateFlow()

    /** The tap sessions of [mbid] as last read. */
    fun sessions(mbid: String): Flow<List<RhythmSessionEntity>> = rhythm.observeSessions(mbid)

    /** Reads the server's support, patterns and the sessions of [mbid]. Without a connection the stored ones stay. */
    fun open(mbid: String) {
        viewModelScope.launch {
            try {
                rhythm.refresh(mbid)
            } catch (_: DanceBrainzException) {
                // Stored patterns can still be tapped offline; the field says so when there are none.
            }
        }
    }

    /**
     * Chooses [pattern]. While a run of this tune is going, the rhythm changes here: a new part starts at
     * [positionMs].
     */
    fun select(
        pattern: RhythmPattern,
        mbid: String,
        positionMs: Long?,
    ) {
        _selected.value = pattern
        val state = _run.value ?: return
        if (state.mbid != mbid || state.run.ended || positionMs == null) return
        val changed = state.run.changePattern(pattern, positionMs, limits().maxSegments)
        if (changed == null) {
            _message.value = "A session can have at most ${limits().maxSegments} rhythm parts. Save it first."
        } else {
            _run.value = state.copy(run = changed)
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
            _message.value = "Save or discard the taps of ${state.title} first."
            return
        }
        val pattern = state?.run?.current?.pattern ?: _selected.value ?: return
        val run = if (state == null || (state.run.ended && state.run.tapCount == 0)) RhythmRun() else state.run
        val (next, outcome) = run.tap(pattern, atMs, holdMs, limits().maxTaps)
        _run.value = RhythmRunState(mbid, title, next, outcome)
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

    /** Saves the run to DanceBrainz, or queues it when the phone cannot send it now. */
    fun save() {
        val state = _run.value ?: return
        val segments = state.run.toSegments()
        if (segments.isEmpty()) return
        _run.value = null
        viewModelScope.launch {
            _message.value =
                try {
                    when (rhythm.save(state.mbid, segments)) {
                        RhythmSaveOutcome.Sent -> "Rhythm taps saved on DanceBrainz."
                        RhythmSaveOutcome.HeldForReview -> "Rhythm taps sent; DanceBrainz holds them for review."
                        RhythmSaveOutcome.Queued -> "Rhythm taps saved on this phone. They are sent when online."
                        RhythmSaveOutcome.Refused -> "DanceBrainz refused the rhythm taps. The track's changes say why."
                    }
                } catch (e: DanceBrainzException) {
                    e.message
                }
        }
    }

    /** Throws the run away. */
    fun discard() {
        _run.value = null
    }

    /** Deletes the signed-in account's session [id] of [mbid] on DanceBrainz. */
    fun delete(
        mbid: String,
        id: String,
    ) {
        viewModelScope.launch {
            _message.value =
                try {
                    if (rhythm.delete(
                            mbid,
                            id,
                        )
                    ) {
                        "Deletion sent; DanceBrainz holds it for review."
                    } else {
                        "Session deleted."
                    }
                } catch (e: DanceBrainzException) {
                    e.message
                }
        }
    }

    /** Adds the pattern [notation] on DanceBrainz by tagging [mbid] with it, and chooses it when it is there. */
    fun addPattern(
        mbid: String,
        notation: String,
    ) {
        val text = notation.trim()
        if (RhythmNotation.parse(text) == null) {
            _message.value =
                "\"$text\" is not a rhythm pattern. Use digits for beats, et for an offbeat, m for a long tap."
            return
        }
        viewModelScope.launch {
            _message.value =
                try {
                    when (val outcome = rhythm.addPattern(mbid, text)) {
                        is AddPatternOutcome.Added -> {
                            _selected.value = outcome.pattern
                            null
                        }
                        AddPatternOutcome.HeldForReview -> "The pattern waits for review on DanceBrainz."
                    }
                } catch (e: DanceBrainzException) {
                    e.message
                }
        }
    }

    fun clearMessage() {
        _message.value = null
    }

    private fun limits(): RhythmTapsCapability =
        (support.value as? RhythmSupport.Supported)?.capability
            ?: RhythmTapsCapability(
                maxTaps = DEFAULT_MAX_TAPS,
                maxSegments = RhythmTapsCapability.DEFAULT_MAX_SEGMENTS,
                tagType = "rhythm",
                write = true,
            )

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L

        /** The limit of DanceBrainz #346, used offline before the server was asked. The server checks it again. */
        const val DEFAULT_MAX_TAPS = 2000
    }
}

/**
 * The patterns in picker order: those already tapped for this tune first (most sessions first), then those this
 * phone used most recently, then the rest by name. A tune's rhythm is its own, so the dance tag plays no part.
 */
internal fun pickerOrder(
    patterns: List<RhythmPatternEntity>,
    sessions: List<RhythmSessionEntity>,
): List<RhythmPattern> {
    val tunePatterns =
        sessions
            .flatMap { session ->
                session.tagIds
                    .split(",")
                    .mapNotNull { it.toLongOrNull() }
                    .distinct()
            }.groupingBy { it }
            .eachCount()
    return patterns
        .sortedWith(
            compareByDescending<RhythmPatternEntity> { tunePatterns[it.tagId] ?: 0 }
                .thenByDescending { it.lastUsedAt ?: Long.MIN_VALUE }
                .thenBy { it.name },
        ).mapNotNull { it.toDomain() }
}
