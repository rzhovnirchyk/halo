package app.halo

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** How fast the LEDs follow the picture: time to rise towards a brighter colour, and to fall back. */
enum class Speed(val label: String, val riseMs: Int, val fallMs: Int) {
    INSTANT("Instant", 40, 120),
    FAST("Fast", 80, 250),
    SMOOTH("Smooth", 160, 500),
    CALM("Calm", 350, 1000),
}

/** Edge depth choices, in percent of the picture's height. */
val DEPTHS = listOf(2, 4, 6, 8, 10, 12, 15)

/** Brightness choices, in percent. Above 100 boosts the picture's own level. */
val BRIGHTNESS = (10..100 step 10) + (125..300 step 25)

const val WHITE_MIN = -3
const val WHITE_MAX = 6

data class Config(
    val on: Boolean = true,
    val host: String = "",
    val deviceName: String = "",
    val sides: Sides = Sides(0, 0, 0, 0),
    val corner: Corner = Corner.BOTTOM_RIGHT,
    val clockwise: Boolean = false,
    val shift: Int = 0,
    val speed: Speed = Speed.FAST,
    val brightness: Int = 100,
    val depth: Int = 15,
    val subtitles: Boolean = true,
    /** White balance: below 0 warmer, above 0 cooler. */
    val white: Int = 0,
) {
    /** Brightness and white balance as one gain per channel (R, G, B). */
    fun gains(): FloatArray {
        val b = brightness / 100f
        val k = white.toFloat()
        return if (k >= 0) floatArrayOf(b * (1 - 0.05f * k), b * (1 - 0.02f * k), b)
        else floatArrayOf(b, b * (1 + 0.02f * k), b * (1 + 0.07f * k))
    }

    val whiteLabel get() = when {
        white == 0 -> "Neutral"
        white < 0 -> "Warm ${-white}"
        else -> "Cool $white"
    }

    val ready get() = host.isNotBlank() && sides.total > 0
}

object Store {
    private lateinit var prefs: SharedPreferences
    private val state = MutableStateFlow(Config())
    val config: StateFlow<Config> = state.asStateFlow()

    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences("halo", Context.MODE_PRIVATE)
        state.value = read()
    }

    fun update(change: (Config) -> Config) {
        val next = change(state.value)
        state.value = next
        write(next)
    }

    private fun read(): Config {
        val d = Config()
        val p = prefs
        return Config(
            on = p.getBoolean("on", d.on),
            host = p.getString("host", d.host)!!,
            deviceName = p.getString("deviceName", d.deviceName)!!,
            sides = Sides(p.getInt("left", 0), p.getInt("top", 0), p.getInt("right", 0), p.getInt("bottom", 0)),
            corner = enumOr(p.getString("corner", null), d.corner),
            clockwise = p.getBoolean("clockwise", d.clockwise),
            shift = p.getInt("shift", d.shift),
            speed = enumOr(p.getString("speed", null), d.speed),
            brightness = p.getInt("brightness", d.brightness).coerceIn(BRIGHTNESS.first(), BRIGHTNESS.last()),
            depth = p.getInt("depth", d.depth).coerceIn(DEPTHS.first(), DEPTHS.last()),
            subtitles = p.getBoolean("subtitles", d.subtitles),
            white = p.getInt("white", d.white).coerceIn(WHITE_MIN, WHITE_MAX),
        )
    }

    private fun write(c: Config) {
        prefs.edit()
            .putBoolean("on", c.on)
            .putString("host", c.host)
            .putString("deviceName", c.deviceName)
            .putInt("left", c.sides.left).putInt("top", c.sides.top)
            .putInt("right", c.sides.right).putInt("bottom", c.sides.bottom)
            .putString("corner", c.corner.name)
            .putBoolean("clockwise", c.clockwise)
            .putInt("shift", c.shift)
            .putString("speed", c.speed.name)
            .putInt("brightness", c.brightness)
            .putInt("depth", c.depth)
            .putBoolean("subtitles", c.subtitles)
            .putInt("white", c.white)
            .apply()
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, fallback: E): E =
        enumValues<E>().firstOrNull { it.name == name } ?: fallback
}
