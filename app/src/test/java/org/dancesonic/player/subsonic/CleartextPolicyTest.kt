package org.dancesonic.player.subsonic

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress

/** Plain http goes only to the server the user opted in for (#84). */
class CleartextPolicyTest {
    private val server = MockWebServer()
    private val other = MockWebServer()
    private val client: OkHttpClient = CleartextPolicy.configure(OkHttpClient.Builder()).build()

    @Before
    fun setUp() {
        // Bound to the loopback address, and addressed by it, so the host is a private address on every machine.
        server.start(InetAddress.getByName(LOOPBACK), 0)
        other.start(InetAddress.getByName(LOOPBACK), 0)
    }

    @After
    fun tearDown() {
        CleartextPolicy.remember(null)
        server.close()
        other.close()
    }

    private fun MockWebServer.at(path: String): HttpUrl = "http://$LOOPBACK:$port$path".toHttpUrl()

    private fun optedIn(url: HttpUrl) = ServerSettings(url, "key-123", allowCleartext = true)

    private fun get(url: HttpUrl): Int = client.newCall(Request.Builder().url(url).build()).execute().use { it.code }

    @Test
    fun `http is refused by default, before anything reaches the server`() {
        assertThrows(CleartextRefusedException::class.java) { get(server.at("/rest/ping.view")) }

        assertEquals(0, server.requestCount)
    }

    @Test
    fun `the opted-in server is reached over http`() {
        server.enqueue(MockResponse.Builder().body("ok").build())
        CleartextPolicy.remember(optedIn(server.at("/")))

        assertEquals(200, get(server.at("/rest/ping.view")))
    }

    @Test
    fun `the opt-in covers only its own server, not another port or host`() {
        CleartextPolicy.remember(optedIn(server.at("/")))

        assertThrows(CleartextRefusedException::class.java) { get(other.at("/")) }
        assertFalse(CleartextPolicy.permits("http://192.168.1.99/".toHttpUrl()))
        assertEquals(0, other.requestCount)
    }

    @Test
    fun `stored settings without the opt-in allow no http`() {
        CleartextPolicy.remember(ServerSettings("https://music.example.com/".toHttpUrl(), "key-123"))

        assertFalse(CleartextPolicy.permits(server.at("/")))
    }

    @Test
    fun `https is always permitted`() {
        assertTrue(CleartextPolicy.permits("https://music.example.com/rest/ping.view".toHttpUrl()))
        assertTrue(CleartextPolicy.permits("https://192.168.1.20/".toHttpUrl()))
    }

    @Test
    fun `a server being connected is reachable during setup only`() {
        server.enqueue(MockResponse.Builder().body("ok").build())

        val code =
            runBlocking {
                CleartextPolicy.whileConnecting(
                    server.at("/"),
                    allowCleartext = true,
                ) { get(server.at("/api/login")) }
            }

        assertEquals(200, code)
        assertThrows(CleartextRefusedException::class.java) { get(server.at("/api/login")) }
    }

    @Test
    fun `setup never opens http to a public address`() {
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { CleartextPolicy.whileConnecting("http://music.example.com/".toHttpUrl(), true) { } }
        }
    }

    @Test
    fun `setup never opens http without the user's opt-in (#140)`() {
        var ran = false
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { CleartextPolicy.whileConnecting(server.at("/"), allowCleartext = false) { ran = true } }
        }
        assertFalse(ran)
    }

    @Test
    fun `overlapping setups never open http to both servers (#127)`() =
        runBlocking {
            val firstRunning = CompletableDeferred<Unit>()
            val releaseFirst = CompletableDeferred<Unit>()
            val first =
                launch(Dispatchers.Default) {
                    CleartextPolicy.whileConnecting(server.at("/"), allowCleartext = true) {
                        firstRunning.complete(Unit)
                        releaseFirst.await()
                    }
                }
            firstRunning.await()
            var otherOpenDuringFirst = true
            val second =
                launch(Dispatchers.Default) {
                    CleartextPolicy.whileConnecting(other.at("/"), allowCleartext = true) {
                        assertTrue(CleartextPolicy.permits(other.at("/")))
                        assertFalse(CleartextPolicy.permits(server.at("/")))
                    }
                }
            // While the first setup runs, the second waits: its server is not open yet.
            repeat(20) {
                otherOpenDuringFirst = otherOpenDuringFirst && !CleartextPolicy.permits(other.at("/"))
                yield()
            }
            assertTrue(otherOpenDuringFirst)
            assertTrue(CleartextPolicy.permits(server.at("/")))
            releaseFirst.complete(Unit)
            first.join()
            second.join()
            assertFalse(CleartextPolicy.permits(other.at("/")))
        }

    @Test
    fun `a redirect from the opted-in server to another http server is not followed`() {
        server.enqueue(
            MockResponse
                .Builder()
                .code(302)
                .addHeader("Location", other.at("/elsewhere"))
                .build(),
        )
        CleartextPolicy.remember(optedIn(server.at("/")))

        assertThrows(CleartextRefusedException::class.java) { get(server.at("/rest/stream.view")) }
        assertEquals(0, other.requestCount)
    }

    @Test
    fun `the Subsonic client sends nothing, and so no key, to an http server the policy has not been given`() {
        val settings = optedIn(server.at("/"))
        val http = SubsonicHttp.okHttpClient { settings }

        assertThrows(CleartextRefusedException::class.java) {
            http.newCall(Request.Builder().url(settings.streamUrl("song-1")).build()).execute().close()
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `the refusal names no address`() {
        val message = CleartextRefusedException().message.orEmpty()

        assertFalse(message.contains("localhost"))
        assertFalse(message.contains(LOOPBACK))
    }

    private companion object {
        const val LOOPBACK = "127.0.0.1"
    }
}
