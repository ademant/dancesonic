package org.dancesonic.player.dance

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.dancesonic.player.testsupport.TestSubsonicServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException

class DanceBrainzClientTest {
    @Test
    fun `sends one anonymous batch request with the recording ids`() {
        TestSubsonicServer().use { server ->
            server.enqueue(json(EMPTY_ANSWER))
            val client = DanceBrainzClient(server.server.url("/"), server.plain)

            runBlocking { client.lookup(listOf(MBID)) }

            val request = server.server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/api/v1/recordings/lookup", request.url.encodedPath)
            assertNull(request.headers["Authorization"])
            assertNull(request.url.queryParameter("apiKey"))
            assertTrue(
                request.body
                    ?.utf8()
                    .orEmpty()
                    .contains("\"mbids\":[\"$MBID\"]"),
            )
        }
    }

    @Test
    fun `keeps only dance tags`() {
        TestSubsonicServer().use { server ->
            server.enqueue(json(ANSWER_WITH_TAGS))
            val client = DanceBrainzClient(server.server.url("/"), server.plain)

            val answer = runBlocking { client.lookup(listOf(MBID)) }[MBID]

            assertEquals(listOf("7pas"), answer?.danceTypes)
        }
    }

    @Test
    fun `a dance keeps its id and its place in the tree, and a tag without an id has none (#182)`() {
        TestSubsonicServer().use { server ->
            server.enqueue(json(ANSWER_WITH_PARTS))
            val client = DanceBrainzClient(server.server.url("/"), server.plain)

            val answer = runBlocking { client.lookup(listOf(MBID)) }[MBID]

            assertEquals(listOf("ton simple", "An Dro", "Old"), answer?.danceTypes)
            assertEquals(
                listOf(
                    DancePath(
                        listOf(
                            DancePathItem(22, "Gavotte"),
                            DancePathItem(23, "Gavotte des Montagnes"),
                            DancePathItem(24, "ton simple"),
                        ),
                    ),
                    // A path that does not end at the tag is not trusted: the dance stands alone.
                    DancePath(listOf(DancePathItem(5, "An Dro"))),
                ),
                answer?.dances,
            )
        }
    }

    @Test
    fun `an untagged recording has no dance types`() {
        TestSubsonicServer().use { server ->
            server.enqueue(json(EMPTY_ANSWER))
            val client = DanceBrainzClient(server.server.url("/"), server.plain)

            val answer = runBlocking { client.lookup(listOf(MBID)) }[MBID]

            assertEquals(emptyList<String>(), answer?.danceTypes)
        }
    }

    @Test
    fun `an answer without bpm and raters is read as before (#82)`() {
        TestSubsonicServer().use { server ->
            server.enqueue(json(ANSWER_WITHOUT_TEMPO))
            val client = DanceBrainzClient(server.server.url("/"), server.plain)

            val answer = runBlocking { client.lookup(listOf(MBID)) }[MBID]

            assertEquals(emptyList<String>(), answer?.danceTypes)
        }
    }

    @Test
    fun `a recording missing from the answer is absent`() {
        TestSubsonicServer().use { server ->
            server.enqueue(json(EMPTY_ANSWER))
            val client = DanceBrainzClient(server.server.url("/"), server.plain)

            val answers = runBlocking { client.lookup(listOf("other-mbid")) }

            assertFalse(answers.containsKey("other-mbid"))
        }
    }

