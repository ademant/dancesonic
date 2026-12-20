package org.dancesonic.player.dance

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import mockwebserver3.MockResponse
import org.dancesonic.player.analysis.AudioFingerprint
import org.dancesonic.player.testsupport.TestSubsonicServer
import org.dancesonic.player.testsupport.tokenCredential
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DanceBrainzResolveClientTest {
    private val query =
        RecordingQuery(
            fingerprint = AudioFingerprint("chromaprint", "AQAD", 120),
            title = "Bourrée à Didier",
            artist = "Duo",
            durationSec = 125,
        )

    @Test
    fun `a resolve sends the fingerprint and the tags with the token and reads a new local id`() {
        TestSubsonicServer().use { server ->
            server.enqueue(json(201, """{"id":"$LOCAL_ID","local":true,"created":true}"""))
            val client = DanceBrainzResolveClient(server.server.url("/"), server.plain)

            val resolved = runBlocking { client.resolve(query, tokenCredential(TOKEN)) }

            val request = server.server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/api/v1/recordings/resolve", request.url.encodedPath)
            assertEquals("Bearer $TOKEN", request.headers["Authorization"])
            val body = Json.parseToJsonElement(request.body?.utf8().orEmpty()).jsonObject
            val fingerprint = body.getValue("fingerprint").jsonObject
            assertEquals("chromaprint", fingerprint.getValue("algorithm").jsonPrimitive.content)
            assertEquals("AQAD", fingerprint.getValue("value").jsonPrimitive.content)
            assertEquals(120, fingerprint.getValue("duration").jsonPrimitive.int)
            assertEquals("Bourrée à Didier", body.getValue("title").jsonPrimitive.content)
            assertEquals("Duo", body.getValue("artist").jsonPrimitive.content)
            assertEquals(125_000L, body.getValue("length_ms").jsonPrimitive.long)
            assertEquals(ResolvedRecording(LOCAL_ID, local = true), resolved)
        }
    }

    @Test
    fun `a fingerprint DanceBrainz already holds under an MBID resolves to that MBID`() {
        TestSubsonicServer().use { server ->
            server.enqueue(json(200, """{"id":"$MBID","local":false,"created":false}"""))
            val client = DanceBrainzResolveClient(server.server.url("/"), server.plain)

            val resolved = runBlocking { client.resolve(query, tokenCredential(TOKEN)) }

            assertEquals(MBID, resolved.id)
            assertFalse(resolved.local)
        }
    }

    @Test
    fun `a refused fingerprint is reported with its status`() {
        TestSubsonicServer().use { server ->
            server.enqueue(json(422, """{"error":{"code":"bad_value","field":"fingerprint.value"}}"""))
            val client = DanceBrainzResolveClient(server.server.url("/"), server.plain)

            val error =
                assertThrows(DanceBrainzException::class.java) {
                    runBlocking { client.resolve(query, tokenCredential(TOKEN)) }
                }

            assertEquals(422, error.httpCode)
        }
    }

    @Test
    fun `a title longer than DanceBrainz takes is cut to its limit`() {
        TestSubsonicServer().use { server ->
            server.enqueue(json(201, """{"id":"$LOCAL_ID","local":true,"created":true}"""))
            val client = DanceBrainzResolveClient(server.server.url("/"), server.plain)

            runBlocking { client.resolve(query.copy(title = "x".repeat(1500), artist = null), tokenCredential(TOKEN)) }

            val body =
                Json
                    .parseToJsonElement(
                        server.server
                            .takeRequest()
                            .body
                            ?.utf8()
                            .orEmpty(),
                    ).jsonObject
            assertEquals(
                1000,
                body
                    .getValue("title")
                    .jsonPrimitive.content.length,
            )
            assertTrue(body["artist"]?.toString() in setOf(null, "null"))
        }
    }

    private fun json(
        code: Int,
        body: String,
    ): MockResponse =
        MockResponse
            .Builder()
            .code(code)
            .addHeader("Content-Type", "application/json")
            .body(body)
            .build()

    private companion object {
        const val TOKEN = "tok-1"
        const val LOCAL_ID = "0192f3a4-5b6c-8d7e-8f90-a1b2c3d4e5f6"
        const val MBID = "7f9c2a1e-0d3b-4c5a-9e8f-1a2b3c4d5e6f"
    }
}
