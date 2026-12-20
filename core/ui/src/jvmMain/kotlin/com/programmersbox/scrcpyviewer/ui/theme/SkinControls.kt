package com.programmersbox.scrcpyviewer.ui.theme

import com.programmersbox.scrcpyviewer.ui.theme.skin.PartFill
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.border
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.skins.BorderKind
import com.programmersbox.scrcpyviewer.skins.SkinBorder
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.theme.skin.LocalSkin
import com.programmersbox.scrcpyviewer.ui.theme.skin.PartLook
import com.programmersbox.scrcpyviewer.ui.theme.skin.ResolvedSkin
import com.programmersbox.scrcpyviewer.ui.theme.skin.skinPart
import com.programmersbox.scrcpyviewer.ui.theme.skin.skinShape
import com.programmersbox.scrcpyviewer.ui.theme.skin.skinStates

/** Whether the current skin restyles [slot]; false outside Custom. */
@Composable
fun skinHas(slot: SkinSlot): Boolean = LocalSkin.current?.spec?.recipes?.containsKey(slot) == true

/** Material's disabled alpha for content and containers. */
internal const val DisabledContent = 0.38f
internal const val DisabledContainer = 0.12f

/**
 * [look] with its container drawing (fill, border, shadows) at Material's disabled container alpha, for parts that
 * can't take a layer alpha without dimming their content too. Text is left for the caller.
 */
@Composable
internal fun dimmedContainer(look: PartLook): PartLook {
    val outline = MaterialTheme.colorScheme.outline
    fun Color.dim() = copy(alpha = alpha * DisabledContainer)
    return look.copy(
        fill = when (val f = look.fill) {
            is PartFill.Solid -> PartFill.Solid(f.color.dim())
            is PartFill.Gradient -> f.copy(colors = f.colors.map { it.dim() })
            is PartFill.Pattern -> f.copy(color = f.color.dim(), on = f.on?.dim())
            is PartFill.Image -> f.copy(alpha = f.alpha * DisabledContent)
            null -> null
        },
        borderColor = if (look.border != null) (look.borderColor ?: outline).dim() else look.borderColor,
        shadows = look.shadows.map { it.copy(color = it.color.dim()) },
    )
}

/**
 * The layer alpha for a container that fades as a whole when [dimmed]. A picture fades like [dimmedContainer] fades
 * one, to [DisabledContent]; a layer over it must be that one fade, not another on top.
 */
internal fun containerLayerAlpha(look: PartLook, dimmed: Boolean): Float = when {
    !dimmed -> 1f
    look.fill is PartFill.Image -> DisabledContent
    else -> DisabledContainer / DisabledContent
}

/**
 * The slot and state the skin editor's preview forces on the parts it draws; null everywhere else, so nothing
 * outside the preview changes.
 */
val LocalForcedSkinState = staticCompositionLocalOf<Pair<SkinSlot, SkinState>?> { null }

/** [states] with the [forced] state joined when [forced] is for [slot]; Disabled replaces the set, as [skinStates] does. */
internal fun forcedStates(slot: SkinSlot, states: Set<SkinState>, forced: Pair<SkinSlot, SkinState>?): Set<SkinState> = when {
    forced == null || forced.first != slot -> states
    forced.second == SkinState.Disabled -> setOf(SkinState.Disabled)
    else -> states + forced.second
}

/**
 * [slot]'s look in [states]. A disabled part whose recipe has no `disabled` state is its normal look, dimmed:
 * [dimmed] says so, for the caller to apply Material's disabled alpha.
 */
@Composable
internal fun skinLook(slot: SkinSlot, states: Set<SkinState>): Pair<PartLook, Boolean> {
    val skin = LocalSkin.current!!
    val all = forcedStates(slot, states, LocalForcedSkinState.current)
    val dimmed = SkinState.Disabled in all && skin.spec.recipes[slot]?.states?.containsKey(SkinState.Disabled) != true
    return skin.look(slot, all)!! to dimmed
}

