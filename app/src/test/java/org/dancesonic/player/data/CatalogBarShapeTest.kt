package org.dancesonic.player.data

import org.dancesonic.player.data.db.TrackEntity
import org.dancesonic.player.data.db.userBarShape
import org.dancesonic.player.data.db.withUserBarShape
import org.dancesonic.player.playback.BarShape
import org.dancesonic.player.playback.TapPattern
import org.dancesonic.player.subsonic.SongDto
import org.dancesonic.player.subsonic.UserBpmPatternDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The bar shape (#170) through a catalog sync: read from songs, and kept when the server does not report it. */
class CatalogBarShapeTest {
    private val polska = BarShape(TapPattern.ONE_AND_THREE_IN_THREE, listOf(0.62), listOf(0.02))
    private val patternDto = UserBpmPatternDto(3, listOf(1, 3), listOf(0.62), listOf(0.02))

    private fun row(userBpm: Int? = null) =
        TrackEntity(
            id = "s-1",
            albumId = "al-1",
            artistName = "Ada",
            title = "One",
            trackNumber = 1,
            durationSec = 200,
            mbid = null,
            syncedAt = 1L,
            userBpm = userBpm,
        )

    @Test
    fun `a song's pattern becomes the row's bar shape`() {
        val track = SongDto(id = "s-1", userBpm = 120, userBpmPattern = patternDto).toTrack("al-1", "Ada", 1L)

        assertEquals(polska, track.userBarShape())
    }

    @Test
    fun `a pattern without a personal tempo is not stored`() {
        val track = SongDto(id = "s-1", userBpmPattern = patternDto).toTrack("al-1", "Ada", 1L)

        assertNull(track.userBeatsPerBar)
    }

    @Test
    fun `a sync without a personal tempo keeps the stored tempo and its bar shape`() {
        val stored = row(userBpm = 120).withUserBarShape(polska)

        assertEquals(polska, row().withStoredUserBpm(stored).userBarShape())
    }

    @Test
    fun `the same tempo without a pattern keeps the stored bar shape`() {
        val stored = row(userBpm = 120).withUserBarShape(polska)

        assertEquals(polska, row(userBpm = 120).withStoredUserBpm(stored).userBarShape())
    }

    @Test
    fun `another tempo from the account does not take the stored bar shape`() {
        val stored = row(userBpm = 120).withUserBarShape(polska)

        assertNull(row(userBpm = 132).withStoredUserBpm(stored).userBarShape())
    }

    @Test
    fun `a pattern reported by the account wins over the stored one`() {
        val other = BarShape(TapPattern.ONE_AND_THREE_IN_THREE, listOf(0.7), listOf(0.01))
        val stored = row(userBpm = 120).withUserBarShape(polska)

        assertEquals(other, row(userBpm = 120).withUserBarShape(other).withStoredUserBpm(stored).userBarShape())
    }
}
