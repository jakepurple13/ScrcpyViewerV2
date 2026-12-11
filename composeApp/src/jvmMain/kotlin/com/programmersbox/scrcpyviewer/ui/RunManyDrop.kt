package com.programmersbox.scrcpyviewer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.bugreport.OtherFilesDrop
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.mirror.marchingDashBorder
import com.programmersbox.scrcpyviewer.ui.mirror.rememberBob
import com.programmersbox.scrcpyviewer.ui.navigation.RunMode
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

/**
 * What the drop overlay shows: [file] (the first one dragged), Install or Push ([mode]), and how many phones the Many
 * screen has picked ([picked]).
 */
data class RunManyDropHint(val file: Path, val mode: RunMode, val picked: Int)

/** Install for an `.apk` or a folder of split APKs; Push for anything else. */
fun dropMode(file: Path): RunMode {
    val apk = file.extension.equals("apk", ignoreCase = true) ||
        file.isDirectory() && runCatching { file.listDirectoryEntries().any { it.extension.equals("apk", ignoreCase = true) } }.getOrDefault(false)
    return if (apk) RunMode.Install else RunMode.Push
}

/**
 * Files dropped on the main window while it shows the Many screen ([active]): an overlay offers one card with how many
 * phones ([picked]) the screen has picked; a drop calls [onDrop] with Install or Push and the first file. The picks
 * stay as they are, and nothing runs until the user presses Run.
 */
@Stable
class RunManyDrop(
    private val active: () -> Boolean,
    private val picked: () -> Int,
    private val onDrop: (mode: RunMode, file: Path) -> Unit,
) : OtherFilesDrop {
    /** The overlay to show; null when no file is dragged over the Many screen. */
    var hint by mutableStateOf<RunManyDropHint?>(null)
        private set

    // The mode is read once per dragged file (a folder is listed).
    private var modeOf: Pair<Path, RunMode>? = null

    override fun track(paths: List<Path>, position: Offset?): Boolean {
        val file = paths.firstOrNull()
        if (file == null || !active()) {
            hint = null
            return false
        }
        hint = RunManyDropHint(file, mode(file), picked())
        return true
    }

    override fun clear() {
        hint = null
    }

    override fun drop(paths: List<Path>, position: Offset?): Boolean {
        clear()
        val file = paths.firstOrNull() ?: return false
        if (!active()) return false
        onDrop(mode(file), file)
        return true
    }

    private fun mode(file: Path): RunMode =
        modeOf?.takeIf { it.first == file }?.second ?: dropMode(file).also { modeOf = file to it }
}

/** The card's title: "Drop to install on 3 phones", or just "Drop to install" with none picked. */
fun dropTitle(mode: RunMode, picked: Int): String {
    val verb = if (mode == RunMode.Install) "Drop to install" else "Drop to push"
    val target = if (mode == RunMode.Install) "on" else "to"
    return when (picked) {
        0 -> verb
        1 -> "$verb $target 1 phone"
        else -> "$verb $target $picked phones"
    }
}

/** The line under the title when no phone is picked yet. */
const val DROP_PICK_LINE = "Then pick phones and run"

/**
 * The overlay while a file is dragged over the Many screen: the file and one card, "Drop to install on N phones" or
 * "Drop to push to N phones". It scales and fades in and out.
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
        Box(
            Modifier.fillMaxSize().background(colors.primary.copy(alpha = 0.92f)).padding(20.dp),
            contentAlignment = Alignment.Center,
        ) {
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
                Box(
                    Modifier.fillMaxWidth()
                        .marchingDashBorder(2.dp, 20.dp, gap = 7.dp, color = { colors.onPrimary.copy(alpha = 0.7f) }, phase = { 0f })
                        .padding(horizontal = 16.dp, vertical = 22.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            dropTitle(shown.mode, shown.picked), style = MaterialTheme.typography.titleLarge,
                            color = colors.onPrimary, textAlign = TextAlign.Center,
                        )
                        if (shown.picked == 0) {
                            Text(
                                DROP_PICK_LINE, color = colors.onPrimary.copy(alpha = 0.85f), style = MaterialTheme.typography.bodySmall,
                                textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
