package com.programmersbox.scrcpyviewer.ui.theme

import com.programmersbox.scrcpyviewer.skins.BorderKind
import com.programmersbox.scrcpyviewer.skins.SkinBorder
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import com.programmersbox.scrcpyviewer.ui.theme.skin.LocalSkin
import com.programmersbox.scrcpyviewer.ui.theme.skin.PartLook
import androidx.compose.material3.SegmentedButton as MaterialSegmentedButton
import androidx.compose.ui.graphics.graphicsLayer
import com.programmersbox.scrcpyviewer.ui.theme.skin.skinPart
import com.programmersbox.scrcpyviewer.ui.theme.skin.skinShape
import com.programmersbox.scrcpyviewer.ui.theme.skin.skinStates
import androidx.compose.foundation.interaction.collectIsHoveredAsState

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.innerShadow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.luminance
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonElevation
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButtonColors
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring

/*
 * Drop-in replacements for Material 3 controls that follow the current [ThemeStyle] (and glow in neon themes).
 * Each keeps the Material parameters the app uses, so swapping the import is the only change at a call site. In
 * Material style each one is exactly the Material control (plus the neon glow on Button and Switch).
 *
 * Outside Material, the 48dp minimum touch target is turned off: it pads controls with invisible space, and the
 * style's shadows and bevels would be drawn around that space instead of the visible control.
 */

@Composable
private fun Styled(content: @Composable () -> Unit) {
    if (currentStyle == ThemeStyle.Material) content()
    else CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified, content = content)
}

/** Retro buttons are short like Windows 95's; Material's 40dp minimum is capped. */
private val RetroButtonPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)
private val RetroButtonHeight = 30.dp

/** Material's filled button. Same parameters as [androidx.compose.material3.Button]. */
@Composable
fun Button(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.shape,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    elevation: ButtonElevation? = ButtonDefaults.buttonElevation(),
    border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val style = currentStyle
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scheme = MaterialTheme.colorScheme
    // A caller's own colors (e.g. a destructive red button) keep their meaning as the text color.
    val custom = colors != ButtonDefaults.buttonColors()
    if (style == ThemeStyle.Custom && skinHas(SkinSlot.Button)) {
        Styled {
            SkinnedButton(
                SkinSlot.Button, onClick, modifier, enabled, shape, contentPadding, source,
                defaultFill = scheme.primary, defaultText = scheme.onPrimary, callerColors = if (custom) colors.containerColor to colors.contentColor else null, content = content,
            )
        }
        return
    }
    Styled {
        when (style) {
            ThemeStyle.Material, ThemeStyle.Custom, ThemeStyle.Glass -> androidx.compose.material3.Button(
                onClick = onClick,
                modifier = modifier
                    .then(if (style == ThemeStyle.Glass && enabled) Modifier.glassGlow(shape, colors.containerColor) else Modifier)
                    .neonGlow(shape, enabled),
                enabled = enabled, shape = shape, colors = colors,
                elevation = if (style == ThemeStyle.Glass) null else elevation,
                border = border ?: if (style == ThemeStyle.Glass) BorderStroke(1.dp, LocalStyleTokens.current.edge) else null,
                contentPadding = contentPadding, interactionSource = source, content = content,
            )
            ThemeStyle.Soft -> androidx.compose.material3.Button(
                onClick = onClick,
                modifier = modifier.styleRaised(shape, pressed && enabled).neonGlow(shape, enabled),
                enabled = enabled, shape = shape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = scheme.surface,
                    contentColor = if (custom) colors.containerColor else scheme.primary,
                    disabledContainerColor = scheme.surface,
                    disabledContentColor = scheme.onSurface.copy(alpha = 0.38f),
                ),
                elevation = null, border = null, contentPadding = contentPadding, interactionSource = source,
                content = content,
            )
            ThemeStyle.Retro -> RetroButton(onClick, modifier, enabled, isDefault = true, source, pressed, content)
        }
    }
}

/**
 * Material's icon button. Same parameters as [androidx.compose.material3.IconButton]. Only Custom with an `iconButton`
 * recipe differs: the recipe's part behind it, at Material's 40 dp.
 */
@Composable
fun IconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: IconButtonColors = IconButtonDefaults.iconButtonColors(),
    interactionSource: MutableInteractionSource? = null,
    shape: Shape = IconButtonDefaults.standardShape,
    content: @Composable () -> Unit,
) {
    if (currentStyle == ThemeStyle.Custom && skinHas(SkinSlot.IconButton)) {
        val source = interactionSource ?: remember { MutableInteractionSource() }
        val scheme = MaterialTheme.colorScheme
        val custom = colors != IconButtonDefaults.iconButtonColors()
        Styled {
            SkinnedIconButton(
                onClick, modifier, enabled, shape, source,
                defaultFill = null, defaultText = scheme.onSurfaceVariant,
                callerContent = if (custom) colors.contentColor else null, content = content,
            )
        }
        return
    }
    androidx.compose.material3.IconButton(onClick, modifier, enabled, colors, interactionSource, shape, content)
}

/**
 * Material's icon toggle button. Same parameters as [androidx.compose.material3.IconToggleButton]. A skin has no
 * checked look for it: checked draws the recipe's `pressed` look.
 */
@Composable
fun IconToggleButton(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: IconToggleButtonColors = IconButtonDefaults.iconToggleButtonColors(),
    interactionSource: MutableInteractionSource? = null,
    shape: Shape = IconButtonDefaults.standardShape,
    content: @Composable () -> Unit,
) {
    if (currentStyle == ThemeStyle.Custom && skinHas(SkinSlot.IconButton)) {
        val source = interactionSource ?: remember { MutableInteractionSource() }
        val scheme = MaterialTheme.colorScheme
        val custom = colors != IconButtonDefaults.iconToggleButtonColors()
        Styled {
            SkinnedIconButton(
                onClick = {}, modifier = modifier, enabled = enabled, shape = shape, source = source,
                defaultFill = null, defaultText = if (checked) scheme.primary else scheme.onSurfaceVariant,
                callerContent = if (custom) (if (checked) colors.checkedContentColor.takeIf { it.isSpecified } else null) ?: colors.contentColor else null,
                states = if (checked) setOf(SkinState.Pressed) else emptySet(),
                checked = checked, onCheckedChange = onCheckedChange, content = content,
            )
        }
        return
    }
    androidx.compose.material3.IconToggleButton(checked, onCheckedChange, modifier, enabled, colors, interactionSource, shape, content)
}

/** Material's filled icon button. Same parameters as [androidx.compose.material3.FilledIconButton]. */
@Composable
fun FilledIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = IconButtonDefaults.filledShape,
    colors: IconButtonColors = IconButtonDefaults.filledIconButtonColors(),
    interactionSource: MutableInteractionSource? = null,
    content: @Composable () -> Unit,
) {
    if (currentStyle == ThemeStyle.Custom && skinHas(SkinSlot.IconButton)) {
        val source = interactionSource ?: remember { MutableInteractionSource() }
        val scheme = MaterialTheme.colorScheme
        val custom = colors != IconButtonDefaults.filledIconButtonColors()
        Styled {
            SkinnedIconButton(
                onClick, modifier, enabled, shape, source,
                defaultFill = if (custom) colors.containerColor else scheme.primary, defaultText = scheme.onPrimary,
                callerContent = colors.contentColor, callerFill = true, content = content,
            )
        }
        return
    }
    androidx.compose.material3.FilledIconButton(onClick, modifier, enabled, shape, colors, interactionSource, content)
}

