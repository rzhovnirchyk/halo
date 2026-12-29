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

    private fun fill(px: ByteArray, xs: IntRange, ys: IntRange, colour: Int) {
        for (y in ys) for (x in xs) {
            val o = (y * W + x) * 4
            px[o] = colour.toByte(); px[o + 1] = (colour shr 8).toByte(); px[o + 2] = (colour shr 16).toByte()
        }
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
        assertArrayEquals(intArrayOf(0, 0, W, H), f.area())
    }

    @Test fun darkRoomIsNotABar() {
        val f = BarFinder()
        for (room in listOf(0x0C0C14, 0x000000)) {
            val px = frame(0, room)
            fill(px, 48 until 80, 20 until 52, 0xC09070) // a lit face in the middle
            repeat(BarFinder.GROW_FRAMES * 2) { f.update(px) }
            assertArrayEquals(intArrayOf(0, 0, W, H), f.area())
        }
    }

    @Test fun subtitlesInTheBarKeepIt() {
        val f = BarFinder()
        repeat(BarFinder.GROW_FRAMES) { f.update(frame(9)) }
        val px = frame(9)
        fill(px, 40 until 88, 66 until 69, 0xFFFFFF)
        repeat(100) { assertFalse(f.update(px)) }
        assertArrayEquals(intArrayOf(0, 9, W, H - 9), f.area())
    }

    @Test fun darkSceneKeepsBars() {
        val f = BarFinder()
        repeat(BarFinder.GROW_FRAMES) { f.update(frame(9)) }
        val px = ByteArray(FRAME_BYTES)
        fill(px, 48 until 80, 25 until 45, 0xC09070)
        repeat(BarFinder.GROW_FRAMES * 2) { assertFalse(f.update(px)) }
        assertArrayEquals(intArrayOf(0, 9, W, H - 9), f.area())
    }

    @Test fun pillarbox() {
        val f = BarFinder()
        val px = ByteArray(FRAME_BYTES)
        fill(px, 16 until 112, 0 until H, 0x808080)
        repeat(BarFinder.GROW_FRAMES) { f.update(px) }
        assertArrayEquals(intArrayOf(16, 0, 112, H), f.area())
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
