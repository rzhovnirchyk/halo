package app.halo

import android.content.Context
import android.media.MediaPlayer
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.roundToInt
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Surface
import androidx.tv.material3.Text

object Palette {
    val background = Color(0xFF0E0F13)
    val card = Color(0xFF181A20)
    val focus = Color(0xFFF2F2F5)
    val onFocus = Color(0xFF0E0F13)
    val text = Color(0xFFF2F2F5)
    val dim = Color(0xFF8B8F9A)
    val accent = Color(0xFFFF8A3D)
    val good = Color(0xFF4ADE80)
    val bad = Color(0xFFF87171)
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text.uppercase(), color = Palette.dim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.2.sp, modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 6.dp),
    )
}

/**
 * One settings line. Left and right on the remote call [onLeft] / [onRight] (for values), OK calls [onClick].
 * A small "‹ value ›" hint shows when left/right do something.
 */
@Composable
fun SettingRow(
    label: String,
    value: String = "",
    hint: String? = null,
    onClick: () -> Unit = {},
    onLeft: (() -> Unit)? = null,
    onRight: (() -> Unit)? = null,
    valueColor: Color? = null,
) {
    val keys = Modifier.onPreviewKeyEvent { e ->
        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (e.key) {
            Key.DirectionLeft -> onLeft?.let { it(); true } ?: false
            Key.DirectionRight -> onRight?.let { it(); true } ?: false
            else -> false
        }
    }
    Surface(
        onClick = onClick,
        modifier = keys.fillMaxWidth().padding(vertical = 3.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Palette.card, contentColor = Palette.text,
            focusedContainerColor = Palette.focus, focusedContentColor = Palette.onFocus,
            pressedContainerColor = Palette.focus, pressedContentColor = Palette.onFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                Column {
                    Text(label, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    if (hint != null) Text(hint, fontSize = 12.sp, color = LocalContentColor.current.copy(alpha = 0.6f))
                }
            }
            val stepper = onLeft != null || onRight != null
            val c = valueColor ?: LocalContentColor.current
            if (stepper) Text("‹  ", fontSize = 16.sp, color = c.copy(alpha = 0.5f))
            Text(value, fontSize = 16.sp, color = c, fontWeight = FontWeight.SemiBold)
            if (stepper) Text("  ›", fontSize = 16.sp, color = c.copy(alpha = 0.5f))
        }
    }
}

/** An on/off pill used as a value. */
@Composable
fun Toggle(on: Boolean) {
    Box(
        Modifier.size(width = 40.dp, height = 22.dp)
            .background(if (on) Palette.accent else Palette.dim.copy(alpha = 0.4f), CircleShape)
            .padding(3.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) { Box(Modifier.size(16.dp).background(Color.White, CircleShape)) }
}

@Composable
fun StatusLine(s: Status) {
    val dot = when {
        s.problem -> Palette.bad
        s.running -> Palette.good
        else -> Palette.dim
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(dot, CircleShape))
        Spacer(Modifier.width(10.dp))
        Text(s.text, color = Palette.text, fontSize = 15.sp)
        if (s.running) {
            Text("   ${s.fps} fps · ${s.method}", color = Palette.dim, fontSize = 15.sp)
        }
    }
}

/** The preview's TV screen inside a [w] x [h] box: 16:9, with room for the LEDs around it. */
private fun screenRect(w: Float, h: Float): Rect {
    val pad = minOf(w, h) * 0.12f
    val sw = minOf(w - pad * 2, (h - pad * 2) * 16 / 9)
    val sh = sw * 9 / 16
    return Rect(Offset((w - sw) / 2, (h - sh) / 2), Size(sw, sh))
}

/**
 * The screen with its LEDs around it. The screen plays the test clip; [colours] are in clockwise order and each
 * LED sits where it is on the real strip, with a soft glow outwards.
 */
@Composable
fun Preview(sides: Sides, colours: IntArray, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier) {
        val screen = screenRect(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        Canvas(Modifier.fillMaxSize()) {
            val pad = size.minDimension * 0.12f
            val (left, top) = screen.left to screen.top
            val (sw, sh) = screen.width to screen.height
            val n = sides.total
            if (n > 0 && colours.size == n) {
                // LED spacing on the busiest side sets the dot size, so dots never overlap.
                val gap = minOf(sw / maxOf(1, sides.top, sides.bottom), sh / maxOf(1, sides.left, sides.right))
                val dot = minOf(gap * 0.42f, pad * 0.09f).coerceAtLeast(1.5f)
                val out = pad * 0.22f
                val glow = pad * 0.5f
                for (i in 0 until n) {
                    val (x, y) = ledPoint(sides, i, left, top, sw, sh, out)
                    val c = Color(0xFF000000.toInt() or colours[i])
                    drawCircle(Brush.radialGradient(listOf(c.copy(alpha = 0.3f), Color.Transparent), Offset(x, y), glow), glow, Offset(x, y))
                }
                for (i in 0 until n) {
                    val (x, y) = ledPoint(sides, i, left, top, sw, sh, out)
                    drawCircle(Color(0xFF000000.toInt() or colours[i]), dot, Offset(x, y))
                }
            }
            drawRoundRect(Color(0xFF2A2D35), Offset(left - 2f, top - 2f), Size(sw + 4f, sh + 4f), CornerRadius(10f), style = Stroke(3f))
        }
        val d = LocalDensity.current
        AndroidView(
            factory = ::TestClipView,
            modifier = Modifier
                .offset { IntOffset(screen.left.roundToInt(), screen.top.roundToInt()) }
                .size(with(d) { screen.width.toDp() }, with(d) { screen.height.toDp() })
                .onGloballyPositioned { c ->
                    val b = c.boundsInWindow()
                    val root = c.findRootCoordinates().size
                    Live.clipRect.value = floatArrayOf(
                        b.left / root.width, b.top / root.height, b.right / root.width, b.bottom / root.height,
                    )
                },
        )
    }
}

/** Plays the test clip on a loop, muted, while it is on screen. */
private class TestClipView(context: Context) : SurfaceView(context), SurfaceHolder.Callback {
    private var player: MediaPlayer? = null

    init { holder.addCallback(this) }

    override fun surfaceCreated(holder: SurfaceHolder) {
        player = MediaPlayer.create(context, R.raw.test_clip)?.apply {
            setDisplay(holder)
            isLooping = true
            setVolume(0f, 0f)
            start()
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        player?.release()
        player = null
    }
}

/** Centre of clockwise LED [i], [out] beyond the screen edge. */
private fun ledPoint(s: Sides, i: Int, l: Float, t: Float, w: Float, h: Float, out: Float): Pair<Float, Float> {
    var k = i
    if (k < s.left) return (l - out) to (t + h - h * (k + 0.5f) / s.left)
    k -= s.left
    if (k < s.top) return (l + w * (k + 0.5f) / s.top) to (t - out)
    k -= s.top
    if (k < s.right) return (l + w + out) to (t + h * (k + 0.5f) / s.right)
    k -= s.right
    return (l + w - w * (k + 0.5f) / s.bottom) to (t + h + out)
}