/** Material's outlined button. Same parameters as [androidx.compose.material3.OutlinedButton]. */
@Composable
fun OutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.outlinedShape,
    colors: ButtonColors = ButtonDefaults.outlinedButtonColors(),
    elevation: ButtonElevation? = null,
    border: BorderStroke? = ButtonDefaults.outlinedButtonBorder(enabled),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val style = currentStyle
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scheme = MaterialTheme.colorScheme
    if (style == ThemeStyle.Custom && skinHas(SkinSlot.OutlinedButton)) {
        Styled {
            SkinnedButton(
                SkinSlot.OutlinedButton, onClick, modifier, enabled, shape, contentPadding, source,
                defaultFill = null, defaultText = scheme.primary, callerColors = null, content = content,
            )
        }
        return
    }
    Styled {
        when (style) {
            ThemeStyle.Material, ThemeStyle.Custom -> androidx.compose.material3.OutlinedButton(
                onClick, modifier, enabled, shape, colors, elevation, border, contentPadding, source, content,
            )
            ThemeStyle.Glass -> androidx.compose.material3.OutlinedButton(
                onClick, modifier, enabled, shape,
                colors.copy(containerColor = scheme.surfaceContainerHighest),
                elevation, BorderStroke(1.dp, LocalStyleTokens.current.edge), contentPadding, source, content,
            )
            ThemeStyle.Soft -> androidx.compose.material3.OutlinedButton(
                onClick, modifier.styleRaised(shape, pressed && enabled), enabled, shape,
                colors.copy(containerColor = scheme.surface), elevation, null, contentPadding, source, content,
            )
            ThemeStyle.Retro -> RetroButton(onClick, modifier, enabled, isDefault = false, source, pressed, content)
        }
    }
}

/** Material's tonal button. Same parameters as [androidx.compose.material3.FilledTonalButton]. */
@Composable
fun FilledTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.filledTonalShape,
    colors: ButtonColors = ButtonDefaults.filledTonalButtonColors(),
    elevation: ButtonElevation? = ButtonDefaults.filledTonalButtonElevation(),
    border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val style = currentStyle
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scheme = MaterialTheme.colorScheme
    if (style == ThemeStyle.Custom && skinHas(SkinSlot.TonalButton)) {
        Styled {
            SkinnedButton(
                SkinSlot.TonalButton, onClick, modifier, enabled, shape, contentPadding, source,
                defaultFill = scheme.secondaryContainer, defaultText = scheme.onSecondaryContainer, callerColors = null, content = content,
            )
        }
        return
    }
    Styled {
        when (style) {
            ThemeStyle.Material, ThemeStyle.Custom -> androidx.compose.material3.FilledTonalButton(
                onClick, modifier, enabled, shape, colors, elevation, border, contentPadding, source, content,
            )
            ThemeStyle.Glass -> androidx.compose.material3.FilledTonalButton(
                onClick, modifier, enabled, shape, colors, null, BorderStroke(1.dp, LocalStyleTokens.current.edge),
                contentPadding, source, content,
            )
            ThemeStyle.Soft -> androidx.compose.material3.FilledTonalButton(
                onClick, modifier.styleRaised(shape, pressed && enabled), enabled, shape,
                colors.copy(containerColor = scheme.surface, contentColor = scheme.primary), null, null,
                contentPadding, source, content,
            )
            ThemeStyle.Retro -> RetroButton(onClick, modifier, enabled, isDefault = false, source, pressed, content)
        }
    }
}

/**
 * Material's text button. Same parameters as [androidx.compose.material3.TextButton]. Retro draws it as a beveled
 * button, since Windows 95 had no flat buttons; the other styles keep it flat.
 */
@Composable
fun TextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.textShape,
    colors: ButtonColors = ButtonDefaults.textButtonColors(),
    elevation: ButtonElevation? = null,
    border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    if (currentStyle == ThemeStyle.Custom && skinHas(SkinSlot.TextButton)) {
        Styled {
            SkinnedButton(
                SkinSlot.TextButton, onClick, modifier, enabled, shape, contentPadding, source,
                defaultFill = null, defaultText = MaterialTheme.colorScheme.primary, callerColors = null, content = content,
            )
        }
    } else if (currentStyle == ThemeStyle.Retro) {
        val pressed by source.collectIsPressedAsState()
        Styled { RetroButton(onClick, modifier, enabled, isDefault = false, source, pressed, content) }
    } else {
        androidx.compose.material3.TextButton(
            onClick, modifier, enabled, shape, colors, elevation, border, contentPadding, source, content,
        )
    }
}

/**
 * A Windows 95 push button: face color, raised bevel that sinks while pressed; [isDefault] adds the dark frame.
 * [contentColor], when specified, replaces the usual ink while enabled (Logcat's Play shows the accent while stopped).
 */
@Composable
fun RetroButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    isDefault: Boolean,
    source: MutableInteractionSource,
    pressed: Boolean,
    content: @Composable RowScope.() -> Unit,
    contentColor: Color = Color.Unspecified,
) {
    val scheme = MaterialTheme.colorScheme
    val frame = if (isDefault && enabled) {
        Modifier.border(1.dp, LocalStyleTokens.current.bevel.dark, RectangleShape).padding(1.dp)
    } else {
        Modifier
    }
    androidx.compose.material3.Button(
        onClick = onClick,
        modifier = modifier.heightIn(max = RetroButtonHeight).then(frame).styleRaised(RectangleShape, pressed && enabled),
        enabled = enabled,
        shape = RectangleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = scheme.surface, contentColor = contentColor.takeOrElse { scheme.onSurface },
            disabledContainerColor = scheme.surface, disabledContentColor = scheme.outline,
        ),
        elevation = null,
        contentPadding = RetroButtonPadding,
        interactionSource = source,
        content = content,
    )
}

/** A soft colored glow under a Glass filled button. */
@Composable
private fun Modifier.glassGlow(shape: Shape, color: Color): Modifier {
    val glow = color.copy(alpha = if (LocalStyleTokens.current.dark) 0.55f else 0.4f)
    return dropShadow(shape) { radius = 14.dp.toPx(); offset = Offset(0f, 5.dp.toPx()); this.color = glow }
}

/**
 * Material's switch. Same parameters as [androidx.compose.material3.Switch]. Soft sinks the track; Retro shows a
 * checkbox, since Windows 95 had no switches. When on, it glows in a neon theme.
 */
@Composable
fun Switch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    thumbContent: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    colors: SwitchColors = SwitchDefaults.colors(),
    interactionSource: MutableInteractionSource? = null,
) {
    val scheme = MaterialTheme.colorScheme
    Styled {
        when (currentStyle) {
            ThemeStyle.Custom if skinHas(SkinSlot.SwitchTrack) || skinHas(SkinSlot.SwitchThumb) ->
                SkinnedSwitch(checked, onCheckedChange, modifier, thumbContent, enabled, interactionSource)
            ThemeStyle.Retro -> RetroCheck(checked, onCheckedChange, enabled, modifier)
            ThemeStyle.Soft -> androidx.compose.material3.Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                modifier = modifier.styleSunken(CircleShape).neonGlow(CircleShape, enabled && checked, size = 0.7f),
                thumbContent = thumbContent,
                enabled = enabled,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = scheme.primary, checkedTrackColor = scheme.surface,
                    checkedBorderColor = Color.Transparent, checkedIconColor = scheme.onPrimary,
                    uncheckedThumbColor = scheme.onSurfaceVariant.copy(alpha = 0.6f), uncheckedTrackColor = scheme.surface,
                    uncheckedBorderColor = Color.Transparent,
                    disabledCheckedTrackColor = scheme.surface, disabledUncheckedTrackColor = scheme.surface,
                    disabledCheckedBorderColor = Color.Transparent, disabledUncheckedBorderColor = Color.Transparent,
                ),
                interactionSource = interactionSource,
            )
            else -> androidx.compose.material3.Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                modifier = modifier.neonGlow(CircleShape, enabled && checked, size = 0.7f),
                thumbContent = thumbContent,
                enabled = enabled,
                colors = colors,
                interactionSource = interactionSource,
            )
        }
    }
}

/** Material's checkbox. Same parameters as [androidx.compose.material3.Checkbox]; Soft sinks the box. */
@Composable
fun Checkbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
) {
    val scheme = MaterialTheme.colorScheme
    Styled {
        when (currentStyle) {
            ThemeStyle.Custom if skinHas(SkinSlot.Checkbox) ->
                SkinnedCheckbox(checked, onCheckedChange, modifier, enabled, interactionSource)
            ThemeStyle.Retro -> RetroCheck(checked, onCheckedChange, enabled, modifier)
            ThemeStyle.Soft -> androidx.compose.material3.Checkbox(
                checked, onCheckedChange, modifier.styleSunken(RoundedCornerShape(5.dp)), enabled,
                CheckboxDefaults.colors(
                    checkedColor = scheme.surface, uncheckedColor = Color.Transparent, checkmarkColor = scheme.primary,
                ),
                interactionSource,
            )
            else -> androidx.compose.material3.Checkbox(
                checked, onCheckedChange, modifier, enabled, interactionSource = interactionSource,
            )
        }
    }
}

