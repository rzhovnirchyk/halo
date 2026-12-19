package app.halo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

/**
 * Keeps the lights running: starts [Grabber] over ADB, eases its colours and sends them to WLED at 60 fps.
 */
class LightService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val screenOn = MutableStateFlow(true)
    private lateinit var adb: Adb

    /** Latest colours from the helper, clockwise order; null once taken by the render loop. */
    @Volatile private var incoming: IntArray? = null
    @Volatile private var capturing = false
    @Volatile private var lastFrameAt = 0L

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            screenOn.value = intent.action == Intent.ACTION_SCREEN_ON
        }
    }

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        adb = Adb(this)
        startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        screenOn.value = getSystemService(PowerManager::class.java).isInteractive
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        })
        scope.launch { superviseCapture() }
        scope.launch { render() }
    }

    override fun onDestroy() {
        unregisterReceiver(screenReceiver)
        scope.cancel()
        Live.status.value = Status()
        super.onDestroy()
    }

    /** Runs the helper whenever the lights should be on, restarting it when its settings change. */
    private suspend fun superviseCapture() {
        combine(Store.config, screenOn) { c, screen -> CaptureKey(c, screen) }
            .distinctUntilChanged()
            .collectLatest { key ->
                capturing = false
                when {
                    !key.config.on -> Live.status.value = Status("Off")
                    !key.config.ready -> Live.status.value = Status("Choose a WLED controller and LED counts", problem = true)
                    !key.screen -> Live.status.value = Status("Paused while the TV is off")
                    else -> capture(key.config)
                }
            }
    }

    /** The settings the helper depends on; other settings are read live by [render]. */
    private data class CaptureKey(val on: Boolean, val ready: Boolean, val screen: Boolean, val sides: Sides,
                                  val depth: Int, val subtitles: Boolean, val config: Config) {
        constructor(c: Config, screen: Boolean) : this(c.on, c.ready, screen, c.sides, c.depth, c.subtitles, c)
        override fun equals(other: Any?) = other is CaptureKey && on == other.on && ready == other.ready &&
            screen == other.screen && sides == other.sides && depth == other.depth && subtitles == other.subtitles
        override fun hashCode() = listOf(on, ready, screen, sides, depth, subtitles).hashCode()
    }

    private suspend fun capture(c: Config) {
        delay(600) // settings often change several times in a row (LED counts held down on the remote)
        var failures = 0
        while (scope.isActive) {
            capturing = false
            var worked = false
            try {
                Live.status.value = Status("Connecting… allow USB debugging on the TV if asked")
                val dadb = runInterruptible(Dispatchers.IO) { adb.connect() }
                val stream = runInterruptible(Dispatchers.IO) {
                    adb.grantNotifications(dadb)
                    dadb.open(adb.grabberCommand(c))
                }
                Live.status.value = Status("Starting capture…")
                coroutineScope {
                    // Closing the connection is the only way to stop a blocking read: do it on cancel.
                    val closer = launch {
                        try { awaitCancellation() } finally { runCatching { stream.close() }; runCatching { dadb.close() } }
                    }
                    // No frames for a while (the capture service wasn't ready after a reboot, or the helper got
                    // stuck): drop the connection, which starts everything again from scratch.
                    lastFrameAt = System.nanoTime() + STARTUP_GRACE_NS
                    launch {
                        while (true) {
                            delay(2000)
                            if (System.nanoTime() - lastFrameAt > STALL_NS) {
                                runCatching { stream.close() }
                                return@launch
                            }
                        }
                    }
                    // While the app is open, tell the helper where the test clip is; otherwise the whole picture.
                    launch(Dispatchers.IO) {
                        combine(Live.appVisible, Live.clipRect) { v, r -> if (v) r else null }
                            .distinctUntilChanged { a, b -> a.contentEquals(b) }
                            .collect { r ->
                                val line = if (r == null) "R\n" else "R ${r.joinToString(" ") { "%.4f".format(java.util.Locale.ROOT, it) }}\n"
                                runCatching { stream.sink.writeUtf8(line).flush() }
                            }
                    }
                    try {
                        runInterruptible(Dispatchers.IO) {
                            while (true) handle(stream.source.readUtf8Line() ?: break, c.sides.total)
                        }
                    } finally {
                        worked = capturing
                        coroutineContext.cancelChildren()
                    }
                }
                Live.status.value = Status("Capture stopped, restarting…", problem = true)
            } catch (e: Exception) {
                if (!scope.isActive) return
                Live.status.value = Status("Can't reach the TV's ADB: ${e.message ?: e.javaClass.simpleName}", problem = true)
            }
            capturing = false
            failures = if (worked) 0 else failures + 1
            delay(retryDelayMs(failures))
        }
    }

    private fun handle(line: String, leds: Int) {
        when {
            line.startsWith("F ") -> {
                if (line.length != 2 + leds * 6) return
                incoming = IntArray(leds) { i -> line.substring(2 + i * 6, 8 + i * 6).toInt(16) }
                capturing = true
                lastFrameAt = System.nanoTime()
            }
            line.startsWith("I ") -> {
                val f = line.substring(2).split(' ').associate { it.substringBefore('=') to it.substringAfter('=') }
                val fps = f["fps"]?.toIntOrNull() ?: 0
                val method = f["mode"].orEmpty()
                Live.status.value = Status(
                    text = if (fps > 0) "Running" else "Waiting for picture…",
                    running = fps > 0, fps = fps, method = method,
                )
            }
            line.startsWith("X ") -> Live.status.value = Status(line.substring(2), problem = true)
        }
    }

    /** 60 fps: ease towards the latest colours, put them in strip order and send them. */
    private suspend fun render() {
        var smoother = Smoother(0)
        var sender: DdpSender? = null
        var host = ""
        var order = IntArray(0)
        var orderKey: Any? = null
        var rgb = ByteArray(0)
        var last = System.nanoTime()
        var tick = 0
        var idle = true
        while (scope.isActive) {
            val c = Store.config.value
            val n = c.sides.total
            if (smoother.size != n) smoother = Smoother(n)
            val key = listOf(c.sides, c.corner, c.clockwise, c.shift)
            if (key != orderKey) { order = stripOrder(c.sides, c.corner, c.clockwise, c.shift); orderKey = key }
            if (rgb.size != n * 3) rgb = ByteArray(n * 3)
            if (c.host != host) {
                sender?.close()
                host = c.host
                sender = if (host.isBlank()) null else runCatching { DdpSender(host) }.getOrNull()
            }

            val now = System.nanoTime()
            val dt = (now - last) / 1e6f
            last = now
            incoming?.let { smoother.setTarget(it); incoming = null }
            if (!capturing || !c.on) smoother.clear()
            val moving = smoother.step(dt, c.speed)

            val send = when {
                Live.identify.value -> { identify(c.sides, order, rgb); true }
                moving || capturing -> {
                    val gains = c.gains()
                    for (i in 0 until n) smoother.rgb(order[i], gains, rgb, i * 3)
                    true
                }
                else -> false
            }
            if (send) runCatching { sender?.send(rgb, now / 1_000_000) }
            idle = !send

            if (++tick % 4 == 0) {
                Live.colours.value = if (Live.identify.value) testColours(c.sides, order) else IntArray(n) { smoother.colour(it) }
            }
            val spent = System.nanoTime() - now
            delay(((FRAME_NS - spent) / 1_000_000).coerceAtLeast(if (idle) 50 else 1))
        }
        sender?.close()
    }

    /** The side test in clockwise order, for the preview. */
    private fun testColours(s: Sides, order: IntArray): IntArray {
        val out = IntArray(s.total) { SIDE_COLOURS[sideOf(s, it)] }
        for (i in 0 until minOf(5, order.size)) out[order[i]] = 0xFFFFFF
        return out
    }

    private fun identify(s: Sides, order: IntArray, out: ByteArray) {
        for (i in order.indices) {
            val colour = if (i < 5) 0xFFFFFF else SIDE_COLOURS[sideOf(s, order[i])]
            out[i * 3] = (colour shr 16).toByte()
            out[i * 3 + 1] = (colour shr 8).toByte()
            out[i * 3 + 2] = colour.toByte()
        }
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("light", "Lights", NotificationManager.IMPORTANCE_MIN))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "light")
            .setSmallIcon(R.drawable.icon)
            .setContentTitle("Halo is running")
            .setContentIntent(open)
            .build()
    }

    companion object {
        private const val FRAME_NS = 16_666_667L
        private const val STARTUP_GRACE_NS = 20_000_000_000L
        private const val STALL_NS = 15_000_000_000L

        /** Left red, top green, right blue, bottom yellow. */
        val SIDE_COLOURS = intArrayOf(0xFF0000, 0x00FF00, 0x0000FF, 0xFFC000)

        fun start(context: Context) {
            context.startForegroundService(Intent(context, LightService::class.java))
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Store.init(context)
        if (Store.config.value.on) LightService.start(context)
    }
}

/** Pause before the next try: 3 s, doubling up to a minute while capture keeps failing, to spare the TV. */
internal fun retryDelayMs(failures: Int): Long = minOf(60_000L, 3000L shl (failures - 1).coerceIn(0, 5))
