package org.dancesonic.player.analysis

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.dancesonic.player.subsonic.SubsonicException
import org.dancesonic.player.testsupport.TestSubsonicServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AnalysisClientTest {
    private lateinit var server: TestSubsonicServer
    private lateinit var client: AnalysisClient

    @Before
    fun setUp() {
        server = TestSubsonicServer()
        client = AnalysisClient(server.settings, server.http)
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun `a stored waveform is returned with its peaks`() =
        runBlocking {
            server.enqueue(MockResponse.Builder().body(waveformBody("[0,10,255]")).build())

            val answer = client.fetch("song-1")

            assertEquals(listOf(0, 10, 255), answer.peaks)
            assertNull(answer.retryAfterSeconds)
        }

    @Test
    fun `the key is sent in the header and never in the URL`() =
        runBlocking {
            server.enqueue(MockResponse.Builder().body(waveformBody("[1]")).build())

            client.fetch("song-1")

            val request = server.server.takeRequest()
            assertEquals("/api/analysis?id=song-1", request.target)
            assertEquals("test-api-key", request.headers["X-Api-Key"])
            assertNull(request.url.queryParameter("apiKey"))
            assertNull(request.headers["Prefer"])
        }

    @Test
    fun `a pending answer keeps the waveform it already has`() =
        runBlocking {
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(202)
                    .setHeader("Retry-After", "45")
                    .body(waveformBody("[5,6]"))
                    .build(),
            )

            val answer = client.fetch("song-1")

            assertEquals(listOf(5, 6), answer.peaks)
        }

    @Test
    fun `a pending answer without a waveform asks to wait for the server's time`() =
        runBlocking {
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(202)
                    .setHeader("Retry-After", "45")
                    .body("{}")
                    .build(),
            )

            val answer = client.fetch("song-1")

            assertNull(answer.peaks)
            assertEquals(45, answer.retryAfterSeconds)
        }

    @Test
    fun `a pending answer without a Retry-After header waits the default time`() =
        runBlocking {
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(202)
                    .body("{}")
                    .build(),
            )

            assertEquals(30, client.fetch("song-1").retryAfterSeconds)
        }

    @Test
    fun `an unknown song gives nothing and no wait`() =
        runBlocking {
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(404)
                    .body("{}")
                    .build(),
            )

            val answer = client.fetch("missing")

            assertNull(answer.peaks)
            assertNull(answer.retryAfterSeconds)
        }

    @Test
    fun `a song with no waveform yet and no pending work gives nothing`() =
        runBlocking {
            server.enqueue(MockResponse.Builder().body("""{"id":"song-1","waveform":null}""").build())

            val answer = client.fetch("song-1")

            assertNull(answer.peaks)
            assertNull(answer.retryAfterSeconds)
        }

    @Test
    fun `peaks outside the byte range are clamped`() =
        runBlocking {
            server.enqueue(MockResponse.Builder().body(waveformBody("[-3,300]")).build())

            assertEquals(listOf(0, 255), client.fetch("song-1").peaks)
        }

    @Test
    fun `onsets are read sorted by time, with strengths clamped and negative times dropped`() =
        runBlocking {
            server.enqueue(
                MockResponse
                    .Builder()
                    .body(
                        """{"id":"song-1","waveform":{"bins":1,"peaks":[1]},""" +
                            """"onsets":{"timesMs":[900,-5,40],"strengths":[300,7,-1]}}""",
                    ).build(),
            )

            val onsets = client.fetch("song-1").onsets

            assertEquals(listOf(40, 900), onsets?.timesMs?.toList())
            assertEquals(listOf(0, 255), onsets?.strengths?.toList())
        }

    @Test
    fun `an older server without onsets gives none and still the waveform`() =
        runBlocking {
            server.enqueue(MockResponse.Builder().body(waveformBody("[1,2]")).build())

            val answer = client.fetch("song-1")

            assertNull(answer.onsets)
            assertEquals(listOf(1, 2), answer.peaks)
        }

    @Test
    fun `onsets whose lists differ in length are dropped`() =
        runBlocking {
            server.enqueue(
                MockResponse.Builder().body("""{"id":"song-1","onsets":{"timesMs":[10,20],"strengths":[5]}}""").build(),
            )

            assertNull(client.fetch("song-1").onsets)
        }

    @Test
    fun `the fingerprint is read with its algorithm, value and duration`() =
        runBlocking {
            server.enqueue(
                MockResponse
                    .Builder()
                    .body(
                        """{"id":"song-1","fingerprint":""" +
                            """{"algorithm":"chromaprint","version":2,"durationSec":120,"value":"AQAD"}}""",
                    ).build(),
            )

            assertEquals(AudioFingerprint("chromaprint", "AQAD", 120), client.fetch("song-1").fingerprint)
        }

    @Test
    fun `a song without a fingerprint yet, or with only part of one, gives none`() =
        runBlocking {
            server.enqueue(MockResponse.Builder().body("""{"id":"song-1","fingerprint":null}""").build())
            server.enqueue(
                MockResponse.Builder().body("""{"id":"song-1","fingerprint":{"algorithm":"chromaprint"}}""").build(),
            )

            assertNull(client.fetch("song-1").fingerprint)
            assertNull(client.fetch("song-1").fingerprint)
        }

    @Test
    fun `a server error is reported with its status`() {
        server.enqueue(
            MockResponse
                .Builder()
                .code(401)
                .body("{}")
                .build(),
        )

        val error =
            assertThrows(SubsonicException::class.java) {
                runBlocking { client.fetch("song-1") }
            }

        assertEquals(401, error.code)
    }

    private fun waveformBody(peaks: String): String {
        val bins = peaks.count { it == ',' } + 1
        return """{"id":"song-1","fileVersion":"sha256:x","waveform":{"bins":$bins,"peaks":$peaks}}"""
    }
}
