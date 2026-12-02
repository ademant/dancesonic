package org.dancesonic.player.dance

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import okio.Buffer
import okio.GzipSource
import okio.buffer
import org.dancesonic.player.testsupport.TestSubsonicServer
import org.dancesonic.player.testsupport.tokenCredential
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DanceBrainzStepClientTest {
    private val mbid = "5ec2d0c5-03e3-4d8b-9ad2-0c11a6b7a5d1"
    private val tapsPath = "/api/v1/recordings/$mbid/step-taps"
    private val token = "dbz_viewer_token_1234567890"

    private val draft =
        StepSessionDraft(
            taps = listOf(StepTap(15_230, 140), StepTap(15_890, 95)),
            segments = listOf(StepSegment(0, 42), StepSegment(62_000, 57)),
            chaptersVersion = "9f2c",
            playback = StepPlayback(StepPlayback.BLUETOOTH, latencyMs = null),
        )

    @Test
    fun `a session is sent gzip-compressed with exactly the documented fields`() {
        TestSubsonicServer().use { server ->
            server.enqueue(json("""{"id":"a","taps":[],"segments":[]}""", code = 201))
            val client = DanceBrainzStepClient(server.server.url("/"), server.plain)

            runBlocking { client.add(mbid, draft, tokenCredential(token)) }

            val request = server.server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals(tapsPath, request.url.encodedPath)
            assertEquals("gzip", request.headers["Content-Encoding"])
            assertEquals("Bearer $token", request.headers["Authorization"])
            assertEquals(
                """{"taps":[{"at_ms":15230,"hold_ms":140},{"at_ms":15890,"hold_ms":95}],""" +
                    """"segments":[{"start_ms":0,"dance_tag_id":42},{"start_ms":62000,"dance_tag_id":57}],""" +
                    """"chapters_version":"9f2c","playback":{"route":"bluetooth"}}""",
                gunzip(request),
            )
        }
    }

    @Test
    fun `a session without chapters version or playback leaves both out`() {
        val bare = draft.copy(chaptersVersion = null, playback = null)

        val json = DanceBrainzStepClient.encodeSession(bare)

        assertEquals(
            """{"taps":[{"at_ms":15230,"hold_ms":140},{"at_ms":15890,"hold_ms":95}],""" +
                """"segments":[{"start_ms":0,"dance_tag_id":42},{"start_ms":62000,"dance_tag_id":57}]}""",
            json,
        )
        assertEquals(bare, DanceBrainzStepClient.decodeSession(json))
        assertEquals(draft, DanceBrainzStepClient.decodeSession(DanceBrainzStepClient.encodeSession(draft)))
        assertNull(DanceBrainzStepClient.decodeSession("not json"))
    }

    @Test
    fun `an answer the app cannot read still counts as stored`() {
        TestSubsonicServer().use { server ->
            server.enqueue(json("""{"unexpected":true""", code = 201))
            val client = DanceBrainzStepClient(server.server.url("/"), server.plain)

            runBlocking { client.add(mbid, draft, tokenCredential(token)) }
        }
    }

    @Test
    fun `the own sessions are read with their saved dances`() {
        TestSubsonicServer().use { server ->
            server.enqueue(
                json(
                    """{"mbid":"$mbid","sessions":[{"id":"s1",
                    "taps":[{"at_ms":15230,"hold_ms":140},{"at_ms":15890,"hold_ms":95}],
                    "segments":[{"start_ms":0,"dance_tag_id":42,"dance":{"name":"An Dro","path":["An Dro"]}},
                                {"start_ms":62000,"dance_tag_id":57,"dance":{"name":"Hanter Dro","path":["Hanter Dro"]},
                                 "current_dance_tag_id":61}],
                    "chapters_version":"9f2c","playback":{"route":"wired","latency_ms":null},
                    "created_at":"2026-11-20T12:00:00Z"}]}""",
                ),
            )
            val client = DanceBrainzStepClient(server.server.url("/"), server.plain)

            val session = runBlocking { client.sessions(mbid, tokenCredential(token)) }.single()

            assertEquals(StepSessionSummary("s1", 2, listOf("An Dro", "Hanter Dro"), 1_795_176_000_000), session)
            val request = server.server.takeRequest()
            assertEquals(tapsPath, request.url.encodedPath)
            assertEquals("Bearer $token", request.headers["Authorization"])
        }
    }

    @Test
    fun `a session is deleted by its id`() {
        TestSubsonicServer().use { server ->
            server.enqueue(MockResponse.Builder().code(204).build())
            val client = DanceBrainzStepClient(server.server.url("/"), server.plain)

            runBlocking { client.delete(mbid, "s1", tokenCredential(token)) }

            val request = server.server.takeRequest()
            assertEquals("DELETE", request.method)
            assertEquals("$tapsPath/s1", request.url.encodedPath)
        }
    }

    @Test
    fun `each refusal code of the server gets its own message`() {
        val codes =
            mapOf(
                "no_taps" to "taps",
                "too_many_taps" to "taps",
                "taps_unordered" to "taps",
                "tap_past_end" to "at_ms",
                "no_segments" to "segments",
                "too_many_segments" to "segments",
                "segments_unordered" to "segments",
                "tag_not_dance" to "dance_tag_id",
                "invalid_playback" to "playback",
            )
        TestSubsonicServer().use { server ->
            val client = DanceBrainzStepClient(server.server.url("/"), server.plain)
            val messages =
                codes.map { (code, field) ->
                    server.enqueue(
                        json("""{"error":{"code":"$code","field":"$field","message":"x"}}""", code = 422),
                    )
                    val error =
                        assertThrows(DanceBrainzException::class.java) {
                            runBlocking { client.add(mbid, draft, tokenCredential(token)) }
                        }
                    assertEquals(422, error.httpCode)
                    error.message.orEmpty()
                }
            assertEquals(codes.size, messages.toSet().size)
            assertTrue(messages.none { it.contains("HTTP 422") })
        }
    }

    @Test
    fun `the step capability is read, and is missing for another unit or tag type`() {
        TestSubsonicServer().use { server ->
            server.enqueue(
                json(
                    """{"step_taps":{"max_taps":2000,"max_segments":50,"time_unit":"ms","tag_type":"dance",
                        "playback_routes":["bluetooth","wired","speaker","other","unknown"],"write":true}}""",
                ),
            )
            server.enqueue(json("""{"step_taps":{"max_taps":2000,"time_unit":"s","tag_type":"dance"}}"""))
            server.enqueue(json("""{"step_taps":{"max_taps":2000,"time_unit":"ms","tag_type":"rhythm"}}"""))
            server.enqueue(json("""{"service":"dancebrainz"}"""))
            val client = DanceBrainzCapabilitiesClient(server.server.url("/"), server.plain)

            val steps = runBlocking { client.stepTaps() }

            assertEquals(StepTapsCapability(2000, 50, StepPlayback.ROUTES, write = true), steps)
            assertNull(runBlocking { client.stepTaps() })
            assertNull(runBlocking { client.stepTaps() })
            assertNull(runBlocking { client.stepTaps() })
        }
    }

    private fun gunzip(request: RecordedRequest): String {
        val compressed = Buffer().write(requireNotNull(request.body))
        return GzipSource(compressed).buffer().use { it.readUtf8() }
    }

    private fun json(
        body: String,
        code: Int = 200,
    ): MockResponse =
        MockResponse
            .Builder()
            .code(code)
            .addHeader("Content-Type", "application/json")
            .body(body)
            .build()
}
