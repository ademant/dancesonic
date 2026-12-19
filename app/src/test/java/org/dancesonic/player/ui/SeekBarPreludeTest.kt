package org.dancesonic.player.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import org.dancesonic.player.playback.PlaybackProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SeekBarPreludeTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val playback = MutableStateFlow(PlaybackProgress(positionMs = 0L, durationMs = 240_000L))
    private val waveform = MutableStateFlow<List<Int>?>(listOf(20, 60, 120, 80, 40))
    private val prelude = MutableStateFlow<Int?>(null)
    private val message = MutableStateFlow<String?>(null)
    private var saved: Int? = null
    private var clears = 0

    @Test
    fun `a track without a prelude shows no marker`() {
        show()

        composeRule.onAllNodesWithContentDescription("Prelude at 0:15").assertCountEquals(0)
    }

    @Test
    fun `a saved prelude is marked at its fraction of the waveform`() {
        prelude.value = 15
        show()

        composeRule.onNodeWithContentDescription("Prelude at 0:15").assertIsDisplayed()
        val waveformWidth =
            composeRule
                .onNodeWithContentDescription("Playback waveform")
                .fetchSemanticsNode()
                .size
                .width
        val markerLeft =
            composeRule
                .onNodeWithContentDescription("Prelude at 0:15")
                .fetchSemanticsNode()
                .boundsInRoot
                .left
        assertEquals(waveformWidth / 16f, markerLeft, 4f)
    }

    @Test
    fun `the time until the prelude is shaded from the start`() {
        prelude.value = 60
        show()

        val waveformWidth =
            composeRule
                .onNodeWithContentDescription("Playback waveform")
                .fetchSemanticsNode()
                .size
                .width
        val shade = composeRule.onNodeWithContentDescription("Prelude section").fetchSemanticsNode()
        assertEquals(0f, shade.boundsInRoot.left, 1f)
        assertEquals(waveformWidth / 4f, shade.size.width.toFloat(), 4f)
    }

    @Test
    fun `a double tap sets the prelude to the tapped position`() {
        show()
        val waveformNode = composeRule.onNodeWithContentDescription("Playback waveform")
        val size = waveformNode.fetchSemanticsNode().size

        waveformNode.performTouchInput { doubleClick(Offset(size.width * 0.25f, size.height / 2f)) }

        assertEquals(60, saved)
    }

    @Test
    fun `a refusal is shown under the waveform`() {
        message.value = "Prelude was not saved"
        show()

        composeRule.onNodeWithText("Prelude was not saved").assertIsDisplayed()
        assertTrue(clears > 0)
    }

    private fun show() {
        composeRule.setContent {
            MaterialTheme {
                Box(Modifier.width(300.dp)) {
                    SeekBar(
                        playback = playback,
                        onSeek = {},
                        waveform = waveform,
                        preludeSeconds = prelude,
                        preludeMessage = message,
                        trackId = "s-1",
                        onSetPrelude = { saved = it },
                        onClearPreludeMessage = { clears++ },
                    )
                }
            }
        }
    }
}
