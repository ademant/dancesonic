package org.dancesonic.player.ui

import org.dancesonic.player.data.danceTree
import org.dancesonic.player.data.db.DanceTagEntity
import org.dancesonic.player.data.db.DanceTrackRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DanceLevelTest {
    private val tree =
        danceTree(
            listOf(
                DanceTagEntity(22, "Gavotte", null),
                DanceTagEntity(23, "Gavotte des Montagnes", 22),
                DanceTagEntity(24, "ton simple", 23),
            ),
            listOf(DanceTrackRow(24, "ton simple", "s1"), DanceTrackRow(23, "Gavotte des Montagnes", "s2")),
        )

    @Test
    fun `a dance with parts shows them, a part without parts shows its tracks`() {
        val parts = danceLevel(tree, listOf("t22", "t23"))
        assertNull(parts.tracks)
        assertEquals("Gavotte des Montagnes", parts.dance?.name)

        val leaf = danceLevel(tree, listOf("t22", "t23", "t24"))
        assertEquals(listOf(24L), leaf.tracks?.tagIds)
    }

    @Test
    fun `All tracks and as a whole choose the scope, and the crumbs name each level`() {
        assertEquals(listOf(23L, 24L), danceLevel(tree, listOf("t22", "t23", ALL)).tracks?.tagIds)
        val whole = danceLevel(tree, listOf("t22", "t23", WHOLE))
        assertEquals(listOf(23L), whole.tracks?.tagIds)
        assertEquals(
            listOf("Dance", "Gavotte", "Gavotte des Montagnes", "As a whole"),
            whole.crumbs {}.map { it.label },
        )
        // Back drops the last step of the path.
        assertEquals(listOf("t22", "t23"), whole.path.dropLast(1))
    }

    @Test
    fun `a path through a dance that is gone stops where it still exists`() {
        val level = danceLevel(tree, listOf("t22", "t99", ALL))

        assertEquals(listOf("t22"), level.path)
        assertNull(level.tracks)
    }
}
