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

    private companion object {
        const val TAP_DESCRIPTION = "Tap the beat to guess this track's tempo"
    }
}
