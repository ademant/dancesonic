package org.dancesonic.player.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.dancesonic.player.dance.DanceBrainzCredential
import org.dancesonic.player.dance.DanceBrainzException
import org.dancesonic.player.dance.DanceBrainzPreludeClient
import org.dancesonic.player.data.db.DanceSonicDatabase
import org.dancesonic.player.testsupport.TestSubsonicServer
import org.dancesonic.player.testsupport.tokenCredential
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
class PreludeEditsTest {
    private val mbid = "7f9c2a1e-0d3b-4c5a-9e8f-1a2b3c4d5e6f"
    private lateinit var db: DanceSonicDatabase
    private lateinit var server: TestSubsonicServer

    @Before
    fun setUp() {
        db =
            Room
                .inMemoryDatabaseBuilder(
                    ApplicationProvider.getApplicationContext(),
                    DanceSonicDatabase::class.java,
                ).allowMainThreadQueries()
                .build()
        server = TestSubsonicServer()
    }

    @After
    fun tearDown() {
        server.close()
        db.close()
    }

    @Test
    fun `a refresh stores the viewer's prelude and a later absent one clears the marker`() =
        runBlocking {
            server.enqueue(json("""{"recording":"$mbid","mean":12.5,"raters":2,"mine":15}"""))
            server.enqueue(json("""{"recording":"$mbid","mean":12.5,"raters":2}"""))
            val edits = edits { tokenCredential(TOKEN) }

            edits.refresh(mbid)
            assertEquals(15, edits.observe(mbid).first())

            edits.refresh(mbid)
            assertNull(edits.observe(mbid).first())
        }

    @Test
    fun `a refused write leaves no marker that looks saved`() =
        runBlocking {
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(400)
                    .body("""{"error":{"code":"invalid_prelude","message":"bad"}}""")
                    .build(),
            )
            server.enqueue(MockResponse.Builder().code(204).build())
            val edits = edits { tokenCredential(TOKEN) }

            val error =
                assertThrows(DanceBrainzException::class.java) { runBlocking { edits.set(mbid, 15) } }
            assertEquals("A prelude must be a whole number of seconds from 1 to 600.", error.message)
            assertNull(edits.observe(mbid).first())

            edits.set(mbid, 15)
            assertEquals(15, edits.observe(mbid).first())
        }

    @Test
    fun `signing out removes every cached marker`() =
        runBlocking {
            server.enqueue(json("""{"recording":"$mbid","mean":12.5,"raters":2,"mine":15}"""))
            val edits = edits { tokenCredential(TOKEN) }
            edits.refresh(mbid)
            assertEquals(15, edits.observe(mbid).first())

            edits.forgetAccount()

            assertNull(edits.observe(mbid).first())
        }

    @Test
    fun `writing while signed out sends nothing and changes no marker`() =
        runBlocking {
            val edits = edits { null }

            val error =
                assertThrows(DanceBrainzException::class.java) { runBlocking { edits.set(mbid, 15) } }

            assertEquals("Sign in to DanceBrainz to save a prelude", error.message)
            assertEquals(0, server.server.requestCount)
            assertNull(edits.observe(mbid).first())
        }

    private fun edits(credential: suspend () -> DanceBrainzCredential?): PreludeEdits =
        PreludeEdits(
            database = db,
            credential = credential,
            baseUrl = { server.server.url("/") },
            newClient = { DanceBrainzPreludeClient(it, server.plain) },
            clock = { 1_000L },
        )

    private fun json(body: String): MockResponse =
        MockResponse
            .Builder()
            .addHeader("Content-Type", "application/json")
            .body(body)
            .build()

    private companion object {
        const val TOKEN = "dbz_viewer_token_1234567890"
    }
}
