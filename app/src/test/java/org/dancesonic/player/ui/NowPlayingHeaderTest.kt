package org.dancesonic.player.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.dancesonic.player.AppContainer
import org.dancesonic.player.data.TrackDetail
import org.dancesonic.player.data.db.TrackEntity
import org.dancesonic.player.testsupport.TestViewModelHost
import org.dancesonic.player.testsupport.closeForTest
import org.dancesonic.player.testsupport.newTestContainer
import org.dancesonic.player.testsupport.resetDatabase
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The BPM tap area in the expanded player follows the config setting (#173). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NowPlayingHeaderTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var container: AppContainer
    private val host = TestViewModelHost()

    private val detail =
        TrackDetail(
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
                    userBpm = 118,
                ),
            albumName = "First",
            bpm = 118,
            danceTypes = emptyList(),
            userBpm = 118,
        )

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        container = newTestContainer()
        runBlocking { container.resetDatabase() }
    }

    @After
    fun tearDown() {
        host.clear()
        container.closeForTest()
        Dispatchers.resetMain()
    }

    private fun show(showTapBpm: Boolean) {
        val playback = host.create { PlaybackSettingsViewModel(container) }
        val library = host.create { LibraryViewModel(container) }
        composeRule.setContent {
            MaterialTheme { NowPlayingHeader(detail, library, playback, showTapBpm = showTapBpm) }
        }
    }

    @Test
    fun `with the setting off the tap area is missing`() {
        show(showTapBpm = false)

        composeRule.onNodeWithText("One").assertExists()
        composeRule.onAllNodesWithContentDescription(TAP_DESCRIPTION).assertCountEquals(0)
    }

    @Test
    fun `with the setting on the tap area is shown`() {
        show(showTapBpm = true)

        composeRule.onNodeWithContentDescription(TAP_DESCRIPTION).assertExists()
    }

    private companion object {
        const val TAP_DESCRIPTION = "Tap the beat to guess this track's tempo"
    }
}
