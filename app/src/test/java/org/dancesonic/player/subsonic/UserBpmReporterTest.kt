package org.dancesonic.player.subsonic

import kotlinx.coroutines.runBlocking
import org.dancesonic.player.playback.BarShape
import org.dancesonic.player.playback.TapPattern
import org.dancesonic.player.testsupport.TestSubsonicServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class UserBpmReporterTest {
    private lateinit var server: TestSubsonicServer

    @Before
    fun setUp() {
        server = TestSubsonicServer()
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun `a tempo and its tap spread are sent to setUserBpm with a header key and no key in the URL`() =
        runBlocking<Unit> {
            server.enqueueJson(OK)
            // Folksonic is probed as a header-keyed server, so the key never appears in a stream or API URL.
            val settings = server.settings.withKeyInHeader(true)
            val client =
                server.plain
                    .newBuilder()
                    .addInterceptor(ApiKeyInterceptor { settings })
                    .build()
            UserBpmReporter(settings, client).set("s-1", 124, 3.25)

            val request = server.server.takeRequest()
            assertEquals("/rest/setUserBpm.view", request.url.encodedPath)
            assertEquals("s-1", request.url.queryParameter("id"))
            assertEquals("124", request.url.queryParameter("bpm"))
            assertEquals("3.25", request.url.queryParameter("deviation"))
            assertEquals("DanceSonic", request.url.queryParameter("c"))
            assertEquals("1.16.1", request.url.queryParameter("v"))
            assertEquals("json", request.url.queryParameter("f"))
            assertEquals("test-api-key", request.headers["X-Api-Key"])
            assertNull(request.url.queryParameter("apiKey"))
        }

    @Test
    fun `a null tempo clears the value and its spread with bpm zero`() =
        runBlocking<Unit> {
            server.enqueueJson(OK)
            UserBpmReporter(server.settings, server.http).set("s-1", null, 3.25)

            val request = server.server.takeRequest()
            assertEquals("0", request.url.queryParameter("bpm"))
            assertNull(request.url.queryParameter("deviation"))
        }

    @Test
    fun `a spread outside the server range is not sent`() =
        runBlocking<Unit> {
            server.enqueueJson(OK)
            UserBpmReporter(server.settings, server.http).set("s-1", 124, 301.0)

            val request = server.server.takeRequest()
            assertEquals("124", request.url.queryParameter("bpm"))
            assertNull(request.url.queryParameter("deviation"))
        }

    @Test
    fun `a failed envelope raises the server's error`() {
        server.enqueueJson(FAILED)
        val error =
            assertThrows(SubsonicException::class.java) {
                runBlocking { UserBpmReporter(server.settings, server.http).set("s-1", 124) }
            }
        assertEquals(70, error.code)
        assertEquals("Song not found", error.message)
    }

    @Test
    fun `a bar shape is sent as folksonic's pattern parameters`() =
        runBlocking<Unit> {
            server.enqueueJson(OK)
            val shape = BarShape(TapPattern.ONE_AND_THREE_IN_THREE, listOf(0.62), listOf(0.02))
            UserBpmReporter(server.settings, server.http).set("s-1", 120, 1.5, shape)

            val url = server.server.takeRequest().url
            assertEquals("120", url.queryParameter("bpm"))
            assertEquals("3", url.queryParameter("beatsPerBar"))
            assertEquals("1,3", url.queryParameter("tapped"))
            assertEquals("0.62", url.queryParameter("positions"))
            assertEquals("0.02", url.queryParameter("positionDeviations"))
            assertNull("a whole-beat shape stays a version 1 request", url.queryParameter("stepsPerBeat"))
        }

    @Test
    fun `a half-beat shape is sent with its steps per beat`() =
        runBlocking<Unit> {
            server.enqueueJson(OK)
            val pattern = TapPattern.GAVOTTE_FOUR_AND_HALF
            val shape = BarShape(pattern, pattern.evenPositions(), List(8) { 0.01 })
            UserBpmReporter(server.settings, server.http).set("s-1", 120, 1.5, shape)

            val url = server.server.takeRequest().url
            assertEquals("8", url.queryParameter("beatsPerBar"))
            assertEquals("2", url.queryParameter("stepsPerBeat"))
            assertEquals("1,3,5,7,8,9,11,13,15", url.queryParameter("tapped"))
            assertEquals(2, UserBpmReporter.patternVersionFor(shape))
            assertEquals(
                1,
                UserBpmReporter.patternVersionFor(
                    BarShape(TapPattern.ONE_AND_THREE_IN_THREE, listOf(0.62), listOf(0.02)),
                ),
            )
        }

    @Test
    fun `without a bar shape no pattern parameter is sent`() =
        runBlocking<Unit> {
            server.enqueueJson(OK)
            UserBpmReporter(server.settings, server.http).set("s-1", 120, 1.5)

            val url = server.server.takeRequest().url
            listOf("beatsPerBar", "tapped", "positions", "positionDeviations").forEach {
                assertNull(it, url.queryParameter(it))
            }
        }

    @Test
    fun `clearing the tempo sends no bar shape`() =
        runBlocking<Unit> {
            server.enqueueJson(OK)
            val shape = BarShape(TapPattern.ONE_AND_THREE_IN_THREE, listOf(0.62), listOf(0.02))
            UserBpmReporter(server.settings, server.http).set("s-1", null, null, shape)

            val url = server.server.takeRequest().url
            assertEquals("0", url.queryParameter("bpm"))
            assertNull(url.queryParameter("tapped"))
        }

    private companion object {
        const val OK = """{"subsonic-response":{"status":"ok"}}"""
        const val FAILED =
            """{"subsonic-response":{"status":"failed","error":{"code":70,"message":"Song not found"}}}"""
    }
}
