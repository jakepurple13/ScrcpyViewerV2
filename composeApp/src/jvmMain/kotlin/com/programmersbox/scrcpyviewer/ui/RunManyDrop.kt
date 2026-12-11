package com.programmersbox.scrcpyviewer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.ui.bugreport.OtherFilesDrop
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.devices.LinkedDevice
import com.programmersbox.scrcpyviewer.ui.devices.deviceTitle
import com.programmersbox.scrcpyviewer.ui.mirror.marchingDashBorder
import com.programmersbox.scrcpyviewer.ui.mirror.rememberBob
import com.programmersbox.scrcpyviewer.ui.navigation.RunMode
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

/** Where a file dropped on Devices or Run on many goes: the phones ticked in Devices, or every connected one. */
enum class DropZone { Selected, All }

/**
 * What the drop overlay shows: [file] (the first one dragged), Install or Push ([mode]), how many phones are ticked in
 * Devices ([selected]) and ready ([ready]), the names of the connected phones that aren't ready ([skipped]), and the
 * zone under the pointer ([hover]).
 */
data class RunManyDropHint(
    val file: Path,
    val mode: RunMode,
    val selected: Int,
    val ready: Int,
    val skipped: List<String>,
    val hover: DropZone?,
)

/** Install for an `.apk` or a folder of split APKs; Push for anything else. */
fun dropMode(file: Path): RunMode {
    val apk = file.extension.equals("apk", ignoreCase = true) ||
        file.isDirectory() && runCatching { file.listDirectoryEntries().any { it.extension.equals("apk", ignoreCase = true) } }.getOrDefault(false)
    return if (apk) RunMode.Install else RunMode.Push
}

/**
 * Files dropped on the main window while it shows Devices or Run on many ([active]): an overlay offers two zones, the
 * phones ticked in Devices select mode ([selected], their count) and all connected ready [phones]; a drop on one calls
 * [onDrop] with Install or Push and the first file. Nothing runs until the user presses Run. The overlay
 * ([RunManyDropOverlay]) reports where its zones are.
 */
@Stable
class RunManyDrop(
    private val active: () -> Boolean,
    private val selected: () -> Int,
    private val phones: () -> List<LinkedDevice>,
    private val onDrop: (zone: DropZone, mode: RunMode, file: Path) -> Unit,
) : OtherFilesDrop {
    /** The overlay to show; null when no file is dragged over Devices or Run on many. */
    var hint by mutableStateOf<RunManyDropHint?>(null)
        private set

    /** Each zone's bounds in the window's root coordinates, while the overlay shows; empty otherwise. */
    internal val zones = HashMap<DropZone, Rect>()

    // The mode is read once per dragged file (a folder is listed).
    private var modeOf: Pair<Path, RunMode>? = null

    override fun track(paths: List<Path>, position: Offset?): Boolean {
        val file = paths.firstOrNull()
        if (file == null || !active()) {
            hint = null
            return false
        }
        val links = phones()
        val (ready, notReady) = links.partition { it.primary.state == DeviceState.Device }
        val count = selected()
        hint = RunManyDropHint(file, mode(file), count, ready.size, notReady.map { deviceTitle(it.primary) }, position?.let { zoneAt(it, count, zones) })
        return true
    }

    override fun clear() {
        hint = null
        zones.clear()
    }

    override fun drop(paths: List<Path>, position: Offset?): Boolean {
        // The zones the user saw, if the overlay showed at all: some platforms tell the files only at the drop.
        val shown = HashMap(zones)
        clear()
        val file = paths.firstOrNull() ?: return false
        if (!active()) return false
        val count = selected()
        // No zones to aim at, or no pointer position: the ticked phones, or all of them.
        val zone = if (position == null || shown.isEmpty()) {
            if (count > 0) DropZone.Selected else DropZone.All
        } else {
            zoneAt(position, count, shown) ?: return false
        }
        onDrop(zone, mode(file), file)
        return true
    }

    private fun zoneAt(position: Offset, selectedCount: Int, bounds: Map<DropZone, Rect>): DropZone? =
        DropZone.entries.firstOrNull { zone ->
            (zone != DropZone.Selected || selectedCount > 0) && bounds[zone]?.contains(position) == true
        }

    /** The overlay laid out [zone] at [bounds]; ignored once it is hiding, so a later drop never aims at it. */
    internal fun placeZone(zone: DropZone, bounds: Rect) {
        if (hint != null) zones[zone] = bounds
    }

    private fun mode(file: Path): RunMode =
        modeOf?.takeIf { it.first == file }?.second ?: dropMode(file).also { modeOf = file to it }
}

