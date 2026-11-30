package org.dancesonic.player.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import org.dancesonic.player.data.db.RhythmPatternEntity
import org.dancesonic.player.data.db.RhythmSessionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RhythmTapUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `a press reports the position at finger-down and how long it was held`() {
        var position = 15_230L
        val taps = mutableListOf<Pair<Long, Long>>()
        composeRule.setContent {
            MaterialTheme {
                RhythmTapTarget(enabled = true, positionNow = { position }, onTap = { at, hold -> taps += at to hold })
            }
        }
        val target = composeRule.onNodeWithContentDescription(RHYTHM_TAP_DESCRIPTION)

        target.performTouchInput {
            down(center)
            advanceEventTime(400)
            up()
        }
        position = 15_890L
        target.performTouchInput {
            down(center)
            advanceEventTime(90)
            up()
        }

        assertEquals(listOf(15_230L to 400L, 15_890L to 90L), taps)
    }

    @Test
    fun `while the tune is not playing a press records nothing`() {
        val taps = mutableListOf<Pair<Long, Long>>()
        composeRule.setContent {
            MaterialTheme {
                RhythmTapTarget(enabled = false, positionNow = { 1_000L }, onTap = { at, hold -> taps += at to hold })
            }
        }

        composeRule.onNodeWithContentDescription(RHYTHM_TAP_DESCRIPTION).performTouchInput {
            down(center)
            up()
        }

        assertTrue(taps.isEmpty())
        composeRule.onNodeWithText("Play the tune to tap its rhythm").assertExists()
    }

    @Test
    fun `the picker lists the tune's patterns first, then recent ones, then by name, ignoring the dance`() {
        val patterns =
            listOf(
                RhythmPatternEntity(1, "123-et-45678", "SSSSSSSSS"),
                RhythmPatternEntity(2, "1-3", "SS", lastUsedAt = 50),
                RhythmPatternEntity(3, "m123", "LSSS"),
                RhythmPatternEntity(4, "mm123123", "LLSSSSSS", lastUsedAt = 10),
                RhythmPatternEntity(5, "broken", "X"),
            )
        val sessions =
            listOf(
                RhythmSessionEntity("a", "m", mine = false, createdAt = null, tagIds = "3,4", tapCount = 9),
                RhythmSessionEntity("b", "m", mine = true, createdAt = null, tagIds = "3,3", tapCount = 4),
            )

        val order = pickerOrder(patterns, sessions).map { it.name }

        assertEquals(listOf("m123", "mm123123", "1-3", "123-et-45678"), order)
    }

    @Test
    fun `a session line names its patterns in order without repeats`() {
        val line =
            sessionLine(
                RhythmSessionEntity("a", "m", mine = true, createdAt = null, tagIds = "3,3,4,9", tapCount = 120),
                names = mapOf(3L to "m123", 4L to "mm123123"),
            )
        assertEquals("m123 → mm123123 → #9 · 120 taps", line)
    }
}
