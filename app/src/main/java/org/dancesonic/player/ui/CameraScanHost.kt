package org.dancesonic.player.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Provides the app's code scanner to [content], the screens that scan (#190), with the scanner's camera dialog beside
 * them, so a scan from any screen can show it.
 */
@Composable
fun WithQrScanner(content: @Composable () -> Unit) {
    val scanner = rememberQrScanner()
    CompositionLocalProvider(LocalQrScanner provides scanner, content)
    CameraScanHost(scanner)
}

/**
 * Serves [scanner]'s in-app scans (#190): asks for the camera when a scan starts, unless it is allowed already, then
 * shows the camera until a code is read or the user closes it. The scanner gives the permission back afterwards (#192),
 * and Android offers "Only this time" in its prompt. Shows nothing while no scan waits.
 */
@Composable
fun CameraScanHost(scanner: QrScanner) {
    val context = LocalContext.current
    val pending = scanner.pending
    var granted by remember(pending) { mutableStateOf(cameraAllowed(context)) }
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
            if (allowed) granted = true else scanner.finish(CameraScanResult.CameraRefused)
        }
    if (pending == null) return
    LaunchedEffect(pending) {
        if (!granted) launcher.launch(Manifest.permission.CAMERA)
    }
    if (granted) {
        CameraScanDialog(
            onCode = { scanner.finish(CameraScanResult.Code(it)) },
            onCancel = { scanner.finish(CameraScanResult.Cancelled) },
        )
    }
}

private fun cameraAllowed(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

/** The camera, full screen, reading every frame for a QR code. The first code read ends it. */
@Composable
private fun CameraScanDialog(
    onCode: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView =
        remember {
            // A TextureView, which a dialog window shows reliably; a SurfaceView may stay black there.
            PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE }
        }
    val currentOnCode by rememberUpdatedState(onCode)
    var failed by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val camera = CameraBinding(context, lifecycleOwner, previewView, onCode = { currentOnCode(it) })
        camera.start(onFailure = { failed = true })
        onDispose { camera.stop() }
    }

    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Point the camera at the pairing code", style = MaterialTheme.typography.titleMedium)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
                }
                if (failed) {
                    Text(
                        "The camera could not be opened. Connect without scanning instead.",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Button(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
            }
        }
    }
}

/** Binds the back camera's preview and frames to [owner], and reads each frame for a QR code off the main thread. */
private class CameraBinding(
    private val context: Context,
    private val owner: LifecycleOwner,
    previewView: PreviewView,
    private val onCode: (String) -> Unit,
) {
    private val analyzer = Executors.newSingleThreadExecutor()
    private val main = ContextCompat.getMainExecutor(context)
    private val found = AtomicBoolean(false)
    private val provider = ProcessCameraProvider.getInstance(context)
    private val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
    private val analysis =
        ImageAnalysis
            .Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
            .also { it.setAnalyzer(analyzer, ::read) }

    @Suppress("TooGenericExceptionCaught") // CameraX reports an unavailable camera with several exception types.
    fun start(onFailure: () -> Unit) {
        provider.addListener({
            try {
                provider.get().bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (e: Exception) {
                Log.d(TAG, "Camera not bound: ${e.javaClass.simpleName}")
                onFailure()
            }
        }, main)
    }

    fun stop() {
        analysis.clearAnalyzer()
        provider.addListener({ runCatching { provider.get().unbind(preview, analysis) } }, main)
        analyzer.shutdown()
    }

    private fun read(image: ImageProxy) {
        val text =
            image.use {
                val plane = it.planes[0]
                val buffer = plane.buffer
                val bytes = ByteArray(buffer.remaining()).also { out -> buffer.get(out) }
                decodeQr(bytes, plane.rowStride, it.width, it.height)
            }
        if (text != null && found.compareAndSet(false, true)) main.execute { onCode(text) }
    }

    private companion object {
        const val TAG = "CameraScan"
    }
}
