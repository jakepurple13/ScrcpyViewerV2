package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.ReportSection
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashEvent
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashType
import com.programmersbox.scrcpyviewer.bugreport.sections.Overview
import com.programmersbox.scrcpyviewer.ui.common.LayoutFlips
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.glideOnFlip
import java.util.Locale

/** The Overview facts grid's test tag. */
const val OverviewFactsTag = "overviewFacts"

/** Shown for a fact or count the report doesn't have. */
const val NotInReport = "Not in this report"

/** One "What we found" card: [count] (null when unknown) of [label], jumping to [section]. */
private data class FoundCard(val count: Int?, val label: String, val section: ReportSection, val loading: Boolean = false)

/**
 * The report's Overview: the device's facts, then "What we found" cards (app crashes, app not responding, native
 * crashes, apps closed for memory), each jumping to its section through [onGo]. [memoryKills] is null while
 * [memoryLoading] or when the report has no memory data. Both grids reflow by width; a change of column count glides.
 */
@Composable
fun OverviewScreen(
    overview: Overview,
    crashes: List<CrashEvent>,
    memoryKills: Int?,
    memoryLoading: Boolean,
    onGo: (ReportSection) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduce = LocalReduceMotion.current
    val facts = remember(overview) { overviewFacts(overview) }
    val appCrashes = crashes.count { it.type == CrashType.Crash }
    val natives = crashes.count { it.type == CrashType.Native }
    val cards = listOf(
        FoundCard(appCrashes, if (appCrashes == 1) "App crash" else "App crashes", ReportSection.Crashes),
        FoundCard(crashes.count { it.type == CrashType.Anr }, "App not responding", ReportSection.Crashes),
        FoundCard(natives, if (natives == 1) "Native crash" else "Native crashes", ReportSection.Crashes),
        FoundCard(memoryKills, "Apps closed for memory", ReportSection.Memory, loading = memoryLoading),
    )
    val flips = remember { LayoutFlips() }
    Box(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        LookaheadScope {
            // One shape for both grids, so the heading between them glides with them when the columns change.
            val glide = Modifier.glideOnFlip(this, flips, enabled = !reduce)
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(overview.deviceName, style = MaterialTheme.typography.headlineSmall)
                ReflowGrid(facts.size, flips, ::factColumns, ::overviewShape, Modifier.testTag(OverviewFactsTag).fillMaxWidth()) { i, m ->
                    Fact(facts[i].first, facts[i].second, m)
                }
                Text(
                    "What we found", glide.padding(top = 8.dp),
                    style = MaterialTheme.typography.titleMedium,
                )
                ReflowGrid(cards.size, flips, ::cardColumns, ::overviewShape, Modifier.fillMaxWidth()) { i, m ->
                    Card(cards[i], onGo, m)
                }
            }
        }
    }
}

/** Label and value pairs for the facts grid; a missing value is null. */
private fun overviewFacts(o: Overview): List<Pair<String, String?>> = listOf(
    "Model" to o.model,
    "Software" to o.software,
    "Build" to o.build,
    "Security patch" to o.securityPatch,
    "Uptime" to o.uptime,
    "Battery" to o.batteryLevel?.let { level ->
        "$level%" + (o.batteryTempC?.let { " · " + "%.1f °C".format(Locale.US, it) } ?: "")
    },
)

private const val FactMinDp = 200
private const val CardMinDp = 150

// Two columns at the narrowest, so the cards stay in a 360 dp window without scrolling.
private fun factColumns(width: Int, density: Float) = (width / (FactMinDp * density)).toInt().coerceIn(2, 3)
private fun cardColumns(width: Int, density: Float) = (width / (CardMinDp * density)).toInt().coerceIn(2, 4)
private fun overviewShape(width: Int, density: Float): Any = factColumns(width, density) to cardColumns(width, density)

@Composable
private fun Fact(label: String, value: String?, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value ?: NotInReport,
            style = MaterialTheme.typography.bodyLarge,
            color = if (value == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        )
    }
}

private val CardShape = RoundedCornerShape(12.dp)

@Composable
private fun Card(card: FoundCard, onGo: (ReportSection) -> Unit, modifier: Modifier) {
    Surface(
        onClick = { onGo(card.section) },
        modifier = modifier,
        shape = CardShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // The spinner fades into the count once the section's parser has it.
            Crossfade(card.loading to card.count, Modifier.height(32.dp), animationSpec = tween(150), label = "foundCount") { (loading, count) ->
                Box(Modifier.height(32.dp), contentAlignment = Alignment.CenterStart) {
                    when {
                        loading -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        count != null -> Text(
                            count.toString(),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (count > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                        )
                        else -> Text("—", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Text(card.label, style = MaterialTheme.typography.bodyMedium)
            if (!card.loading && card.count == null) {
                Text(NotInReport, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
