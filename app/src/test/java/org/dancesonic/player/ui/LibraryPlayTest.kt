package org.dancesonic.player.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.dancesonic.player.AppContainer
import org.dancesonic.player.data.db.AlbumEntity
import org.dancesonic.player.data.db.ArtistEntity
import org.dancesonic.player.data.db.TrackEntity
import org.dancesonic.player.testsupport.TestViewModelHost
import org.dancesonic.player.testsupport.closeForTest
import org.dancesonic.player.testsupport.newTestContainer
import org.dancesonic.player.testsupport.resetDatabase
import org.dancesonic.player.testsupport.seedOneAlbum
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Play in the Library: an open artist plays all its albums, one after the other, as one queue; an open album plays
 * its own tracks. The root has no Play.
 */
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LibraryPlayTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var container: AppContainer
    private val host = TestViewModelHost()
    private val started = mutableListOf<Pair<List<String>, Int>>()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        container = newTestContainer()
        runBlocking {
            container.resetDatabase()
            // Ada: "Night" (1999) with One, and an older "Dawn" (1990) with Two and Three, stored out of order.
            container.seedOneAlbum()
            container.database.albumDao().upsertAll(
                listOf(AlbumEntity(id = "al-2", artistId = "ar-1", name = "Dawn", year = 1990, syncedAt = 1L)),
            )
            container.database.trackDao().upsertAll(
                listOf(track("s-3", "al-2", "Three", 2), track("s-2", "al-2", "Two", 1)),
            )
            // Another artist's album must stay out of Ada's queue.
            container.database.artistDao().upsertAll(listOf(ArtistEntity(id = "ar-2", name = "Bo", syncedAt = 1L)))
            container.database.albumDao().upsertAll(
                listOf(AlbumEntity(id = "al-3", artistId = "ar-2", name = "Noon", year = 1995, syncedAt = 1L)),
            )
            container.database.trackDao().upsertAll(listOf(track("s-9", "al-3", "Other", 1)))
        }
    }

    @After
    fun tearDown() {
        host.clear()
        container.closeForTest()
        Dispatchers.resetMain()
    }

    private fun track(
        id: String,
        albumId: String,
        title: String,
        number: Int,
    ) = TrackEntity(
        id = id,
        albumId = albumId,
        artistName = "Ada",
        title = title,
        trackNumber = number,
        durationSec = 200,
        mbid = null,
        syncedAt = 1L,
    )

    private fun openLibrary() {
        val library = host.create { LibraryViewModel(container) }
        val playlists = host.create { PlaylistViewModel(container) }
        val connect = host.create { ConnectViewModel(container) }
        composeRule.setContent {
            MaterialTheme {
                LibraryScreen(library, container.player, playlists, connect) { tracks, index ->
                    started += tracks.map { it.track.title } to index
                }
            }
        }
        composeRule.waitUntilAtLeastOneExists(hasText("A · 1"))
    }

    private fun openAda() {
        composeRule.onNodeWithText("A · 1").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Ada"))
        composeRule.onNodeWithText("Ada").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Night"))
    }

    @Test
    fun `the library root has no Play`() {
        openLibrary()

        composeRule.onAllNodesWithText("Play").assertCountEquals(0)
    }

    @Test
    fun `Play on an artist queues all its albums in the order they are listed`() {
        openLibrary()
        openAda()

        composeRule.waitUntilAtLeastOneExists(hasText("Play") and isEnabled())
        composeRule.onNodeWithText("Play").performClick()

        assertEquals(listOf("Two", "Three", "One") to 0, started.last())
    }

    @Test
    fun `Play on an album queues only that album`() {
        openLibrary()
        openAda()
        composeRule.onNodeWithText("Dawn").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Three"))

        composeRule.onNodeWithText("Play").performClick()

        assertEquals(listOf("Two", "Three") to 0, started.last())
    }

    @Test
    fun `Play is off for an artist without tracks`() {
        runBlocking {
            container.database.artistDao().upsertAll(listOf(ArtistEntity(id = "ar-3", name = "Cy", syncedAt = 1L)))
        }
        openLibrary()
        composeRule.onNodeWithText("C · 1").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Cy"))
        composeRule.onNodeWithText("Cy").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("No albums for this artist."))

        composeRule.onNodeWithText("Play").assertIsNotEnabled().performClick()
        assertTrue(started.isEmpty())
    }
}
