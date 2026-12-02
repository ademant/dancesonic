package org.dancesonic.player.playback

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import org.dancesonic.player.dance.StepPlayback

/**
 * How the phone plays sound right now, for a dance step session (#178): over Bluetooth, a wire, the speaker, or
 * something else. Android publishes no output delay for media playback, so the latency is left null; the analysis
 * allows for the delay by route.
 */
class PlaybackRouteReader(
    context: Context,
) {
    private val audio: AudioManager? = context.applicationContext.getSystemService(AudioManager::class.java)

    fun current(): StepPlayback {
        val manager = audio ?: return StepPlayback(StepPlayback.UNKNOWN)
        val types =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                manager.getAudioDevicesForAttributes(MEDIA).map { it.type }
            } else {
                manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }
            }
        return StepPlayback(routeOf(types))
    }

    private companion object {
        val MEDIA: AudioAttributes =
            AudioAttributes
                .Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
    }
}

/**
 * The route for the output device types in [types]. On Android 13 and later these are the devices media plays on; on
 * older versions they are all connected outputs, and Android sends media to a headset over the speaker, so a
 * Bluetooth or wired headset wins.
 */
internal fun routeOf(types: List<Int>): String =
    when {
        types.isEmpty() -> StepPlayback.UNKNOWN
        types.any { it in BLUETOOTH_TYPES } -> StepPlayback.BLUETOOTH
        types.any { it in WIRED_TYPES } -> StepPlayback.WIRED
        types.any { it == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER } -> StepPlayback.SPEAKER
        else -> StepPlayback.OTHER
    }

private val BLUETOOTH_TYPES =
    setOf(
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLE_SPEAKER,
        AudioDeviceInfo.TYPE_BLE_BROADCAST,
    )

private val WIRED_TYPES =
    setOf(
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_LINE_ANALOG,
        AudioDeviceInfo.TYPE_LINE_DIGITAL,
    )