/** Material's radio button. Same parameters as [androidx.compose.material3.RadioButton]; Custom draws the `radio` recipe. */
@Composable
fun RadioButton(
    selected: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: androidx.compose.material3.RadioButtonColors = androidx.compose.material3.RadioButtonDefaults.colors(),
    interactionSource: MutableInteractionSource? = null,
) {
    if (currentStyle == ThemeStyle.Custom && skinHas(SkinSlot.Radio)) {
        Styled { SkinnedRadio(selected, onClick, modifier, enabled, interactionSource) }
    } else {
        androidx.compose.material3.RadioButton(selected, onClick, modifier, enabled, colors, interactionSource)
    }
}

/** Material's slider. Same parameters as [androidx.compose.material3.Slider]; Custom draws the `slider` recipe as the thumb. */
@Composable
fun Slider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
    colors: androidx.compose.material3.SliderColors = androidx.compose.material3.SliderDefaults.colors(),
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    if (currentStyle == ThemeStyle.Custom && skinHas(SkinSlot.Slider)) {
        Styled {
            SkinnedSlider(value, onValueChange, modifier, enabled, valueRange, steps, onValueChangeFinished, interactionSource)
        }
    } else {
        androidx.compose.material3.Slider(
            value, onValueChange, modifier, enabled, valueRange, steps, onValueChangeFinished, colors, interactionSource,
        )
    }
}

/** The `progress` recipe's look when Custom draws one; null: Material's indicator as it is. */
@Composable
private fun progressLook(): PartLook? =
    if (currentStyle == ThemeStyle.Custom && skinHas(SkinSlot.Progress)) skinLook(SkinSlot.Progress, emptySet()).first else null

/**
 * Material's determinate linear progress bar. Same parameters as [androidx.compose.material3.LinearProgressIndicator].
 * Custom with a `progress` recipe: the recipe's part is the track, the indicator is its text color (else [color]).
 */
@Composable
fun LinearProgressIndicator(
    progress: () -> Float,
    modifier: Modifier = Modifier,
    color: Color = androidx.compose.material3.ProgressIndicatorDefaults.linearColor,
    trackColor: Color = androidx.compose.material3.ProgressIndicatorDefaults.linearTrackColor,
    strokeCap: StrokeCap = androidx.compose.material3.ProgressIndicatorDefaults.LinearStrokeCap,
    gapSize: Dp = androidx.compose.material3.ProgressIndicatorDefaults.LinearIndicatorTrackGapSize,
    drawStopIndicator: DrawScope.() -> Unit = {
        androidx.compose.material3.ProgressIndicatorDefaults.drawStopIndicator(
            drawScope = this,
            stopSize = androidx.compose.material3.ProgressIndicatorDefaults.LinearTrackStopIndicatorSize,
            color = color,
            strokeCap = strokeCap,
        )
    },
) {
    val look = progressLook()
    if (look == null) {
        androidx.compose.material3.LinearProgressIndicator(progress, modifier, color, trackColor, strokeCap, gapSize, drawStopIndicator)
        return
    }
    SkinnedLinearTrack(look, trackColor, modifier) { inner ->
        androidx.compose.material3.LinearProgressIndicator(
            progress = progress,
            modifier = inner,
            color = look.text ?: color,
            trackColor = Color.Transparent,
            strokeCap = strokeCap,
            gapSize = 0.dp,
            drawStopIndicator = {},
        )
    }
}

/** Material's indeterminate linear progress bar. Same parameters as [androidx.compose.material3.LinearProgressIndicator]. */
@Composable
fun LinearProgressIndicator(
    modifier: Modifier = Modifier,
    color: Color = androidx.compose.material3.ProgressIndicatorDefaults.linearColor,
    trackColor: Color = androidx.compose.material3.ProgressIndicatorDefaults.linearTrackColor,
    strokeCap: StrokeCap = androidx.compose.material3.ProgressIndicatorDefaults.LinearStrokeCap,
) {
    val look = progressLook()
    if (look == null) {
        androidx.compose.material3.LinearProgressIndicator(modifier, color, trackColor, strokeCap)
        return
    }
    SkinnedLinearTrack(look, trackColor, modifier) { inner ->
        androidx.compose.material3.LinearProgressIndicator(
            modifier = inner,
            color = look.text ?: color,
            trackColor = Color.Transparent,
            strokeCap = strokeCap,
        )
    }
}

/** How far a recipe's border reaches into the bar: a bevel's two rings, an outline's width, nothing for the rest. */
private fun progressBorderInset(look: PartLook): Dp = when (look.border?.kind) {
    BorderKind.Bevel, BorderKind.BevelIn -> 2.dp
    BorderKind.Outline -> (look.border?.widthDp ?: 1f).dp
    else -> 0.dp
}

/**
 * The recipe's track (fill, border, shadow) on a wrapper, with Material's 4 dp indicator inset by the border so the
 * border is drawn around it, not over it.
 */
@Composable
private fun SkinnedLinearTrack(look: PartLook, trackColor: Color, modifier: Modifier, indicator: @Composable (Modifier) -> Unit) {
    val inset = progressBorderInset(look)
    val shape = skinShape(look.corner ?: 999.dp)
    Box(
        modifier.height(4.dp + inset * 2).skinPart(look, shape, trackColor),
        propagateMinConstraints = true,
    ) {
        indicator(Modifier.padding(inset))
    }
}

/**
 * Material's determinate circular progress. Same parameters as [androidx.compose.material3.CircularProgressIndicator].
 * Custom with a `progress` recipe: the ring is the recipe's text color, the track its first fill color.
 */
@Composable
fun CircularProgressIndicator(
    progress: () -> Float,
    modifier: Modifier = Modifier,
    color: Color = androidx.compose.material3.ProgressIndicatorDefaults.circularColor,
    strokeWidth: Dp = androidx.compose.material3.ProgressIndicatorDefaults.CircularStrokeWidth,
    trackColor: Color = androidx.compose.material3.ProgressIndicatorDefaults.circularDeterminateTrackColor,
    strokeCap: StrokeCap = androidx.compose.material3.ProgressIndicatorDefaults.CircularDeterminateStrokeCap,
) {
    val look = progressLook()
    androidx.compose.material3.CircularProgressIndicator(
        progress, modifier, look?.text ?: color, strokeWidth, look?.fill.firstColor() ?: trackColor, strokeCap,
    )
}

/** Material's indeterminate circular progress. Same parameters as [androidx.compose.material3.CircularProgressIndicator]. */
@Composable
fun CircularProgressIndicator(
    modifier: Modifier = Modifier,
    color: Color = androidx.compose.material3.ProgressIndicatorDefaults.circularColor,
    strokeWidth: Dp = androidx.compose.material3.ProgressIndicatorDefaults.CircularStrokeWidth,
    trackColor: Color = androidx.compose.material3.ProgressIndicatorDefaults.circularIndeterminateTrackColor,
    strokeCap: StrokeCap = androidx.compose.material3.ProgressIndicatorDefaults.CircularIndeterminateStrokeCap,
) {
    val look = progressLook()
    androidx.compose.material3.CircularProgressIndicator(
        modifier, look?.text ?: color, strokeWidth, look?.fill.firstColor() ?: trackColor, strokeCap,
    )
}

/**
 * Material's badge. Same parameters as [androidx.compose.material3.Badge]. Custom with a `badge` recipe: the recipe's
 * part is the body (a pill unless it sets a corner), its text color the label color.
 */
@Composable
fun Badge(
    modifier: Modifier = Modifier,
    containerColor: Color = androidx.compose.material3.BadgeDefaults.containerColor,
    contentColor: Color = androidx.compose.material3.contentColorFor(containerColor),
    content: (@Composable RowScope.() -> Unit)? = null,
) {
    if (currentStyle != ThemeStyle.Custom || !skinHas(SkinSlot.Badge)) {
        androidx.compose.material3.Badge(modifier, containerColor, contentColor, content)
        return
    }
    val look = skinLook(SkinSlot.Badge, emptySet()).first
    val scheme = MaterialTheme.colorScheme
    androidx.compose.material3.Badge(
        modifier = modifier.skinPart(look, skinShape(look.corner ?: 999.dp), scheme.error),
        containerColor = Color.Transparent,
        contentColor = look.text ?: scheme.onError,
        content = content,
    )
}

