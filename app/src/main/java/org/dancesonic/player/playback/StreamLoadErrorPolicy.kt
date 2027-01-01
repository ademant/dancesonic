package org.dancesonic.player.playback

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy

/**
 * Retries a stream for longer when the connection fails, as on a train or when Wi-Fi hands over to mobile data:
 * after [networkDelaysMs] (about half a minute in all) the error reaches the player, and [ErrorRecovery] takes over.
 * Other errors keep Media3's rules; an HTTP error or a broken file fails at once.
 */
@UnstableApi
internal class StreamLoadErrorPolicy(
    private val networkDelaysMs: LongArray = NETWORK_RETRY_DELAYS_MS,
) : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
        if (loadErrorInfo.exception.hasNetworkCause()) {
            networkDelaysMs.getOrNull(loadErrorInfo.errorCount - 1) ?: C.TIME_UNSET
        } else {
            super.getRetryDelayMsFor(loadErrorInfo)
        }

    // The loader gives up after this many errors whatever the delay says, so it must allow every network retry.
    override fun getMinimumLoadableRetryCount(dataType: Int): Int =
        maxOf(networkDelaysMs.size, super.getMinimumLoadableRetryCount(dataType))

    private companion object {
        val NETWORK_RETRY_DELAYS_MS = longArrayOf(1_000L, 2_000L, 4_000L, 8_000L, 15_000L)
    }
}
