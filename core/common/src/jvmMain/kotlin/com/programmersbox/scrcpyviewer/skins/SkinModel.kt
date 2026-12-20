package com.programmersbox.scrcpyviewer.skins

/**
 * A skin file (format 1, or 2 with image fills) as parsed, before its `extends` chain is resolved. Colors stay unresolved ([SkinColor]) and
 * sizes are in dp. See `docs/superpowers/specs/2026-12-19-custom-style-skins-design.md`.
 */
data class SkinFile(
    val format: Int = 1,
    val name: String,
    val author: String? = null,
    val extends: String? = null,
    val colors: Map<String, SkinColor> = emptyMap(),
    /** The `dark.colors` block; null when the file has no `dark` block. */
    val darkColors: Map<String, SkinColor>? = null,
    val type: SkinType = SkinType(),
    /** `shape.corner`: the default corner radius for parts that don't set their own. */
    val corner: Float? = null,
    val components: Map<SkinSlot, Recipe> = emptyMap(),
)

/** A color value: a hex color, a token from `colors` (optionally at a percent opacity), or transparent. */
sealed interface SkinColor {
    /** [argb] is `0xAARRGGBB`. */
    data class Hex(val argb: Long) : SkinColor

    /** `$name` or `$name/NN`; [alphaPercent] is 0..100, null for the color as is. */
    data class Token(val name: String, val alphaPercent: Int? = null) : SkinColor

    data object Transparent : SkinColor
}

enum class PatternKind(val json: String) {
    Scanlines("scanlines"), Dither("dither"), Checker("checker"), Dots("dots"), Noise("noise");

    companion object {
        fun fromJson(value: String): PatternKind? = entries.firstOrNull { it.json == value }
    }
}

sealed interface SkinFill {
    data class Solid(val color: SkinColor) : SkinFill

    /** [angle] in degrees; 180 runs top to bottom. */
    data class Gradient(val colors: List<SkinColor>, val angle: Float = 180f) : SkinFill

    /** [color] draws the pattern over [on] (the part's own fill when null); [sizeDp] is the pattern's cell. */
    data class Pattern(val kind: PatternKind, val color: SkinColor, val on: SkinColor? = null, val sizeDp: Float = 2f) :
        SkinFill

    /**
     * A picture from the skin's `images/` folder, [slice] being the 9-slice insets [top, right, bottom, left] in image
     * pixels. [base] (the skin folder) and [stamp] (newest mtime of its files) are set by the repository; they are
     * never read from or written to JSON.
     */
    data class Image(
        val path: String,
        val slice: List<Int> = listOf(0, 0, 0, 0),
        val repeat: SliceRepeat = SliceRepeat.Tile,
        val pixelated: Boolean = false,
        val dark: String? = null,
        val base: String? = null,
        val stamp: Long = 0L,
    ) : SkinFill
}

enum class SliceRepeat(val json: String) {
    Tile("tile"), Stretch("stretch");

    companion object {
        fun fromJson(value: String): SliceRepeat? = entries.firstOrNull { it.json == value }
    }
}

enum class BorderKind(val json: String) {
    None("none"), Outline("outline"), Bevel("bevel"), BevelIn("bevelIn"), Soft("soft"), SoftIn("softIn");

    companion object {
        fun fromJson(value: String): BorderKind? = entries.firstOrNull { it.json == value }
    }
}

enum class LineStyle(val json: String) {
    Solid("solid"), Dashed("dashed"), Dotted("dotted"), Double("double");

    companion object {
        fun fromJson(value: String): LineStyle? = entries.firstOrNull { it.json == value }
    }
}

/** [widthDp], [style] and [color] apply to [BorderKind.Outline]; bevels and soft borders use the skin's tones. */
data class SkinBorder(
    val kind: BorderKind,
    val widthDp: Float? = null,
    val style: LineStyle? = null,
    val color: SkinColor? = null,
)

data class SkinShadow(
    val x: Float = 0f,
    val y: Float = 0f,
    val blur: Float = 0f,
    val spread: Float = 0f,
    val color: SkinColor = SkinColor.Hex(0x44000000),
    val inset: Boolean = false,
)

/** Drawn only: never moves layout. */
data class SkinOffset(val x: Float, val y: Float)

enum class SkinState(val json: String) {
    Hover("hover"), Pressed("pressed"), Selected("selected"), Checked("checked"), Focus("focus"), Disabled("disabled");

    companion object {
        fun fromJson(value: String): SkinState? = entries.firstOrNull { it.json == value }
    }
}

/**
 * How one part is drawn. Null fields come from the layer below (the parent skin, then Material). [states] are
 * partial recipes laid over the normal one.
 */
data class Recipe(
    val fill: SkinFill? = null,
    val text: SkinColor? = null,
    val border: SkinBorder? = null,
    /** dp; 999 or more is a pill. */
    val corner: Float? = null,
    /** An empty list means no shadow; null inherits. */
    val shadow: List<SkinShadow>? = null,
    val offset: SkinOffset? = null,
    val brightness: Float? = null,
    /** `"display"` or a font family name. */
    val font: String? = null,
    val states: Map<SkinState, Recipe> = emptyMap(),
)

