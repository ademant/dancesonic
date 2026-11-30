package org.dancesonic.player.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BarShapeTest {
    private val polska = BarShape(TapPattern.ONE_AND_THREE_IN_THREE, listOf(0.623456), listOf(0.021))

    @Test
    fun `the shape is stored and sent as folksonic expects it`() {
        assertEquals("1,3", polska.tappedText())
        assertEquals("0.6235", polska.positionsText())
        assertEquals("0.021", polska.positionDeviationsText())
    }

    @Test
    fun `stored text reads back as the same shape, rounded`() {
        val read = BarShape.decode(3, "1,3", "0.6235", "0.021")

        assertEquals(BarShape(TapPattern.ONE_AND_THREE_IN_THREE, listOf(0.6235), listOf(0.021)), read)
    }

    @Test
    fun `a missing or malformed part gives no shape`() {
        assertNull(BarShape.decode(null, "1,3", "0.62", "0.02"))
        assertNull(BarShape.decode(3, "1,3", null, "0.02"))
        assertNull(BarShape.decode(3, "1,x", "0.62", "0.02"))
        assertNull(BarShape.decode(3, "1,3", "0.62,0.8", "0.02"))
    }

    @Test
    fun `values outside folksonic's ranges give no shape`() {
        // Beat 3 outside the bar, a spread above half a bar, a pattern not starting on 1, a beat outside the bar.
        assertNull(BarShape.of(3, listOf(1, 3), listOf(1.2), listOf(0.02)))
        assertNull(BarShape.of(3, listOf(1, 3), listOf(0.62), listOf(0.6)))
        assertNull(BarShape.of(3, listOf(2, 3), listOf(0.62), listOf(0.02)))
        assertNull(BarShape.of(3, listOf(1, 4), listOf(0.62), listOf(0.02)))
        assertNull(BarShape.of(13, listOf(1, 3), listOf(0.62), listOf(0.02)))
        assertNull(BarShape.of(3, listOf(1), emptyList(), emptyList()))
    }

    @Test
    fun `positions of several tapped beats must ascend`() {
        val pattern = TapPattern(4, listOf(1, 2, 4))

        assertEquals(listOf(0.25, 0.75), pattern.evenPositions())
        assertNull(BarShape.of(4, listOf(1, 2, 4), listOf(0.7, 0.3), listOf(0.0, 0.0)))
        assertEquals(2, BarShape.of(4, listOf(1, 2, 4), listOf(0.3, 0.7), listOf(0.0, 0.0))?.positions?.size)
    }

    @Test
    fun `beats between taps wrap into the next bar`() {
        val pattern = TapPattern.ONE_AND_THREE_IN_THREE

        assertEquals(2, pattern.beatsAfter(0))
        assertEquals(1, pattern.beatsAfter(1))
        assertEquals(2, pattern.beatsAfter(2))
        assertEquals(3, TapPattern.BARS_OF_THREE.beatsAfter(0))
        assertEquals(1, TapPattern.EVERY_BEAT.beatsAfter(5))
    }
}
