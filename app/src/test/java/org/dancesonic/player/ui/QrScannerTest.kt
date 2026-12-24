package org.dancesonic.player.ui

import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrScannerTest {
    @Test
    fun `with Play services the Google scanner is used and the camera is never asked for`() =
        runTest {
            val scanner = QrScanner(playServicesAvailable = true) { "code-1" }

            assertEquals("code-1", scanner.scan())
            assertNull(scanner.pending)
        }

    @Test
    fun `a Google scanner that fails says how to go on`() =
        runTest {
            val scanner = QrScanner(playServicesAvailable = true) { error("module not downloaded") }

            val failure = runCatching { scanner.scan() }.exceptionOrNull()

            assertTrue(failure is QrScanException)
            assertEquals(QrScanner.PLAY_SCANNER_FAILED, failure?.message)
        }

    @Test
    fun `without Play services the scan waits for the camera and returns the code it reads`() =
        runTest {
            val scanner = cameraScanner()

            val scan = async { scanner.scan() }
            runCurrent()
            assertNotNull(scanner.pending)
            scanner.finish(CameraScanResult.Code("code-2"))

            assertEquals("code-2", scan.await())
            assertNull(scanner.pending)
        }

    @Test
    fun `closing the camera gives no code and no error`() =
        runTest {
            val scanner = cameraScanner()

            val scan = async { scanner.scan() }
            runCurrent()
            scanner.finish(CameraScanResult.Cancelled)

            assertNull(scan.await())
        }

    @Test
    fun `a refused camera says how to connect without scanning`() =
        runTest {
            val scanner = cameraScanner()

            val scan = async { runCatching { scanner.scan() }.exceptionOrNull() }
            runCurrent()
            scanner.finish(CameraScanResult.CameraRefused)

            val failure = scan.await()
            assertTrue(failure is QrScanException)
            assertEquals(QrScanner.CAMERA_REFUSED, failure?.message)
        }

    @Test
    fun `a second scan ends the first, so only one waits for the camera`() =
        runTest {
            val scanner = cameraScanner()

            val first = async { scanner.scan() }
            runCurrent()
            val second = async { scanner.scan() }
            runCurrent()
            scanner.finish(CameraScanResult.Code("code-3"))

            assertNull(first.await())
            assertEquals("code-3", second.await())
        }

    @Test
    fun `a scan that is given up leaves no camera waiting`() =
        runTest {
            val scanner = cameraScanner()

            val scan = async { scanner.scan() }
            runCurrent()
            scan.cancel()
            runCurrent()

            assertNull(scanner.pending)
        }

    private fun cameraScanner() = QrScanner(playServicesAvailable = false) { error("Play services is not used") }
}
