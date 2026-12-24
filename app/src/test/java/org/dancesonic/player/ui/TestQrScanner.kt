package org.dancesonic.player.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider

/** Provides a code scanner that reads nothing, for a screen composed on its own in a test, without the app's root. */
@Composable
internal fun WithTestQrScanner(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalQrScanner provides QrScanner(playServicesAvailable = true, playScan = { null }),
        content,
    )
}