/**
 * Material's snackbar host. Same parameters as [androidx.compose.material3.SnackbarHost]; the default snackbar is
 * [SkinnedSnackbar].
 */
@Composable
fun SnackbarHost(
    hostState: androidx.compose.material3.SnackbarHostState,
    modifier: Modifier = Modifier,
    snackbar: @Composable (androidx.compose.material3.SnackbarData) -> Unit = { SkinnedSnackbar(it) },
) {
    androidx.compose.material3.SnackbarHost(hostState, modifier, snackbar)
}

/**
 * Material's snackbar for [data]. Custom with a `snackbar` recipe: the body is the recipe's part (fill, border, its
 * own shadow, corner) holding the message, action and dismiss laid out like Material's. Material's own snackbar
 * can't drop its fixed 6 dp shadow, so none of its surface is used.
 */
@Composable
fun SkinnedSnackbar(data: androidx.compose.material3.SnackbarData) {
    if (currentStyle != ThemeStyle.Custom || !skinHas(SkinSlot.Snackbar)) {
        androidx.compose.material3.Snackbar(data)
        return
    }
    val look = skinLook(SkinSlot.Snackbar, emptySet()).first
    val scheme = MaterialTheme.colorScheme
    val shape = look.corner?.let(::skinShape) ?: androidx.compose.material3.SnackbarDefaults.shape
    val ink = look.text ?: scheme.inverseOnSurface
    val visuals = data.visuals
    Box(Modifier.padding(12.dp).widthIn(max = 600.dp).skinPart(look, shape, scheme.inverseSurface)) {
        CompositionLocalProvider(
            LocalContentColor provides ink,
            LocalTextStyle provides MaterialTheme.typography.bodyMedium.let { t -> look.font?.let { t.copy(fontFamily = it) } ?: t },
        ) {
            Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    visuals.message,
                    Modifier.weight(1f, fill = false).padding(start = 16.dp, top = 14.dp, bottom = 14.dp, end = 16.dp),
                )
                visuals.actionLabel?.let { label ->
                    androidx.compose.material3.TextButton(
                        onClick = { data.performAction() },
                        colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = look.text ?: scheme.inversePrimary),
                        modifier = Modifier.padding(end = if (visuals.withDismissAction) 0.dp else 8.dp),
                    ) { Text(label) }
                }
                if (visuals.withDismissAction) {
                    androidx.compose.material3.IconButton(onClick = { data.dismiss() }, Modifier.padding(end = 4.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = "Dismiss")
                    }
                }
            }
        }
    }
}

/** A Windows 95 check box: a sunken white square with a black tick. */
@Composable
private fun RetroCheck(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, enabled: Boolean, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val tick = if (enabled) scheme.onSurface else scheme.outline
    val toggle = if (onCheckedChange != null) {
        Modifier.toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange)
    } else {
        Modifier
    }
    Box(
        modifier.then(toggle).padding(2.dp).size(16.dp)
            .background(if (enabled) scheme.surfaceContainerLowest else scheme.surface)
            .styleSunken(RectangleShape),
    ) {
        if (checked) {
            Canvas(Modifier.size(16.dp)) {
                val w = size.width
                val path = Path().apply {
                    moveTo(w * 0.25f, w * 0.5f); lineTo(w * 0.43f, w * 0.68f); lineTo(w * 0.76f, w * 0.3f)
                }
                drawPath(path, tick, style = Stroke(width = 2.dp.toPx()))
            }
        }
    }
}

/**
 * Material's outlined text field. The parameters the app uses from [androidx.compose.material3.OutlinedTextField];
 * [colors] null means the style's own field colors.
 */
@Composable
fun OutlinedTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = androidx.compose.material3.LocalTextStyle.current,
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    supportingText: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    shape: Shape = OutlinedTextFieldDefaults.shape,
    colors: TextFieldColors? = null,
) {
    if (currentStyle == ThemeStyle.Custom && colors == null && skinHas(SkinSlot.Field)) {
        SkinnedTextField(
            value, onValueChange, modifier, enabled, readOnly, textStyle, label, placeholder, leadingIcon,
            trailingIcon, supportingText, isError, visualTransformation, keyboardOptions, keyboardActions,
            singleLine, maxLines, minLines, shape,
        )
        return
    }
    androidx.compose.material3.OutlinedTextField(
        value = value, onValueChange = onValueChange, modifier = modifier, enabled = enabled, readOnly = readOnly,
        textStyle = textStyle, label = label, placeholder = placeholder, leadingIcon = leadingIcon,
        trailingIcon = trailingIcon, supportingText = supportingText, isError = isError,
        visualTransformation = visualTransformation, keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions, singleLine = singleLine, maxLines = maxLines, minLines = minLines,
        shape = if (currentStyle == ThemeStyle.Retro) RectangleShape else shape,
        colors = colors ?: styledFieldColors(),
    )
}

/** Field colors per style: frosted (Glass), pressed-in (Soft), white with a gray frame (Retro). */
@Composable
fun styledFieldColors(): TextFieldColors {
    val scheme = MaterialTheme.colorScheme
    val t = LocalStyleTokens.current
    return when (t.style) {
        ThemeStyle.Material, ThemeStyle.Custom -> OutlinedTextFieldDefaults.colors()
        ThemeStyle.Glass -> OutlinedTextFieldDefaults.colors(
            focusedContainerColor = scheme.surfaceContainerHighest, unfocusedContainerColor = scheme.surfaceContainerLow,
            unfocusedBorderColor = t.edge,
        )
        ThemeStyle.Soft -> {
            val well = t.softDark.copy(alpha = 0.35f).compositeOver(scheme.surface)
            OutlinedTextFieldDefaults.colors(
                focusedContainerColor = well, unfocusedContainerColor = well, disabledContainerColor = well,
                unfocusedBorderColor = Color.Transparent, disabledBorderColor = Color.Transparent,
            )
        }
        ThemeStyle.Retro -> OutlinedTextFieldDefaults.colors(
            focusedContainerColor = scheme.surfaceContainerLowest, unfocusedContainerColor = scheme.surfaceContainerLowest,
            disabledContainerColor = scheme.surface,
            focusedBorderColor = scheme.onSurface, unfocusedBorderColor = scheme.outline,
            focusedLabelColor = scheme.onSurface, cursorColor = scheme.onSurface,
        )
    }
}

/**
 * Material's alert dialog with the parameters the app uses from [androidx.compose.material3.AlertDialog]. Glass and
 * Soft lift it with the style's edge or shadows; Retro gives it a square, beveled frame.
 */
@Composable
fun AlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: @Composable (() -> Unit)? = null,
    icon: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
) {
    val style = currentStyle
    if (style == ThemeStyle.Custom && skinHas(SkinSlot.Dialog)) {
        val (look, _) = skinLook(SkinSlot.Dialog, emptySet())
        val shape = look.corner?.let(::skinShape) ?: MaterialTheme.shapes.extraLarge
        val ink = look.text ?: MaterialTheme.colorScheme.onSurface
        androidx.compose.material3.AlertDialog(
            onDismissRequest = onDismissRequest, confirmButton = confirmButton,
            modifier = modifier.skinPart(look, shape, MaterialTheme.colorScheme.surfaceContainerHigh),
            dismissButton = dismissButton, icon = icon, title = title, text = text, shape = shape,
            containerColor = Color.Transparent, titleContentColor = ink, textContentColor = ink,
            tonalElevation = 0.dp, properties = properties,
        )
        return
    }
    val shape = if (style == ThemeStyle.Retro) RectangleShape else MaterialTheme.shapes.extraLarge
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = confirmButton,
        modifier = modifier.then(if (style == ThemeStyle.Material) Modifier else Modifier.styleRaised(shape)),
        dismissButton = dismissButton,
        icon = icon,
        title = title,
        text = text,
        shape = shape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = if (style == ThemeStyle.Material) androidx.compose.material3.AlertDialogDefaults.TonalElevation else 0.dp,
        properties = properties,
    )
}

