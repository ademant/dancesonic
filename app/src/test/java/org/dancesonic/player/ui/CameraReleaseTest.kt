package org.dancesonic.player.ui

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class CameraReleaseTest {
    /** Records the permissions the app asks to give back, instead of giving them back. */
    private class RecordingContext(
        base: Context,
    ) : ContextWrapper(base) {
        val revoked = mutableListOf<String>()

        override fun revokeSelfPermissionOnKill(permName: String) {
            revoked += permName
        }
    }

    @Test
    @Config(sdk = [33])
    fun `from Android 13 the camera permission is given back`() {
        val context = RecordingContext(ApplicationProvider.getApplicationContext())

        releaseCameraPermission(context)

        assertEquals(listOf(Manifest.permission.CAMERA), context.revoked)
    }

    @Test
    @Config(sdk = [29])
    fun `on Android 10 to 12 nothing is asked, since there is no way to give it back`() {
        val context = RecordingContext(ApplicationProvider.getApplicationContext())

        releaseCameraPermission(context)

        assertEquals(emptyList<String>(), context.revoked)
    }
}
