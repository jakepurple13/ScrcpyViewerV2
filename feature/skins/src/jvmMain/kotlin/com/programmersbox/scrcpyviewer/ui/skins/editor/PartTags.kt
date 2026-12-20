package com.programmersbox.scrcpyviewer.ui.skins.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState

/** One sample part in the preview: its [slot], the [state] it shows (null for its normal look) and where it is. */
internal data class PartTag(val slot: SkinSlot, val state: SkinState?, val bounds: Rect)

/** The parts the preview's sheet has drawn, in the preview's own coordinates. */
internal class PartTags {
    private val entries = mutableStateListOf<Pair<Any, PartTag>>()

    /** The preview's own box; bounds are measured from it. Parents report their position before their children. */
    internal var root: LayoutCoordinates? = null

    val all: List<PartTag> get() = entries.map { it.second }

    internal fun set(owner: Any, tag: PartTag) {
        val i = entries.indexOfFirst { it.first === owner }
        if (i < 0) entries += owner to tag else if (entries[i].second != tag) entries[i] = owner to tag
    }

    internal fun remove(owner: Any) {
        entries.removeAll { it.first === owner }
    }

    internal fun boundsOf(part: LayoutCoordinates): Rect {
        val root = root
        return if (root != null && root.isAttached) root.localBoundingBoxOf(part) else part.boundsInRoot()
    }

    /** The tag [owner] last reported, or null once it left. */
    internal operator fun get(owner: Any): PartTag? = entries.firstOrNull { it.first === owner }?.second

    /** Like [at], with the owner that reported the tag. */
    internal fun ownerAt(point: Offset): Any? =
        entries.filter { it.second.bounds.contains(point) }.minByOrNull { it.second.bounds.width * it.second.bounds.height }?.first

    /** The smallest tag holding [point], so a switch's thumb beats its track. */
    fun at(point: Offset): PartTag? =
        all.filter { it.bounds.contains(point) }.minByOrNull { it.bounds.width * it.bounds.height }
}

internal val LocalPartTags = staticCompositionLocalOf<PartTags?> { null }

/**
 * Reports this part's [slot] and [state] to the preview's [LocalPartTags], with bounds relative to the preview's root.
 * Without a registry it does nothing, so the sheet draws the same outside the editor.
 */
internal fun Modifier.skinTag(slot: SkinSlot, state: SkinState? = null): Modifier = composed {
    val tags = LocalPartTags.current ?: return@composed Modifier
    val owner = remember { Any() }
    DisposableEffect(owner, tags) { onDispose { tags.remove(owner) } }
    Modifier.onGloballyPositioned { tags.set(owner, PartTag(slot, state, tags.boundsOf(it))) }
}
