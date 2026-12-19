package app.halo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class LightTest {
    @Test fun smootherArrivesAndStops() {
        val s = Smoother(1)
        s.setTarget(intArrayOf(0xFF8000))
        repeat(200) { s.step(16.7f, Speed.FAST) }
        assertEquals(0xFF8000, s.colour(0))
        assertFalse(s.step(16.7f, Speed.FAST))
    }

    @Test fun fallsSlowerThanItRises() {
        val up = Smoother(1).apply { setTarget(intArrayOf(0xFFFFFF)); step(100f, Speed.SMOOTH) }
        val down = Smoother(1).apply { setTarget(intArrayOf(0xFFFFFF)); repeat(500) { step(16.7f, Speed.SMOOTH) }; clear(); step(100f, Speed.SMOOTH) }
        val rose = up.colour(0) and 255
        val fell = 255 - (down.colour(0) and 255)
        assert(rose > fell)
    }
}

class GammaTest {
    private fun out(level: Int): Int {
        val s = Smoother(1)
        s.setTarget(intArrayOf(level * 0x010101))
        repeat(300) { s.step(16.7f, Speed.FAST) }
        val b = ByteArray(3)
        s.rgb(0, floatArrayOf(1f, 1f, 1f), b, 0)
        return b[0].toInt() and 255
    }

    @Test fun darkScenesGoDark() {
        assertEquals(0, out(0))
        assert(out(16) <= 1)
        assert(out(40) <= 4)
        assertEquals(255, out(255))
    }
}

class WhiteTest {
    @Test fun coolerCutsRedMostAndKeepsBlue() {
        val g = Config(white = 4).gains()
        assert(g[0] < g[1] && g[1] < g[2] && g[2] == 1f)
        val w = Config(white = -2).gains()
        assert(w[2] < w[1] && w[0] == 1f)
    }
}

class RetryTest {
    @Test fun slowsDownWhileFailing() {
        assertEquals(listOf(3000L, 3000L, 6000L, 12000L), (0..3).map { retryDelayMs(it) })
        assertEquals(60_000L, retryDelayMs(50))
    }
}