/** Whether the skin's [slot] recipe has its own [state]; when it doesn't, focus falls back to a primary ring. */
@Composable
internal fun skinHasState(slot: SkinSlot, state: SkinState): Boolean =
    LocalSkin.current?.spec?.recipes?.get(slot)?.states?.containsKey(state) == true

/** A 2 dp primary ring while [focused] and [slot]'s recipe draws no focus of its own, so keyboard focus always shows. */
@Composable
internal fun Modifier.skinFocusRing(slot: SkinSlot, focused: Boolean, shape: Shape): Modifier =
    if (focused && !skinHasState(slot, SkinState.Focus)) border(2.dp, MaterialTheme.colorScheme.primary, shape) else this

/** How long a skinned part's solid fill, text and brightness take to change state. */
private const val SkinStateMillis = 200

/**
 * [look] with its solid fill, text and brightness animated from state to state (a short tween; a snap under reduce
 * motion). Gradients and patterns change at once. Null stays null, through the same calls.
 */
@Composable
internal fun animatedLook(look: PartLook?): PartLook? {
    val reduce = LocalReduceMotion.current
    val solid = (look?.fill as? PartFill.Solid)?.color
    val fill by animateColorAsState(solid ?: Color.Transparent, if (reduce) snap() else tween(SkinStateMillis))
    val text by animateColorAsState(look?.text ?: Color.Transparent, if (reduce) snap() else tween(SkinStateMillis))
    val brightness by animateFloatAsState(look?.brightness ?: 1f, if (reduce) snap() else tween(SkinStateMillis))
    if (look == null) return null
    return look.copy(
        fill = if (solid != null) PartFill.Solid(fill) else look.fill,
        text = if (look.text != null) text else null,
        brightness = brightness,
    )
}

/**
 * A button drawn from [slot]'s recipe: the skin's part behind Material's button, which keeps the ripple, padding,
 * semantics and content. The offset moves the whole button, drawn only; brightness and dimming touch the part only.
 * A caller's own [callerColors] (a red delete button) keep their fill and text; the recipe gives the rest.
 */
@Composable
internal fun SkinnedButton(
    slot: SkinSlot,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    shape: Shape,
    contentPadding: PaddingValues,
    source: MutableInteractionSource,
    defaultFill: Color?,
    defaultText: Color,
    callerColors: Pair<Color, Color>?,
    content: @Composable RowScope.() -> Unit,
) {
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val (raw, dimmed) = skinLook(slot, skinStates(enabled, hovered, pressed, focused))
    val base = animatedLook(raw)!!
    val look = if (callerColors != null) base.copy(fill = null) else base
    val partShape = look.corner?.let(::skinShape) ?: shape
    val text = (callerColors?.second ?: look.text ?: defaultText).let { if (dimmed) it.copy(alpha = DisabledContent) else it }
    val fill = callerColors?.first ?: defaultFill
    Box(
        modifier.graphicsLayer {
            translationX = look.offset.x.toPx()
            translationY = look.offset.y.toPx()
        },
        propagateMinConstraints = true,
    ) {
        Box(
            Modifier.matchParentSize()
                .graphicsLayer { alpha = containerLayerAlpha(look, dimmed) }
                .skinPart(look.copy(offset = androidx.compose.ui.unit.DpOffset.Zero), partShape, fill),
        )
        CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.let { s -> look.font?.let { s.copy(fontFamily = it) } ?: s }) {
            androidx.compose.material3.Button(
                onClick = onClick,
                enabled = enabled,
                shape = partShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.Transparent, contentColor = text,
                    disabledContainerColor = Color.Transparent, disabledContentColor = text,
                ),
                elevation = null,
                border = null,
                contentPadding = contentPadding,
                interactionSource = source,
                content = content,
            )
        }
    }
}

/**
 * An icon button drawn from the `iconButton` recipe: a 40 dp part behind Material's icon button, which keeps the
 * ripple, semantics and content. [callerContent] (a red delete icon) wins over the recipe's text; the recipe's fill,
 * border and shadow still apply. [states] are extra looks held on while enabled (a checked toggle is `pressed`).
 * With [onCheckedChange] set the button toggles on [checked] instead of clicking.
 */