/** Test tags: a [FilterChip]'s growing check and its trailing count badge. */
const val FilterChipCheckTag = "FilterChipCheck"
const val FilterChipBadgeTag = "FilterChipBadge"

/** How long a chip's colors, fill and check take to change. */
private const val ChipMillis = 250
private val ChipEase = CubicBezierEasing(0.2f, 0f, 0f, 1f)

/**
 * A filter chip in the current style. A check grows in before the label while [selected] (0 to 16 dp, 250 ms), and
 * [trailing] (a count) sits in a small badge after it.
 *
 * - Material: Material's outlined chip, filled with the secondary container when on; colors fade 250 ms.
 * - Glass: a frosted fill and light edge; on, the fill and edge tint toward the accent and a soft glow fades up.
 * - Soft: raised from the surface; on, it sinks in (320 ms) with the label in the accent.
 * - Retro 95: a toolbar toggle button; on, it stays pushed in (sunken bevel, dithered face, label 1 px down-right).
 *
 * Without [motion] every change snaps.
 */
@Composable
fun FilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
    motion: Boolean = !LocalReduceMotion.current,
) {
    val badge: @Composable () -> Unit = { ChipTrailingBadge(trailing, motion) }
    if (currentStyle == ThemeStyle.Material || (currentStyle == ThemeStyle.Custom && !skinHas(SkinSlot.Chip))) {
        val scheme = MaterialTheme.colorScheme
        val spec = chipColorSpec(motion)
        val container by animateColorAsState(if (selected) scheme.secondaryContainer else scheme.secondaryContainer.copy(alpha = 0f), spec)
        val content by animateColorAsState(if (selected) scheme.onSecondaryContainer else scheme.onSurfaceVariant, spec)
        val outline by animateColorAsState(if (selected) scheme.outlineVariant.copy(alpha = 0f) else scheme.outlineVariant, spec)
        androidx.compose.material3.FilterChip(
            selected = selected,
            onClick = onClick,
            label = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    label()
                    badge()
                }
            },
            modifier = modifier,
            enabled = enabled,
            leadingIcon = { ChipCheck(selected, motion, gap = 0.dp) },
            colors = FilterChipDefaults.filterChipColors(
                containerColor = container, selectedContainerColor = container,
                labelColor = content, selectedLabelColor = content,
                iconColor = content, selectedLeadingIconColor = content,
            ),
            border = FilterChipDefaults.filterChipBorder(
                enabled = enabled, selected = selected, borderColor = outline, selectedBorderColor = outline,
            ),
        )
    } else {
        Styled {
            StyledChip(
                selected = selected, onClick = onClick, modifier = modifier, enabled = enabled, motion = motion,
                pressDepth = 0.5f, leading = { ChipCheck(selected, motion, gap = 6.dp) }, label = label, trailing = badge,
            )
        }
    }
}

/**
 * An action chip in the current style: the look of an unselected [FilterChip] with press feedback. Material's assist
 * chip; Glass brightens its frosted fill while pressed; Soft sinks while pressed; Retro's bevel sinks and the label
 * nudges 1 px. Same parameters the app uses from [androidx.compose.material3.AssistChip], plus [motion].
 */
@Composable
fun AssistChip(
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    motion: Boolean = !LocalReduceMotion.current,
) {
    if (currentStyle == ThemeStyle.Material || (currentStyle == ThemeStyle.Custom && !skinHas(SkinSlot.Chip))) {
        androidx.compose.material3.AssistChip(
            onClick, label, modifier, enabled, leadingIcon = leadingIcon, trailingIcon = trailingIcon,
        )
    } else {
        Styled {
            StyledChip(
                selected = null, onClick = onClick, modifier = modifier, enabled = enabled, motion = motion,
                pressDepth = 1f,
                leading = leadingIcon?.let { icon -> { icon(); Spacer(Modifier.width(6.dp)) } },
                label = label,
                trailing = trailingIcon?.let { icon -> { Spacer(Modifier.width(6.dp)); icon() } },
            )
        }
    }
}

private fun chipColorSpec(motion: Boolean): AnimationSpec<Color> = if (motion) tween(ChipMillis) else snap()

/**
 * The Glass, Soft and Retro chip. [selected] null is an action chip (a button, never on). [pressDepth] is how far Soft
 * sinks while pressed (0..1). [leading] and [label] nudge with Retro's press; [trailing] follows, bringing its own gap.
 */
@Composable
private fun StyledChip(
    selected: Boolean?,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    motion: Boolean,
    pressDepth: Float,
    leading: (@Composable () -> Unit)?,
    label: @Composable () -> Unit,
    trailing: (@Composable () -> Unit)?,
) {
    val t = LocalStyleTokens.current
    val scheme = MaterialTheme.colorScheme
    val style = t.style
    val on = selected == true
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    val down = enabled && pressed
    val retro = style == ThemeStyle.Retro
    val skinned = style == ThemeStyle.Custom
    val chipLook = if (skinned) skinLook(SkinSlot.Chip, skinStates(enabled, hovered, down, focused, selected = on)).first else null
    val shape = when (style) {
        ThemeStyle.Glass -> RoundedCornerShape(10.dp)
        ThemeStyle.Soft -> RoundedCornerShape(12.dp)
        ThemeStyle.Custom -> chipLook?.corner?.let(::skinShape) ?: RoundedCornerShape(8.dp)
        else -> RectangleShape
    }
    val colorSpec = chipColorSpec(motion)
    // Retro's bevel flips at once, so its label nudge and dither follow quickly, like the real thing.
    val retroSpec: AnimationSpec<Float> = if (motion) tween(70, easing = LinearEasing) else snap()
    val content by animateColorAsState(
        when {
            !enabled -> if (retro) scheme.outline else (chipLook?.text ?: scheme.onSurface).copy(alpha = 0.38f)
            retro -> scheme.onSurface
            chipLook?.text != null -> chipLook.text
            skinned -> if (on) scheme.onSecondaryContainer else scheme.onSurfaceVariant
            on && style == ThemeStyle.Glass -> scheme.onPrimaryContainer
            on -> scheme.primary
            else -> scheme.onSurfaceVariant
        },
        colorSpec,
    )
    val decoration: Modifier = when (style) {
        ThemeStyle.Custom -> {
            val look = chipLook!!.let { l ->
                if (l.border == null && !on) l.copy(border = SkinBorder(BorderKind.Outline, 1f), borderColor = scheme.outlineVariant) else l
            }
            val fallback by animateColorAsState(if (on) scheme.secondaryContainer else scheme.secondaryContainer.copy(alpha = 0f), colorSpec)
            Modifier.skinPart(animatedLook(look)!!, shape, fallback)
        }
        ThemeStyle.Glass -> {
            val fill by animateColorAsState(
                when {
                    on -> scheme.primary.copy(alpha = if (t.dark) 0.22f else 0.26f)
                    down -> Color.White.copy(alpha = if (t.dark) 0.14f else 0.45f)
                    else -> Color.White.copy(alpha = if (t.dark) 0.07f else 0.28f)
                },
                // A press brightens quickly, so even a short click shows it.
                if (motion && down) tween(110, easing = ChipEase) else colorSpec,
            )
            val edge by animateColorAsState(if (on) scheme.primary.copy(alpha = if (t.dark) 0.6f else 0.55f) else t.edge, colorSpec)
            val glow by animateFloatAsState(if (on && enabled) 1f else 0f, if (motion) tween(300, easing = ChipEase) else snap())
            val glowColor = scheme.primary.copy(alpha = 0.35f)
            Modifier
                .dropShadow(shape) { radius = 14.dp.toPx(); color = glowColor; alpha = glow }
                .background(fill, shape)
                // A 1 dp light line along the top edge while on, fading with the glow.
                .innerShadow(shape) { radius = 0f; offset = Offset(0f, 1.dp.toPx()); color = Color.White.copy(alpha = 0.35f); alpha = glow }
                .border(1.dp, edge, shape)
        }
        ThemeStyle.Soft -> {
            val depth by animateFloatAsState(
                when {
                    on -> 1f
                    down -> pressDepth
                    else -> 0f
                },
                when {
                    !motion -> snap()
                    down -> tween(120, easing = ChipEase)
                    else -> tween(320, easing = ChipEase)
                },
            )
            Modifier.softPress(shape, scheme.surface) { depth }
        }
        else -> {
            val sunken = on || down
            val dither by animateFloatAsState(if (on) 1f else 0f, retroSpec)
            val ink = scheme.onSurface
            // The dither is the highlight tone, unless that is the ink itself (High Contrast's white on black would
            // swallow the label): then the shadow tone.
            val dots = if (abs(t.bevel.highlight.luminance() - ink.luminance()) < 0.3f) t.bevel.shadow else t.bevel.highlight
            val brush = rememberDither(dots)
            Modifier.background(scheme.surface).drawWithContent {
                if (dither > 0f) drawRect(brush, alpha = dither)
                drawContent()
                drawBevel(t.bevel, raised = !sunken)
                if (focused) {
                    val inset = 3.dp.toPx()
                    drawRect(
                        ink, Offset(inset, inset), Size(size.width - inset * 2, size.height - inset * 2),
                        style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 1.dp.toPx()))),
                    )
                }
            }
        }
    }
    val nudge by animateFloatAsState(if (retro && (on || down)) 1f else 0f, retroSpec)
    val indication = if (retro) null else ripple()
    val click = if (selected != null) {
        Modifier.selectable(selected, source, indication, enabled, Role.Checkbox, onClick)
    } else {
        Modifier.clickable(source, indication, enabled, role = Role.Button, onClick = onClick)
    }
    val type = if (retro) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge
    val soft = style == ThemeStyle.Soft && selected != null
    val weight = if (soft && on) FontWeight.SemiBold else type.fontWeight
    Row(
        modifier.then(decoration).clip(shape).then(click)
            .defaultMinSize(minHeight = if (retro) 26.dp else 32.dp)
            .padding(start = if (retro) 8.dp else 10.dp, end = if (retro) 10.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides content, LocalTextStyle provides type.copy(fontWeight = weight)) {
            Row(
                Modifier.offset {
                    val px = (nudge * 1.dp.toPx()).roundToInt()
                    IntOffset(px, px)
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                leading?.invoke()
                if (soft) {
                    // Soft's label turns SemiBold when on. It is laid out at the SemiBold width either way (a
                    // hidden bold copy sets the size), so the weight change never moves the chips beside it.
                    Box(contentAlignment = Alignment.Center) {
                        Box(Modifier.alpha(0f).clearAndSetSemantics {}) {
                            CompositionLocalProvider(LocalTextStyle provides type.copy(fontWeight = FontWeight.SemiBold), content = label)
                        }
                        label()
                    }
                } else {
                    label()
                }
            }
            trailing?.invoke()
        }
    }
}

