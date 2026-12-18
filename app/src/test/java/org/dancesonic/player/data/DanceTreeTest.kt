package org.dancesonic.player.data

import org.dancesonic.player.data.db.DanceTagEntity
import org.dancesonic.player.data.db.DanceTrackRow
import org.dancesonic.player.data.db.UNKNOWN_DANCE_TAG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DanceTreeTest {
    private val tags =
        listOf(
            DanceTagEntity(22, "Gavotte", null),
            DanceTagEntity(23, "Gavotte des Montagnes", 22),
            DanceTagEntity(24, "ton simple", 23),
            DanceTagEntity(25, "tamm-kreizh", 23),
            DanceTagEntity(26, "ton double", 23),
            DanceTagEntity(196, "Suite Fisel", null),
            DanceTagEntity(198, "Fisel - Ton Simple", 196),
            DanceTagEntity(211, "Ton simple", 210),
            DanceTagEntity(210, "Gavotte de l'Aven", 22),
            DanceTagEntity(5, "An Dro", null),
        )

    private fun row(
        tag: Long,
        track: String,
        name: String = tags.first { it.id == tag }.name,
    ) = DanceTrackRow(tag, name, track)

    @Test
    fun `the top dances hold their parts, and counts include the parts`() {
        val rows =
            listOf(
                row(24, "s1"),
                row(26, "s2"),
                row(23, "s3"),
                row(211, "s4"),
                row(5, "s5"),
            )

        val tree = danceTree(tags, rows)

        assertEquals(listOf("An Dro", "Gavotte"), tree.map { it.name })
        val gavotte = tree[1]
        assertEquals(setOf("s1", "s2", "s3", "s4"), gavotte.allTrackIds)
        assertTrue(gavotte.ownTrackIds.isEmpty())
        val montagnes = gavotte.parts.single { it.name == "Gavotte des Montagnes" }
        assertEquals(setOf("s3"), montagnes.ownTrackIds)
        // Parts follow their tag ids; a part without a track is left out.
        assertEquals(listOf("ton simple", "ton double"), montagnes.parts.map { it.name })
    }

    @Test
    fun `two ton simple of different dances stay apart`() {
        val tree = danceTree(tags, listOf(row(24, "s1"), row(211, "s2"), row(198, "s3")))

        val gavotte = tree.single { it.name == "Gavotte" }
        val montagnes =
            gavotte.parts
                .single { it.name == "Gavotte des Montagnes" }
                .parts
                .single()
        val aven =
            gavotte.parts
                .single { it.name == "Gavotte de l'Aven" }
                .parts
                .single()
        assertEquals(setOf("s1"), montagnes.allTrackIds)
        assertEquals(setOf("s2"), aven.allTrackIds)
        assertEquals(setOf("s3"), tree.single { it.name == "Suite Fisel" }.allTrackIds)
    }

    @Test
    fun `the scope of a dance names it alone or with every part below`() {
        val gavotte = danceTree(tags, listOf(row(24, "s1"), row(23, "s2"))).single()
        val montagnes = gavotte.parts.single()

        assertEquals(DanceScope(listOf(23L, 24L), emptyList()), montagnes.scope(withParts = true))
        assertEquals(DanceScope(listOf(23L), emptyList()), montagnes.scope(withParts = false))
    }

    @Test
    fun `a dance without a known id stands at the top by name, and an unknown parent puts its part on top`() {
        val rows =
            listOf(
                DanceTrackRow(UNKNOWN_DANCE_TAG, "Waltz", "s1"),
                DanceTrackRow(UNKNOWN_DANCE_TAG, "Waltz", "s2"),
                DanceTrackRow(300, "Bourrée", "s3"),
            )
        val orphan = DanceTagEntity(301, "Bourrée 2 temps", 999)

        val tree = danceTree(tags + orphan, rows + DanceTrackRow(301, "Bourrée 2 temps", "s4"))

        assertEquals(listOf("Bourrée", "Bourrée 2 temps", "Waltz"), tree.map { it.name })
        assertEquals(DanceScope(emptyList(), listOf("Waltz")), tree.last().scope(withParts = true))
        assertEquals(2, tree.last().allTrackIds.size)
    }

    @Test
    fun `a path is walked as far as its dances still exist`() {
        val tree = danceTree(tags, listOf(row(24, "s1")))

        assertEquals(
            listOf(
                "Gavotte",
                "Gavotte des Montagnes",
                "ton simple",
            ),
            tree.walk(listOf("t22", "t23", "t24")).map {
                it.name
            },
        )
        assertEquals(listOf("Gavotte"), tree.walk(listOf("t22", "t26", "t24")).map { it.name })
    }
}
