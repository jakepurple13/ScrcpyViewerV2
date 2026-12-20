package com.programmersbox.scrcpyviewer.ui.mirror.files

import com.programmersbox.scrcpyviewer.ui.common.shareBusyFade
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.text.style.TextOverflow
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.ui.common.CLOSE_MILLIS
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedAccelerate
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedDecelerate
import com.programmersbox.scrcpyviewer.ui.common.OPEN_MILLIS
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.theme.SkinTooltipSurface
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner

/** The bar's full height: its 44 dp row and 10 dp margins above and below. The snackbar sits this far up over it. */
internal val SELECTION_BAR_HEIGHT = 64.dp
private val BAR_ROW_HEIGHT = 44.dp
private val BAR_MARGIN = 10.dp

/** How far the selection bar rises as it slides in. */
private val BAR_RISE = 70.dp

/**
 * Floats over the bottom of the list while anything is selected (inverse surface): Clear, "2 selected", Pull (to the
 * computer's Downloads), Share (files only: [onShare], null hides it; [shareEnabled] false (a folder is selected) or [shareBusy] greys it out with a tooltip;
 * hidden for several items on Linux, where the share sheet takes one; [shareAnchor] marks it for the sheet to point
 * at), Rename (one item only), Delete, and ⋮ ([onMore] with the button's bottom-left corner, in
 * window coordinates). Narrow, Rename and Delete fold into ⋮. Slides up [BAR_RISE] and fades in with the open
 * timing; out with the close timing.
 */
