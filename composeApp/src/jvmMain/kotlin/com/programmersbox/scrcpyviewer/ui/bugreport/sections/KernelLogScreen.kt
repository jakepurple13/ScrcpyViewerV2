package com.programmersbox.scrcpyviewer.ui.bugreport.sections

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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

/** The kernel priority a dmesg line starts with (`<3>`), or null. */
private fun kernelPriority(line: String): Int? =
    if (line.length >= 3 && line[0] == '<' && line[2] == '>') line[1].digitToIntOrNull() else null

private val LogShape = RoundedCornerShape(12.dp)

/**
 * The report's kernel log (`dmesg`) in the logcat line style: monospaced, one row per line, errors and warnings
 * colored by priority (errors red, warnings amber), matches of the window's [search] highlighted. [lines] null: "Not in this report". The list is lazy, so a
 * log of several MB scrolls without composing every line.
 */
@Composable
fun KernelLogScreen(lines: List<String>?, search: String, modifier: Modifier = Modifier) {
    if (lines == null) return NotInReportScreen("Kernel log", modifier)
    val colors = MaterialTheme.colorScheme
    val match = matchBackground()
    val warn = warnColor()
    val wrap = LocalLogcatWrap.current
    val motion = !LocalReduceMotion.current
    val style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, lineHeight = 18.sp)
    Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle("Kernel log", String.format(Locale.US, "%,d lines of dmesg", lines.size), Modifier.weight(1f))
            StatusIcon(Icons.AutoMirrored.Filled.WrapText, "Soft wrap", wrap.wrap, motion) { wrap.toggle() }
        }
        if (lines.isEmpty()) {
            EmptyLine("The kernel log is empty")
            return@Column
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            // One scroll state for the whole list: without wrap every row slides sideways together.
            val sideways = rememberScrollState()
            val dragging = resizing(maxWidth)
            val glide = motion && !dragging
            LazyColumn(
                Modifier.fillMaxSize().clip(LogShape)
                    .border(1.dp, colors.outlineVariant, LogShape)
                    .background(colors.surfaceContainerLowest)
                    .then(if (wrap.wrap) Modifier else Modifier.horizontalScroll(sideways)),
                contentPadding = PaddingValues(vertical = 6.dp),
            ) {
                items(lines.size) { i ->
                    val line = lines[i]
                    val color = when (kernelPriority(line)) {
                        0, 1, 2, 3 -> colors.error
                        4 -> warn
                        else -> colors.onSurface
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
}
