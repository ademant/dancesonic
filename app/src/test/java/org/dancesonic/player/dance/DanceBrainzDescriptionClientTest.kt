package org.dancesonic.player.dance

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.dancesonic.player.testsupport.TestSubsonicServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DanceBrainzDescriptionClientTest {
    private val mbid = "7f9c2a1e-0d3b-4c5a-9e8f-1a2b3c4d5e6f"

    @Test
    fun `a stored description is reported, read without a token`() {
        TestSubsonicServer().use { server ->
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(
                        200,
                    ).body("""{"recording":"$mbid","text":"Walk, walk","updated_at":"x"}""")
                    .build(),
            )
            val client = DanceBrainzDescriptionClient(server.server.url("/"), server.plain)

            assertTrue(runBlocking { client.hasDescription(mbid) })

            val request = server.server.takeRequest()
            assertEquals("/api/v1/recordings/$mbid/description", request.url.encodedPath)
            assertEquals(null, request.headers["Authorization"])
        }
    }

    @Test
    fun `no stored description is a plain no, not an error`() {
        TestSubsonicServer().use { server ->
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(404)
                    .body("""{"error":"not_found"}""")
                    .build(),
            )
            val client = DanceBrainzDescriptionClient(server.server.url("/"), server.plain)

            assertFalse(runBlocking { client.hasDescription(mbid) })
        }
    }

    @Test
    fun `a held recording without a description answers 204, which is a plain no`() {
        TestSubsonicServer().use { server ->
            server.enqueue(MockResponse.Builder().code(204).build())
            server.enqueue(MockResponse.Builder().code(204).build())
            val client = DanceBrainzDescriptionClient(server.server.url("/"), server.plain)

            assertFalse(runBlocking { client.hasDescription(mbid) })
            assertNull(runBlocking { client.descriptionText(mbid) })
        }
    }

    @Test
    fun `a server failure is thrown, so the caller can keep its last answer`() {
        TestSubsonicServer().use { server ->
            server.enqueue(MockResponse.Builder().code(500).build())
            val client = DanceBrainzDescriptionClient(server.server.url("/"), server.plain)

            val error =
                assertThrows(DanceBrainzException::class.java) {
                    runBlocking { client.hasDescription(mbid) }
                }

            assertEquals(500, error.httpCode)
        }
    }
}
