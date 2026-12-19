package org.dancesonic.player.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.dancesonic.player.AppContainer
import org.dancesonic.player.dance.DancePath
import org.dancesonic.player.dance.DancePathItem
import org.dancesonic.player.data.DanceScope
import org.dancesonic.player.data.db.TrackEntity
import org.dancesonic.player.testsupport.TestViewModelHost
import org.dancesonic.player.testsupport.closeForTest
import org.dancesonic.player.testsupport.newTestContainer
import org.dancesonic.player.testsupport.resetDatabase
import org.dancesonic.player.testsupport.seedOneAlbum
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Dance tab browses a dance's parts (#182), and keeps same-named parts of different dances apart. */
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1600dp")
class DanceHierarchyScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var container: AppContainer
    private val host = TestViewModelHost()

    private val gavotte = DancePathItem(22, "Gavotte")
    private val montagnes = DancePathItem(23, "Gavotte des Montagnes")
    private val aven = DancePathItem(210, "Gavotte de l'Aven")

    private fun path(vararg items: DancePathItem) = DancePath(items.toList())

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        container = newTestContainer()
        runBlocking {
            container.resetDatabase()
            container.seedOneAlbum()
            container.database.trackDao().upsertAll(
                listOf("Two", "Three", "Four").mapIndexed { i, title ->
                    TrackEntity(
                        id = "s-${i + 2}",
                        albumId = "al-1",
                        artistName = "Ada",
                        title = title,
                        trackNumber = i + 2,
                        durationSec = 200,
                        mbid = "rec-${i + 2}",
                        syncedAt = 1L,
                    )
                },
            )
            val dances = container.database.danceMetadataDao()
            val tonSimple = path(gavotte, montagnes, DancePathItem(24, "ton simple"))
            val avenTonSimple = path(gavotte, aven, DancePathItem(211, "Ton simple"))
            dances.replaceDances("rec-1", listOf("ton simple"), listOf(tonSimple), 1L)
            dances.replaceDances("rec-2", listOf("Ton simple"), listOf(avenTonSimple), 1L)
            dances.replaceDances("rec-3", listOf("Gavotte des Montagnes"), listOf(path(gavotte, montagnes)), 1L)
            // One track in two parts of the same dance is still one track of that dance.
            dances.replaceDances(
                "rec-4",
                listOf("tamm-kreizh", "ton simple"),
                listOf(path(gavotte, montagnes, DancePathItem(25, "tamm-kreizh")), tonSimple),
                1L,
            )
        }
    }

    @After
    fun tearDown() {
        host.clear()
        container.closeForTest()
        Dispatchers.resetMain()
    }

    private fun open() {
        val library = host.create { LibraryViewModel(container) }
        val playlists = host.create { PlaylistViewModel(container) }
        composeRule.setContent {
            MaterialTheme { DanceScreen(library, container.player, playlists, onOpenConfig = {}) { _, _ -> } }
        }
        tap("G · 1")
        tap("Gavotte")
    }

    private fun tap(text: String) {
        composeRule.waitUntilAtLeastOneExists(hasText(text))
        composeRule.onNodeWithText(text).performClick()
    }

    private fun assertShown(vararg texts: String) = texts.forEach { composeRule.waitUntilAtLeastOneExists(hasText(it)) }

    private fun assertGone(text: String) = composeRule.onNodeWithText(text).assertDoesNotExist()

    @Test
    fun `a dance opens on its parts, and a part on its own tracks only`() {
        open()
        assertShown("All tracks", "Gavotte de l'Aven", "Gavotte des Montagnes")

        tap("Gavotte des Montagnes")
        assertShown("All tracks", "Gavotte des Montagnes as a whole", "ton simple", "tamm-kreizh")

        tap("ton simple")
        assertShown("One", "Four")
        assertGone("Two")
        assertGone("Three")
    }

    @Test
    fun `All tracks lists the dance with its parts, as a whole only the dance itself`() {
        open()
        tap("Gavotte des Montagnes")
        tap("All tracks")
        assertShown("One", "Three", "Four")
        assertGone("Two")

        // The path leads back up one level.
        tap("Gavotte des Montagnes")
        tap("Gavotte des Montagnes as a whole")
        assertShown("Three")
        assertGone("One")
    }

    @Test
    fun `tracks of a dance with its parts are each read once`() {
        val tracks =
            runBlocking { container.library.tracksForDances(DanceScope(listOf(23L, 24L, 25L), emptyList())).first() }

        assertEquals(listOf("Four", "One", "Three"), tracks.map { it.track.title })
    }
}
