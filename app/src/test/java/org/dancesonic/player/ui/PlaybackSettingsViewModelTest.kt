package org.dancesonic.player.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.dancesonic.player.AppContainer
import org.dancesonic.player.playback.PlaybackMath
import org.dancesonic.player.playback.TempoMode
import org.dancesonic.player.testsupport.TestViewModelHost
import org.dancesonic.player.testsupport.closeForTest
import org.dancesonic.player.testsupport.newTestContainer
import org.dancesonic.player.testsupport.resetDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlaybackSettingsViewModelTest {
    private lateinit var container: AppContainer
    private val host = TestViewModelHost()

    @Before
    fun setUp() =
        runTest {
            Dispatchers.setMain(UnconfinedTestDispatcher())
            container = newTestContainer()
            container.resetDatabase()
        }

    @After
    fun tearDown() {
        host.clear()
        // Closing stops the container's background work first, so nothing of it reads the closed database.
        container.closeForTest()
        Dispatchers.resetMain()
    }

    @Test
    fun `a tapped tempo switches to BPM mode and sets the target`() =
        runTest {
            val vm = host.create { PlaybackSettingsViewModel(container) }

            vm.applyTappedBpm(134)

            val settings = vm.settings.first { it.targetBpm == 134 }
            assertEquals(TempoMode.Bpm, settings.tempoMode)
        }

    @Test
    fun `a tapped tempo above 180 is kept`() =
        runTest {
            val vm = host.create { PlaybackSettingsViewModel(container) }

            vm.applyTappedBpm(240)

            val settings = vm.settings.first { it.targetBpm == 240 }
            assertEquals(TempoMode.Bpm, settings.tempoMode)
        }

    @Test
    fun `a tapped tempo outside the player bar range is limited`() =
        runTest {
            val vm = host.create { PlaybackSettingsViewModel(container) }

            vm.applyTappedBpm(400)

            val settings = vm.settings.first { it.targetBpm == PlaybackMath.MAX_TARGET_BPM }
            assertEquals(TempoMode.Bpm, settings.tempoMode)
        }
}
