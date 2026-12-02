package org.dancesonic.player.playback

import android.media.AudioDeviceInfo
import org.dancesonic.player.dance.StepPlayback
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackRouteTest {
    @Test
    fun `a headset wins over the speaker, and Bluetooth over a wire`() {
        val speaker = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        val wired = AudioDeviceInfo.TYPE_WIRED_HEADPHONES
        val bluetooth = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP

        assertEquals(StepPlayback.SPEAKER, routeOf(listOf(speaker)))
        assertEquals(StepPlayback.WIRED, routeOf(listOf(speaker, wired)))
        assertEquals(StepPlayback.BLUETOOTH, routeOf(listOf(speaker, wired, bluetooth)))
        assertEquals(StepPlayback.BLUETOOTH, routeOf(listOf(AudioDeviceInfo.TYPE_BLE_HEADSET)))
        assertEquals(StepPlayback.WIRED, routeOf(listOf(AudioDeviceInfo.TYPE_USB_HEADSET)))
        assertEquals(StepPlayback.OTHER, routeOf(listOf(AudioDeviceInfo.TYPE_HDMI)))
        assertEquals(StepPlayback.UNKNOWN, routeOf(emptyList()))
    }
}
