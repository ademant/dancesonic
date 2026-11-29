package org.dancesonic.player.testsupport

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.QueueDispatcher
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.dancesonic.player.subsonic.ApiKeyInterceptor
import org.dancesonic.player.subsonic.ServerSettings
import org.dancesonic.player.subsonic.SubsonicClient
import org.dancesonic.player.subsonic.SubsonicHttp

private const val API_KEY_EXTENSION = "apiKeyAuthentication"

/** A local HTTPS Subsonic stand-in. Enqueue JSON bodies in the order the client will request them. */
class TestSubsonicServer : AutoCloseable {
    val server = MockWebServer()
    val settings: ServerSettings
    val client: SubsonicClient

    /** Trusts the test certificate and adds nothing to requests. Use for endpoints without an API key. */
    val plain: OkHttpClient

    /** Trusts the test certificate; use for non-Subsonic endpoints such as the account API. */
    val http: OkHttpClient

    /**
     * Extension names answered to `getOpenSubsonicExtensions`, which the client asks once per client. It is
     * answered here rather than queued, so queued responses stay the library responses in request order.
     */
    var advertised: List<String> = listOf(API_KEY_EXTENSION)

    /** Versions answered for an extension in [advertised]; an extension not listed here has version 1 only. */
    var versions: Map<String, List<Int>> = emptyMap()

    init {
        server.dispatcher = AdvertisingDispatcher()
        val held =
            HeldCertificate
                .Builder()
                .commonName("localhost")
                .addSubjectAlternativeName("localhost")
                .addSubjectAlternativeName("127.0.0.1")
                .build()
        server.useHttps(
            HandshakeCertificates
                .Builder()
                .heldCertificate(held)
                .build()
                .sslSocketFactory(),
        )
        server.start()

        settings = ServerSettings(server.url("/"), "test-api-key")
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(held.certificate).build()
        plain =
            OkHttpClient
                .Builder()
                .sslSocketFactory(trust.sslSocketFactory(), trust.trustManager)
                .build()
        http = plain.newBuilder().addInterceptor(ApiKeyInterceptor { settings }).build()
        client = SubsonicClient(settings, SubsonicHttp.service(settings.baseUrl, http))
    }

    /** The responses [enqueue] queues, served in order to every request but the extension request. */
    private val queue = QueueDispatcher()

    /**
     * Queues [response] for the next request, behind the extension answer this server gives itself.
     */
    fun enqueue(response: MockResponse) = queue.enqueue(response)

    /** Answers the extension request itself and serves every other request from the queue. */
    private inner class AdvertisingDispatcher : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse =
            if (request.target.startsWith("/rest/getOpenSubsonicExtensions.view")) {
                extensionsResponse()
            } else {
                queue.dispatch(request)
            }

        // The server reads a queued response's socket policy, such as a dropped connection, before dispatching.
        override fun peek(): MockResponse = queue.peek()

        override fun close() = queue.close()
    }

    private fun extensionsResponse(): MockResponse {
        val entries =
            advertised.joinToString(",") { name ->
                """{"name":"$name","versions":[${versions[name].orEmpty().ifEmpty { listOf(1) }.joinToString(",")}]}"""
            }
        return MockResponse
            .Builder()
            .addHeader("Content-Type", "application/json")
            .body("""{"subsonic-response":{"status":"ok","openSubsonicExtensions":[$entries]}}""")
            .build()
    }

    fun enqueueJson(body: String) {
        enqueue(
            MockResponse
                .Builder()
                .addHeader("Content-Type", "application/json")
                .body(body)
                .build(),
        )
    }

    /**
     * What a full catalog sync reads for songs: one search3 page holding the songs of [albumJsons], each with
     * its album's id, then the empty page that ends paging. Takes album responses as the tests already use them.
     */
    fun enqueueSongsOf(vararg albumJsons: String) {
        enqueueJson(songPageOf(*albumJsons))
        enqueueJson(songPageOf())
    }

    fun enqueueError(code: Int) {
        enqueue(MockResponse.Builder().code(code).build())
    }

    override fun close() {
        server.close()
    }
}

/** A search3 song page holding the songs of each album response in [albumJsons] (album id filled in as albumId). */
fun songPageOf(vararg albumJsons: String): String {
    val songs = albumJsons.flatMap { songsOf(it) }
    return JsonObject(
        mapOf(
            "subsonic-response" to
                JsonObject(
                    mapOf(
                        "status" to JsonPrimitive("ok"),
                        "searchResult3" to JsonObject(mapOf("song" to JsonArray(songs))),
                    ),
                ),
        ),
    ).toString()
}

private fun songsOf(albumJson: String): List<JsonElement> {
    val album =
        Json
            .parseToJsonElement(albumJson)
            .jsonObject
            .getValue("subsonic-response")
            .jsonObject
            .getValue("album")
            .jsonObject
    val albumId = album.getValue("id")
    return album["song"]?.jsonArray.orEmpty().map { JsonObject(it.jsonObject + ("albumId" to albumId)) }
}
