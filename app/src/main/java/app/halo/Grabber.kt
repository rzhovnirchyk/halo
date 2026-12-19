package app.halo

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipFile
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * The capture helper. Runs as the shell user, started by [LightService] over the TV's own ADB:
 *
 *   CLASSPATH=<apk> app_process /system/bin app.halo.Grabber <left> <top> <right> <bottom> <depth%> <subtitles 0|1>
 *
 * Picture source: the TV's own capture tool, which sees the final picture (apps, video, HDMI). Three ways to
 * drive it, best first; the first that delivers frames wins:
 *   stream  an unmodified copy of the tool with [libhalocap.so] preloaded, which keeps capturing inside one
 *           run and pipes every frame back (about 30-50 fps)
 *   quick   the copy run once per frame with the library only skipping its start-up wait, several in parallel
 *   basic   the tool itself, run once per frame, several in parallel
 *
 * Input, one line each:
 *   R l t r b     read only this part of the picture (shares 0..1), where the app plays its test clip
 *   R             the whole picture again
 *
 * Output, one line each:
 *   F rrggbb...   LED colours after each frame, clockwise order (see [Sides])
 *   I key=value   stats, once per second
 *   X text        a problem to show
 */
object Grabber {
    private const val DIR = "/data/local/tmp/halo"
    private const val TOOL = "/vendor/bin/CaptureCmd.bin"
    private const val COPY = "halo-cap"
    private const val LIB = "libhalocap.so"
    private const val OUT_FILE = "P10-${W}x$H-F0.argb8888"
    private const val TOOL_ARGS = "-m 0 -p 10 -f 2 -O $W,$H -S 0"
    private const val SHOT_WORKERS = 3
    private const val SHOT_STAGGER_MS = 90L
    private const val CLOSE_WAIT_MS = 3000L
    private const val FAILED_WAIT_MS = 30_000L
    private const val RETRY_STREAM_NS = 60_000_000_000L

    @Volatile private var mode = "starting"
    @Volatile private var frames = 0
    /** The shells that run the tool once per frame. Safe to kill: the tool run they started still finishes. */
    private val loops = mutableListOf<Process>()

    @JvmStatic
    fun main(args: Array<String>) {
        val n = args.map { it.toIntOrNull() ?: 0 }
        val sides = Sides(n[0], n[1], n[2], n[3])
        val depth = n.getOrElse(4) { 15 }.coerceIn(1, 50) / 100f
        val subtitles = n.getOrElse(5) { 0 } == 1
        File(DIR).mkdirs()
        stopPrevious()
        Runtime.getRuntime().addShutdownHook(Thread { synchronized(loops) { loops.forEach { it.destroyForcibly() } } })
        if (!File(TOOL).exists()) {
            say("X This TV has no supported capture tool")
            exitProcess(2)
        }
        val picture = Picture(sides, depth, subtitles)
        thread(isDaemon = true, name = "stats") { stats(picture) }
        thread(isDaemon = true, name = "input") {
            val input = System.`in`.bufferedReader()
            while (true) {
                val line = input.readLine() ?: break
                if (line.startsWith("R")) picture.region = parseRegion(line)
            }
        }
        capture(picture::handle)
    }

    private fun capture(onFrame: (ByteArray) -> Unit) {
        while (true) {
            val lib = prepare()
            if (lib != null) {
                var misses = 0
                while (misses < 3) {
                    mode = "stream"
                    if (stream(lib, onFrame) > 0) misses = 0 else Thread.sleep(1000L * ++misses)
                }
            }
            // Streaming doesn't work right now (after a reboot the capture service can take a while to come up):
            // capture frame by frame for a minute, then try streaming again.
            shots(lib, onFrame, System.nanoTime() + RETRY_STREAM_NS)
        }
    }

