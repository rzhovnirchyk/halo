package app.halo

import android.content.Context
import dadb.AdbKeyPair
import dadb.Dadb
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

/** What the service is doing, for the screen. */
data class Status(
    val text: String = "Off",
    val running: Boolean = false,
    val problem: Boolean = false,
    val fps: Int = 0,
    val method: String = "",
)

/** State shared between the service and the screen. */
object Live {
    val status = MutableStateFlow(Status())

    /** Current LED colours in clockwise order, about 15 times a second, for the preview. */
    val colours = MutableStateFlow(IntArray(0))

    /** Where the preview's test clip is on screen (left, top, right, bottom as shares of the screen). */
    val clipRect = MutableStateFlow<FloatArray?>(null)

    /** The app is in front: the picture is the app, so the LEDs follow only the test clip. */
    val appVisible = MutableStateFlow(false)

    /** Side test: each side in its own colour and the first LEDs of the strip in white. */
    val identify = MutableStateFlow(false)
}

/**
 * The app's own ADB connection to the TV (127.0.0.1:5555). The first time, the TV asks to allow it; after
 * "Always allow" it connects without asking.
 */
class Adb(private val context: Context) {
    private val key = File(context.filesDir, "adbkey")
    private val pub = File(context.filesDir, "adbkey.pub")

    fun connect(): Dadb {
        if (!key.exists()) {
            AdbKeyPair.generate(key, pub)
            pub.writeText(pub.readText().replace("unknown@unknown", "Halo@TV"))
        }
        return Dadb.create("127.0.0.1", 5555, AdbKeyPair.read(key, pub), connectTimeout = 3000)
    }

    fun grantNotifications(adb: Dadb) {
        adb.shell("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
    }

    fun grabberCommand(c: Config): String {
        val apk = context.applicationInfo.sourceDir
        val s = c.sides
        return "shell:CLASSPATH=$apk exec app_process /system/bin app.halo.Grabber " +
            "${s.left} ${s.top} ${s.right} ${s.bottom} ${c.depth} ${if (c.subtitles) 1 else 0}"
    }
}
