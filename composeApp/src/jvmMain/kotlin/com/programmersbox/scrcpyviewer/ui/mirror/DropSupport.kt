package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.runtime.getValue
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTransferAction
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.files.TransferKind
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedDecelerate
import com.programmersbox.scrcpyviewer.ui.common.OPEN_MILLIS
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTargetDragEvent
import java.awt.dnd.DropTargetDropEvent
import java.net.URI
import java.nio.file.Path
import java.nio.file.Paths

/**
 * The drop action for a drag offering [sourceActions] (`DnDConstants` bits): always [DnDConstants.ACTION_COPY], so
 * a source never deletes its files after a drop (Explorer would, after a MOVE); null (reject) when the drag has no
 * files, the source cannot copy, or transfers are not [enabled].
 */
fun copyDropAction(sourceActions: Int, hasFiles: Boolean, enabled: Boolean): Int? =
    if (hasFiles && enabled && sourceActions and DnDConstants.ACTION_COPY != 0) DnDConstants.ACTION_COPY else null

/** The drag's data, or null when it cannot be read (yet, or ever: no AWT event behind it). */
@OptIn(ExperimentalComposeUiApi::class)
internal fun readDragData(event: DragAndDropEvent): DragData? = runCatching { event.dragData() }.getOrNull()

/**
 * The files of a drag or drop [event] (file URIs from [read]), or null when it carries no files or they cannot be
 * read (yet).
 */
@OptIn(ExperimentalComposeUiApi::class)
fun dropPaths(event: DragAndDropEvent, read: (DragAndDropEvent) -> DragData? = ::readDragData): List<Path>? =
    runCatching {
        (read(event) as? DragData.FilesList)?.readFiles()?.map { Paths.get(URI(it)) }
    }.getOrNull()

/**
 * The `DnDConstants` actions the drag's source offers: the AWT event's (the Tao backend's synthetic events offer
 * COPY_OR_MOVE), else COPY when Compose reports a Copy.
 */
@OptIn(ExperimentalComposeUiApi::class)
internal fun DragAndDropEvent.sourceActions(): Int = when (val native = nativeEvent) {
    is DropTargetDragEvent -> native.sourceActions
    is DropTargetDropEvent -> native.sourceActions
    else -> if (action == DragAndDropTransferAction.Copy) DnDConstants.ACTION_COPY else DnDConstants.ACTION_NONE
}

/**
 * Compose's AWT drop handling accepts the user's drop action (MOVE by default in Windows Explorer, which then deletes
 * the original): accepting the AWT drop again as COPY, before it completes, makes the drop a copy. No-op under Tao
 * (its drops are copies and its synthetic events ignore this).
 */
@OptIn(ExperimentalComposeUiApi::class)
internal fun DragAndDropEvent.acceptAsCopy() {
    (nativeEvent as? DropTargetDropEvent)?.let { runCatching { it.acceptDrop(DnDConstants.ACTION_COPY) } }
}

/**
 * Where [this] drag event is, in the window's root coordinates: Compose's own position, else the location of a Tao
 * synthetic event (which Tao gives in root coordinates); null when neither can be read.
 */
@OptIn(ExperimentalComposeUiApi::class)
internal fun DragAndDropEvent.rootPosition(): Offset? = runCatching {
    // An Offset packs x (high 32 bits) and y (low 32 bits) as float bits.
    positionInRoot?.getLong(this)?.let { packed ->
        Offset(Float.fromBits((packed ushr 32).toInt()), Float.fromBits(packed.toInt()))
    }
}.getOrNull() ?: taoLocation()

/** What a drop of [paths] does, for the overlay shown while dragging. */
data class DropHint(val label: String, val kind: TransferKind?, val allowed: Boolean)

/**
 * Shown over the stage while files are dragged over the window. The border is a dashed outline that marches while a
 * drop is allowed; the icon bobs. When it is not allowed the colors crossfade to the error colors, the march and bob
 * stop, and the card shakes once. The card eases in the first time it shows (the caller fades the whole overlay).
 */
@Composable
fun DropOverlay(hint: DropHint, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val colorSpec = tween<Color>(250)
    val accent by animateColorAsState(if (hint.allowed) colors.primary else colors.error, colorSpec)
    val iconContainer by animateColorAsState(if (hint.allowed) colors.primaryContainer else colors.errorContainer, colorSpec)
    val iconTint by animateColorAsState(if (hint.allowed) colors.onPrimaryContainer else colors.onErrorContainer, colorSpec)
    val phase = rememberMarchingPhase(hint.allowed, with(density) { (DropDash + DropGap).toPx() })
    val bob = rememberBob(hint.allowed)
    val shake = rememberRefusalShake(hint.allowed)
    val entrance = remember { Animatable(0f) }
    LaunchedEffect(Unit) { entrance.animateTo(1f, tween(OPEN_MILLIS, easing = EmphasizedDecelerate)) }
    Box(
        modifier.fillMaxSize()
            .background(colors.scrim.copy(alpha = 0.55f))
            .padding(12.dp)
            .marchingDashBorder(2.dp, 20.dp, color = { accent }, phase = { phase.value }),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            Modifier.graphicsLayer {
                val t = entrance.value
                val s = 0.92f + 0.08f * t
                scaleX = s
                scaleY = s
                alpha = t
                translationY = (1f - t) * 8.dp.toPx()
                translationX = shake.value.dp.toPx()
            },
            shape = styledCorner(16.dp), color = colors.surfaceContainerHigh, tonalElevation = 3.dp,
        ) {
            Column(
                Modifier.padding(horizontal = 24.dp, vertical = 20.dp).widthIn(max = 300.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val icon = when {
                    !hint.allowed -> Icons.Filled.Block
                    hint.kind == TransferKind.Install -> Icons.Filled.Android
                    else -> Icons.Filled.UploadFile
                }
                Box(
                    Modifier.size(56.dp)
                        .graphicsLayer { translationY = bob.value.dp.toPx() }
                        .drawBehind { drawRoundRect(iconContainer, cornerRadius = CornerRadius(16.dp.toPx())) },
                    contentAlignment = Alignment.Center,
                ) {
                    Crossfade(icon, animationSpec = tween(200)) { shown ->
                        Icon(shown, contentDescription = null, Modifier.size(32.dp), tint = iconTint)
                    }
                }
                Text(hint.label, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            }
        }
    }
}

// Compose keeps a drag event's position internal; read once, by reflection. Null when a later Compose drops it.
private val positionInRoot: java.lang.reflect.Field? = runCatching {
    DragAndDropEvent::class.java.getDeclaredField("positionInRootImpl").apply { isAccessible = true }
}.getOrNull()

@OptIn(ExperimentalComposeUiApi::class)
private fun DragAndDropEvent.taoLocation(): Offset? {
    val native = nativeEvent ?: return null
    if (!native.javaClass.name.startsWith(TAO_SYNTHETIC_EVENT)) return null
    val point = when (native) {
        is DropTargetDragEvent -> native.location
        is DropTargetDropEvent -> native.location
        else -> null
    } ?: return null
    return Offset(point.x.toFloat(), point.y.toFloat())
}

// Tao's synthetic AWT events (internal to Nucleus, so known by name); only these report root coordinates.
private const val TAO_SYNTHETIC_EVENT = "dev.nucleusframework.window.tao.dnd.TaoSynthetic"