    /**
     * One run of the tool with the library preloaded; returns how many frames it gave.
     *
     * The capture service has 32 slots and frees one only when the tool closes it, so a killed tool uses its slot
     * up until the TV restarts. The tool is therefore never killed: closing our end of the pipe makes the library
     * stop the loop, and the tool then closes its slot and exits by itself. The same happens when this helper dies.
     */
    private fun stream(lib: String, onFrame: (ByteArray) -> Unit): Int {
        File(DIR, "s").mkdirs()
        val p = start(
            "cd $DIR && HALO_FRAME=$FRAME_BYTES HALO_NOSLEEP=1 LD_PRELOAD=$lib exec ./$COPY $TOOL_ARGS -d $DIR/s " +
                "3>&1 >/dev/null 2>&1 </dev/null",
        )
        val got = AtomicInteger()
        val last = AtomicLong(System.nanoTime())
        val stopped = AtomicBoolean()
        val reader = thread(isDaemon = true, name = "stream") {
            val frame = ByteArray(FRAME_BYTES)
            try {
                DataInputStream(BufferedInputStream(p.inputStream, FRAME_BYTES * 2)).use { input ->
                    while (!stopped.get()) {
                        input.readFully(frame)
                        if (stopped.get()) break
                        last.set(System.nanoTime())
                        got.incrementAndGet()
                        onFrame(frame)
                    }
                }
            } catch (_: IOException) {
            }
        }
        while (reader.isAlive) {
            reader.join(500)
            val limit = if (got.get() == 0) 5_000_000_000L else 2_000_000_000L
            if (System.nanoTime() - last.get() > limit) break
        }
        // A stuck tool is left alone: if it wakes up, the reader closes the pipe at its next frame.
        stopped.set(true)
        if (!reader.isAlive) p.waitFor(CLOSE_WAIT_MS, TimeUnit.MILLISECONDS)
        return got.get()
    }

    /** Runs the tool once per frame in several loops at once, until [untilNs]. */
    private fun shots(lib: String?, onFrame: (ByteArray) -> Unit, untilNs: Long) {
        var preload = lib
        while (System.nanoTime() < untilNs) {
            mode = if (preload != null) "quick" else "basic"
            val run = if (preload != null) "HALO_NOSLEEP=1 LD_PRELOAD=$preload ./$COPY" else TOOL
            val ok = IntArray(1)
            val bad = IntArray(1)
            val workers = (0 until SHOT_WORKERS).map { i ->
                Thread.sleep(SHOT_STAGGER_MS)
                val dir = File(DIR, "w$i").apply { mkdirs() }
                val p = start(
                    "cd $DIR; while kill -0 \$PPID 2>/dev/null; do " +
                        "$run $TOOL_ARGS -d ${dir.path} </dev/null >/dev/null 2>&1; c=\$?; echo \$c; " +
                        "[ \$c = 0 ] || sleep 1; done",
                )
                synchronized(loops) { loops += p }
                thread(isDaemon = true, name = "shot$i") {
                    val lines = p.inputStream.bufferedReader()
                    val frame = ByteArray(FRAME_BYTES)
                    while (true) {
                        val code = lines.readLine() ?: break
                        val f = File(dir, OUT_FILE)
                        val good = code == "0" && f.length() == FRAME_BYTES.toLong() &&
                            runCatching { f.inputStream().use { DataInputStream(it).readFully(frame) } }.isSuccess
                        synchronized(ok) {
                            if (good) { ok[0]++; onFrame(frame) } else bad[0]++
                        }
                    }
                }
                p
            }
            // Keeps failing: without the library next, and after that a long pause.
            while (System.nanoTime() < untilNs) {
                Thread.sleep(1000)
                val broken = synchronized(ok) { ok[0] == 0 && bad[0] >= 6 }
                if (broken) break
                if (workers.none { it.isAlive }) break
            }
            workers.forEach { it.destroyForcibly(); synchronized(loops) { loops -= it } }
            if (System.nanoTime() >= untilNs) return
            if (preload == null) {
                say("X Capture keeps failing")
                Thread.sleep(FAILED_WAIT_MS)
            }
            preload = null
        }
    }

