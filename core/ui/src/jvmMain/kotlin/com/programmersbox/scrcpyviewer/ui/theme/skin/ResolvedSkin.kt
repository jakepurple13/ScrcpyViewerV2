package com.programmersbox.scrcpyviewer.ui.theme.skin

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.SystemFont
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.skins.PatternKind
import com.programmersbox.scrcpyviewer.skins.ResolvedSkinSpec
import com.programmersbox.scrcpyviewer.skins.SkinBorder
import com.programmersbox.scrcpyviewer.skins.SkinColor
import com.programmersbox.scrcpyviewer.skins.SkinFill
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import com.programmersbox.scrcpyviewer.skins.SliceRepeat
import com.programmersbox.scrcpyviewer.skins.argb
import com.programmersbox.scrcpyviewer.skins.forStates
import com.programmersbox.scrcpyviewer.ui.theme.fontAvailable
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/** The skin the nearest Custom [com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme] draws; null otherwise. */
val LocalSkin = staticCompositionLocalOf<ResolvedSkin?> { null }

/** A corner radius as a shape: 999 dp or more is a pill, 0 is square. */
fun skinShape(corner: Dp): Shape = when {
    corner >= 999.dp -> RoundedCornerShape(50)
    corner <= 0.dp -> RectangleShape
    else -> RoundedCornerShape(corner)
}

/** A fill with its colors resolved; [skinPart] turns it into a brush for the part's size. */
sealed interface PartFill {
    data class Solid(val color: Color) : PartFill
    data class Gradient(val colors: List<Color>, val angle: Float) : PartFill
    data class Pattern(val kind: PatternKind, val color: Color, val on: Color?, val size: Dp) : PartFill

    /** An image file drawn as a 9-slice; [stamp] is the file's version for the cache. */
    data class Image(
        val file: Path,
        val stamp: Long,
        val slice: List<Int>,
        val repeat: SliceRepeat,
        val pixelated: Boolean,
        /** Fades the image (a disabled part). */
        val alpha: Float = 1f,
    ) : PartFill
}

@Immutable
data class ResolvedShadow(val offset: DpOffset, val blur: Dp, val spread: Dp, val color: Color, val inset: Boolean)

/**
 * How one part draws in one set of states. Null fields fall back to the Material control; [borderColor] is the
 * outline's color (null: the scheme's outline).
 */
@Immutable
data class PartLook(
    val fill: PartFill?,
    val text: Color?,
    val border: SkinBorder?,
    val borderColor: Color?,
    val corner: Dp?,
    val shadows: List<ResolvedShadow>,
    val offset: DpOffset,
    val brightness: Float,
    val font: FontFamily?,
)

/** A resolved skin in Compose terms. [hasFont] decides whether an installed family exists (tests pass their own). */
@Immutable
class ResolvedSkin(val spec: ResolvedSkinSpec, private val hasFont: (String) -> Boolean = ::fontAvailable) {
    private val looks = ConcurrentHashMap<Pair<SkinSlot, Set<SkinState>>, Any>()
    private val fonts = ConcurrentHashMap<String, FontFamily>()

    val body: FontFamily = family(spec.type.font)
    val display: FontFamily = family(spec.type.display)
    val corner: Dp = spec.corner.dp

    fun color(c: SkinColor): Color? = spec.argb(c)?.let { Color(it) }

    /** A role from the skin's colors. */
    fun role(name: String): Color? = spec.colors[name]?.let { Color(it) }

    /** [slot] drawn in [active] states, or null when the skin has no recipe for it. */
    fun look(slot: SkinSlot, active: Set<SkinState>): PartLook? {
        val recipe = spec.recipes[slot] ?: return null
        return looks.getOrPut(slot to active) { build(recipe.forStates(active)) } as PartLook
    }

    /** The image to draw: the dark one in a dark skin when set. No `base` folder, no image. */
    private fun imageFill(f: SkinFill.Image): PartFill.Image? {
        val base = f.base ?: return null
        val path = if (spec.dark) f.dark ?: f.path else f.path
        val file = try { Path.of(base).resolve(path) } catch (e: InvalidPathException) { return null }
        return PartFill.Image(file, f.stamp, f.slice, f.repeat, f.pixelated)
    }

    private fun build(r: com.programmersbox.scrcpyviewer.skins.Recipe) = PartLook(
        fill = when (val f = r.fill) {
            null -> null
            is SkinFill.Solid -> color(f.color)?.let { PartFill.Solid(it) }
            is SkinFill.Gradient -> PartFill.Gradient(f.colors.map { color(it) ?: Color.Transparent }, f.angle)
            is SkinFill.Pattern -> color(f.color)?.let { PartFill.Pattern(f.kind, it, f.on?.let(::color), f.sizeDp.dp) }
            is SkinFill.Image -> imageFill(f)
        },
        text = r.text?.let(::color),
        border = r.border,
        borderColor = r.border?.color?.let(::color),
        corner = r.corner?.dp,
        shadows = r.shadow.orEmpty().map { s ->
            ResolvedShadow(DpOffset(s.x.dp, s.y.dp), s.blur.dp, s.spread.dp, color(s.color) ?: Color.Transparent, s.inset)
        },
        offset = r.offset?.let { DpOffset(it.x.dp, it.y.dp) } ?: DpOffset.Zero,
        brightness = r.brightness ?: 1f,
        font = r.font?.let { if (it == "display") display else family(it) },
    )

    @OptIn(ExperimentalTextApi::class)
    private fun family(name: String?): FontFamily {
        if (name == null) return FontFamily.Default
        return fonts.getOrPut(name) { if (hasFont(name)) FontFamily(SystemFont(name)) else FontFamily.Default }
    }

    override fun equals(other: Any?): Boolean = other is ResolvedSkin && other.spec == spec
    override fun hashCode(): Int = spec.hashCode()
}