@Composable
internal fun SelectionBar(
    browser: FilesBrowser,
    motion: Boolean,
    onPull: () -> Unit,
    onMore: (Offset) -> Unit,
    modifier: Modifier = Modifier,
    onShare: (() -> Unit)? = null,
    shareEnabled: Boolean = true,
    shareBusy: Boolean = false,
    shareAnchor: Modifier = Modifier,
    platform: OpenPlatform = OpenPlatform.current(),
) {
    val count = browser.selection.names.size
    // The last count, so the bar keeps its label while it slides away. A plain holder.
    val kept = remember { IntArray(1) }
    if (count > 0) kept[0] = count
    val rise = with(LocalDensity.current) { BAR_RISE.roundToPx() }
    AnimatedVisibility(
        count > 0,
        modifier = modifier,
        enter = if (motion) {
            slideInVertically(tween(OPEN_MILLIS, easing = EmphasizedDecelerate)) { rise } +
                fadeIn(tween(OPEN_MILLIS, easing = EmphasizedDecelerate))
        } else {
            EnterTransition.None
        },
        exit = if (motion) {
            slideOutVertically(tween(CLOSE_MILLIS, easing = EmphasizedAccelerate)) { rise } +
                fadeOut(tween(CLOSE_MILLIS, easing = EmphasizedAccelerate))
        } else {
            ExitTransition.None
        },
    ) {
        // Hidden, not just disabled, where the sheet takes a single item (Linux) and the selection has several.
        val shareShown = onShare != null && !(platform == OpenPlatform.Linux && kept[0] > 1)
        Bar(browser, kept[0], motion, onPull, onMore, onShare, shareShown, shareEnabled, shareBusy, shareAnchor)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bar(
    browser: FilesBrowser, count: Int, motion: Boolean, onPull: () -> Unit, onMore: (Offset) -> Unit,
    onShare: (() -> Unit)?, shareShown: Boolean, shareEnabled: Boolean, shareBusy: Boolean, shareAnchor: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val enabled = browser.connected
    val more = remember { arrayOfNulls<LayoutCoordinates>(1) }
    // Narrow, Rename and Delete fold into ⋮ (they lead its menu); F2 and ⌫ still work.
    val fold = LocalFilesLayout.current.foldRenameDelete
    val glide = motion && !LocalReduceMotion.current
    // Each slot after the first carries its own 2 dp gap, so a folding button takes its gap with it.
    val gap = Modifier.padding(start = 2.dp)
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = BAR_MARGIN, vertical = BAR_MARGIN),
        shape = styledCorner(14.dp),
        color = colors.inverseSurface,
        contentColor = colors.inverseOnSurface,
        shadowElevation = 6.dp,
    ) {
        Row(
            Modifier.height(BAR_ROW_HEIGHT).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val iconColors = IconButtonDefaults.iconButtonColors(
                contentColor = colors.inverseOnSurface,
                disabledContentColor = colors.inverseOnSurface.copy(alpha = 0.38f),
            )
            IconButton(onClick = browser::clearSelection, Modifier.size(34.dp), colors = iconColors) {
                Icon(Icons.Filled.Close, contentDescription = "Clear selection", Modifier.size(18.dp))
            }
            Text(
                "$count selected", Modifier.weight(1f).padding(start = 2.dp + 4.dp),
                fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Box(gap) {
                TextButton(
                    onClick = onPull,
                    enabled = enabled,
                    colors = ButtonDefaults.textButtonColors(contentColor = colors.inversePrimary),
                    contentPadding = ButtonDefaults.TextButtonWithIconContentPadding,
                ) {
                    Icon(Icons.Filled.Download, contentDescription = null, Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("Pull", fontSize = 13.sp)
                }
            }
            // Appears and leaves with the selection (a folder joins it) like the folding buttons; narrow, it is an icon button.
            FoldingSlot(shareShown, glide) {
                val tip = when {
                    !shareEnabled -> "Folders can't be shared"
                    shareBusy -> "Preparing files to share"
                    else -> "Share"
                }
                TooltipArea(
                    tooltip = {
                        SkinTooltipSurface(styledCorner(4.dp), colors.surface, colors.onSurface) {
                            Text(
                                tip, Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    },
                    modifier = gap,
                ) {
                    val canShare = enabled && shareEnabled && !shareBusy
                    // Wide: icon and label. Narrow: only the icon (a text button is 58 dp at least). The two glide past each other.
                    Row {
                        FoldingSlot(!fold, glide) {
                            TextButton(
                                onClick = { onShare?.invoke() },
                                modifier = shareAnchor,
                                enabled = canShare,
                                colors = ButtonDefaults.textButtonColors(
                                    contentColor = colors.inversePrimary,
                                    disabledContentColor = colors.inverseOnSurface.copy(alpha = 0.38f),
                                ),
                                contentPadding = ButtonDefaults.TextButtonWithIconContentPadding,
                            ) {
                                Icon(Icons.Filled.Share, contentDescription = null, Modifier.size(16.dp).shareBusyFade(shareBusy, glide))
                                Spacer(Modifier.size(4.dp))
                                Text("Share", fontSize = 13.sp)
                            }
                        }
                        FoldingSlot(fold, glide) {
                            IconButton(
                                onClick = { onShare?.invoke() },
                                Modifier.size(34.dp).then(shareAnchor), enabled = canShare,
                                colors = IconButtonDefaults.iconButtonColors(
                                    contentColor = colors.inversePrimary,
                                    disabledContentColor = colors.inverseOnSurface.copy(alpha = 0.38f),
                                ),
                            ) {
                                Icon(Icons.Filled.Share, contentDescription = "Share", Modifier.size(18.dp).shareBusyFade(shareBusy, glide))
                            }
                        }
                    }
                }
            }
            FoldingSlot(!fold, glide) {
                Box(gap) {
                    IconButton(
                        onClick = { browser.selection.names.singleOrNull()?.let(browser::startRename) },
                        Modifier.size(34.dp), enabled = enabled && count == 1, colors = iconColors,
                    ) {
                        Icon(Icons.Filled.DriveFileRenameOutline, contentDescription = "Rename", Modifier.size(18.dp))
                    }
                }
            }
            FoldingSlot(!fold, glide) {
                Box(gap) {
                    IconButton(onClick = browser::askDelete, Modifier.size(34.dp), enabled = enabled, colors = iconColors) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete", Modifier.size(18.dp))
                    }
                }
            }
            Box(gap) {
                IconButton(
                    onClick = { more[0]?.let { onMore(it.localToWindow(Offset(0f, it.size.height.toFloat()))) } },
                    Modifier.size(34.dp).onGloballyPositioned { more[0] = it },
                    enabled = enabled,
                    colors = iconColors,
                ) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "More for selection", Modifier.size(18.dp))
                }
            }
        }
    }
}