@Composable
internal fun SkinnedIconButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    shape: Shape,
    source: MutableInteractionSource,
    defaultFill: Color?,
    defaultText: Color,
    callerContent: Color?,
    states: Set<SkinState> = emptySet(),
    checked: Boolean = false,
    onCheckedChange: ((Boolean) -> Unit)? = null,
    callerFill: Boolean = false,
    content: @Composable () -> Unit,
) {
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val own = skinStates(enabled, hovered, pressed, focused)
    val (raw, dimmed) = skinLook(SkinSlot.IconButton, if (enabled) own + states else own)
    // A filled icon button keeps its container color; the recipe gives only border, shadow, corner and offset.
    val look = animatedLook(raw)!!.let { if (callerFill) it.copy(fill = null) else it }
    val partShape = look.corner?.let(::skinShape) ?: shape
    val text = (callerContent ?: look.text ?: defaultText).let { if (dimmed) it.copy(alpha = DisabledContent) else it }
    Box(
        modifier.size(40.dp).graphicsLayer {
            translationX = look.offset.x.toPx()
            translationY = look.offset.y.toPx()
        },
        propagateMinConstraints = true,
    ) {
        Box(
            Modifier.matchParentSize()
                .graphicsLayer { alpha = containerLayerAlpha(look, dimmed) }
                .skinPart(look.copy(offset = androidx.compose.ui.unit.DpOffset.Zero), partShape, defaultFill)
                .skinFocusRing(SkinSlot.IconButton, focused, partShape),
        )
        CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.let { s -> look.font?.let { s.copy(fontFamily = it) } ?: s }) {
            if (onCheckedChange != null) {
                androidx.compose.material3.IconToggleButton(
                    checked = checked,
                    onCheckedChange = onCheckedChange,
                    enabled = enabled,
                    colors = IconButtonDefaults.iconToggleButtonColors(
                        containerColor = Color.Transparent, contentColor = text,
                        disabledContainerColor = Color.Transparent, disabledContentColor = text,
                        checkedContainerColor = Color.Transparent, checkedContentColor = text,
                    ),
                    interactionSource = source,
                    shape = partShape,
                    content = content,
                )
            } else {
                androidx.compose.material3.IconButton(
                    onClick = onClick,
                    enabled = enabled,
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = Color.Transparent, contentColor = text,
                        disabledContainerColor = Color.Transparent, disabledContentColor = text,
                    ),
                    interactionSource = source,
                    shape = partShape,
                    content = content,
                )
            }
        }
    }
}

