package org.dancesonic.player.subsonic

import kotlinx.coroutines.runBlocking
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

    private companion object {
        const val OK = """{"subsonic-response":{"status":"ok"}}"""
        const val FAILED =
            """{"subsonic-response":{"status":"failed","error":{"code":70,"message":"Song not found"}}}"""
    }
}
