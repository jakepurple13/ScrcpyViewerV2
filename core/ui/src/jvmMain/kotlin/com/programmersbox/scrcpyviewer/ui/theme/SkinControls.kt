package com.programmersbox.scrcpyviewer.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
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
import com.programmersbox.scrcpyviewer.ui.theme.skin.LocalSkin
import com.programmersbox.scrcpyviewer.ui.theme.skin.PartLook
import com.programmersbox.scrcpyviewer.ui.theme.skin.skinPart
import com.programmersbox.scrcpyviewer.ui.theme.skin.skinShape
import com.programmersbox.scrcpyviewer.ui.theme.skin.skinStates

/** Whether the current skin restyles [slot]; false outside Custom. */
@Composable
fun skinHas(slot: SkinSlot): Boolean = LocalSkin.current?.spec?.recipes?.containsKey(slot) == true

/** Material's disabled alpha for content and containers. */
private const val DisabledContent = 0.38f
private const val DisabledContainer = 0.12f

/**
 * [slot]'s look in [states]. A disabled part whose recipe has no `disabled` state is its normal look, dimmed:
 * [dimmed] says so, for the caller to apply Material's disabled alpha.
 */
@Composable
internal fun skinLook(slot: SkinSlot, states: Set<SkinState>): Pair<PartLook, Boolean> {
    val skin = LocalSkin.current!!
    val dimmed = SkinState.Disabled in states && skin.spec.recipes[slot]?.states?.containsKey(SkinState.Disabled) != true
    return skin.look(slot, states)!! to dimmed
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
    val (base, dimmed) = skinLook(slot, skinStates(enabled, hovered, pressed, focused))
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
                .graphicsLayer { alpha = if (dimmed) DisabledContainer / DisabledContent else 1f }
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
    val track = skin.look(SkinSlot.SwitchTrack, states)
    val thumb = skin.look(SkinSlot.SwitchThumb, states)
    val dimmed = !enabled
    val reduce = LocalReduceMotion.current
    val x by animateDpAsState(if (checked) 20.dp else 0.dp, if (reduce) snap() else spring())
    val toggle = if (onCheckedChange != null) {
        Modifier.toggleable(checked, source, null, enabled, Role.Switch, onCheckedChange)
    } else {
        Modifier
    }
    Box(modifier.then(toggle).size(52.dp, 32.dp).graphicsLayer { alpha = if (dimmed) 0.5f else 1f }) {
        val trackShape = track?.corner?.let(::skinShape) ?: skinShape(999.dp)
        val trackFill = if (checked) scheme.primary else scheme.surfaceContainerHighest
        Box(Modifier.matchParentSize().then(track?.let { Modifier.skinPart(it, trackShape, trackFill) } ?: Modifier.skinPart(EmptyLook, trackShape, trackFill)))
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
    val (look, dimmed) = skinLook(SkinSlot.Checkbox, skinStates(enabled, hovered, pressed = false, focused, checked = checked))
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
            .skinPart(framed, shape, if (checked) scheme.primary else null),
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

private val EmptyLook = PartLook(
    fill = null, text = null, border = null, borderColor = null, corner = null, shadows = emptyList(),
    offset = androidx.compose.ui.unit.DpOffset.Zero, brightness = 1f, font = null,
)

/** The outlined text field drawn from the `field` recipe: the skin's part behind a borderless Material field. */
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
    val (look, dimmed) = skinLook(SkinSlot.Field, skinStates(enabled, hovered, pressed = false, focused))
    val partShape = look.corner?.let(::skinShape) ?: shape
    val ink = (look.text ?: scheme.onSurface).let { if (dimmed) it.copy(alpha = DisabledContent) else it }
    val clear = Color.Transparent
    androidx.compose.material3.OutlinedTextField(
        value = value, onValueChange = onValueChange,
        modifier = modifier.skinPart(look, partShape, scheme.surface),
        enabled = enabled, readOnly = readOnly,
        textStyle = textStyle.let { s -> look.font?.let { s.copy(fontFamily = it) } ?: s },
        label = label, placeholder = placeholder, leadingIcon = leadingIcon, trailingIcon = trailingIcon,
        supportingText = supportingText, isError = isError, visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions, keyboardActions = keyboardActions, singleLine = singleLine,
        maxLines = maxLines, minLines = minLines, interactionSource = source, shape = partShape,
        colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
            focusedContainerColor = clear, unfocusedContainerColor = clear, disabledContainerColor = clear,
            errorContainerColor = clear,
            focusedBorderColor = clear, unfocusedBorderColor = clear, disabledBorderColor = clear,
            errorBorderColor = scheme.error,
            focusedTextColor = ink, unfocusedTextColor = ink, disabledTextColor = ink, cursorColor = ink,
            focusedLabelColor = ink, unfocusedLabelColor = ink.copy(alpha = ink.alpha * 0.7f),
        ),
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
