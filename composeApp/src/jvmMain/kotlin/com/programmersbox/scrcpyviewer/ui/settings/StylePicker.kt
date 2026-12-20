package com.programmersbox.scrcpyviewer.ui.settings

import androidx.compose.runtime.collectAsState
import org.koin.mp.KoinPlatform
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.withSkin
import com.programmersbox.scrcpyviewer.skins.SkinRepository
import com.programmersbox.scrcpyviewer.skins.BuiltinSkins
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import com.programmersbox.scrcpyviewer.ui.theme.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import com.programmersbox.scrcpyviewer.ui.theme.styledSegmentShape
import com.programmersbox.scrcpyviewer.ui.theme.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import com.programmersbox.scrcpyviewer.ui.theme.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlin.math.roundToInt
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.LookaheadScope
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.Os
import com.programmersbox.scrcpyviewer.state.appTheme
import com.programmersbox.scrcpyviewer.ui.theme.LocalStyleTokens
import com.programmersbox.scrcpyviewer.ui.theme.LocalThemeRevealOrigin
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.Switch
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.theme.skinFillOr
import com.programmersbox.scrcpyviewer.ui.theme.styleBackdrop
import com.programmersbox.scrcpyviewer.ui.theme.stylePane
import com.programmersbox.scrcpyviewer.ui.theme.styleRaised
import com.programmersbox.scrcpyviewer.ui.theme.styleSunken
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring

/**
 * One tile per [ThemeStyle], each a small pane drawn in that style with the current palette, then the chosen
 * style's own options: Retro's colors, and Glass's desktop blur on macOS.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StyleControl(b: SettingsBindings) {
    val theme = b.state.settings.appTheme
    val origin = LocalThemeRevealOrigin.current
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // Tiles glide to their new row when they wrap.
        LookaheadScope {
            FlowRow(
                Modifier.selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ThemeStyle.entries.forEach { style ->
                    val source = rememberRevealSource()
                    StyleTile(
                        style = style,
                        selected = theme.style == style,
                        onClick = {
                            source.mark(origin)
                            b.actions.onStyle(style)
                        },
                        preview = { ScrcpyViewerTheme(previewTheme(theme, style, b.state.settings.customSkin)) { StylePreview() } },
                        modifier = Modifier.glideOnWrap(this@LookaheadScope).then(source.modifier),
                    )
                }
            }
        }
        AnimatedVisibility(theme.style == ThemeStyle.Custom, enter = expandVertically(layoutSpring()) + fadeIn(), exit = shrinkVertically(layoutSpring()) + fadeOut()) {
            SkinSection(b)
        }
        AnimatedVisibility(theme.style != ThemeStyle.Custom, enter = expandVertically(layoutSpring()) + fadeIn(), exit = shrinkVertically(layoutSpring()) + fadeOut()) {
            SaveLookRow(theme.style, b.actions.onSaveLook)
        }
        AnimatedVisibility(theme.style == ThemeStyle.Retro, enter = expandVertically(layoutSpring()) + fadeIn(), exit = shrinkVertically(layoutSpring()) + fadeOut()) {
            // The segments go under the label when the label would get less than 160 dp.
            AdaptiveRow(
                text = { Text("Retro colors", style = MaterialTheme.typography.bodyMedium) },
                packInline = true,
                control = {
                    SingleChoiceSegmentedButtonRow {
                        listOf(false to "Classic", true to "My palette").forEachIndexed { i, (value, label) ->
                            val source = rememberRevealSource()
                            SegmentedButton(
                                selected = theme.retroPalette == value,
                                onClick = {
                                    source.mark(origin)
                                    b.actions.onRetroPalette(value)
                                },
                                shape = styledSegmentShape(i, 2),
                                modifier = source.modifier,
                            ) { Text(label, maxLines = 1) }
                        }
                    }
                },
            )
        }
        AnimatedVisibility(theme.style == ThemeStyle.Glass, enter = expandVertically(layoutSpring()) + fadeIn(), exit = shrinkVertically(layoutSpring()) + fadeOut()) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                GlassOpacitySlider(theme.glassOpacity, b.actions.onGlassOpacity)
                if (Os.isMac) {
                    AdaptiveRow(
                        text = {
                            Column {
                                Text("Blur the desktop behind windows", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "Off shows a color wallpaper drawn from your palette instead.",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        control = { Switch(checked = theme.desktopBlur, onCheckedChange = null) },
                        modifier = Modifier.fillMaxWidth().toggleable(theme.desktopBlur, role = Role.Switch, onValueChange = b.actions.onDesktopBlur),
                        gap = 0.dp,
                    )
                }
            }
        }
    }
}

/** Writes the current built-in look as a skin you can edit; the theme reveal grows from the button. */
@Composable
private fun SaveLookRow(style: ThemeStyle, onSave: (beforeChange: () -> Unit) -> Unit) {
    val origin = LocalThemeRevealOrigin.current
    val source = rememberRevealSource()
    AdaptiveRow(
        text = {
            Column {
                Text(
                    "Writes a skin file you can edit.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // Glass only: its blur can't be held by a skin. The sentence grows in and out instead of snapping.
                AnimatedVisibility(
                    style == ThemeStyle.Glass,
                    enter = expandVertically(layoutSpring()) + fadeIn(),
                    exit = shrinkVertically(layoutSpring()) + fadeOut(),
                ) {
                    Text(
                        "Glass blur isn't saved.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        control = {
            Button(
                // The reveal grows from the button only once the save has worked.
                onClick = { onSave { source.mark(origin) } },
                modifier = source.modifier,
            ) { Text("Save this look as a skin…", maxLines = 1, overflow = TextOverflow.Ellipsis) }
        },
    )
}

@Composable
private fun StyleTile(
    style: ThemeStyle,
    selected: Boolean,
    onClick: () -> Unit,
    preview: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier
            .width(124.dp)
            .clip(shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val border = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant
        Box(
            Modifier.fillMaxWidth().height(80.dp).clip(RoundedCornerShape(8.dp))
                .border(if (selected) 2.dp else 1.dp, border, RoundedCornerShape(8.dp)),
        ) { preview() }
        Text(
            style.label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

/**
 * [theme] in [style] for its tile. Custom shows the picked skin, or the first sample before one is picked; without the
 * app's skins (scene tests with no Koin) it shows Material.
 */
@Composable
private fun previewTheme(theme: AppTheme, style: ThemeStyle, customSkin: String?): AppTheme {
    if (style != ThemeStyle.Custom) return theme.copy(style = style, skin = null)
    val skins = remember { KoinPlatform.getKoinOrNull()?.getOrNull<SkinRepository>() } ?: return theme.copy(style = style)
    val entries by skins.entries.collectAsState()
    return remember(theme, customSkin, entries) {
        theme.copy(style = ThemeStyle.Custom).withSkin(skins, customSkin ?: BuiltinSkins.first.value)
    }
}

/** A card with a pressed-in field and a raised button, drawn with the enclosing theme's style. */
@Composable
private fun StylePreview() {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalStyleTokens.current
    val retro = tokens.style == ThemeStyle.Retro
    val card = MaterialTheme.shapes.medium
    val small = MaterialTheme.shapes.small
    Box(
        Modifier.fillMaxSize().styleBackdrop().background(if (retro) scheme.surface else scheme.surface),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(10.dp).fillMaxSize()
                .stylePane(card)
                .clip(card).background(skinFillOr(SkinSlot.Panel, scheme.surfaceContainerLow))
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (retro) {
                Box(
                    Modifier.fillMaxWidth().height(8.dp)
                        .background(Brush.horizontalGradient(listOf(tokens.titleStart, tokens.titleEnd))),
                )
            }
            Box(
                Modifier.fillMaxWidth().height(12.dp).styleSunken(small)
                    .clip(small).background(if (retro) scheme.surfaceContainerLowest else scheme.surfaceContainerHighest),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val pill = if (retro) RectangleShape else RoundedCornerShape(50)
                Box(
                    Modifier.width(40.dp).height(14.dp).styleRaised(pill)
                        .clip(pill)
                        .background(
                            when (tokens.style) {
                                ThemeStyle.Material, ThemeStyle.Glass, ThemeStyle.Custom -> scheme.primary
                                ThemeStyle.Soft, ThemeStyle.Retro -> scheme.surface
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (tokens.style == ThemeStyle.Soft || retro) {
                        Box(Modifier.size(width = 18.dp, height = 3.dp).background(if (retro) scheme.onSurface else scheme.primary))
                    }
                }
            }
        }
    }
}

/** Glass pane opacity, 0..100%. Saved when the slider is released, like the Custom palette sliders. */
@Composable
private fun GlassOpacitySlider(value: Float, onCommit: (Float) -> Unit) {
    var draft by remember(value) { mutableFloatStateOf(value) }
    Column {
        AdaptiveRow(
            text = {
                Column {
                    Text("Pane opacity", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Lower shows more of what's behind the window.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            control = {
                Text(
                    "${(draft * 100).roundToInt()}%",
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                )
            },
            gap = 0.dp,
        )
        Slider(
            value = draft,
            onValueChange = { draft = it },
            onValueChangeFinished = { onCommit(draft) },
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Glass pane opacity" },
        )
    }
}