/** A switch drawn from the `switchTrack` and `switchThumb` recipes, Material's size (52 × 32 dp). */
@Composable
internal fun SkinnedSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier,
    thumbContent: (@Composable () -> Unit)?,
    enabled: Boolean,
    interactionSource: MutableInteractionSource?,
) {
    val scheme = MaterialTheme.colorScheme
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val states = skinStates(enabled, hovered, pressed = false, focused, checked = checked)
    val skin = LocalSkin.current!!
    val forced = LocalForcedSkinState.current
    val trackStates = forcedStates(SkinSlot.SwitchTrack, states, forced)
    val thumbStates = forcedStates(SkinSlot.SwitchThumb, states, forced)
    val track = animatedLook(skin.look(SkinSlot.SwitchTrack, trackStates))
    val thumb = animatedLook(skin.look(SkinSlot.SwitchThumb, thumbStates))
    // A forced Disabled dims like a real disabled switch, whether or not the recipe has its own disabled look.
    val dimmed = !enabled || SkinState.Disabled in trackStates
    val reduce = LocalReduceMotion.current
    val x by animateDpAsState(if (checked) 20.dp else 0.dp, if (reduce) snap() else spring())
    val toggle = if (onCheckedChange != null) {
        Modifier.toggleable(checked, source, null, enabled, Role.Switch, onCheckedChange)
    } else {
        Modifier
    }
    Box(modifier.then(toggle).size(52.dp, 32.dp).graphicsLayer { alpha = if (dimmed) 0.5f else 1f }) {
        val trackShape = track?.corner?.let(::skinShape) ?: skinShape(999.dp)
        val trackFill by animateColorAsState(
            if (checked) scheme.primary else scheme.surfaceContainerHighest,
            if (reduce) snap() else tween(SkinStateMillis),
        )
        Box(
            Modifier.matchParentSize()
                .then(track?.let { Modifier.skinPart(it, trackShape, trackFill) } ?: Modifier.skinPart(EmptyLook, trackShape, trackFill))
                .skinFocusRing(SkinSlot.SwitchTrack, focused, trackShape),
        )
        val thumbShape = thumb?.corner?.let(::skinShape) ?: skinShape(999.dp)
        val thumbFill = if (checked) scheme.onPrimary else scheme.outline
        Box(
            Modifier.padding(4.dp).offset(x = x).size(24.dp)
                .then(thumb?.let { Modifier.skinPart(it, thumbShape, thumbFill) } ?: Modifier.skinPart(EmptyLook, thumbShape, thumbFill)),
            contentAlignment = Alignment.Center,
        ) {
            thumbContent?.let { c -> CompositionLocalProvider(LocalContentColor provides (thumb?.text ?: scheme.primary), content = c) }
        }
    }
}

/** A checkbox drawn from the `checkbox` recipe: an 18 dp box with a tick in its text color. */
@Composable
internal fun SkinnedCheckbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier,
    enabled: Boolean,
    interactionSource: MutableInteractionSource?,
) {
    val scheme = MaterialTheme.colorScheme
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val (raw, dimmed) = skinLook(SkinSlot.Checkbox, skinStates(enabled, hovered, pressed = false, focused, checked = checked))
    val look = animatedLook(raw)!!
    val reduce = LocalReduceMotion.current
    val tick by animateColorAsState(
        if (checked) (look.text ?: scheme.onPrimary) else Color.Transparent,
        if (reduce) snap() else tween(150),
    )
    val toggle = if (onCheckedChange != null) {
        Modifier.toggleable(checked, source, null, enabled, Role.Checkbox, onCheckedChange)
    } else {
        Modifier
    }
    val shape = look.corner?.let(::skinShape) ?: skinShape(2.dp)
    // Unchecked with no border of its own: Material's 2 dp outline, so the box stays visible.
    val framed = if (look.border == null && !checked) {
        look.copy(border = SkinBorder(BorderKind.Outline, 2f), borderColor = scheme.onSurfaceVariant)
    } else {
        look
    }
    Box(
        modifier.then(toggle).padding(3.dp).size(18.dp)
            .graphicsLayer { alpha = if (dimmed) DisabledContent else 1f }
            .skinPart(framed, shape, if (checked) scheme.primary else null)
            .skinFocusRing(SkinSlot.Checkbox, focused, shape),
    ) {
        Canvas(Modifier.size(18.dp)) {
            val w = size.width
            val path = Path().apply {
                moveTo(w * 0.22f, w * 0.52f); lineTo(w * 0.42f, w * 0.72f); lineTo(w * 0.78f, w * 0.3f)
            }
            drawPath(path, tick, style = Stroke(width = 2.dp.toPx()))
        }
    }
}

/**
 * A radio button drawn from the `radio` recipe: a 20 dp ring part in Material's 40 dp touch box, with a 10 dp dot in
 * the recipe's text color (else `primary`) that scales in with [layoutSpring] when [selected], snapping under reduce
 * motion. Checked means selected.
 */
