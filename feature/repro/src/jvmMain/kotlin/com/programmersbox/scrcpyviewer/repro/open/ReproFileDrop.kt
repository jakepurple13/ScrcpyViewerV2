package com.programmersbox.scrcpyviewer.repro.open

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import com.programmersbox.scrcpyviewer.ui.bugreport.OtherFilesDrop
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.mirror.DropHint
import com.programmersbox.scrcpyviewer.ui.mirror.DropOverlay
import java.nio.file.Path

/** The file extension of a saved repro. */
const val REPRO_EXTENSION = "vwrrepro"

private fun repros(paths: List<Path>) = paths.filter { it.fileName?.toString()?.endsWith(".$REPRO_EXTENSION", ignoreCase = true) == true }

/** `.vwrrepro` files dropped on the main window: each opens in its window. [hovering] shows [ReproDropOverlay]. */
class ReproFileDrop(private val open: (Path) -> Unit) : OtherFilesDrop {
    var hovering by mutableStateOf(false)
        private set

    override fun track(paths: List<Path>, position: Offset?): Boolean {
        hovering = repros(paths).isNotEmpty()
        return hovering
    }

    override fun clear() {
        hovering = false
    }

    override fun drop(paths: List<Path>, position: Offset?): Boolean {
        hovering = false
        val files = repros(paths)
        files.forEach(open)
        return files.isNotEmpty()
    }
}

/** "Drop to open the repro" over the window while [drop] is hovered. */
@Composable
fun ReproDropOverlay(drop: ReproFileDrop, modifier: Modifier = Modifier) {
    val reduce = LocalReduceMotion.current
    AnimatedVisibility(
        drop.hovering, modifier,
        enter = fadeIn(tween(if (reduce) 120 else 180)), exit = fadeOut(tween(if (reduce) 120 else 150)),
    ) {
        DropOverlay(DropHint("Drop to open the repro", kind = null, allowed = true))
    }
}