    /** Copies the tool as it is and unpacks the library next to it. Null when either step fails. */
    private fun prepare(): String? = runCatching {
        val tool = File(TOOL)
        val copy = File(DIR, COPY)
        tool.copyTo(copy, overwrite = true)
        copy.setExecutable(true, false)
        val is64 = tool.inputStream().use { it.readNBytes(5) }[4].toInt() == 2
        val abi = if (is64) "arm64-v8a" else "armeabi-v7a"
        val apk = System.getenv("CLASSPATH")!!.split(':').first()
        val lib = File(DIR, LIB)
        ZipFile(apk).use { zip ->
            val entry = zip.getEntry("lib/$abi/$LIB") ?: return null
            zip.getInputStream(entry).use { input -> lib.outputStream().use { input.copyTo(it) } }
        }
        lib.setReadable(true, false)
        lib.path
    }.getOrNull()

    private fun start(script: String): Process {
        val p = ProcessBuilder("sh", "-c", script).redirectErrorStream(false).start()
        p.outputStream.close()
        return p
    }

    /** Ends a helper left over from an earlier run. */
    private fun stopPrevious() {
        val pidFile = File(DIR, "pid")
        runCatching {
            val old = pidFile.readText().trim().toInt()
            val cmd = File("/proc/$old/cmdline").readText()
            if (old != android.os.Process.myPid() && "app.halo.Grabber" in cmd) {
                Runtime.getRuntime().exec(arrayOf("kill", "-9", "$old")).waitFor()
            }
        }
        runCatching { pidFile.writeText("${android.os.Process.myPid()}") }
    }

    private fun stats(picture: Picture) {
        var seen = frames
        while (true) {
            Thread.sleep(1000)
            val now = frames
            say("I fps=${now - seen} mode=$mode bars=${picture.bars.run { "$top,$bottom,$left,$right" }}")
            seen = now
        }
    }

    /** "R l t r b" → that part of the frame in pixels (x0, y0, x1, y1); anything else → null. */
    internal fun parseRegion(line: String): IntArray? {
        val f = line.trim().split(' ').drop(1).mapNotNull { it.toFloatOrNull() }
        if (f.size != 4) return null
        val x0 = (f[0] * W).toInt().coerceIn(0, W - 1)
        val y0 = (f[1] * H).toInt().coerceIn(0, H - 1)
        val x1 = (f[2] * W + 0.999f).toInt().coerceIn(x0 + 1, W)
        val y1 = (f[3] * H + 0.999f).toInt().coerceIn(y0 + 1, H)
        return intArrayOf(x0, y0, x1, y1)
    }

    /** Frame → LED colours → one output line. */
    private class Picture(val sides: Sides, val depth: Float, val subtitles: Boolean) {
        val bars = BarFinder()
        @Volatile var region: IntArray? = null
        private var usedRegion: IntArray? = null
        private var boxes = sampleBoxes(sides, bars.area(), depth)
        private val colours = IntArray(sides.total)
        private val line = StringBuilder(2 + sides.total * 6)

        fun handle(px: ByteArray) {
            val r = region
            if (r != null) {
                if (!r.contentEquals(usedRegion)) { boxes = sampleBoxes(sides, r, depth); usedRegion = r }
            } else if (bars.update(px) || usedRegion != null) {
                boxes = sampleBoxes(sides, bars.area(), depth)
                usedRegion = null
            }
            sample(px, boxes, colours, sides, subtitles)
            line.setLength(0)
            line.append("F ")
            for (c in colours) for (shift in intArrayOf(20, 16, 12, 8, 4, 0)) line.append(HEX[(c shr shift) and 15])
            frames++
            say(line)
        }
    }

    private val HEX = "0123456789abcdef".toCharArray()

    private fun say(text: CharSequence) {
        synchronized(System.out) {
            System.out.println(text)
            System.out.flush()
            // The app closed the connection: stop. The capture tool sees its pipe close and exits too.
            if (System.out.checkError()) exitProcess(0)
        }
    }
}
