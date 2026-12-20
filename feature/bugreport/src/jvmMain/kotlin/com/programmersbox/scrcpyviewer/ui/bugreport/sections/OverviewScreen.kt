package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.BatteryStd
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.ReportSection
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashEvent
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashType
import com.programmersbox.scrcpyviewer.bugreport.sections.Overview
import com.programmersbox.scrcpyviewer.bugreport.sections.patchAgeLabel
import com.programmersbox.scrcpyviewer.bugreport.sections.patchAgeMonths
import com.programmersbox.scrcpyviewer.ui.common.LayoutFlips
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.glideOnFlip
import com.programmersbox.scrcpyviewer.ui.theme.CircularProgressIndicator
import com.programmersbox.scrcpyviewer.ui.theme.LinearProgressIndicator
import com.programmersbox.scrcpyviewer.ui.theme.goodColor
import com.programmersbox.scrcpyviewer.ui.theme.isDarkScheme
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The Overview facts grid's test tag. */
const val OverviewFactsTag = "overviewFacts"

/** The test tag of the Overview fact card titled [title]. */
fun overviewCardTag(title: String) = "overviewCard:$title"

/** Shown for a fact or count the report doesn't have. */
const val NotInReport = "Not in this report"

/** The report file itself: when it was [takenAt], its zip's [fileName] and [sizeBytes] (null when unknown). */
data class ReportInfo(val takenAt: LocalDateTime?, val fileName: String, val sizeBytes: Long?)

/**
 * One "What we found" card: [count] (null when unknown) of [label]. A crash card has its [type] and opens Crashes
 * filtered to it; the others jump to [section].
 */
private data class FoundCard(
    val count: Int?,
    val label: String,
    val type: CrashType?,
    val section: ReportSection,
    val loading: Boolean = false,
)

/**
 * The report's Overview: the device's facts as four cards (Device, Software, Battery, This report), then "What we
 * found" cards (app crashes, app not responding, native crashes, apps closed for memory). A crash card opens Crashes
 * filtered to its type through [onCrashes]; the memory card jumps through [onGo]. [memoryKills] is null while
 * [memoryLoading] or when the report has no memory data. Both grids reflow by width; a change of column count glides.
 * Under the cards, a "[missing] parts missing" pill opens Report health through [onOpenHealth]; it is hidden at 0.
 */
@Composable
fun OverviewScreen(
    overview: Overview,
    info: ReportInfo,
    crashes: List<CrashEvent>,
    memoryKills: Int?,
    memoryLoading: Boolean,
    missing: Int,
    onGo: (ReportSection) -> Unit,
    onCrashes: (CrashType) -> Unit,
    onOpenHealth: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduce = LocalReduceMotion.current
    val appCrashes = crashes.count { it.type == CrashType.Crash }
    val natives = crashes.count { it.type == CrashType.Native }
    val cards = listOf(
        FoundCard(appCrashes, if (appCrashes == 1) "App crash" else "App crashes", CrashType.Crash, ReportSection.Crashes),
        FoundCard(crashes.count { it.type == CrashType.Anr }, "App not responding", CrashType.Anr, ReportSection.Crashes),
        FoundCard(natives, if (natives == 1) "Native crash" else "Native crashes", CrashType.Native, ReportSection.Crashes),
        FoundCard(memoryKills, "Apps closed for memory", null, ReportSection.Memory, loading = memoryLoading),
    )
    val flips = remember { LayoutFlips() }
    Box(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        LookaheadScope {
            // One shape for both grids, so the heading between them glides with them when the columns change.
            val glide = Modifier.glideOnFlip(this, flips, enabled = !reduce)
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(overview.deviceName, style = MaterialTheme.typography.headlineSmall)
                ReflowGrid(FactCardCount, flips, ::factColumns, ::overviewShape, Modifier.testTag(OverviewFactsTag).fillMaxWidth()) { i, m ->
                    when (i) {
                        0 -> DeviceCard(overview, m)
                        1 -> SoftwareCard(overview, info, m)
                        2 -> BatteryCard(overview, m)
                        else -> ReportCard(overview, info, m)
                    }
                }
                Text(
                    "What we found", glide.padding(top = 8.dp),
                    style = MaterialTheme.typography.titleMedium,
                )
                ReflowGrid(cards.size, flips, ::cardColumns, ::overviewShape, Modifier.fillMaxWidth()) { i, m ->
                    Card(cards[i], onGo, onCrashes, m)
                }
                MissingPartsPill(missing, onOpenHealth, glide)
            }
        }
    }
}

private const val FactCardCount = 4
private const val FactsOneColumnDp = 460
private const val CardMinDp = 150

// The fact cards sit two by two, one above the other when the content is under 460 dp.
private fun factColumns(width: Int, density: Float) = if (width < FactsOneColumnDp * density) 1 else 2

// Two columns at the narrowest, so the cards stay in a 360 dp window without scrolling.
private fun cardColumns(width: Int, density: Float) = (width / (CardMinDp * density)).toInt().coerceIn(2, 4)
private fun overviewShape(width: Int, density: Float): Any = factColumns(width, density) to cardColumns(width, density)

private val TakenFormat = DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.US)

@Composable
private fun DeviceCard(o: Overview, modifier: Modifier) = FactCard("Device", Icons.Outlined.PhoneAndroid, o.model, modifier) {
    FactRow("Uptime", o.uptime)
    FactRow("SDK", o.sdk?.toString())
    FactRow("Chip", o.chip)
    FactRow("Display", o.display)
    FactRow("Carrier", o.carrier)
}