/**
 * A filter chip's count badge after a 6 dp gap. It grows in from the end (250 ms) when [trailing] arrives and shrinks
 * away when it goes (the last content is kept to draw the exit); it snaps without [motion].
 */
@Composable
private fun ChipTrailingBadge(trailing: (@Composable () -> Unit)?, motion: Boolean) {
    val last = remember { arrayOfNulls<@Composable () -> Unit>(1) }
    if (trailing != null) last[0] = trailing
    AnimatedVisibility(
        visible = trailing != null,
        enter = if (motion) {
            expandHorizontally(layoutSpring(), expandFrom = Alignment.Start) +
                fadeIn(tween(200, delayMillis = 50))
        } else {
            EnterTransition.None
        },
        exit = if (motion) {
            shrinkHorizontally(layoutSpring(), shrinkTowards = Alignment.Start) + fadeOut(tween(120))
        } else {
            ExitTransition.None
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.width(6.dp))
            last[0]?.let { ChipBadge(it) }
        }
    }
}

/** The check that grows in before a selected chip's label (0 to 16 dp, then [gap]); snaps without [motion]. */
@Composable
private fun ChipCheck(selected: Boolean, motion: Boolean, gap: Dp) {
    AnimatedVisibility(
        visible = selected,
        modifier = Modifier.testTag(FilterChipCheckTag),
        enter = if (motion) {
            expandHorizontally(layoutSpring()) +
                scaleIn(tween(ChipMillis), initialScale = 0.4f) + fadeIn(tween(160))
        } else {
            EnterTransition.None
        },
        exit = if (motion) {
            shrinkHorizontally(layoutSpring()) +
                scaleOut(tween(200), targetScale = 0.4f) + fadeOut(tween(120))
        } else {
            ExitTransition.None
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Check, contentDescription = null, Modifier.size(16.dp))
            if (gap > 0.dp) Spacer(Modifier.width(gap))
        }
    }
}

/**
 * A chip's count: a pill on the highest container (Material), a frosted pill with an edge (Glass), a small
 * pressed-in well (Soft), or a sunken white field (Retro).
 */
@Composable
private fun ChipBadge(content: @Composable () -> Unit) {
    val t = LocalStyleTokens.current
    val scheme = MaterialTheme.colorScheme
    val pill = RoundedCornerShape(50)
    val inherited = LocalContentColor.current
    val (decoration, color) = when (t.style) {
        ThemeStyle.Material, ThemeStyle.Custom -> Modifier.background(scheme.surfaceContainerHighest, pill) to scheme.onSurfaceVariant
        ThemeStyle.Glass -> Modifier.background(Color.White.copy(alpha = if (t.dark) 0.1f else 0.22f), pill)
            .border(1.dp, t.edge, pill) to inherited
        ThemeStyle.Soft -> Modifier.background(scheme.surface, pill)
            .innerShadow(pill) { radius = 3.dp.toPx(); offset = Offset(1.dp.toPx(), 1.dp.toPx()); color = t.softDark }
            .innerShadow(pill) { radius = 3.dp.toPx(); offset = Offset(-1.dp.toPx(), -1.dp.toPx()); color = t.softLight } to inherited
        ThemeStyle.Retro -> Modifier.background(scheme.surfaceContainerLowest)
            .drawWithContent { drawContent(); drawFieldEdge(t.bevel) } to scheme.onSurface
    }
    Box(
        decoration.testTag(FilterChipBadgeTag).heightIn(min = 18.dp).padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(
            LocalContentColor provides color,
            LocalTextStyle provides LocalTextStyle.current.copy(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Normal),
            content = content,
        )
    }
}

/** A 2-dp checkerboard of [color] with see-through gaps: Windows 95's dither on a pushed-in toggle button. */
@Composable
private fun rememberDither(color: Color): ShaderBrush {
    val cell = with(LocalDensity.current) { 1.dp.roundToPx().coerceAtLeast(1) }
    return remember(color, cell) {
        val bitmap = ImageBitmap(cell * 2, cell * 2)
        val canvas = androidx.compose.ui.graphics.Canvas(bitmap)
        val c = cell.toFloat()
        canvas.drawRect(0f, 0f, 2 * c, 2 * c, Paint().apply { this.color = Color.Transparent; blendMode = BlendMode.Src })
        val paint = Paint().apply { this.color = color }
        canvas.drawRect(0f, 0f, c, c, paint)
        canvas.drawRect(c, c, 2 * c, 2 * c, paint)
        ShaderBrush(ImageShader(bitmap, TileMode.Repeated, TileMode.Repeated))
    }
}

/** Whether the skin's `tab` recipe draws the selected tab itself (a fill or border), so Material's indicator hides. */
@Composable
private fun skinHidesTabIndicator(): Boolean = currentStyle == ThemeStyle.Custom &&
    LocalSkin.current?.spec?.recipes?.get(SkinSlot.Tab)?.states?.get(SkinState.Selected)
        ?.let { it.fill != null || it.border != null } == true

/**
 * Material's tab. Same parameters as [androidx.compose.material3.Tab]. Only Custom with a `tab` recipe differs: the
 * recipe's look for the tab's state behind it (`selected` for the current tab), its text as the label color.
 */