/** This recipe with every non-null field of [top] laid over it; states merge per state. */
fun Recipe.overlay(top: Recipe): Recipe = Recipe(
    fill = top.fill ?: fill,
    text = top.text ?: text,
    border = top.border ?: border,
    corner = top.corner ?: corner,
    shadow = top.shadow ?: shadow,
    offset = top.offset ?: offset,
    brightness = top.brightness ?: brightness,
    font = top.font ?: font,
    states = (states.keys + top.states.keys).associateWith { s ->
        val below = states[s]
        val above = top.states[s]
        when {
            below == null -> above!!
            above == null -> below
            else -> below.overlay(above)
        }
    },
)

/** The recipe to draw in [state]: the normal recipe with that state's recipe over it, and no states left. */
fun Recipe.forState(state: SkinState?): Recipe {
    val base = copy(states = emptyMap())
    val over = state?.let { states[it] } ?: return base
    return base.overlay(over.copy(states = emptyMap()))
}

/** The order states are laid over the normal recipe; later ones win. */
private val LayerOrder = listOf(SkinState.Selected, SkinState.Checked, SkinState.Hover, SkinState.Focus, SkinState.Pressed)

/**
 * The recipe to draw while every state in [active] holds: [SkinState.Disabled] alone when present, otherwise the
 * normal recipe with selected, checked, hover, focus and pressed laid over it in that order. No states are left.
 */
fun Recipe.forStates(active: Set<SkinState>): Recipe {
    if (SkinState.Disabled in active) return forState(SkinState.Disabled)
    return LayerOrder.filter { it in active }.fold(copy(states = emptyMap())) { acc, s ->
        states[s]?.let { acc.overlay(it.copy(states = emptyMap())) } ?: acc
    }
}

private val Pressable = setOf(SkinState.Hover, SkinState.Pressed, SkinState.Focus, SkinState.Disabled)
private val Selectable = Pressable + SkinState.Selected
private val Checkable = setOf(SkinState.Hover, SkinState.Checked, SkinState.Focus, SkinState.Disabled)
private val Draggable = setOf(SkinState.Hover, SkinState.Pressed, SkinState.Disabled)

/** The parts a skin can restyle, with the states each one can show (the spec's "Recipe slots" table). */
enum class SkinSlot(val json: String, val states: Set<SkinState>) {
    Window("window", emptySet()),
    TitleBar("titleBar", emptySet()),
    Rail("rail", emptySet()),
    RailItem("railItem", Selectable),
    Panel("panel", emptySet()),
    Card("card", emptySet()),
    ListRow("listRow", Selectable),
    Button("button", Pressable),
    OutlinedButton("outlinedButton", Pressable),
    TonalButton("tonalButton", Pressable),
    TextButton("textButton", Pressable),
    IconButton("iconButton", Pressable),
    Chip("chip", Selectable),
    SwitchTrack("switchTrack", Checkable),
    SwitchThumb("switchThumb", Checkable),
    Checkbox("checkbox", Checkable),
    Radio("radio", Checkable),
    Slider("slider", Draggable),
    Field("field", setOf(SkinState.Hover, SkinState.Focus, SkinState.Disabled)),
    Tab("tab", Selectable),
    Segmented("segmented", Selectable),
    Menu("menu", emptySet()),
    MenuItem("menuItem", Selectable),
    Dialog("dialog", emptySet()),
    Tooltip("tooltip", emptySet()),
    Scrollbar("scrollbar", Draggable),
    Progress("progress", Draggable),
    Badge("badge", emptySet()),
    Snackbar("snackbar", emptySet());

    companion object {
        fun fromJson(value: String): SkinSlot? = entries.firstOrNull { it.json == value }
    }
}

/** [titleWeight] is 100..900; [scale] is clamped to 0.9..1.15. Null fields inherit. */
data class SkinType(
    val font: String? = null,
    val display: String? = null,
    val titleWeight: Int? = null,
    val scale: Float? = null,
)

private fun Recipe.imageFills(): List<SkinFill.Image> =
    listOfNotNull(fill as? SkinFill.Image) + states.values.flatMap { it.imageFills() }

/** Every image fill in the file, in slot order, state fills after their recipe's. */
fun SkinFile.imageFills(): List<SkinFill.Image> =
    SkinSlot.entries.flatMap { slot -> components[slot]?.imageFills().orEmpty() }

fun SkinFile.usesImages(): Boolean = components.values.any { it.imageFills().isNotEmpty() }

private fun Recipe.mapImageFills(f: (SkinFill.Image) -> SkinFill?): Recipe = copy(
    fill = (fill as? SkinFill.Image)?.let(f) ?: fill.takeIf { it !is SkinFill.Image },
    states = states.mapValues { (_, r) -> r.mapImageFills(f) },
)

/** This file with each image fill replaced by [f]'s result; null removes the fill. */
fun SkinFile.mapImageFills(f: (SkinFill.Image) -> SkinFill?): SkinFile =
    copy(components = components.mapValues { (_, r) -> r.mapImageFills(f) })
