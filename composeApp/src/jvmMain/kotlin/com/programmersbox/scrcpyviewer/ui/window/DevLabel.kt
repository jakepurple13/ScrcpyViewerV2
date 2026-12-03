package com.programmersbox.scrcpyviewer.ui.window

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.ui.common.LabelTooltip
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring

/**
 * What this development run tests. Gradle's run tasks pass it as `-Dscrcpyviewer.devLabel`: `-PdevLabel="…"`, else
 * the git branch (see composeApp/build.gradle.kts). Packaged builds never get the property, so it is null there and no
 * window shows the dev chip.
 */
object DevLabel {
    val text: String? = System.getProperty("scrcpyviewer.devLabel")?.trim()

    /** [title] with the label appended in dev runs, so the dock, window menu and app switcher tell the two apart. */
    fun windowTitle(title: String, label: String? = text): String = when {
        label == null -> title
        label.isEmpty() -> "$title [dev]"
        else -> "$title [dev: $label]"
    }
}

/** The most of the title-bar slot the chip takes; the slot's own content keeps the rest. */
internal const val DEV_CHIP_MAX_FRACTION = 0.4f

/**
 * [content] (a window's title-bar slot) with the [DevChip] after it in development runs, and [content] alone otherwise.
 * The chip is measured first, at most [DEV_CHIP_MAX_FRACTION] of the width, and [content] gets the rest: most title
 * bars fill their slot (the mirror strip, logcat, network), which in a plain Row would leave the chip no room.
 */
@Composable
internal fun WithDevChip(label: String? = DevLabel.text, content: @Composable () -> Unit) {
    if (label == null) {
        content()
        return
    }
    Layout(
        contents = listOf(content, { DevChip(label) }),
    ) { (contentMeasurables, chipMeasurables), constraints ->
        val gap = 8.dp.roundToPx()
        val max = constraints.maxWidth
        val chipMax = if (max == Constraints.Infinity) Constraints.Infinity else (max * DEV_CHIP_MAX_FRACTION).toInt()
        val chip = chipMeasurables.single().measure(Constraints(maxWidth = chipMax, maxHeight = constraints.maxHeight))
        val rest = if (max == Constraints.Infinity) Constraints.Infinity else (max - chip.width - gap).coerceAtLeast(0)
        val main = contentMeasurables.map { it.measure(constraints.copy(minWidth = 0, maxWidth = rest)) }
        val mainWidth = main.maxOfOrNull { it.width } ?: 0
        val height = maxOf(chip.height, main.maxOfOrNull { it.height } ?: 0)
        layout(mainWidth + gap + chip.width, height) {
            main.forEach { it.place(0, (height - it.height) / 2) }
            chip.place(mainWidth + gap, (height - chip.height) / 2)
        }
    }
}

private val DevAmber = Color(0xFFF2B705)
private val DevInk = Color(0xFF2A2100)

/**
 * The amber "DEV" pill drawn in every window's title bar during development runs, with [label] beside it (ellipsized
 * when the bar is narrow; the tooltip has the whole text). It pops in with [layoutSpring], or appears at once under
 * reduce motion.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DevChip(label: String, modifier: Modifier = Modifier) {
    val reduceMotion = LocalReduceMotion.current
    val scale = remember { Animatable(if (reduceMotion) 1f else 0.4f) }
    LaunchedEffect(Unit) { if (!reduceMotion) scale.animateTo(1f, layoutSpring()) }
    TooltipArea(tooltip = { LabelTooltip(if (label.isEmpty()) "Development build" else "Development build: $label") }, modifier = modifier) {
        Row(
            Modifier
                .graphicsLayer {
                    val s = scale.value.coerceAtLeast(0f)
                    scaleX = s
                    scaleY = s
                    alpha = s.coerceAtMost(1f)
                    transformOrigin = TransformOrigin(0f, 0.5f)
                }
                .clip(RoundedCornerShape(50))
                .background(DevAmber)
                .padding(start = 3.dp, end = if (label.isEmpty()) 3.dp else 10.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "DEV",
                Modifier.clip(RoundedCornerShape(50)).background(DevInk).padding(horizontal = 7.dp, vertical = 1.dp),
                color = DevAmber,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            if (label.isNotEmpty()) {
                Text(
                    label,
                    Modifier.padding(start = 6.dp),
                    color = DevInk,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
