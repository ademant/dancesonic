package org.dancesonic.player.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import org.dancesonic.player.dance.StepSessionSummary
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StepTapUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `a step press reports the position at finger-down and how long it was held`() {
        var position = 15_230L
        val taps = mutableListOf<Pair<Long, Long>>()
        composeRule.setContent {
            MaterialTheme {
                StepTapTarget(enabled = true, positionNow = { position }, onTap = { at, hold -> taps += at to hold })
            }
        }
        val target = composeRule.onNodeWithContentDescription(STEP_TAP_DESCRIPTION)
        composeRule.onNodeWithText("Tap each step").assertIsDisplayed()

        target.performTouchInput {
            down(center)
            advanceEventTime(120)
            up()
        }
        position = 15_890L
        target.performTouchInput {
            down(center)
            advanceEventTime(80)
            up()
        }

        assertEquals(listOf(15_230L to 120L, 15_890L to 80L), taps)
    }

    @Test
    fun `while the tune is not playing a step press records nothing`() {
        val taps = mutableListOf<Long>()
        composeRule.setContent {
            MaterialTheme { StepTapTarget(enabled = false, positionNow = { 1_000L }, onTap = { at, _ -> taps += at }) }
        }

        composeRule.onNodeWithText("Play the tune to tap its dance steps").assertIsDisplayed()
        composeRule.onNodeWithContentDescription(STEP_TAP_DESCRIPTION).performTouchInput {
            down(center)
            up()
        }

        assertEquals(emptyList<Long>(), taps)
    }

    @Test
    fun `a part without a dance says that its taps are not sent`() {
        composeRule.setContent { MaterialTheme { StepDanceLine(dance = null) } }

        composeRule.onNodeWithText(NO_DANCE_HERE).assertIsDisplayed()
    }

    @Test
    fun `a dance not read yet says so instead of asking for chapters`() {
        composeRule.setContent { MaterialTheme { StepDanceLine(dance = null, waiting = true) } }

        composeRule.onNodeWithText(DANCE_NOT_READ_YET).assertIsDisplayed()
    }

    @Test
    fun `the dance at the playing position is named`() {
        composeRule.setContent { MaterialTheme { StepDanceLine(dance = "Hanter Dro") } }

        composeRule.onNodeWithText("Dance here: Hanter Dro").assertIsDisplayed()
    }

    @Test
    fun `a session line names its dances in order without repeats`() {
        val session = StepSessionSummary("s1", 312, listOf("An Dro", "An Dro", "Hanter Dro"), createdAtMs = null)

        assertEquals("An Dro → Hanter Dro · 312 taps", stepSessionLine(session))
    }
}
