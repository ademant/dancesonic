package org.dancesonic.player.playback

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import kotlinx.coroutines.runBlocking
import org.dancesonic.player.testsupport.newTestContainer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlaybackSettingsStoreTest {
    private val store = newTestContainer().playbackSettingsStore

    @Test
    fun `the defaults are multiplier mode, no ReplayGain and a 120 BPM target`() =
        runBlocking {
            store.settings.test {
                assertEquals(PlaybackSettings(), awaitItem())
            }
        }

    @Test
    fun `saved choices are read back`() =
        runBlocking {
            val saved =
                PlaybackSettings(
                    replayGain = true,
                    tempoMode = TempoMode.Bpm,
                    multiplier = 0.75f,
                    targetBpm = 140,
                )
            store.save(saved)
            store.settings.test {
                assertEquals(saved, awaitItem())
            }
        }

    @Test
    fun `the BPM tap field is shown by default and a hidden field is read back`() =
        runBlocking {
            store.settings.test {
                assertTrue(awaitItem().showTapBpm)
            }
            store.save(PlaybackSettings(showTapBpm = false))
            store.settings.test {
                assertFalse(awaitItem().showTapBpm)
            }
        }

    @Test
    fun `the dance step tap field is hidden by default and a shown field is read back`() =
        runBlocking {
            store.settings.test {
                assertFalse(awaitItem().showStepTaps)
            }
            store.save(PlaybackSettings(showStepTaps = true))
            store.settings.test {
                assertTrue(awaitItem().showStepTaps)
            }
        }

    @Test
    fun `a tap target is saved without asking the player to retime the track`() =
        runBlocking {
            // An isolated store: the app's collector would otherwise consume the flag as soon as it is saved.
            val context: Context = ApplicationProvider.getApplicationContext()
            val quietStore =
                PlaybackSettingsStore(
                    PreferenceDataStoreFactory.create {
                        File(context.cacheDir, "test-quiet-${UUID.randomUUID()}.preferences_pb")
                    },
                )
            assertTrue(quietStore.consumeApplyToPlayback())
            quietStore.saveWithoutPlaybackChange(PlaybackSettings(tempoMode = TempoMode.Bpm, targetBpm = 134))
            assertFalse(quietStore.consumeApplyToPlayback())
            quietStore.save(PlaybackSettings(multiplier = 1.1f))
            assertTrue(quietStore.consumeApplyToPlayback())
        }
}