@Composable
fun Tab(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    text: @Composable (() -> Unit)? = null,
    icon: @Composable (() -> Unit)? = null,
    selectedContentColor: Color = LocalContentColor.current,
    unselectedContentColor: Color = selectedContentColor,
    interactionSource: MutableInteractionSource? = null,
) {
    if (currentStyle != ThemeStyle.Custom || !skinHas(SkinSlot.Tab)) {
        androidx.compose.material3.Tab(
            selected, onClick, modifier, enabled, text, icon, selectedContentColor, unselectedContentColor, interactionSource,
        )
        return
    }
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val (raw, dimmed) = skinLook(SkinSlot.Tab, skinStates(enabled, hovered, pressed, focused, selected = selected))
    val look = animatedLook(raw)!!
    val shape = look.corner?.let(::skinShape) ?: RectangleShape
    val part = Modifier.skinPart(if (dimmed) dimmedContainer(look) else look, shape, null).skinFocusRing(SkinSlot.Tab, focused, shape)
    val font = look.font
    val ink = (look.text ?: if (selected) selectedContentColor else unselectedContentColor)
        .let { if (dimmed) it.copy(alpha = it.alpha * DisabledContent) else it }
    androidx.compose.material3.Tab(
        selected = selected,
        onClick = onClick,
        modifier = modifier.then(part),
        enabled = enabled,
        text = text?.let { t ->
            {
                androidx.compose.material3.ProvideTextStyle(
                    LocalTextStyle.current.let { s -> font?.let { s.copy(fontFamily = it) } ?: s },
                    content = t,
                )
            }
        },
        icon = icon,
        selectedContentColor = ink,
        unselectedContentColor = ink,
        interactionSource = source,
    )
}

/**
 * Material's primary tab row. Same parameters as [androidx.compose.material3.PrimaryTabRow]. Custom with a `tab`
 * recipe whose `selected` state sets a fill or border draws no indicator line and no container.
 */
@Composable
fun PrimaryTabRow(
    selectedTabIndex: Int,
    modifier: Modifier = Modifier,
    containerColor: Color = androidx.compose.material3.TabRowDefaults.primaryContainerColor,
    contentColor: Color = androidx.compose.material3.TabRowDefaults.primaryContentColor,
    indicator: @Composable androidx.compose.material3.TabIndicatorScope.() -> Unit = {
        androidx.compose.material3.TabRowDefaults.PrimaryIndicator(
            modifier = Modifier.tabIndicatorOffset(selectedTabIndex, matchContentSize = true),
            width = Dp.Unspecified,
        )
    },
    divider: @Composable () -> Unit = { androidx.compose.material3.HorizontalDivider() },
    tabs: @Composable () -> Unit,
) {
    val skinned = skinHidesTabIndicator()
    androidx.compose.material3.PrimaryTabRow(
        selectedTabIndex, modifier,
        if (skinned) Color.Transparent else containerColor,
        contentColor,
        if (skinned) ({}) else indicator,
        divider, tabs,
    )
}

/** Material's scrolling primary tab row; the indicator and container follow [PrimaryTabRow]'s rule. */
@Composable
fun PrimaryScrollableTabRow(
    selectedTabIndex: Int,
    modifier: Modifier = Modifier,
    scrollState: androidx.compose.foundation.ScrollState = androidx.compose.foundation.rememberScrollState(),
    containerColor: Color = androidx.compose.material3.TabRowDefaults.primaryContainerColor,
    contentColor: Color = androidx.compose.material3.TabRowDefaults.primaryContentColor,
    edgePadding: Dp = androidx.compose.material3.TabRowDefaults.ScrollableTabRowEdgeStartPadding,
    indicator: @Composable androidx.compose.material3.TabIndicatorScope.() -> Unit = {
        androidx.compose.material3.TabRowDefaults.PrimaryIndicator(
            modifier = Modifier.tabIndicatorOffset(selectedTabIndex, matchContentSize = true),
            width = Dp.Unspecified,
        )
    },
    divider: @Composable () -> Unit = { androidx.compose.material3.HorizontalDivider() },
    tabs: @Composable () -> Unit,
) {
    val skinned = skinHidesTabIndicator()
    androidx.compose.material3.PrimaryScrollableTabRow(
        selectedTabIndex, modifier, scrollState,
        if (skinned) Color.Transparent else containerColor,
        contentColor, edgePadding,
        if (skinned) ({}) else indicator,
        divider, tabs = tabs,
    )
}

/** Material's single-choice segmented row. Same parameters; here so call sites import one package. */
@Composable
fun SingleChoiceSegmentedButtonRow(
    modifier: Modifier = Modifier,
    space: Dp = androidx.compose.material3.SegmentedButtonDefaults.BorderWidth,
    content: @Composable androidx.compose.material3.SingleChoiceSegmentedButtonRowScope.() -> Unit,
) = androidx.compose.material3.SingleChoiceSegmentedButtonRow(modifier, space, content)

/**
 * Material's segmented button. Same parameters as the Material one, except [icon]: null is Material's check icon,
 * which a Custom skin whose `segmented` recipe has a `selected` state hides. Only Custom with a `segmented` recipe
 * differs: the recipe's look behind the segment (the caller's position-aware [shape] unless the recipe sets a
 * `corner`), its text as the label color (else `onSurface`). The caller's [colors] and [border] are ignored while a
 * recipe draws.
 */
@Composable
fun androidx.compose.material3.SingleChoiceSegmentedButtonRowScope.SegmentedButton(
    selected: Boolean,
    onClick: () -> Unit,
    shape: Shape,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: androidx.compose.material3.SegmentedButtonColors = androidx.compose.material3.SegmentedButtonDefaults.colors(),
    border: BorderStroke = androidx.compose.material3.SegmentedButtonDefaults.borderStroke(
        if (selected) colors.activeBorderColor else colors.inactiveBorderColor,
    ),
    interactionSource: MutableInteractionSource? = null,
    icon: (@Composable () -> Unit)? = null,
    label: @Composable () -> Unit,
) {
    if (currentStyle != ThemeStyle.Custom || !skinHas(SkinSlot.Segmented)) {
        MaterialSegmentedButton(
            selected = selected, onClick = onClick, shape = shape, modifier = modifier, enabled = enabled,
            colors = colors, border = border, interactionSource = interactionSource,
            icon = icon ?: { androidx.compose.material3.SegmentedButtonDefaults.Icon(selected) }, label = label,
        )
        return
    }
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val (raw, dimmed) = skinLook(SkinSlot.Segmented, skinStates(enabled, hovered, pressed, focused, selected = selected))
    val look = animatedLook(raw)!!
    val partShape = look.corner?.let(::skinShape) ?: shape
    val scheme = MaterialTheme.colorScheme
    val text = (look.text ?: scheme.onSurface).let { if (dimmed) it.copy(alpha = it.alpha * DisabledContent) else it }
    val clear = Color.Transparent
    val hasSelected = skinHasState(SkinSlot.Segmented, SkinState.Selected)
    val part = Modifier.skinPart(if (dimmed) dimmedContainer(look) else look, partShape, null)
        .skinFocusRing(SkinSlot.Segmented, focused, partShape)
    val font = look.font
    MaterialSegmentedButton(
        selected = selected,
        onClick = onClick,
        shape = partShape,
        modifier = modifier.then(part),
        enabled = enabled,
        colors = androidx.compose.material3.SegmentedButtonDefaults.colors(
            activeContainerColor = clear, inactiveContainerColor = clear, disabledActiveContainerColor = clear,
            disabledInactiveContainerColor = clear,
            activeContentColor = text, inactiveContentColor = text, disabledActiveContentColor = text,
            disabledInactiveContentColor = text,
        ),
        border = BorderStroke(0.dp, clear),
        interactionSource = source,
        icon = icon ?: if (hasSelected) ({}) else ({ androidx.compose.material3.SegmentedButtonDefaults.Icon(selected) }),
        label = {
            androidx.compose.material3.ProvideTextStyle(
                LocalTextStyle.current.let { s -> font?.let { s.copy(fontFamily = it) } ?: s },
                content = label,
            )
        },
    )
}

/**
 * Material's dropdown menu. Same parameters as [androidx.compose.material3.DropdownMenu]. Only Custom with a `menu`
 * recipe differs: the popup body is the recipe's part (fill, border, shadow, corner) on a transparent Material surface
 * with no elevation, so no tint or Material shadow shows behind it.
 */
