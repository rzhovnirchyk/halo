package app.halo

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Text
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        if (Store.config.value.on) LightService.start(this)
        setContent { App() }
    }

    override fun onStart() {
        super.onStart()
        Live.appVisible.value = true
    }

    override fun onStop() {
        Live.appVisible.value = false
        Live.identify.value = false
        super.onStop()
    }
}

@Composable
private fun App() {
    val context = LocalContext.current
    val c by Store.config.collectAsState()
    val status by Live.status.collectAsState()
    val colours by Live.colours.collectAsState()
    val identify by Live.identify.collectAsState()
    var picking by remember { mutableStateOf(false) }
    var wledLeds by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(c.host) { wledLeds = if (c.host.isBlank()) null else Wled.info(c.host)?.leds }

    fun set(change: (Config) -> Config) = Store.update(change)
    fun sides(change: (Sides) -> Sides) = set { it.copy(sides = change(it.sides)) }

    Row(Modifier.fillMaxSize().background(Palette.background).padding(horizontal = 48.dp, vertical = 32.dp)) {
        Column(Modifier.weight(1.15f).fillMaxHeight()) {
            Text("Halo", color = Palette.text, fontSize = 32.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            StatusLine(status)
            Preview(c.sides, colours, Modifier.fillMaxWidth().weight(1f))
            Text(
                if (c.host.isBlank()) "No controller chosen" else "${c.deviceName.ifBlank { "WLED" }} · ${c.host} · ${c.sides.total} LEDs",
                color = Palette.dim, fontSize = 13.sp,
            )
        }
        Spacer(Modifier.width(36.dp))
        LazyColumn(Modifier.weight(1f).fillMaxHeight().fadeEdges(), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 32.dp)) {
            item {
                SettingRow("Lights", if (c.on) "On" else "Off", onClick = {
                    set { it.copy(on = !it.on) }
                    if (Store.config.value.on) LightService.start(context)
                }, valueColor = if (c.on) Palette.accent else null)
            }

            item { SectionTitle("Picture") }
            item {
                SettingRow("Speed", c.speed.label, hint = "How quickly the lights follow the picture",
                    onClick = { set { it.copy(speed = Speed.entries[(it.speed.ordinal + 1) % Speed.entries.size]) } },
                    onLeft = { set { it.copy(speed = Speed.entries[maxOf(0, it.speed.ordinal - 1)]) } },
                    onRight = { set { it.copy(speed = Speed.entries[minOf(Speed.entries.size - 1, it.speed.ordinal + 1)]) } })
            }
            item {
                SettingRow("Brightness", "${c.brightness}%", hint = "Above 100% boosts dim pictures",
                    onLeft = { set { it.copy(brightness = BRIGHTNESS.lastOrNull { b -> b < it.brightness } ?: BRIGHTNESS.first()) } },
                    onRight = { set { it.copy(brightness = BRIGHTNESS.firstOrNull { b -> b > it.brightness } ?: BRIGHTNESS.last()) } })
            }
            item {
                SettingRow("White balance", c.whiteLabel, hint = "Cooler if whites look yellow",
                    onLeft = { set { it.copy(white = (it.white - 1).coerceAtLeast(WHITE_MIN)) } },
                    onRight = { set { it.copy(white = (it.white + 1).coerceAtMost(WHITE_MAX)) } })
            }
            item {
                SettingRow("Edge depth", "${c.depth}%", hint = "How far into the picture each LED looks",
                    onLeft = { set { it.copy(depth = DEPTHS.lastOrNull { d -> d < it.depth } ?: DEPTHS.first()) } },
                    onRight = { set { it.copy(depth = DEPTHS.firstOrNull { d -> d > it.depth } ?: DEPTHS.last()) } })
            }
            item {
                SettingRow("Ignore subtitles", if (c.subtitles) "On" else "Off", hint = "Bottom LEDs skip white and yellow text",
                    onClick = { set { it.copy(subtitles = !it.subtitles) } })
            }

            item { SectionTitle("Strip") }
            item {
                SettingRow("WLED controller", c.deviceName.ifBlank { c.host.ifBlank { "Choose" } },
                    hint = c.host.ifBlank { null }, onClick = { picking = true })
            }
            val mismatch = wledLeds?.let { if (it != c.sides.total) "Sides add up to ${c.sides.total}, WLED has $it" else null }
            item { CountRow("Left", c.sides.left, mismatch) { v -> sides { it.copy(left = v) } } }
            item { CountRow("Top", c.sides.top, mismatch) { v -> sides { it.copy(top = v) } } }
            item { CountRow("Right", c.sides.right, mismatch) { v -> sides { it.copy(right = v) } } }
            item { CountRow("Bottom", c.sides.bottom, mismatch) { v -> sides { it.copy(bottom = v) } } }
            wledLeds?.let { total ->
                item {
                    SettingRow("Fit $total LEDs", "", hint = "Spread them around a 16:9 screen",
                        onClick = { sides { Sides.split(total, bottom = it.bottom > 0 || it.total == 0) } })
                }
            }
            item {
                SettingRow("Starts at", c.corner.label,
                    onClick = { set { it.copy(corner = Corner.entries[(it.corner.ordinal + 1) % 4]) } },
                    onLeft = { set { it.copy(corner = Corner.entries[(it.corner.ordinal + 3) % 4]) } },
                    onRight = { set { it.copy(corner = Corner.entries[(it.corner.ordinal + 1) % 4]) } })
            }
            item {
                SettingRow("Direction", if (c.clockwise) "Clockwise" else "Counter-clockwise",
                    hint = "Seen from the front of the TV", onClick = { set { it.copy(clockwise = !it.clockwise) } })
            }
            item {
                SettingRow("Shift", "${c.shift}", hint = "Nudge the picture along the strip",
                    onLeft = { set { it.copy(shift = (it.shift - 1).coerceAtLeast(-50)) } },
                    onRight = { set { it.copy(shift = (it.shift + 1).coerceAtMost(50)) } })
            }
            item {
                SettingRow("Side test", if (identify) "On" else "Off",
                    hint = "Each side its own colour, strip start in white",
                    onClick = { Live.identify.value = !Live.identify.value })
            }
        }
    }

    if (picking) DevicePicker(onDone = { picking = false })
}

