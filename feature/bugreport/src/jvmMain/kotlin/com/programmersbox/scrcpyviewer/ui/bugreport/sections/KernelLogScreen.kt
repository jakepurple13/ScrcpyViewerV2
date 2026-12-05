package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.WrapText
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.testTag
import com.programmersbox.scrcpyviewer.bugreport.sections.KernelLevel
import com.programmersbox.scrcpyviewer.bugreport.sections.KernelLog
import com.programmersbox.scrcpyviewer.bugreport.sections.kernelLevel
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveSegmentedButtons
import com.programmersbox.scrcpyviewer.ui.common.ControlSize
import com.programmersbox.scrcpyviewer.ui.common.SegmentOption
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.resizing
import com.programmersbox.scrcpyviewer.ui.common.wrapGlide
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LocalLogcatWrap
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.StatusIcon
import com.programmersbox.scrcpyviewer.ui.theme.warnColor
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

/** Which boot's kernel log Kernel log shows. */
enum class KernelBoot { This, Previous }

/** The This boot / Previous boot control's test tag. */
const val KernelBootTag = "kernelBoot"

/** The boot control's options; while searching each label ends with its boot's matching line count. */
internal fun bootOptions(thisMatches: Int?, previousMatches: Int?) = listOf(
    SegmentOption(KernelBoot.This, "This boot" + (thisMatches?.let { " · $it" } ?: ""), Icons.Outlined.PowerSettingsNew),
    SegmentOption(KernelBoot.Previous, "Previous boot" + (previousMatches?.let { " · $it" } ?: ""), Icons.Outlined.History),
)

/** How many of [lines] contain [search] (case-insensitive), as the highlight matches; null with no search. */
internal fun matchingLines(lines: List<String>?, search: String): Int? =
    if (search.isEmpty()) null else lines.orEmpty().count { it.contains(search, ignoreCase = true) }

private val LogShape = RoundedCornerShape(12.dp)

/**
 * The report's kernel log in the logcat line style: monospaced, one row per line, errors and warnings colored (errors
 * red, warnings amber), matches of the window's [search] highlighted. This boot's lines (`dmesg`) are colored by their
 * `<N>` priority; the previous boot's (`LAST KMSG`), which mostly have none, by level words ([kernelLevel]). A report
 * with both shows a This boot / Previous boot control (while searching, each with its count of matching lines); with
 * one, just that one. The two cross-fade (they snap under reduced motion) and each keeps its own scroll position. [log] null: "Not in this report". The list is lazy, so a log of several MB scrolls without
 * composing every line.
 */
@Composable
fun KernelLogScreen(log: KernelLog?, search: String, modifier: Modifier = Modifier) {
    if (log == null) return NotInReportScreen("Kernel log", modifier)
    var boot by remember(log) { mutableStateOf(if (log.thisBoot != null) KernelBoot.This else KernelBoot.Previous) }
    val wrap = LocalLogcatWrap.current
    val motion = !LocalReduceMotion.current
    val shown = (if (boot == KernelBoot.This) log.thisBoot else log.previousBoot).orEmpty()
    // One scroll position per boot: switching back lands where that boot was left.
    val thisState = remember(log) { LazyListState() }
    val previousState = remember(log) { LazyListState() }
    val options = remember(log, search) {
        bootOptions(matchingLines(log.thisBoot, search), matchingLines(log.previousBoot, search))
    }
    Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val sub = if (boot == KernelBoot.This) "%,d lines of dmesg" else "%,d lines from the boot before this one"
            SectionTitle("Kernel log", String.format(Locale.US, sub, shown.size), Modifier.weight(1f))
            StatusIcon(Icons.AutoMirrored.Filled.WrapText, "Soft wrap", wrap.wrap, motion) { wrap.toggle() }
        }
        if (log.thisBoot != null && log.previousBoot != null) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // The counts make the labels longer.
                val size = when {
                    maxWidth >= (if (search.isEmpty()) 280.dp else 340.dp) -> ControlSize.Full
                    maxWidth >= 140.dp -> ControlSize.Icons
                    else -> ControlSize.Menu
                }
                AdaptiveSegmentedButtons(options, boot, { boot = it }, size, Modifier.testTag(KernelBootTag))
            }
        }
        Crossfade(boot, Modifier.fillMaxWidth().weight(1f), animationSpec = if (motion) tween(150) else snap(), label = "boot") { b ->
            val lines = (if (b == KernelBoot.This) log.thisBoot else log.previousBoot).orEmpty()
            if (lines.isEmpty()) {
                EmptyLine(if (b == KernelBoot.This) "The kernel log is empty" else "The previous boot's log is empty")
            } else {
                LogLines(lines, words = b == KernelBoot.Previous, search, if (b == KernelBoot.This) thisState else previousState)
            }
        }
    }
}

/** [lines] in the bordered, lazily composed log box; [words]: color lines without a priority by level words. */
@Composable
private fun LogLines(lines: List<String>, words: Boolean, search: String, state: LazyListState) {
    val colors = MaterialTheme.colorScheme
    val match = matchBackground()
    val warn = warnColor()
    val wrap = LocalLogcatWrap.current
    val motion = !LocalReduceMotion.current
    val style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, lineHeight = 18.sp)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // One scroll state for the whole list: without wrap every row slides sideways together.
        val sideways = rememberScrollState()
        val dragging = resizing(maxWidth)
        val glide = motion && !dragging
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxSize().clip(LogShape)
                .border(1.dp, colors.outlineVariant, LogShape)
                .background(colors.surfaceContainerLowest)
                .then(if (wrap.wrap) Modifier else Modifier.horizontalScroll(sideways)),
            contentPadding = PaddingValues(vertical = 6.dp),
        ) {
            items(lines.size) { i ->
                val line = lines[i]
                val color = when (kernelLevel(line, words)) {
                    KernelLevel.Error -> colors.error
                    KernelLevel.Warn -> warn
                    KernelLevel.Plain -> colors.onSurface
                }
                Box(Modifier.wrapGlide(wrap.wrap, glide)) {
                    Text(
                        highlighted(line, search, match),
                        (if (wrap.wrap) Modifier.fillMaxWidth() else Modifier).padding(horizontal = 10.dp, vertical = 1.dp),
                        style = style,
                        color = color,
                        softWrap = wrap.wrap,
                    )
                }
            }
        }
    }
}