@Composable
fun DropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: androidx.compose.ui.unit.DpOffset = androidx.compose.ui.unit.DpOffset(0.dp, 0.dp),
    scrollState: androidx.compose.foundation.ScrollState = androidx.compose.foundation.rememberScrollState(),
    properties: androidx.compose.ui.window.PopupProperties = androidx.compose.ui.window.PopupProperties(focusable = true),
    shape: Shape = androidx.compose.material3.MenuDefaults.shape,
    containerColor: Color = androidx.compose.material3.MenuDefaults.containerColor,
    tonalElevation: androidx.compose.ui.unit.Dp = androidx.compose.material3.MenuDefaults.TonalElevation,
    shadowElevation: androidx.compose.ui.unit.Dp = androidx.compose.material3.MenuDefaults.ShadowElevation,
    border: BorderStroke? = null,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    if (currentStyle != ThemeStyle.Custom || !skinHas(SkinSlot.Menu)) {
        androidx.compose.material3.DropdownMenu(
            expanded, onDismissRequest, modifier, offset, scrollState, properties,
            shape, containerColor, tonalElevation, shadowElevation, border, content,
        )
        return
    }
    val (look, _) = skinLook(SkinSlot.Menu, emptySet())
    val partShape = look.corner?.let(::skinShape) ?: MaterialTheme.shapes.extraSmall
    // The Material surface clips to its bounds, so pad it by the recipe's outer shadows to keep them in view.
    val reach = look.shadows.filter { !it.inset }.fold(PaddingValues(0.dp)) { acc, s ->
        val r = s.blur + s.spread.coerceAtLeast(0.dp)
        PaddingValues(
            start = maxOf(acc.calculateLeftPadding(LayoutDirection.Ltr), (r - s.offset.x).coerceAtLeast(0.dp)),
            top = maxOf(acc.calculateTopPadding(), (r - s.offset.y).coerceAtLeast(0.dp)),
            end = maxOf(acc.calculateRightPadding(LayoutDirection.Ltr), (r + s.offset.x).coerceAtLeast(0.dp)),
            bottom = maxOf(acc.calculateBottomPadding(), (r + s.offset.y).coerceAtLeast(0.dp)),
        )
    }
    androidx.compose.material3.DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = Modifier.padding(reach).skinPart(look, partShape, MaterialTheme.colorScheme.surfaceContainer).then(modifier),
        offset = androidx.compose.ui.unit.DpOffset(
            offset.x - reach.calculateLeftPadding(LayoutDirection.Ltr), offset.y - reach.calculateTopPadding(),
        ),
        scrollState = scrollState,
        properties = properties,
        shape = partShape,
        containerColor = Color.Transparent,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = null,
        content = content,
    )
}

/**
 * A menu drawn in place, not in a popup, for a preview that must keep it inside its own box. Same look as
 * [DropdownMenu]: Custom with a `menu` recipe draws that recipe, any other style draws Material's menu surface.
 */
@Composable
fun InlineMenu(modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val inner: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = content
    if (currentStyle != ThemeStyle.Custom || !skinHas(SkinSlot.Menu)) {
        androidx.compose.material3.Surface(
            modifier,
            shape = androidx.compose.material3.MenuDefaults.shape,
            color = androidx.compose.material3.MenuDefaults.containerColor,
            tonalElevation = androidx.compose.material3.MenuDefaults.TonalElevation,
            shadowElevation = androidx.compose.material3.MenuDefaults.ShadowElevation,
        ) {
            androidx.compose.foundation.layout.Column(
                Modifier.width(androidx.compose.foundation.layout.IntrinsicSize.Max).padding(vertical = 8.dp),
                content = inner,
            )
        }
        return
    }
    val (look, _) = skinLook(SkinSlot.Menu, emptySet())
    val partShape = look.corner?.let(::skinShape) ?: MaterialTheme.shapes.extraSmall
    androidx.compose.foundation.layout.Column(
        modifier.skinPart(look, partShape, MaterialTheme.colorScheme.surfaceContainer)
            .width(androidx.compose.foundation.layout.IntrinsicSize.Max).padding(vertical = 8.dp),
        content = inner,
    )
}

/**
 * Material's dropdown menu item. Same parameters as the classic [androidx.compose.material3.DropdownMenuItem]. Only
 * Custom with a `menuItem` recipe differs: the recipe's look for the item's state (hover, pressed, focus, disabled)
 * behind it, its text as the label and icon color.
 */
@Composable
fun DropdownMenuItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    enabled: Boolean = true,
    colors: androidx.compose.material3.MenuItemColors = androidx.compose.material3.MenuDefaults.itemColors(),
    contentPadding: PaddingValues = androidx.compose.material3.MenuDefaults.DropdownMenuItemContentPadding,
    interactionSource: MutableInteractionSource? = null,
) {
    if (currentStyle != ThemeStyle.Custom || !skinHas(SkinSlot.MenuItem)) {
        androidx.compose.material3.DropdownMenuItem(
            text, onClick, modifier, leadingIcon, trailingIcon, enabled, colors, contentPadding, interactionSource,
        )
        return
    }
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val (raw, dimmed) = skinLook(SkinSlot.MenuItem, skinStates(enabled, hovered, pressed, focused))
    val look = animatedLook(raw)!!
    val shape = look.corner?.let(::skinShape) ?: RectangleShape
    val part = Modifier.skinPart(if (dimmed) dimmedContainer(look) else look, shape, null).skinFocusRing(SkinSlot.MenuItem, focused, shape)
    val font = look.font
    val ink = look.text?.let { if (dimmed) it.copy(alpha = it.alpha * DisabledContent) else it }
    val itemColors = if (ink == null) {
        colors
    } else {
        androidx.compose.material3.MenuDefaults.itemColors(
            textColor = ink, leadingIconColor = ink, trailingIconColor = ink,
            disabledTextColor = ink, disabledLeadingIconColor = ink, disabledTrailingIconColor = ink,
        )
    }
    androidx.compose.material3.DropdownMenuItem(
        text = {
            androidx.compose.material3.ProvideTextStyle(
                LocalTextStyle.current.let { s -> font?.let { s.copy(fontFamily = it) } ?: s },
                content = text,
            )
        },
        onClick = onClick,
        modifier = modifier.then(part),
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        enabled = enabled,
        colors = itemColors,
        contentPadding = contentPadding,
        interactionSource = source,
    )
}

/**
 * A dialog's card. A skin's `dialog` recipe draws it (the Surface turns transparent, with no tonal elevation); without
 * one it is Material's surface at 6 dp tonal elevation, or `styleRaised` in Glass, Soft and Retro. Pass the [shape]
 * the dialog used before; Retro's square corners come with [styledCorner]'s default. [materialLook] keeps Material's
 * surface (6 dp tonal elevation) in every built-in style, for dialogs that never took the Glass, Soft or Retro look.
 */
@Composable
fun DialogSurface(
    modifier: Modifier = Modifier,
    shape: Shape = styledCorner(28.dp),
    materialLook: Boolean = false,
    content: @Composable () -> Unit,
) {
    val style = if (materialLook && currentStyle != ThemeStyle.Custom) ThemeStyle.Material else currentStyle
    val skinDialog = skinSlotModifier(SkinSlot.Dialog, emptySet(), shape, MaterialTheme.colorScheme.surfaceContainerHigh)
    // The Surface clips to the recipe's corner too, so the card and its clip agree.
    val surfaceShape = if (skinDialog != null) skinLook(SkinSlot.Dialog, emptySet()).first.corner?.let(::skinShape) ?: shape else shape
    androidx.compose.material3.Surface(
        modifier.then(skinDialog ?: if (style == ThemeStyle.Material || style == ThemeStyle.Custom) Modifier else Modifier.styleRaised(shape)),
        shape = surfaceShape,
        color = if (skinDialog != null) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = if (skinDialog == null && (style == ThemeStyle.Material || style == ThemeStyle.Custom)) 6.dp else 0.dp,
        content = content,
    )
}

/**
 * [Color.Transparent] when a skin's [slot] recipe draws its own fill (so the recipe's fill shows, not a Material
 * container over it); [color] otherwise.
 */
@Composable
fun skinFillOr(slot: SkinSlot, color: Color): Color =
    if (currentStyle == ThemeStyle.Custom && skinHas(slot) && skinLook(slot, emptySet()).first.fill != null) Color.Transparent else color
