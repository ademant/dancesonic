package org.dancesonic.player.ui

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/**
 * Reads a QR code from one camera frame's brightness (the Y plane of a YUV frame), or returns null when the frame holds
 * none that can be read (#190). [rowStride] is the length of one row in [luminance], which may be wider than [width].
 */
internal fun decodeQr(
    luminance: ByteArray,
    rowStride: Int,
    width: Int,
    height: Int,
): String? {
    val source = PlanarYUVLuminanceSource(luminance, rowStride, height, 0, 0, width, height, false)
    return try {
        QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)), HINTS).text
    } catch (ignored: ReaderException) {
        // Most frames hold no readable code: the camera is still moving or focusing.
        null
    }
}

private val HINTS = mapOf(DecodeHintType.TRY_HARDER to true)
