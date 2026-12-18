package app.halo

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanTest {
    private fun frame(bars: Int, colour: Int = 0x808080, bottom: Int = bars): ByteArray {
        val px = ByteArray(FRAME_BYTES)
        for (y in bars until H - bottom) for (x in 0 until W) {
            val o = (y * W + x) * 4
            px[o] = colour.toByte(); px[o + 1] = (colour shr 8).toByte(); px[o + 2] = (colour shr 16).toByte()
        }
        return px
    }

    @Test fun barsGrowSlowlyAndShrinkFast() {
        val f = BarFinder()
        repeat(BarFinder.GROW_FRAMES - 1) { assertFalse(f.update(frame(9))) }
        assertTrue(f.update(frame(9)))
        assertEquals(9, f.top)
        f.update(frame(0))
        assertTrue(f.update(frame(0)))
        assertEquals(0, f.top)
    }

    @Test fun barOnOneSideOnly() {
        val f = BarFinder()
        repeat(BarFinder.GROW_FRAMES) { f.update(frame(3, bottom = 0)) }
        assertArrayEquals(intArrayOf(0, 3, W, H), f.area())
    }

    @Test fun darkSkyIsNotABar() {
        val f = BarFinder()
        repeat(BarFinder.GROW_FRAMES) { f.update(frame(30, bottom = 0)) }
        assertEquals(H * BarFinder.SLACK / 100, f.top)
        assertEquals(0, f.bottom)
    }

    @Test fun blackFrameChangesNothing() {
        val f = BarFinder()
        repeat(100) { f.update(ByteArray(FRAME_BYTES)) }
        assertEquals(0, f.top)
    }

    @Test fun averagesBoxes() {
        val s = Sides(1, 1, 1, 1)
        val out = IntArray(4)
        sample(frame(0, 0x336699), sampleBoxes(s, intArrayOf(0, 0, W, H), 0.15f), out, s, subtitleZone = false)
        assertTrue(out.all { it == 0x336699 })
    }

    @Test fun subtitlesSkipped() {
        val s = Sides(0, 0, 0, 1)
        val px = frame(0, 0x204060)
        for (y in H - 6 until H) for (x in 50 until 78) { val o = (y * W + x) * 4; px[o] = -1; px[o + 1] = -1; px[o + 2] = -1 }
        val out = IntArray(1)
        sample(px, sampleBoxes(s, intArrayOf(0, 0, W, H), 0.15f), out, s, subtitleZone = true)
        assertEquals(0x204060, out[0])
    }
}

class RegionTest {
    @Test fun parsesShares() {
        org.junit.Assert.assertArrayEquals(intArrayOf(12, 18, 64, 54), Grabber.parseRegion("R 0.1 0.25 0.5 0.75"))
        assertEquals(null, Grabber.parseRegion("R"))
    }
}
