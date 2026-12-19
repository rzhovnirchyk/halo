package app.halo

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.math.exp

/** Picture level → LED level. The capture is full range (black 0, white 255); gamma 2.2, below 1 is off. */
private val GAMMA = FloatArray(256) { 255f * Math.pow(it / 255.0, 2.2).toFloat() }

/**
 * Eases each LED towards the latest captured colour. Frames arrive at 20-50 fps and the strip is driven at
 * 60 fps, so without this the LEDs would step. Brighter targets use [Speed.riseMs], darker ones [Speed.fallMs].
 */
class Smoother(size: Int) {
    private val target = FloatArray(size * 3)
    private val value = FloatArray(size * 3)
    val size get() = value.size / 3

    fun setTarget(colours: IntArray) {
        if (colours.size * 3 != target.size) return
        for (i in colours.indices) {
            target[i * 3] = ((colours[i] shr 16) and 255).toFloat()
            target[i * 3 + 1] = ((colours[i] shr 8) and 255).toFloat()
            target[i * 3 + 2] = (colours[i] and 255).toFloat()
        }
    }

    fun clear() = target.fill(0f)

    /** Moves [dtMs] forward; returns false when everything has already arrived. */
    fun step(dtMs: Float, speed: Speed): Boolean {
        val rise = 1f - exp(-dtMs / speed.riseMs)
        val fall = 1f - exp(-dtMs / speed.fallMs)
        var moving = false
        for (i in value.indices) {
            val d = target[i] - value[i]
            if (d == 0f) continue
            if (d > -0.5f && d < 0.5f) { value[i] = target[i]; moving = true; continue }
            value[i] += d * if (d > 0) rise else fall
            moving = true
        }
        return moving
    }

    /**
     * Colour [i] for the strip: gamma-corrected, then scaled per channel by [gains] (brightness and white
     * balance). The picture is gamma-encoded but LEDs are linear, and WLED skips its own gamma for live data,
     * so without this dark scenes would still glow. Near-black is off at any brightness, and a colour too
     * bright for the LED is scaled down as a whole, so its hue stays the same.
     */
    fun rgb(i: Int, gains: FloatArray, out: ByteArray, at: Int) {
        val r = level(i * 3); val g = level(i * 3 + 1); val b = level(i * 3 + 2)
        val peak = maxOf(r * gains[0], g * gains[1], b * gains[2])
        val scale = if (maxOf(r, g, b) < 1f) 0f else if (peak > 255f) 255f / peak else 1f
        out[at] = toByte(r * gains[0] * scale)
        out[at + 1] = toByte(g * gains[1] * scale)
        out[at + 2] = toByte(b * gains[2] * scale)
    }

    private fun level(at: Int) = GAMMA[value[at].coerceIn(0f, 255f).toInt()]

    private fun toByte(v: Float) = (if (v < 1f) 0 else (v + 0.5f).toInt().coerceAtMost(255)).toByte()

    fun colour(i: Int): Int =
        (value[i * 3].toInt() shl 16) or (value[i * 3 + 1].toInt() shl 8) or value[i * 3 + 2].toInt()
}

/**
 * Sends LED colours to WLED over DDP (UDP 4048), RGB, 8 bits per channel. A frame that didn't change is sent
 * again once a second only, which keeps WLED in live mode.
 */
class DdpSender(host: String) : AutoCloseable {
    private val address = InetAddress.getByName(host)
    private val socket = DatagramSocket()
    private val packet = ByteArray(HEADER + MAX_DATA)
    private var last = ByteArray(0)
    private var lastSentAt = 0L
    private var sequence = 0

    fun send(rgb: ByteArray, nowMs: Long) {
        if (rgb.contentEquals(last) && nowMs - lastSentAt < KEEPALIVE_MS) return
        last = rgb.copyOf()
        lastSentAt = nowMs
        sequence = sequence % 15 + 1
        var offset = 0
        while (offset < rgb.size || offset == 0) {
            val len = minOf(MAX_DATA, rgb.size - offset)
            val final = offset + len >= rgb.size
            packet[0] = (0x40 or if (final) 0x01 else 0).toByte()
            packet[1] = sequence.toByte()
            packet[2] = 0x0B // RGB, 8 bit
            packet[3] = 1 // display
            packet[4] = (offset ushr 24).toByte(); packet[5] = (offset ushr 16).toByte()
            packet[6] = (offset ushr 8).toByte(); packet[7] = offset.toByte()
            packet[8] = (len ushr 8).toByte(); packet[9] = len.toByte()
            System.arraycopy(rgb, offset, packet, HEADER, len)
            socket.send(DatagramPacket(packet, HEADER + len, address, PORT))
            offset += len
            if (len == 0) break
        }
    }

    override fun close() = socket.close()

    companion object {
        const val PORT = 4048
        const val HEADER = 10
        const val MAX_DATA = 480 * 3
        const val KEEPALIVE_MS = 1000L
    }
}