@Composable
private fun CountRow(label: String, value: Int, warning: String?, onChange: (Int) -> Unit) {
    SettingRow(label, if (value == 0) "None" else "$value", hint = warning,
        onLeft = { onChange((value - 1).coerceAtLeast(0)) },
        onRight = { onChange((value + 1).coerceAtMost(MAX_SIDE)) })
}

private const val MAX_SIDE = 500

@Composable
private fun DevicePicker(onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val found = remember { mutableStateListOf<WledDevice>() }
    var address by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        runCatching { Wled.discover(context).collect { d -> if (found.none { it.host == d.host }) found += d } }
    }

    fun choose(host: String) = scope.launch {
        val d = Wled.info(host.trim())
        if (d == null) { error = "No WLED answered at ${host.trim()}"; return@launch }
        Store.update {
            it.copy(host = d.host, deviceName = d.name,
                sides = if (it.sides.total == d.leds) it.sides else Sides.split(d.leds, bottom = true))
        }
        onDone()
    }

    Dialog(onDismissRequest = onDone) {
        Column(
            Modifier.width(460.dp).background(Palette.background, RoundedCornerShape(20.dp)).padding(24.dp),
        ) {
            Text("WLED controller", color = Palette.text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(if (found.isEmpty()) "Searching the network…" else "Found on the network",
                color = Palette.dim, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
            found.forEach { d -> SettingRow(d.name, "${d.leds} LEDs", hint = d.host, onClick = { choose(d.host) }) }
            SectionTitle("Or enter its address")
            BasicTextField(
                address, { address = it; error = null },
                singleLine = true,
                textStyle = TextStyle(color = Palette.text, fontSize = 16.sp),
                cursorBrush = SolidColor(Palette.accent),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (address.isNotBlank()) choose(address) }),
                modifier = Modifier.fillMaxWidth().background(Palette.card, RoundedCornerShape(14.dp))
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                decorationBox = { inner ->
                    if (address.isEmpty()) Text("192.168.1.50", color = Palette.dim, fontSize = 16.sp)
                    inner()
                },
            )
            if (error != null) Text(error!!, color = Palette.bad, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(6.dp))
            SettingRow("Connect", "", onClick = { if (address.isNotBlank()) choose(address) })
        }
    }
}

/** Fades the list out at its top and bottom instead of cutting rows off. */
private fun Modifier.fadeEdges() = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(
            Brush.verticalGradient(0f to Color.Transparent, 0.04f to Color.Black, 0.96f to Color.Black, 1f to Color.Transparent),
            blendMode = BlendMode.DstIn,
        )
    }
