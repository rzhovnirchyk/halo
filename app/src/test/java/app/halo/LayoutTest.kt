package app.halo

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class LayoutTest {
    private val s = Sides(left = 2, top = 3, right = 2, bottom = 3) // clockwise: L0 L1 T0 T1 T2 R0 R1 B0 B1 B2

    @Test fun splitAddsUp() {
        for (n in listOf(1, 50, 267, 300)) {
            assertEquals(n, Sides.split(n, bottom = true).total)
            assertEquals(n, Sides.split(n, bottom = false).total)
        }
        assertEquals(0, Sides.split(120, bottom = false).bottom)
    }

    @Test fun clockwiseFromBottomLeft() {
        assertArrayEquals(IntArray(10) { it }, stripOrder(s, Corner.BOTTOM_LEFT, clockwise = true, shift = 0))
    }

    @Test fun counterClockwiseFromBottomRightGoesUpTheRight() {
        // First LED is the lowest on the right side (R1), then R0, then the top from the right (T2, T1, T0)...
        assertArrayEquals(intArrayOf(6, 5, 4, 3, 2, 1, 0, 9, 8, 7), stripOrder(s, Corner.BOTTOM_RIGHT, clockwise = false, shift = 0))
    }

    @Test fun shiftWraps() {
        assertArrayEquals(intArrayOf(9, 0, 1, 2, 3, 4, 5, 6, 7, 8), stripOrder(s, Corner.BOTTOM_LEFT, clockwise = true, shift = -1))
    }

    @Test fun sides() {
        assertEquals(listOf(0, 0, 1, 1, 1, 2, 2, 3, 3, 3), (0 until 10).map { sideOf(s, it) })
    }

    @Test fun boxesSitOnTheirEdges() {
        val b = sampleBoxes(s, intArrayOf(0, 0, W, H), 0.1f)
        // Left side, first LED: bottom-left, 7 px deep.
        assertArrayEquals(intArrayOf(0, 36, 7, 72), b.copyOfRange(0, 4))
        // Top, first LED: top-left.
        assertArrayEquals(intArrayOf(0, 0, 42, 7), b.copyOfRange(8, 12))
        // Bottom, first LED: bottom-right.
        assertArrayEquals(intArrayOf(85, 65, 128, 72), b.copyOfRange(28, 32))
    }
}