    @Test
    fun `a rate-limited batch throws so the caller can count it`() {
        TestSubsonicServer().use { server ->
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(429)
                    .setHeader("Retry-After", "2")
                    .build(),
            )
            val client = DanceBrainzClient(server.server.url("/"), server.plain)

            assertThrows(HttpException::class.java) {
                runBlocking { client.lookup(listOf(MBID)) }
            }
        }
    }

    @Test
    fun `a malformed answer throws`() {
        TestSubsonicServer().use { server ->
            server.enqueue(json("not json"))
            val client = DanceBrainzClient(server.server.url("/"), server.plain)

            assertThrows(Exception::class.java) {
                runBlocking { client.lookup(listOf(MBID)) }
            }
        }
    }

    @Test
    fun `a batch larger than the server accepts is refused before any request`() {
        TestSubsonicServer().use { server ->
            val client = DanceBrainzClient(server.server.url("/"), server.plain)
            val tooMany = List(DanceMetadataSource.MAX_BATCH_SIZE + 1) { "id-$it" }

            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { client.lookup(tooMany) }
            }
            assertEquals(0, server.server.requestCount)
        }
    }

    @Test
    fun `a DanceBrainz server passes the check`() {
        TestSubsonicServer().use { server ->
            server.enqueue(json("""{"build_time":"x","service":"dancebrainz","version":"c6a8a6c"}"""))
            val client = DanceBrainzClient(server.server.url("/"), server.plain)

            runBlocking { client.checkServer() }

            assertEquals(
                "/api/v1/",
                server.server
                    .takeRequest()
                    .url
                    .encodedPath,
            )
        }
    }

    @Test
    fun `another service at the address fails the check`() {
        TestSubsonicServer().use { server ->
            server.enqueue(json("""{"service":"navidrome"}"""))
            val client = DanceBrainzClient(server.server.url("/"), server.plain)

            val error = assertThrows(DanceBrainzException::class.java) { runBlocking { client.checkServer() } }

            assertEquals("This address is not a DanceBrainz server", error.message)
        }
    }

    @Test
    fun `an unreachable or failing server fails the check with a message for the user`() {
        TestSubsonicServer().use { server ->
            server.enqueue(MockResponse.Builder().code(500).build())
            val client = DanceBrainzClient(server.server.url("/"), server.plain)

            val error = assertThrows(DanceBrainzException::class.java) { runBlocking { client.checkServer() } }

            assertEquals("DanceBrainz answered with HTTP 500", error.message)
        }
    }

    @Test
    fun `a plain http address is refused`() {
        assertThrows(IllegalArgumentException::class.java) {
            DanceBrainzClient("http://dance.example.com/".toHttpUrl())
        }
    }

    private fun json(body: String): MockResponse =
        MockResponse
            .Builder()
            .addHeader("Content-Type", "application/json")
            .body(body)
            .build()

    private companion object {
        const val MBID = "7bd7f049-11ba-4e9b-90f0-570b81c62c8c"

        const val EMPTY_ANSWER = """{"recordings":[{"mbid":"$MBID","tags":[],"bpm":null,"raters":0}]}"""

        // The live server sends `path` as objects; the client must ignore it and read `type` and `name`.
        const val ANSWER_WITH_TAGS =
            """{"recordings":[{"mbid":"$MBID","tags":[""" +
                """{"tag_id":142,"type":"dance","name":"7pas",""" +
                """"path":[{"id":142,"name":"7pas"}],"qualifier":"both"},""" +
                """{"tag_id":7,"type":"region","name":"Alsace","path":[{"id":7,"name":"Alsace"}]}""" +
                """],"bpm":118,"raters":4}]}"""

        const val ANSWER_WITH_PARTS =
            """{"recordings":[{"mbid":"$MBID","tags":[""" +
                """{"tag_id":24,"type":"dance","name":"ton simple","path":[{"id":22,"name":"Gavotte"},""" +
                """{"id":23,"name":"Gavotte des Montagnes"},{"id":24,"name":"ton simple"}]},""" +
                """{"tag_id":5,"type":"dance","name":"An Dro","path":[{"id":4,"name":"Other"}]},""" +
                """{"type":"dance","name":"Old"}""" +
                """]}]}"""

        const val ANSWER_WITHOUT_TEMPO = """{"recordings":[{"mbid":"$MBID","tags":[]}]}"""
    }
}
