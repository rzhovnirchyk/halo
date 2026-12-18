package app.halo

/** Frames from the TV's capture tool: [W] x [H] pixels, 4 bytes each in B, G, R, A order. */
const val W = 128
const val H = 72
const val FRAME_BYTES = W * H * 4

/**
 * Finds black bars (letterbox above and below, pillarbox left and right) so the LEDs follow the picture,
 * not the bars. Bars grow only after they have been there for a while, and shrink at once when the picture
 * reaches into them. Each side is measured on its own: some players don't centre the picture.
 */
class BarFinder {
    private val topBar = Bar()
    private val bottomBar = Bar()
    private val leftBar = Bar()
    private val rightBar = Bar()
    val top get() = topBar.value
    val bottom get() = bottomBar.value
    val left get() = leftBar.value
    val right get() = rightBar.value

    /** Returns true when the content area changed. */
    fun update(px: ByteArray): Boolean {
        val a = feed(px, true, topBar, bottomBar)
        val b = feed(px, false, leftBar, rightBar)
        return a || b
    }

    /** The content area: x0, y0, x1, y1. */
    fun area() = intArrayOf(left, top, W - right, H - bottom)

    /** Bar size on one side, changed only after the new size has been seen for several frames in a row. */
    private class Bar {
        var value = 0; private set
        private var target = 0
        private var streak = 0

        fun feed(seen: Int): Boolean {
            if (seen == value) { streak = 0; return false }
            val growing = seen > value
            if (streak > 0 && growing == (target > value)) {
                // Keep the smallest size seen: never cut off picture.
                target = minOf(target, seen)
                streak++
            } else {
                target = seen
                streak = 1
            }
            if (streak < if (growing) GROW_FRAMES else SHRINK_FRAMES) return false
            value = target
            streak = 0
            return true
        }
    }

    /**
     * Counts dark lines in from two opposite edges. The sides may differ by [SLACK] of the axis at most, so a
     * dark sky isn't taken for a bar. An all-dark frame is skipped: nothing to learn from it.
     */
    private fun feed(px: ByteArray, horizontal: Boolean, first: Bar, second: Bar): Boolean {
        val lines = if (horizontal) H else W
        val limit = if (horizontal) H * 30 / 100 else W * 20 / 100
        var a = 0
        while (a < lines && dark(px, a, horizontal)) a++
        if (a == lines) return false
        var b = 0
        while (b < lines && dark(px, lines - 1 - b, horizontal)) b++
        val most = minOf(limit, minOf(a, b) + lines * SLACK / 100)
        val x = first.feed(size(a, most))
        val y = second.feed(size(b, most))
        return x || y
    }

    private fun size(dark: Int, most: Int) = if (dark <= 1) 0 else minOf(dark, most)

    private fun dark(px: ByteArray, line: Int, horizontal: Boolean): Boolean {
        val len = if (horizontal) W else H
        var lit = 0
        for (i in 0 until len) {
            val o = if (horizontal) (line * W + i) * 4 else (i * W + line) * 4
            val m = maxOf(px[o].toInt() and 255, px[o + 1].toInt() and 255, px[o + 2].toInt() and 255)
            if (m > DARK && ++lit > len / 50) return false
        }
        return true
    }

    companion object {
        const val DARK = 24
        const val SLACK = 8
        const val GROW_FRAMES = 30
        const val SHRINK_FRAMES = 2
    }
}

/**
 * Average colour in each box, as 0xRRGGBB, into [out]. When [subtitleZone] is set, bright white and yellow
 * pixels in the middle of the bottom edge are left out, so subtitles don't light the bottom LEDs.
 */
fun sample(px: ByteArray, boxes: IntArray, out: IntArray, sides: Sides, subtitleZone: Boolean) {
    val bottomFrom = sides.total - sides.bottom
    for (led in out.indices) {
        val x0 = boxes[led * 4]; val y0 = boxes[led * 4 + 1]
        val x1 = boxes[led * 4 + 2]; val y1 = boxes[led * 4 + 3]
        val skipText = subtitleZone && led >= bottomFrom && (x0 + x1) / 2 in W * 2 / 10 until W * 8 / 10
        var r = 0; var g = 0; var b = 0; var n = 0
        var ar = 0; var ag = 0; var ab = 0
        for (y in y0 until y1) {
            var o = (y * W + x0) * 4
            for (x in x0 until x1) {
                val pb = px[o].toInt() and 255
                val pg = px[o + 1].toInt() and 255
                val pr = px[o + 2].toInt() and 255
                o += 4
                ar += pr; ag += pg; ab += pb
                if (skipText && pr > 160 && pg > 150) continue
                r += pr; g += pg; b += pb; n++
            }
        }
        out[led] = if (n > 0) {
            ((r / n) shl 16) or ((g / n) shl 8) or (b / n)
        } else {
            val all = (x1 - x0) * (y1 - y0)
            ((ar / all) shl 16) or ((ag / all) shl 8) or (ab / all)
        }
    }
}
