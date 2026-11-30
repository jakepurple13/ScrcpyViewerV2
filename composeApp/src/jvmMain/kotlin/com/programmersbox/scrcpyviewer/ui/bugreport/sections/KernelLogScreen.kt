package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.graphics.Color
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
 * tinted, matches of the window's [search] highlighted. [lines] null: "Not in this report". The list is lazy, so a
 * log of several MB scrolls without composing every line.
 */
@Composable
fun KernelLogScreen(lines: List<String>?, search: String, modifier: Modifier = Modifier) {
    if (lines == null) return NotInReportScreen("Kernel log", modifier)
    val colors = MaterialTheme.colorScheme
    val match = matchBackground()
    val style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, lineHeight = 18.sp)
    Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle("Kernel log", String.format(Locale.US, "%,d lines of dmesg", lines.size))
        if (lines.isEmpty()) {
            EmptyLine("The kernel log is empty")
            return@Column
        }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f).clip(LogShape)
                .border(1.dp, colors.outlineVariant, LogShape)
                .background(colors.surfaceContainerLowest),
            contentPadding = PaddingValues(vertical = 6.dp),
        ) {
            items(lines.size) { i ->
                val line = lines[i]
                val tint = when (kernelPriority(line)) {
                    0, 1, 2, 3 -> colors.errorContainer.copy(alpha = 0.4f)
                    4 -> colors.tertiaryContainer.copy(alpha = 0.35f)
                    else -> Color.Transparent
                }
                Text(
                    highlighted(line, search, match),
                    Modifier.fillMaxWidth().background(tint).padding(horizontal = 10.dp, vertical = 1.dp),
                    style = style,
                    color = colors.onSurface,
                )
            }
        }
    }
}
