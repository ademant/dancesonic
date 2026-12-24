package org.dancesonic.player.ui

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class QrDecoderTest {
    @Test
    fun `a pairing code in a camera frame is read, with rows wider than the image`() {
        val code = "dancesonic://pair?server=https%3A%2F%2Fmusic.example.org&token=abc123"
        val frame = frameWith(code)

        assertEquals(code, decodeQr(frame, ROW_STRIDE, WIDTH, HEIGHT))
    }

    @Test
    fun `a frame without a code gives nothing`() {
        val noise = Random(7).nextBytes(ROW_STRIDE * HEIGHT)

        assertNull(decodeQr(noise, ROW_STRIDE, WIDTH, HEIGHT))
    }

    /**
     * The Y plane of a camera frame: a grey picture whose rows are padded past its width, with the code in it, dark on
     * light, away from the corners.
     */
    private fun frameWith(text: String): ByteArray {
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, CODE_SIZE, CODE_SIZE)
        val frame = ByteArray(ROW_STRIDE * HEIGHT) { GREY }
        for (y in 0 until CODE_SIZE) {
            for (x in 0 until CODE_SIZE) {
                frame[(y + CODE_TOP) * ROW_STRIDE + x + CODE_LEFT] = if (matrix[x, y]) DARK else LIGHT
            }
        }
        return frame
    }

    private companion object {
        const val WIDTH = 640
        const val HEIGHT = 480
        const val ROW_STRIDE = 704
        const val CODE_SIZE = 160
        const val CODE_LEFT = 150
        const val CODE_TOP = 100
        const val DARK: Byte = 20
        const val LIGHT: Byte = -26 // 230 as an unsigned byte
        const val GREY: Byte = -128 // 128 as an unsigned byte
    }
}