@Composable
private fun SoftwareCard(o: Overview, info: ReportInfo, modifier: Modifier) =
    FactCard("Software", Icons.Outlined.Android, o.software, modifier) {
        FactRow("Build", o.build, monospace = true)
        FactRow("Security patch", o.securityPatch) {
            patchAgeMonths(o.securityPatch, info.takenAt)?.let { AgeChip(it) }
        }
        FactRow("Fingerprint", o.fingerprint, monospace = true, stacked = true)
        FactRow("Kernel", o.kernel, monospace = true)
        FactRow("Baseband", o.baseband, monospace = true)
        FactRow("Bootloader", o.bootloader, monospace = true)
        FactRow("Verified boot", o.verifiedBoot)
    }

@Composable
private fun BatteryCard(o: Overview, modifier: Modifier) =
    FactCard("Battery", Icons.Outlined.BatteryStd, o.batteryLevel?.let { "$it%" }, modifier) {
        o.batteryLevel?.let { level ->
            LinearProgressIndicator(
                progress = { (level / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                drawStopIndicator = {},
            )
        }
        FactRow("Temperature", o.batteryTempC?.let { "%.1f °C".format(Locale.US, it) })
    }

@Composable
private fun ReportCard(o: Overview, info: ReportInfo, modifier: Modifier) =
    FactCard("This report", Icons.Outlined.Description, info.takenAt?.let(TakenFormat::format), modifier) {
        FactRow("File", info.fileName)
        FactRow("Size", info.sizeBytes?.let(::formatBytes))
        FactRow("Last boot reason", o.bootReason)
    }

private val FactCardShape = RoundedCornerShape(16.dp)
private val IconSquareShape = RoundedCornerShape(10.dp)

/** A fact card: a tonal [icon] square and [title], the [big] value (or [NotInReport]), then its [rows]. */
@Composable
private fun FactCard(
    title: String,
    icon: ImageVector,
    big: String?,
    modifier: Modifier,
    rows: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.testTag(overviewCardTag(title)),
        shape = FactCardShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = IconSquareShape,
                    modifier = Modifier.size(32.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) { Icon(icon, contentDescription = null, Modifier.size(18.dp)) }
                }
                Text(title, Modifier.padding(start = 10.dp), style = MaterialTheme.typography.titleSmall)
            }
            Text(
                big ?: NotInReport,
                style = if (big == null) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.headlineSmall,
                fontWeight = if (big == null) null else FontWeight.SemiBold,
                color = if (big == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            rows()
        }
    }
}

/**
 * A [label] and its [value] (or [NotInReport]) at the row's end, followed by an optional [trailing] chip. A [stacked]
 * row puts a long value (the fingerprint) under its label, at the start, wrapping over the card's full width.
 */
@Composable
private fun FactRow(
    label: String,
    value: String?,
    monospace: Boolean = false,
    stacked: Boolean = false,
    trailing: @Composable () -> Unit = {},
) {
    if (stacked) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                value ?: NotInReport,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = if (monospace && value != null) FontFamily.Monospace else null,
                color = if (value == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
        }
        return
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label, Modifier.padding(end = 12.dp),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            value ?: NotInReport,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = if (monospace && value != null) FontFamily.Monospace else null,
            textAlign = TextAlign.End,
            color = if (value == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        )
        trailing()
    }
}

// The fresh chip's container; its text is the shared goodColor.
private val FreshContainerLight = Color(0xFFC8F0BF)
private val FreshContainerDark = Color(0xFF1F4D1B)

/** The security patch's age: green under 6 months, amber (ANR colors) from 6. */
@Composable
private fun AgeChip(months: Int) {
    val (content, container) = if (months < 6) {
        val scheme = MaterialTheme.colorScheme
        goodColor(scheme) to if (isDarkScheme(scheme)) FreshContainerDark else FreshContainerLight
    } else {
        crashTypeColors(CrashType.Anr).let { it.onContainer to it.container }
    }
    Surface(color = container, contentColor = content, shape = CircleShape, modifier = Modifier.padding(start = 8.dp)) {
        Text(
            patchAgeLabel(months), Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, maxLines = 1,
        )
    }
}

private val CardShape = RoundedCornerShape(12.dp)

@Composable
private fun Card(card: FoundCard, onGo: (ReportSection) -> Unit, onCrashes: (CrashType) -> Unit, modifier: Modifier) {
    val found = (card.count ?: 0) > 0 && !card.loading
    val tint = card.type?.let { crashTypeColors(it) }
    val scheme = MaterialTheme.colorScheme
    val container by animateColorAsState(
        when {
            !found -> scheme.surfaceContainer
            tint != null -> tint.container
            else -> scheme.secondaryContainer
        },
        tween(150), label = "foundContainer",
    )
    val content by animateColorAsState(
        when {
            !found -> scheme.onSurface
            tint != null -> tint.onContainer
            else -> scheme.onSecondaryContainer
        },
        tween(150), label = "foundContent",
    )
    Surface(
        onClick = { if (card.type != null) onCrashes(card.type) else onGo(card.section) },
        modifier = modifier,
        shape = CardShape,
        color = container,
        contentColor = content,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // The spinner fades into the count once the section's parser has it.
                Crossfade(card.loading to card.count, Modifier.weight(1f).height(32.dp), animationSpec = tween(150), label = "foundCount") { (loading, count) ->
                    Box(Modifier.height(32.dp), contentAlignment = Alignment.CenterStart) {
                        when {
                            loading -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            count != null -> Text(
                                count.toString(),
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            else -> Text("—", style = MaterialTheme.typography.headlineSmall, color = scheme.onSurfaceVariant)
                        }
                    }
                }
                Icon(card.type?.icon ?: Icons.Outlined.DeleteSweep, contentDescription = null, Modifier.size(20.dp))
            }
            Text(card.label, style = MaterialTheme.typography.bodyMedium)
            if (!card.loading && card.count == null) {
                Text(NotInReport, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
            }
        }
    }
}