/** The zones' titles. */
const val DROP_ON_SELECTED = "On the selected phones"
const val DROP_ON_ALL = "On all connected"

/** The line under On all connected: how many phones, and which are skipped as not ready. */
fun allConnectedLine(ready: Int, skipped: List<String>): String {
    val count = if (ready == 1) "1 phone" else "$ready phones"
    return if (skipped.isEmpty()) count else "$count · skips ${skipped.joinToString()} (not ready)"
}

/** The line under On the selected phones. */
fun selectedLine(selected: Int): String = when (selected) {
    0 -> "None selected in Devices"
    1 -> "1 phone"
    else -> "$selected phones"
}

/**
 * The overlay while a file is dragged over Devices or Run on many: the file, "Drop to install" or "Drop to push", and
 * the two zones (side by side, or stacked in a narrow window). It scales and fades in and out; the zone under the
 * pointer grows and fills.
 */
@Composable
fun RunManyDropOverlay(drop: RunManyDrop, modifier: Modifier = Modifier) {
    val reduceMotion = LocalReduceMotion.current
    val hint = drop.hint
    val last = remember { arrayOfNulls<RunManyDropHint>(1) }
    if (hint != null) last[0] = hint
    AnimatedVisibility(
        hint != null,
        modifier = modifier,
        enter = if (reduceMotion) fadeIn(tween(120)) else fadeIn(tween(180)) + scaleIn(tween(220), initialScale = 0.96f),
        exit = if (reduceMotion) fadeOut(tween(120)) else fadeOut(tween(150)) + scaleOut(tween(150), targetScale = 0.96f),
    ) {
        val shown = last[0] ?: return@AnimatedVisibility
        val colors = MaterialTheme.colorScheme
        BoxWithConstraints(
            Modifier.fillMaxSize().background(colors.primary.copy(alpha = 0.92f)).padding(20.dp),
            contentAlignment = Alignment.Center,
        ) {
            val side = maxWidth >= 520.dp
            Column(
                Modifier.widthIn(max = 640.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                val bob = rememberBob(!reduceMotion)
                Surface(
                    Modifier.graphicsLayer { translationY = bob.value.dp.toPx() },
                    shape = styledCorner(12.dp),
                    color = colors.surface,
                    shadowElevation = 6.dp,
                ) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (shown.mode == RunMode.Install) Icons.Filled.InstallMobile else Icons.Filled.UploadFile,
                            contentDescription = null, Modifier.size(20.dp), tint = colors.primary,
                        )
                        Text(
                            shown.file.name, Modifier.padding(start = 10.dp), fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    if (shown.mode == RunMode.Install) "Drop to install" else "Drop to push",
                    style = MaterialTheme.typography.titleLarge, color = colors.onPrimary,
                )
                val zone = @Composable { z: DropZone, zoneModifier: Modifier ->
                    val (title, line) = when (z) {
                        DropZone.Selected -> DROP_ON_SELECTED to selectedLine(shown.selected)
                        DropZone.All -> DROP_ON_ALL to allConnectedLine(shown.ready, shown.skipped)
                    }
                    DropZoneCard(
                        title, line,
                        enabled = z != DropZone.Selected || shown.selected > 0,
                        hovered = shown.hover == z,
                        reduceMotion = reduceMotion,
                        modifier = zoneModifier.onGloballyPositioned { drop.placeZone(z, it.boundsInRoot()) },
                    )
                }
                if (side) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        DropZone.entries.forEach { zone(it, Modifier.weight(1f)) }
                    }
                } else {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        DropZone.entries.forEach { zone(it, Modifier.fillMaxWidth()) }
                    }
                }
            }
        }
    }
}

@Composable
private fun DropZoneCard(title: String, line: String, enabled: Boolean, hovered: Boolean, reduceMotion: Boolean, modifier: Modifier) {
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val fill by animateColorAsState(if (hovered) onPrimary.copy(alpha = 0.16f) else Color.Transparent, tween(200), label = "zoneFill")
    val border by animateColorAsState(if (hovered) onPrimary else onPrimary.copy(alpha = 0.7f), tween(200), label = "zoneBorder")
    val scale by animateFloatAsState(if (hovered && !reduceMotion) 1.03f else 1f, if (reduceMotion) tween(0) else layoutSpring(), label = "zoneScale")
    Box(
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.45f
            }
            .background(fill, styledCorner(20.dp))
            // Solid while the pointer is over it: a dash with no gap.
            .marchingDashBorder(2.dp, 20.dp, gap = if (hovered) 0.dp else 7.dp, color = { border }, phase = { 0f })
            .padding(horizontal = 16.dp, vertical = 22.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, color = onPrimary, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Text(
                line, color = onPrimary.copy(alpha = 0.85f), style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}
