package org.dancesonic.player.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.dancesonic.player.playback.BarShape
import org.dancesonic.player.playback.TapPattern
import org.dancesonic.player.playback.TempoEstimate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TapBpmAreaTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `three taps on the beat offer a tempo that can be set`() {
        var now = 0L
        var saved: Int? = null
        var savedDeviation: Double? = null
        composeRule.setContent {
            MaterialTheme {
                Box(Modifier.width(280.dp)) {
                    TapBpmArea(
                        trackId = "s-1",
                        savedBpm = null,
                        onSet = { estimate ->
                            saved = estimate.bpm
                            savedDeviation = estimate.deviationBpm
                        },
                        onClear = {},
                        message = null,
                        nowMs = { now },
                    )
                }
            }
        }
        val tapArea = composeRule.onNodeWithContentDescription(TAP_DESCRIPTION)
        tapArea.assertIsDisplayed()

        tapArea.performClick()
        now = 500L
        tapArea.performClick()
        now = 1_000L
        tapArea.performClick()

        composeRule.onNodeWithText("120 BPM").assertIsDisplayed()
        composeRule.onNodeWithText("±0.0 BPM").assertIsDisplayed()
        composeRule.onNodeWithText("Set my BPM").assertIsEnabled().performClick()
        assertEquals(120, saved)
        assertEquals(0.0, savedDeviation ?: -1.0, 0.001)
    }

    @Test
    fun `forget sits below set my BPM in a narrow tap area`() {
        composeRule.setContent {
            MaterialTheme {
                Box(Modifier.width(180.dp)) {
                    TapBpmArea(
                        trackId = "s-1",
                        savedBpm = 120,
                        savedDeviation = 2.34,
                        onSet = {},
                        onClear = {},
                        message = null,
                        nowMs = { 0L },
                    )
                }
            }
        }
        composeRule.onNodeWithText("My BPM: 120 ±2.3 BPM").assertIsDisplayed()
        val set = composeRule.onNodeWithText("Set my BPM").fetchSemanticsNode().boundsInRoot
        val forget = composeRule.onNodeWithText("Forget").fetchSemanticsNode().boundsInRoot

        assertTrue("Forget must be on its own row, not beside Set my BPM", forget.top >= set.bottom)
    }

    @Test
    fun `a polska tapped on 1 and 3 shows the beat tempo and where beat 3 falls`() {
        var now = 0L
        var saved: TempoEstimate? = null
        composeRule.setContent {
            MaterialTheme {
                Box(Modifier.width(320.dp)) {
                    TapBpmArea(
                        trackId = "s-1",
                        savedBpm = null,
                        onSet = { saved = it },
                        onClear = {},
                        message = null,
                        nowMs = { now },
                    )
                }
            }
        }
        composeRule.onNodeWithText("Tapping: Every beat").performClick()
        composeRule.onNodeWithText("Beats 1 and 3 in 3/4").performClick()
        composeRule.onNodeWithText("Tapping: Beats 1 and 3 in 3/4").assertIsDisplayed()
        composeRule.onNodeWithText("Start on beat 1; tap 5 times").assertIsDisplayed()

        val tapArea = composeRule.onNodeWithContentDescription(TAP_DESCRIPTION)
        listOf(0L, 900L, 1_500L, 2_400L, 3_000L).forEach {
            now = it
            tapArea.performClick()
        }

        composeRule.onNodeWithText("120 BPM").assertIsDisplayed()
        composeRule.onNodeWithText("Beat 3 at 0.60 of the bar (even 0.67) ±0.00").assertIsDisplayed()
        composeRule.onNodeWithText("Set my BPM").performClick()
        assertEquals(120, saved?.bpm)
        assertEquals(TapPattern.ONE_AND_THREE_IN_THREE, saved?.barShape?.pattern)
        assertEquals(0.60, saved?.barShape?.positions?.single() ?: -1.0, 0.001)
    }

    @Test
    fun `a saved bar shape is shown and its pattern is offered again`() {
        composeRule.setContent {
            MaterialTheme {
                Box(Modifier.width(320.dp)) {
                    TapBpmArea(
                        trackId = "s-1",
                        savedBpm = 120,
                        savedDeviation = 1.0,
                        savedShape = BarShape(TapPattern.ONE_AND_THREE_IN_THREE, listOf(0.62), listOf(0.02)),
                        onSet = {},
                        onClear = {},
                        message = null,
                        nowMs = { 0L },
                    )
                }
            }
        }

        composeRule.onNodeWithText("Mine: Beat 3 at 0.62 of the bar (even 0.67) ±0.02").assertIsDisplayed()
        composeRule.onNodeWithText("Tapping: Beats 1 and 3 in 3/4").assertIsDisplayed()
    }

    @Test
    fun `a gavotte tapped with its offbeat shows where the offbeat falls and can be set`() {
        var now = 0L
        var saved: TempoEstimate? = null
        composeRule.setContent {
            MaterialTheme {
                Box(Modifier.width(320.dp)) {
                    TapBpmArea(
                        trackId = "s-1",
                        savedBpm = null,
                        onSet = { saved = it },
                        onClear = {},
                        message = null,
                        nowMs = { now },
                    )
                }
            }
        }
        composeRule.onNodeWithText("Tapping: Every beat").performClick()
        composeRule.onNodeWithText("Gavotte: every beat + 3½ (8 beats)").performClick()
        composeRule.onNodeWithText("Start on beat 1; tap 19 times").assertIsDisplayed()

        // Two bars at 120 BPM, 250 ms per half beat, and the beat 1 after them.
        val pattern = TapPattern.GAVOTTE_THREE_AND_HALF
        val times = (0..1).flatMap { bar -> pattern.tapped.map { bar * 4_000L + (it - 1) * 250L } } + 8_000L
        val tapArea = composeRule.onNodeWithContentDescription(TAP_DESCRIPTION)
        times.forEach {
            now = it
            tapArea.performClick()
        }

        composeRule.onNodeWithText("120 BPM").assertIsDisplayed()
        composeRule.onNodeWithText("Beat 3½ at 0.31 of the bar (even 0.31) ±0.00").assertIsDisplayed()
        composeRule.onNodeWithText("Beat 2 at 0.13 of the bar (even 0.13) ±0.00").assertDoesNotExist()
        // Set at once: the test clock runs on, and the reading clears itself after the longest gap (2.1 s here).
        composeRule.onNodeWithText("Set my BPM").performClick()
        assertEquals(120, saved?.bpm)
        assertEquals(pattern, saved?.barShape?.pattern)
        assertEquals(0.3125, saved?.barShape?.positions?.get(2) ?: -1.0, 0.0001)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w360dp-h1200dp") // Tall enough for the full list and the toggle below it.
    fun `a saved gavotte shows its offbeat, and every beat on request`() {
        val pattern = TapPattern.GAVOTTE_THREE_AND_HALF
        composeRule.setContent {
            MaterialTheme {
                Box(Modifier.width(320.dp)) {
                    TapBpmArea(
                        trackId = "s-1",
                        savedBpm = 120,
                        savedShape = BarShape(pattern, pattern.evenPositions(), List(8) { 0.0 }),
                        onSet = {},
                        onClear = {},
                        message = null,
                        nowMs = { 0L },
                    )
                }
            }
        }

        composeRule.onNodeWithText("Tapping: Gavotte: every beat + 3½ (8 beats)").assertIsDisplayed()
        composeRule.onNodeWithText("Mine: Beat 3½ at 0.31 of the bar (even 0.31) ±0.00").assertIsDisplayed()
        composeRule.onNodeWithText("Mine: Beat 2 at 0.13 of the bar (even 0.13) ±0.00").assertDoesNotExist()
        composeRule.onNodeWithText("Show all beats").performClick()
        composeRule.onNodeWithText("Mine: Beat 2 at 0.13 of the bar (even 0.13) ±0.00").assertExists()
        composeRule.onNodeWithText("Show offbeats only").performClick()
        composeRule.onNodeWithText("Mine: Beat 2 at 0.13 of the bar (even 0.13) ±0.00").assertDoesNotExist()
    }

    @Test
    fun `patterns are named by their beats and gavottes by their offbeat`() {
        assertEquals("Every beat", patternLabel(TapPattern.EVERY_BEAT))
        assertEquals("Beats 1 and 3 in 3/4", patternLabel(TapPattern.ONE_AND_THREE_IN_THREE))
        assertEquals("Gavotte: every beat + 3½ (8 beats)", patternLabel(TapPattern.GAVOTTE_THREE_AND_HALF))
        assertEquals("Gavotte: every beat + 4½ (8 beats)", patternLabel(TapPattern.GAVOTTE_FOUR_AND_HALF))
    }

    @Test
    fun `a whole-beat shape shows every line, a half-beat shape its offbeats unless all are asked for`() {
        val polska = BarShape(TapPattern.ONE_AND_THREE_IN_THREE, listOf(0.62), listOf(0.02))
        val gavotte =
            BarShape(
                TapPattern.GAVOTTE_FOUR_AND_HALF,
                TapPattern.GAVOTTE_FOUR_AND_HALF.evenPositions(),
                List(8) { 0.01 },
            )

        assertEquals(shapeLines(polska), visibleShapeLines(polska, showAll = false))
        assertEquals(
            listOf("Beat 4½ at 0.44 of the bar (even 0.44) ±0.01"),
            visibleShapeLines(gavotte, showAll = false),
        )
        assertEquals(8, visibleShapeLines(gavotte, showAll = true).size)
    }

    private companion object {
        const val TAP_DESCRIPTION = "Tap the beat to guess this track's tempo"
    }
}
