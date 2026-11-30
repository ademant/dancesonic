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
class DanceBrainzRhythmClientTest {
    private val mbid = "5ec2d0c5-03e3-4d8b-9ad2-0c11a6b7a5d1"
    private val tapsPath = "/api/v1/recordings/$mbid/rhythm-taps"
    private val token = "dbz_viewer_token_1234567890"

    private val segments =
        listOf(
            RhythmSegment(
                startMs = 15_000,
                tagId = 123,
                taps = listOf(RhythmTap(15_230, 410, long = true), RhythmTap(15_890, 90, long = false)),
            ),
            RhythmSegment(startMs = 62_000, tagId = 124, taps = emptyList()),
        )

    @Test
    fun `a session is sent gzip-compressed with exactly the fields the server reads`() {
        TestSubsonicServer().use { server ->
            server.enqueue(json("""{"change":{"status":"applied"},"session":{"id":"a","segments":[],"mine":true}}"""))
            val client = DanceBrainzRhythmClient(server.server.url("/"), server.plain)

            val result = runBlocking { client.add(mbid, segments, tokenCredential(token)) }

            assertFalse(result.pending)
            val request = server.server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals(tapsPath, request.url.encodedPath)
            assertEquals("gzip", request.headers["Content-Encoding"])
            assertTrue(request.headers["Content-Type"].orEmpty().startsWith("application/json"))
            assertEquals("Bearer $token", request.headers["Authorization"])
            assertEquals(
                """{"segments":[{"start_ms":15000,"tag_id":123,"taps":[""" +
                    """{"at_ms":15230,"hold_ms":410,"long":true},{"at_ms":15890,"hold_ms":90,"long":false}]},""" +
                    """{"start_ms":62000,"tag_id":124,"taps":[]}]}""",
                gunzip(request),
            )
        }
    }

    @Test
    fun `a moderated server holds the session for review`() {
        TestSubsonicServer().use { server ->
            server.enqueue(json("""{"change":{"status":"pending"}}""", code = 202))
            val client = DanceBrainzRhythmClient(server.server.url("/"), server.plain)

            assertTrue(runBlocking { client.add(mbid, segments, tokenCredential(token)) }.pending)
        }
    }

    @Test
    fun `each refusal code of the server gets its own message`() {
        val codes =
            mapOf(
                "segments_unordered" to "segments",
                "tap_outside_segment" to "taps",
                "taps_unordered" to "taps",
                "tap_past_end" to "at_ms",
                "too_many_taps" to "taps",
                "pattern_invalid" to "tag_id",
            )
        TestSubsonicServer().use { server ->
            val client = DanceBrainzRhythmClient(server.server.url("/"), server.plain)
            val messages =
                codes.map { (code, field) ->
                    server.enqueue(
                        json("""{"error":{"code":"$code","field":"$field","message":"x"}}""", code = 422),
                    )
                    val error =
                        assertThrows(DanceBrainzException::class.java) {
                            runBlocking { client.add(mbid, segments, tokenCredential(token)) }
                        }
                    assertEquals(422, error.httpCode)
                    error.message.orEmpty()
                }
            assertEquals(codes.size, messages.toSet().size)
            assertTrue(messages.none { it.contains("HTTP 422") })
        }
    }

