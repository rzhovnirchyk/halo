package app.halo

import kotlin.math.roundToInt

/**
 * LEDs on each side of the screen.
 *
 * Inside the app every colour list uses one fixed order, clockwise seen from the front:
 * left side bottom to top, top left to right, right side top to bottom, bottom right to left.
 * [stripOrder] turns that into the order of the physical strip.
 */
data class Sides(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val total: Int get() = left + top + right + bottom
    fun toList() = listOf(left, top, right, bottom)

    companion object {
        /** Spreads [total] LEDs around a 16:9 screen, on three sides when [bottom] is false. */
        fun split(total: Int, bottom: Boolean): Sides {
            if (total <= 0) return Sides(0, 0, 0, 0)
            val across = (total * 16.0 / if (bottom) 50 else 34).roundToInt()
            val rest = total - across * if (bottom) 2 else 1
            val l = rest / 2
            return Sides(l, across, rest - l, if (bottom) across else 0)
        }
    }
}

enum class Corner(val label: String) {
    BOTTOM_LEFT("Bottom left"), TOP_LEFT("Top left"), TOP_RIGHT("Top right"), BOTTOM_RIGHT("Bottom right");

    /** Where this corner sits in the clockwise order. */
    fun position(s: Sides) = when (this) {
        BOTTOM_LEFT -> 0
        TOP_LEFT -> s.left
        TOP_RIGHT -> s.left + s.top
        BOTTOM_RIGHT -> s.left + s.top + s.right
    }
}

/** For each LED on the strip, the index of the clockwise colour it shows. */
fun stripOrder(s: Sides, start: Corner, clockwise: Boolean, shift: Int): IntArray {
    val n = s.total
    if (n == 0) return IntArray(0)
    val c = start.position(s)
    return IntArray(n) { i -> Math.floorMod((if (clockwise) c + i else c - 1 - i) + shift, n) }
}

/** Which side each clockwise index belongs to: 0 left, 1 top, 2 right, 3 bottom. */
fun sideOf(s: Sides, index: Int): Int {
    var i = index
    s.toList().forEachIndexed { side, count -> if (i < count) return side; i -= count }
    return 3
}

/**
 * Sampling boxes, four ints per LED (x0, y0, x1, y1, end exclusive), in clockwise order.
 * [area] is the part of the picture with content (x0, y0, x1, y1); [depth] is how far each box reaches in,
 * as a share of the area's height.
 */
fun sampleBoxes(s: Sides, area: IntArray, depth: Float): IntArray {
    val (ax0, ay0, ax1, ay1) = area.toList()
    val w = ax1 - ax0
    val h = ay1 - ay0
    val d = (h * depth).roundToInt().coerceIn(1, minOf(w, h))
    val out = IntArray(s.total * 4)
    var k = 0
    fun put(x0: Int, y0: Int, x1: Int, y1: Int) {
        out[k++] = x0; out[k++] = y0; out[k++] = maxOf(x1, x0 + 1); out[k++] = maxOf(y1, y0 + 1)
    }
    fun cut(from: Int, len: Int, parts: Int, i: Int) = from + len * i / parts
    for (i in 0 until s.left) put(ax0, cut(ay0, h, s.left, s.left - 1 - i), ax0 + d, cut(ay0, h, s.left, s.left - i))
    for (i in 0 until s.top) put(cut(ax0, w, s.top, i), ay0, cut(ax0, w, s.top, i + 1), ay0 + d)
    for (i in 0 until s.right) put(ax1 - d, cut(ay0, h, s.right, i), ax1, cut(ay0, h, s.right, i + 1))
    for (i in 0 until s.bottom) put(cut(ax0, w, s.bottom, s.bottom - 1 - i), ay1 - d, cut(ax0, w, s.bottom, s.bottom - i), ay1)
    return out
}
