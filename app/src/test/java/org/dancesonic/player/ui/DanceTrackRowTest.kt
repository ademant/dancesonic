package org.dancesonic.player.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.dancesonic.player.data.db.TrackEntity
import org.dancesonic.player.data.db.TrackWithTempo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The dance row layout: title, then artist/BPM/length columns, then shoes, with the row menu at the right. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1000dp")
class DanceTrackRowTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun row(
        userBpm: Int? = 180,
        bpm: Int? = 90,
    ) = TrackWithTempo(
        track =
            TrackEntity(
                id = "s-1",
                albumId = "al-1",
                artistName = "Ada",
                title = "One",
                trackNumber = 1,
                durationSec = 200,
                mbid = "rec-1",
                syncedAt = 1L,
                bpm = bpm,
                userBpm = userBpm,
            ),
        tempoBpm = userBpm ?: bpm,
    )

    private fun showRow(row: TrackWithTempo) {
        composeRule.setContent {
            MaterialTheme {
                TrackRow(
                    row = row,
                    shoes = TrackShoes("Shoes 4"),
                    actions = TrackRowActions({}, {}, {}),
                    tabularDetails = true,
                )
            }
        }
    }

    @Test
    fun `the artist takes half the detail line and BPM and length share the rest`() {
        showRow(row())

        composeRule.onNodeWithText("One").assertIsDisplayed()
        composeRule.onNodeWithText("Shoes 4").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("More actions for One").assertIsDisplayed()
        val artist = composeRule.onNodeWithText("Ada", useUnmergedTree = true).getBoundsInRoot()
        val bpm = composeRule.onNodeWithText("180 BPM", useUnmergedTree = true).getBoundsInRoot()
        val length = composeRule.onNodeWithText("3:20", useUnmergedTree = true).getBoundsInRoot()

        assertTrue("artist overlaps BPM", artist.right <= bpm.left)
        assertTrue("BPM overlaps length", bpm.right <= length.left)
        val artistWidth = (artist.right - artist.left).value
        val bpmWidth = (bpm.right - bpm.left).value
        val lengthWidth = (length.right - length.left).value
        assertTrue("artist column $artistWidth should be twice $bpmWidth", artistWidth > bpmWidth * 1.5f)
        assertEquals(bpmWidth, lengthWidth, 1f)
    }

    @Test
    fun `without a listener's BPM the row shows the tempo read from the server`() {
        showRow(row(userBpm = null, bpm = 123))

        composeRule.onNodeWithText("123 BPM").assertIsDisplayed()
    }

    @Test
    fun `the sort menu offers BPM in both directions and shoes`() {
        composeRule.setContent {
            MaterialTheme {
                DanceTracksBar(
                    crumbs = listOf(Crumb("Dance", current = false) {}, Crumb("Waltz", current = true)),
                    sort = TrackSort.ARTIST_TITLE,
                    canPlay = true,
                    onPlayAll = {},
                    onSort = {},
                )
            }
        }

        composeRule.onNodeWithText("Sort: Artist").performClick()
        composeRule.onNodeWithText("BPM asc").assertIsDisplayed()
        composeRule.onNodeWithText("BPM desc").assertIsDisplayed()
        composeRule.onNodeWithText("Shoes").assertIsDisplayed()
    }

    @Test
    fun `a listener's BPM is accented while a server BPM uses the normal color`() {
        val seen = mutableListOf<Pair<Color, Color>>()
        composeRule.setContent {
            MaterialTheme {
                val colors = MaterialTheme.colorScheme
                seen += bpmColor(180, colors) to colors.primary
                seen += bpmColor(null, colors) to colors.onSurfaceVariant
            }
        }

        assertEquals(2, seen.size)
        assertEquals(seen[0].second, seen[0].first)
        assertEquals(seen[1].second, seen[1].first)
    }
}