    @Test
    fun `sessions are read with their version, ETag and own marks`() {
        TestSubsonicServer().use { server ->
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(200)
                    .addHeader("ETag", "\"abc\"")
                    .body(
                        """{"mbid":"$mbid","version":"r7","sessions":[{"id":"0123456789abcdef0123456789abcdef",
                        "segments":[{"start_ms":15000,"tag_id":123,"taps":[{"at_ms":15230,"hold_ms":410,"long":true}]},
                                    {"start_ms":62000,"tag_id":124,"taps":null}],
                        "mine":true,"created_at":"2026-11-20T12:00:00Z"}]}""",
                    ).build(),
            )
            val client = DanceBrainzRhythmClient(server.server.url("/"), server.plain)

            val read = runBlocking { client.sessions(mbid, etag = null, credential = tokenCredential(token)) }

            read as RhythmSessionsRead.Fresh
            assertEquals("r7", read.version)
            assertEquals("\"abc\"", read.etag)
            val session = read.sessions.single()
            assertTrue(session.mine)
            assertEquals(1_795_176_000_000, session.createdAtMs)
            assertEquals(listOf(1, 0), session.segments.map { it.taps.size })
            val request = server.server.takeRequest()
            assertNull(request.headers["If-None-Match"])
            assertEquals("Bearer $token", request.headers["Authorization"])
        }
    }

    @Test
    fun `an unchanged list answers 304 to the ETag sent`() {
        TestSubsonicServer().use { server ->
            server.enqueue(MockResponse.Builder().code(304).build())
            val client = DanceBrainzRhythmClient(server.server.url("/"), server.plain)

            val read = runBlocking { client.sessions(mbid, etag = "\"abc\"", credential = null) }

            assertEquals(RhythmSessionsRead.NotModified, read)
            val request = server.server.takeRequest()
            assertEquals("\"abc\"", request.headers["If-None-Match"])
            assertNull(request.headers["Authorization"])
        }
    }

    @Test
    fun `patterns carry the taps the server derived and unreadable ones are left out`() {
        TestSubsonicServer().use { server ->
            server.enqueue(
                json(
                    """[{"id":5,"name":"m123","taps":["long","short","short","short"],"tracks":2},
                        {"id":6,"name":"1-3","taps":["short","short"]},
                        {"id":7,"name":"odd","taps":["medium"]},
                        {"id":8,"name":"none"}]""",
                ),
            )
            val client = DanceBrainzRhythmClient(server.server.url("/"), server.plain)

            val patterns = runBlocking { client.patterns("rhythm") }

            assertEquals(listOf("m123", "1-3"), patterns.map { it.name })
            assertEquals(RhythmTapKind.Long, patterns.first().taps.first())
            assertEquals(
                "/api/v1/tag-types/rhythm/tags",
                server.server
                    .takeRequest()
                    .url.encodedPath,
            )
        }
    }

    @Test
    fun `a new pattern is added as a rhythm tag without a qualifier`() {
        TestSubsonicServer().use { server ->
            server.enqueue(json("""{"change":{"status":"applied"}}"""))
            val client = DanceBrainzRhythmClient(server.server.url("/"), server.plain)

            runBlocking { client.addPattern(mbid, "rhythm", "mm123123", tokenCredential(token)) }

            val request = server.server.takeRequest()
            assertEquals("/api/v1/recordings/$mbid/tags", request.url.encodedPath)
            assertEquals("""{"tags":[{"type":"rhythm","path":"mm123123"}]}""", request.body?.utf8())
        }
    }

    @Test
    fun `the capability is read with the server's limits, and its absence means no support`() {
        TestSubsonicServer().use { server ->
            server.enqueue(
                json(
                    """{"service":"dancebrainz","rhythm_taps":{"max_taps":2000,"time_unit":"ms",
                        "tag_type":"rhythm","write":true}}""",
                ),
            )
            server.enqueue(
                json(
                    """{"rhythm_taps":{"max_taps":500,"max_segments":20,"time_unit":"ms",
                        "tag_type":"rhythm","write":false}}""",
                ),
            )
            server.enqueue(json("""{"service":"dancebrainz","chapters":{"max":50}}"""))
            server.enqueue(json("""{"rhythm_taps":{"max_taps":2000,"time_unit":"s","tag_type":"rhythm"}}"""))
            val client = DanceBrainzCapabilitiesClient(server.server.url("/"), server.plain)

            assertEquals(RhythmTapsCapability(2000, 50, "rhythm", write = true), runBlocking { client.rhythmTaps() })
            assertEquals(RhythmTapsCapability(500, 20, "rhythm", write = false), runBlocking { client.rhythmTaps() })
            assertNull(runBlocking { client.rhythmTaps() })
            assertNull(runBlocking { client.rhythmTaps() })
        }
    }

    @Test
    fun `the lookup reads the rhythm revision and ignores rhythm tags`() {
        TestSubsonicServer().use { server ->
            server.enqueue(
                json(
                    """{"recordings":[{"mbid":"$mbid","chapters":[],"chapters_version":"c1",
                        "rhythm_taps_version":"r7","tags":[
                          {"tag_id":1,"type":"dance","name":"mazurka","path":[]},
                          {"tag_id":5,"type":"rhythm","name":"m123","path":[]},
                          {"tag_id":9,"type":"meter","name":"3/4","path":[]}]}]}""",
                ),
            )
            val client = DanceBrainzClient(server.server.url("/"), server.plain)

            val dance = runBlocking { client.lookup(listOf(mbid)) }.getValue(mbid)

            assertEquals("r7", dance.rhythmTapsVersion)
            assertEquals(listOf("mazurka"), dance.danceTypes)
            assertEquals("3/4", dance.meter)
        }
    }

    @Test
    fun `a session body survives the queue's round trip`() {
        val json = DanceBrainzRhythmClient.encodeSession(segments)
        assertEquals(segments, DanceBrainzRhythmClient.decodeSession(json))
        assertNull(DanceBrainzRhythmClient.decodeSession("not json"))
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
