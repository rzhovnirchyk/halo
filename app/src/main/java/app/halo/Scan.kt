package app.halo

import kotlin.math.abs

/** Frames from the TV's capture tool: [W] x [H] pixels, 4 bytes each in B, G, R, A order. */
const val W = 128
const val H = 72
const val FRAME_BYTES = W * H * 4

/**
 * Finds black bars (letterbox above and below, pillarbox left and right) so the LEDs follow the picture,
 * not the bars. A bar is black and ends in a straight edge: the picture next to it is lit along most of the line.
 * Dark scenes have no such edge, so they neither add nor remove bars. Bars grow only after they have been there
 * for a while, and shrink at once when the picture reaches into them. Each side is measured on its own: some
 * players don't centre the picture.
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

    /** What one side looks like: [dark] lines before anything is lit, [picture] lines before a mostly lit one. */
    private class Edge(val dark: Int, val picture: Int) {
        /** The dark part ends in a straight edge; one blended line in between is fine. */
        val straight get() = picture - dark <= 1
        /** Where the picture starts. Subtitles and logos inside a bar don't count, unless they touch the edge. */
        val reach get() = if (dark <= 1) 0 else picture
    }

    /** Bar size on one side, changed only after the new size has been seen for several frames. */
    private class Bar {
        var value = 0; private set
        private var target = 0
        private var growing = 0
        private var shrinking = 0

        /** [isBar]: the dark part of this frame can be a bar. */
        fun feed(edge: Edge, isBar: Boolean): Boolean {
            if (edge.reach <= value) growing = 0
            if (edge.reach < value) {
                if (++shrinking < SHRINK_FRAMES) return false
                value = edge.reach
                shrinking = 0
                return true
            }
            shrinking = 0
            if (!isBar || edge.dark <= maxOf(value, 1)) return false
            // Keep the smallest size seen: never cut off picture.
            target = if (growing == 0) edge.dark else minOf(target, edge.dark)
            if (++growing < GROW_FRAMES) return false
            value = target
            growing = 0
            return true
        }
    }

    /**
     * Measures two opposite sides. They may differ by [SLACK] of the axis at most, so a black sky isn't taken for
     * a bar. An all-dark frame is skipped: nothing to learn from it.
     */
    private fun feed(px: ByteArray, horizontal: Boolean, first: Bar, second: Bar): Boolean {
        val lines = if (horizontal) H else W
        val limit = if (horizontal) H * 30 / 100 else W * 20 / 100
        val a = edge(px, horizontal, fromEnd = false)
        if (a.dark == lines) return false
        val b = edge(px, horizontal, fromEnd = true)
        val bars = a.straight && b.straight && maxOf(a.dark, b.dark) <= limit &&
            abs(a.dark - b.dark) <= lines * SLACK / 100
        val x = first.feed(a, bars)
        val y = second.feed(b, bars)
        return x || y
    }

    private fun edge(px: ByteArray, horizontal: Boolean, fromEnd: Boolean): Edge {
        val lines = if (horizontal) H else W
        val len = if (horizontal) W else H
        var dark = -1
        for (i in 0 until lines) {
            val lit = lit(px, if (fromEnd) lines - 1 - i else i, horizontal)
            if (dark < 0 && lit > len / 50) dark = i
            if (lit >= len / 2) return Edge(dark, i)
        }
        return Edge(if (dark < 0) lines else dark, lines)
    }

    /** How many pixels in this line aren't black. */
    private fun lit(px: ByteArray, line: Int, horizontal: Boolean): Int {
        val len = if (horizontal) W else H
        var lit = 0
        for (i in 0 until len) {
            val o = if (horizontal) (line * W + i) * 4 else (i * W + line) * 4
            val m = maxOf(px[o].toInt() and 255, px[o + 1].toInt() and 255, px[o + 2].toInt() and 255)
            if (m > DARK) lit++
        }
        return lit
    }

    companion object {
        /** Bars are black, 0 plus some noise; dark greys above this are picture. */
        const val DARK = 10
        const val SLACK = 8
        /** 2.5 s at 60 fps. */
        const val GROW_FRAMES = 150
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