@Composable
internal fun SkinnedRadio(
    selected: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier,
    enabled: Boolean,
    interactionSource: MutableInteractionSource?,
) {
    val scheme = MaterialTheme.colorScheme
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val (raw, dimmed) = skinLook(SkinSlot.Radio, skinStates(enabled, hovered, pressed = false, focused, checked = selected))
    val look = animatedLook(raw)!!
    val reduce = LocalReduceMotion.current
    val scale by animateFloatAsState(if (selected) 1f else 0f, if (reduce) snap() else layoutSpring())
    val select = if (onClick != null) {
        Modifier.selectable(selected, source, null, enabled, Role.RadioButton, onClick)
    } else {
        Modifier
    }
    val shape = look.corner?.let(::skinShape) ?: skinShape(999.dp)
    // No fill and no border of its own: Material's 2 dp outline, so the ring stays visible.
    val framed = if (look.border == null && look.fill == null) {
        look.copy(border = SkinBorder(BorderKind.Outline, 2f), borderColor = if (selected) scheme.primary else scheme.onSurfaceVariant)
    } else {
        look
    }
    Box(
        modifier.then(select).size(40.dp).graphicsLayer { alpha = if (dimmed) DisabledContent else 1f },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(20.dp).skinPart(framed, shape, null).skinFocusRing(SkinSlot.Radio, focused, shape),
            contentAlignment = Alignment.Center,
        ) {
            val dot = look.text ?: scheme.primary
            Box(
                Modifier.size(10.dp)
                    .graphicsLayer {
                        val k = scale.coerceAtLeast(0f)
                        scaleX = k; scaleY = k
                    }
                    .background(dot, CircleShape),
            )
        }
    }
}

/** Slider colors for a skin's `slider` [look]: active track in its text color (else `primary`), inactive `surfaceContainerHighest`. */
@Composable
internal fun skinSliderColors(look: PartLook, dimmed: Boolean = false): androidx.compose.material3.SliderColors {
    val scheme = MaterialTheme.colorScheme
    val active = look.text ?: scheme.primary
    val a = if (dimmed) DisabledContent else 1f
    return androidx.compose.material3.SliderDefaults.colors(
        thumbColor = Color.Transparent,
        activeTrackColor = active.copy(alpha = active.alpha * a),
        inactiveTrackColor = scheme.surfaceContainerHighest.let { it.copy(alpha = it.alpha * a) },
        disabledThumbColor = Color.Transparent,
        disabledActiveTrackColor = active.copy(alpha = active.alpha * a),
        disabledInactiveTrackColor = scheme.surfaceContainerHighest.let { it.copy(alpha = it.alpha * a) },
        activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent,
        disabledActiveTickColor = Color.Transparent, disabledInactiveTickColor = Color.Transparent,
    )
}

/** A slider whose 20 dp thumb is the `slider` recipe's part; Material keeps the drag, semantics and track. */
@Composable
internal fun SkinnedSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChangeFinished: (() -> Unit)?,
    interactionSource: MutableInteractionSource,
) {
    val hovered by interactionSource.collectIsHoveredAsState()
    val pressed by interactionSource.collectIsPressedAsState()
    val dragged by interactionSource.collectIsDraggedAsState()
    val focused by interactionSource.collectIsFocusedAsState()
    val (raw, dimmed) = skinLook(SkinSlot.Slider, skinStates(enabled, hovered, pressed || dragged, focused))
    val look = animatedLook(raw)!!
    val shape = look.corner?.let(::skinShape) ?: skinShape(999.dp)
    val colors = skinSliderColors(look, dimmed)
    // Material 1.13 takes a custom thumb only with a SliderState; the state follows [value].
    val state = remember(steps, valueRange) {
        androidx.compose.material3.SliderState(value, steps, valueRange)
    }
    state.value = value
    val primary = MaterialTheme.colorScheme.primary
    androidx.compose.material3.Slider(
        state = state,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        modifier = modifier,
        enabled = enabled,
        colors = colors,
        interactionSource = interactionSource,
        thumb = {
            Box(
                Modifier.size(20.dp)
                    .graphicsLayer { alpha = if (dimmed) DisabledContent else 1f }
                    .skinPart(look, shape, primary)
                    .skinFocusRing(SkinSlot.Slider, focused, shape),
            )
        },
    )
}

