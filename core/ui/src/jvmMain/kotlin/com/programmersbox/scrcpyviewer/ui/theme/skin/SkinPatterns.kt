package com.programmersbox.scrcpyviewer.ui.theme.skin

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.LinearGradientShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import com.programmersbox.scrcpyviewer.skins.PatternKind
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * A repeating tile of [kind]: [color] marks over [on] (transparent when null). [size] is the pattern's period:
 * scanlines draw a 1 px line every [size], dither a checker of [size]/2 cells, checker squares of [size], dots a
 * 1 px dot every [size], noise a fixed 16 px random tile (seed 7, so screenshots stay the same).
 */
@Composable
fun rememberPatternBrush(kind: PatternKind, color: Color, on: Color?, size: Dp): ShaderBrush {
    val density = LocalDensity.current
    val period = with(density) { size.roundToPx() }.coerceAtLeast(1)
    return remember(kind, color, on, period) { patternBrush(kind, color, on ?: Color.Transparent, period) }
}

internal fun patternBrush(kind: PatternKind, color: Color, on: Color, period: Int): ShaderBrush {
    val (w, h) = when (kind) {
        PatternKind.Scanlines -> 1 to period.coerceAtLeast(2)
        PatternKind.Dither -> period.coerceAtLeast(2).let { it to it }
        PatternKind.Checker -> period * 2 to period * 2
        PatternKind.Dots -> period.coerceAtLeast(2).let { it to it }
        PatternKind.Noise -> 16 to 16
    }
    val bitmap = ImageBitmap(w, h)
    val canvas = Canvas(bitmap)
    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { this.color = on; blendMode = BlendMode.Src })
    val paint = Paint().apply { this.color = color }
    when (kind) {
        PatternKind.Scanlines -> canvas.drawRect(0f, 0f, 1f, 1f, paint)
        PatternKind.Dither -> {
            val c = w / 2f
            canvas.drawRect(0f, 0f, c, c, paint)
            canvas.drawRect(c, c, 2 * c, 2 * c, paint)
        }
        PatternKind.Checker -> {
            val c = period.toFloat()
            canvas.drawRect(0f, 0f, c, c, paint)
            canvas.drawRect(c, c, 2 * c, 2 * c, paint)
        }
        PatternKind.Dots -> canvas.drawRect(0f, 0f, 1f, 1f, paint)
        PatternKind.Noise -> {
            val random = Random(7)
            for (y in 0 until h) for (x in 0 until w) {
                if (random.nextFloat() < 0.35f) {
                    val p = Paint().apply { this.color = color.copy(alpha = color.alpha * (0.3f + random.nextFloat() * 0.7f)) }
                    canvas.drawRect(x.toFloat(), y.toFloat(), x + 1f, y + 1f, p)
                }
            }
        }
    }
    return ShaderBrush(ImageShader(bitmap, TileMode.Repeated, TileMode.Repeated))
}

/** A linear gradient at a CSS angle: 0 runs bottom to top, 90 left to right, 180 top to bottom. */
internal class AngleGradient(private val colors: List<Color>, private val angle: Float) : ShaderBrush() {
    override fun createShader(size: Size): Shader {
        val rad = Math.toRadians(angle.toDouble())
        val dx = sin(rad).toFloat()
        val dy = -cos(rad).toFloat()
        val half = (abs(size.width * dx) + abs(size.height * dy)) / 2
        val c = size.center
        val stops = if (colors.size == 1) colors + colors else colors
        return LinearGradientShader(Offset(c.x - dx * half, c.y - dy * half), Offset(c.x + dx * half, c.y + dy * half), stops)
    }

    override fun equals(other: Any?) = other is AngleGradient && other.colors == colors && other.angle == angle
    override fun hashCode() = colors.hashCode() * 31 + angle.hashCode()
}
