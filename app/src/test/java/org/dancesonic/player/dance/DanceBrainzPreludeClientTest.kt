package org.dancesonic.player.dance

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.dancesonic.player.testsupport.TestSubsonicServer
import org.dancesonic.player.testsupport.tokenCredential
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DanceBrainzPreludeClientTest {
    private val mbid = "7f9c2a1e-0d3b-4c5a-9e8f-1a2b3c4d5e6f"
    private val path = "/api/v1/recordings/$mbid/prelude"

    @Test
    fun `an anonymous read has no marker even when the public mean exists`() {
        TestSubsonicServer().use { server ->
            server.enqueue(json("""{"recording":"$mbid","mean":12.5,"raters":3}"""))
            val client = DanceBrainzPreludeClient(server.server.url("/"), server.plain)

            val prelude = runBlocking { client.read(mbid, credential = null) }

            val request = server.server.takeRequest()
            assertEquals("GET", request.method)
            assertEquals(path, request.url.encodedPath)
            assertNull(request.headers["Authorization"])
            assertNull(prelude.mineSeconds)
        }
    }

    @Test
    fun `with a token the viewer's own prelude is read`() {
        TestSubsonicServer().use { server ->
            server.enqueue(json("""{"recording":"$mbid","mean":12.5,"raters":4,"mine":15}"""))
            val client = DanceBrainzPreludeClient(server.server.url("/"), server.plain)

            val prelude = runBlocking { client.read(mbid, tokenCredential(TOKEN)) }

            assertEquals("Bearer $TOKEN", server.server.takeRequest().headers["Authorization"])
            assertEquals(15, prelude.mineSeconds)
        }
    }

    @Test
    fun `setting a prelude sends whole seconds with the token`() {
        TestSubsonicServer().use { server ->
            server.enqueue(MockResponse.Builder().code(204).build())
            val client = DanceBrainzPreludeClient(server.server.url("/"), server.plain)

            runBlocking { client.set(mbid, 15, tokenCredential(TOKEN)) }

            val request = server.server.takeRequest()
            assertEquals("PUT", request.method)
            assertEquals(path, request.url.encodedPath)
            assertEquals("Bearer $TOKEN", request.headers["Authorization"])
            assertEquals("""{"seconds":15}""", request.body?.utf8().orEmpty())
        }
    }

    @Test
    fun `a prelude outside one to six hundred seconds is refused before a request`() {
        TestSubsonicServer().use { server ->
            val client = DanceBrainzPreludeClient(server.server.url("/"), server.plain)

            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { client.set(mbid, 0, tokenCredential(TOKEN)) }
            }
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { client.set(mbid, 601, tokenCredential(TOKEN)) }
            }

            assertEquals(0, server.server.requestCount)
        }
    }

    @Test
    fun `a refused prelude names the reason for the listener`() {
        TestSubsonicServer().use { server ->
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(400)
                    .body("""{"error":{"code":"prelude_too_long","message":"too long"}}""")
                    .build(),
            )
            val client = DanceBrainzPreludeClient(server.server.url("/"), server.plain)

            val error =
                assertThrows(DanceBrainzException::class.java) {
                    runBlocking { client.set(mbid, 500, tokenCredential(TOKEN)) }
                }

            assertEquals("The prelude must be shorter than the recording.", error.message)
            assertEquals(400, error.httpCode)
        }
    }

    private fun json(body: String): MockResponse =
        MockResponse
            .Builder()
            .addHeader("Content-Type", "application/json")
            .body(body)
            .build()

    private companion object {
        const val TOKEN = "dbz_viewer_token_1234567890"
    }
}