private val EmptyLook = PartLook(
    fill = null, text = null, border = null, borderColor = null, corner = null, shadows = emptyList(),
    offset = androidx.compose.ui.unit.DpOffset.Zero, brightness = 1f, font = null,
)

/**
 * The outlined text field drawn from the `field` recipe. The skin's part is the outlined box only (Material's
 * container slot), so the label's inset and the supporting text stay on the backdrop. An error, or focus the recipe
 * doesn't draw, adds a 2 dp ring on the same box.
 */
@Composable
internal fun SkinnedTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    readOnly: Boolean,
    textStyle: androidx.compose.ui.text.TextStyle,
    label: @Composable (() -> Unit)?,
    placeholder: @Composable (() -> Unit)?,
    leadingIcon: @Composable (() -> Unit)?,
    trailingIcon: @Composable (() -> Unit)?,
    supportingText: @Composable (() -> Unit)?,
    isError: Boolean,
    visualTransformation: androidx.compose.ui.text.input.VisualTransformation,
    keyboardOptions: androidx.compose.foundation.text.KeyboardOptions,
    keyboardActions: androidx.compose.foundation.text.KeyboardActions,
    singleLine: Boolean,
    maxLines: Int,
    minLines: Int,
    shape: Shape,
) {
    val scheme = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val (raw, dimmed) = skinLook(SkinSlot.Field, skinStates(enabled, hovered, pressed = false, focused))
    val look = animatedLook(raw)!!
    val partShape = look.corner?.let(::skinShape) ?: shape
    val ink = (look.text ?: scheme.onSurface).let { if (dimmed) it.copy(alpha = DisabledContent) else it }
    val clear = Color.Transparent
    val colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
        focusedContainerColor = clear, unfocusedContainerColor = clear, disabledContainerColor = clear,
        errorContainerColor = clear,
        focusedBorderColor = clear, unfocusedBorderColor = clear, disabledBorderColor = clear, errorBorderColor = clear,
        focusedTextColor = ink, unfocusedTextColor = ink, disabledTextColor = ink, cursorColor = ink,
        focusedLabelColor = ink, unfocusedLabelColor = ink.copy(alpha = ink.alpha * 0.7f),
    )
    val style = textStyle.merge(androidx.compose.ui.text.TextStyle(color = ink))
        .let { s -> look.font?.let { s.copy(fontFamily = it) } ?: s }
    androidx.compose.foundation.text.BasicTextField(
        value = value,
        onValueChange = onValueChange,
        // Material's outlined field leaves room above the box for its floating label.
        modifier = modifier.then(if (label != null) Modifier.padding(top = 8.dp) else Modifier)
            .defaultMinSize(
                androidx.compose.material3.OutlinedTextFieldDefaults.MinWidth,
                androidx.compose.material3.OutlinedTextFieldDefaults.MinHeight,
            ),
        enabled = enabled,
        readOnly = readOnly,
        textStyle = style,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = singleLine,
        maxLines = maxLines,
        minLines = minLines,
        visualTransformation = visualTransformation,
        interactionSource = source,
        cursorBrush = androidx.compose.ui.graphics.SolidColor(if (isError) scheme.error else ink),
        decorationBox = { inner ->
            androidx.compose.material3.OutlinedTextFieldDefaults.DecorationBox(
                value = value,
                innerTextField = inner,
                enabled = enabled,
                singleLine = singleLine,
                visualTransformation = visualTransformation,
                interactionSource = source,
                isError = isError,
                label = label,
                placeholder = placeholder,
                leadingIcon = leadingIcon,
                trailingIcon = trailingIcon,
                supportingText = supportingText,
                colors = colors,
                container = {
                    val ring = when {
                        isError -> Modifier.border(2.dp, scheme.error, partShape)
                        else -> Modifier.skinFocusRing(SkinSlot.Field, focused, partShape)
                    }
                    Box(
                        Modifier.fillMaxSize()
                            .graphicsLayer { alpha = containerLayerAlpha(look, dimmed) }
                            .skinPart(look, partShape, scheme.surface)
                            .then(ring),
                    )
                },
            )
        },
    )
}

