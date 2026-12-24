package org.dancesonic.player.ui

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A scan could not run. The message is for the user and says what to do instead. */
class QrScanException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** How an in-app camera scan ended (#190). */
sealed interface CameraScanResult {
    data class Code(
        val value: String,
    ) : CameraScanResult

    /** The user closed the scanner. */
    data object Cancelled : CameraScanResult

    /** The user did not allow the camera. */
    data object CameraRefused : CameraScanResult
}

/** An in-app scan waiting for the camera dialog to answer. */
class PendingCameraScan internal constructor(
    internal val complete: (CameraScanResult) -> Unit,
)

/**
 * Scans pairing and connection codes (#190). With Google Play services, Google's code scanner runs in Play services
 * and the app needs no camera permission. Without it, as on GrapheneOS without sandboxed Google Play, the scan runs in
 * the app: [CameraScanHost] asks for the camera when the scan starts and shows the camera.
 *
 * Which one is used is decided once, when the app starts: [playServicesAvailable].
 */
class QrScanner(
    val playServicesAvailable: Boolean,
    private val playScan: suspend () -> String?,
    /** Gives the camera permission back after an in-app scan that had it (#192). */
    private val releaseCamera: () -> Unit = {},
) {
    /** The in-app scan the camera dialog should serve, or null. Read by [CameraScanHost]. */
    var pending: PendingCameraScan? by mutableStateOf(null)
        private set

    /** The scanned text, or null when the user closed the scanner. Throws [QrScanException] when no scan can run. */
    suspend fun scan(): String? = if (playServicesAvailable) scanWithPlayServices() else scanWithCamera()

    /** Ends the in-app scan with [result]. Called by the camera dialog; does nothing when no scan waits. */
    fun finish(result: CameraScanResult) {
        val scan = pending ?: return
        pending = null
        scan.complete(result)
    }

    @Suppress("TooGenericExceptionCaught") // Play services reports scanner failures without a common type.
    private suspend fun scanWithPlayServices(): String? =
        try {
            playScan()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw QrScanException(PLAY_SCANNER_FAILED, e)
        }

    private suspend fun scanWithCamera(): String? {
        // A second tap while the dialog is open ends the first scan, so only one waits for the camera.
        finish(CameraScanResult.Cancelled)
        val result =
            suspendCancellableCoroutine { cont ->
                val scan = PendingCameraScan { if (cont.isActive) cont.resume(it) }
                pending = scan
                cont.invokeOnCancellation { if (pending === scan) pending = null }
            }
        return when (result) {
            is CameraScanResult.Code -> result.value.also { releaseCamera() }
            CameraScanResult.Cancelled -> null.also { releaseCamera() }
            CameraScanResult.CameraRefused -> throw QrScanException(CAMERA_REFUSED)
        }
    }

    companion object {
        const val PLAY_SCANNER_FAILED =
            "The Google code scanner did not start. Try again in a minute, or connect without scanning."
        const val CAMERA_REFUSED =
            "Scanning needs the camera. Allow it when asked, or connect without scanning."
    }
}

/** The app's scanner. Provided at the root of the app, with [CameraScanHost] beside it. */
val LocalQrScanner = staticCompositionLocalOf<QrScanner> { error("No QrScanner provided") }

/** A [QrScanner] for this app, with Play services checked once. Nothing is asked of the user here. */
@Composable
fun rememberQrScanner(): QrScanner {
    val context = LocalContext.current.applicationContext
    return remember {
        QrScanner(
            playServicesAvailable = hasPlayServices(context),
            playScan = { scanQrCode(context) },
            releaseCamera = { releaseCameraPermission(context) },
        )
    }
}

/**
 * Gives the camera permission back (#192): the app needs it only to read one code. Android takes it back once the app
 * has left the foreground and nothing of it runs, and then ends the app's process, as it does for an "Only this time"
 * grant; playback keeps the app running until it stops. Does nothing when the permission is gone already. Android 10
 * to 12 have no such call: there the permission stays until the user removes it.
 */
internal fun releaseCameraPermission(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.revokeSelfPermissionOnKill(Manifest.permission.CAMERA)
    }
}

/** True when Google Play services can run Google's code scanner. A check on the phone only; nothing is sent. */
private fun hasPlayServices(context: Context): Boolean =
    GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS

/**
 * Scans a code and connects with it. A cancelled scan does nothing. A code for a server on the local network asks for
 * that permission first (#124).
 */
internal suspend fun ConnectViewModel.scanAndConnect(
    scanner: QrScanner,
    localNetwork: LocalNetworkRequest,
) {
    try {
        scanner.scan()?.let { code ->
            localNetwork.ensureFor(scannedServer(code, allowCleartext.value))
            connectFromScan(code)
        }
    } catch (e: QrScanException) {
        reportError(e.message.orEmpty())
    }
}

/** Scans a DanceBrainz pairing code and signs in with it. A cancelled scan does nothing; a failure is reported. */
suspend fun DanceBrainzViewModel.scanAndSignIn(scanner: QrScanner) {
    try {
        scanner.scan()?.let { signInWithCode(it) }
    } catch (e: QrScanException) {
        reportError(e.message.orEmpty())
    }
}

/**
 * Opens the Google code scanner (runs in Play services, so the app needs no camera permission).
 * Returns the QR payload, or null if the user closed the scanner without a result.
 */
private suspend fun scanQrCode(context: Context): String? =
    suspendCancellableCoroutine { cont ->
        val options =
            GmsBarcodeScannerOptions
                .Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .build()
        GmsBarcodeScanning
            .getClient(context, options)
            .startScan()
            .addOnSuccessListener { barcode -> cont.resume(barcode.rawValue) }
            .addOnCanceledListener { cont.resume(null) }
            .addOnFailureListener { error -> cont.resumeWithException(error) }
    }
