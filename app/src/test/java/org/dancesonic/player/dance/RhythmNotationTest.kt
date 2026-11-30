package org.dancesonic.player.dance

import org.dancesonic.player.dance.RhythmTapKind.Long
import org.dancesonic.player.dance.RhythmTapKind.Short
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RhythmNotationTest {
    private fun kinds(pattern: String) = RhythmNotation.parse(pattern)?.map { it.kind }

    private fun labels(pattern: String) = RhythmNotation.parse(pattern)?.map { it.label }

    @Test
    fun `the four examples of the issue derive the taps the server derives`() {
        assertEquals(List(9) { Short }, kinds("123-et-45678"))
        assertEquals(listOf("1", "2", "3", "et", "4", "5", "6", "7", "8"), labels("123-et-45678"))
        assertEquals(listOf(Short, Short), kinds("1-3"))
        assertEquals(listOf(Long, Short, Short, Short), kinds("m123"))
        assertEquals(listOf(Long, Long) + List(6) { Short }, kinds("mm123123"))
    }

    @Test
    fun `an offbeat follows a beat even across a separator, once`() {
        assertEquals(List(3) { Short }, kinds("3-et-4"))
        assertNull(kinds("3etet"))
        assertNull(kinds("3et-et"))
    }

    @Test
    fun `notation the server refuses is refused here too`() {
        listOf("", "m1x", "et123", "met", "-1", "1-", "1--2", "0", "M123", " m123").forEach { pattern ->
            assertNull("\"$pattern\" should be refused", RhythmNotation.parse(pattern))
        }
    }
}