/**
 * [slot]'s recipe in [states] drawn on an element shaped [shape] (the recipe's corner wins), or null when the
 * current skin has no recipe for it (outside Custom too): the caller then draws its usual look.
 */
@Composable
fun skinSlotModifier(slot: SkinSlot, states: Set<SkinState>, shape: Shape, defaultFill: Color? = null): Modifier? {
    if (!skinHas(slot)) return null
    val (look, dimmed) = skinLook(slot, states)
    val part = Modifier.skinPart(look, look.corner?.let(::skinShape) ?: shape, defaultFill)
    return if (dimmed) Modifier.graphicsLayer { alpha = DisabledContent }.then(part) else part
}

/**
 * Whether list rows take Material's look (the sliding secondary-container highlight): Material, and Custom when the
 * skin has no `listRow` recipe. Otherwise rows draw through [listRow] and [selectedRow].
 */
val materialRows: Boolean
    @Composable get() = when (currentStyle) {
        ThemeStyle.Material -> true
        ThemeStyle.Custom -> !skinHas(SkinSlot.ListRow)
        else -> false
    }

/** Whether cards keep Material's outline: Material, and Custom when the skin has no `card` recipe. */
val materialCards: Boolean
    @Composable get() = when (currentStyle) {
        ThemeStyle.Material -> true
        ThemeStyle.Custom -> !skinHas(SkinSlot.Card)
        else -> false
    }

/**
 * A hand-built tooltip body. Custom with a `tooltip` recipe: the recipe's part (fill, border, shadow, corner) with its
 * text as the content color. Otherwise today's `Surface(shape, color, contentColor)`. [color] and [contentColor] are
 * the defaults the recipe leaves unset.
 */
@Composable
fun SkinTooltipSurface(shape: Shape, color: Color, contentColor: Color, content: @Composable () -> Unit) {
    if (currentStyle == ThemeStyle.Custom && skinHas(SkinSlot.Tooltip)) {
        val (look, _) = skinLook(SkinSlot.Tooltip, emptySet())
        val partShape = look.corner?.let(::skinShape) ?: shape
        androidx.compose.material3.Surface(
            shape = partShape,
            color = Color.Transparent,
            contentColor = look.text ?: contentColor,
            modifier = Modifier.skinPart(look, partShape, color),
            content = content,
        )
    } else {
        androidx.compose.material3.Surface(shape = shape, color = color, contentColor = contentColor, content = content)
    }
}

/** The first color of a fill: a solid's color, a gradient's first stop, a pattern's color; null for no fill. */
internal fun PartFill?.firstColor(): Color? = when (this) {
    is PartFill.Solid -> color
    is PartFill.Gradient -> colors.firstOrNull()
    is PartFill.Pattern -> color
    is PartFill.Image -> null
    null -> null
}

/**
 * [base] with the `scrollbar` recipe's thumb: its first fill color when idle, the `hover` state's when hovered (else
 * the idle color at full alpha), its corner as the shape. Null when the skin has no `scrollbar` recipe. Thickness
 * and durations stay [base]'s.
 */
internal fun skinScrollbarStyle(
    skin: ResolvedSkin,
    base: ScrollbarStyle,
    forced: Pair<SkinSlot, SkinState>? = null,
): ScrollbarStyle? {
    val normal = skin.look(SkinSlot.Scrollbar, forcedStates(SkinSlot.Scrollbar, emptySet(), forced)) ?: return null
    val unhover = normal.fill.firstColor() ?: base.unhoverColor
    val hasHover = skin.spec.recipes[SkinSlot.Scrollbar]?.states?.containsKey(SkinState.Hover) == true
    val hover = skin.look(SkinSlot.Scrollbar, setOf(SkinState.Hover))?.fill.firstColor()
        .takeIf { hasHover } ?: unhover.copy(alpha = 1f)
    return base.copy(
        unhoverColor = unhover,
        hoverColor = hover,
        shape = normal.corner?.let(::skinShape) ?: base.shape,
    )
}
