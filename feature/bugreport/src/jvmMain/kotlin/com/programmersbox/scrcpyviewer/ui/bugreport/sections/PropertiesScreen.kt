package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.sections.DefaultOpenGroups
import com.programmersbox.scrcpyviewer.bugreport.sections.OTHER_GROUP
import com.programmersbox.scrcpyviewer.bugreport.sections.groupProperties
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.resizing

/**
 * The report's system properties in groups by key prefix (`ro.build`, `persist.sys`...), each under a header that
 * opens and closes it. Groups start as [DefaultOpenGroups]; while the window's [search] is not blank every group with
 * a match is open and rows without one hide. Rows are key beside value (the value moves under the key when the key
 * would get less than its share); hovering a row, or focusing it, shows a button that calls [onCopy] with key and
 * value. Opening, closing and filtering fade rows in and out while the rest glide.
 */
@Composable
fun PropertiesScreen(props: Map<String, String>, search: String, onCopy: (key: String, value: String) -> Unit, modifier: Modifier = Modifier) {
    val groups = remember(props) { groupProperties(props.entries.map { it.key to it.value }) }
    val openState = remember(props) { mutableStateMapOf<String, Boolean>() }
    val searching = search.isNotBlank()
    val shown = remember(groups, search) {
        groups.map { g -> g to g.rows.filter { (k, v) -> search.isEmpty() || k.contains(search, true) || v.contains(search, true) } }
            .filter { (_, rows) -> !searching || rows.isNotEmpty() }
    }
    val matches = shown.sumOf { it.second.size }
    val reduce = LocalReduceMotion.current
    val match = matchBackground()
    BoxWithConstraints(modifier.fillMaxSize()) {
        val dragging = resizing(maxWidth)
        val place = if (reduce || dragging) null else layoutSpring<IntOffset>()
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
            item(key = "count") {
                Text(
                    if (search.isEmpty()) "${props.size} properties" else "$matches of ${props.size} properties",
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (matches == 0 && search.isNotEmpty()) {
                item(key = "none") {
                    Text(
                        "No properties match “$search”",
                        Modifier.animateItem(fadeInSpec = tween(150), fadeOutSpec = tween(120), placementSpec = null)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            for ((group, rows) in shown) {
                val open = searching || (openState[group.prefix] ?: (group.prefix in DefaultOpenGroups))
                item(key = "group:${group.prefix}") {
                    GroupHeader(
                        group.prefix, rows.size, open, reduce,
                        onToggle = { if (!searching) openState[group.prefix] = !open },
                        modifier = Modifier.animateItem(fadeInSpec = tween(150), fadeOutSpec = tween(150), placementSpec = place),
                    )
                }
                if (open) items(rows, key = { "prop:${it.first}" }) { (key, value) ->
                    PropertyRow(
                        key, group.prefix.takeIf { it != OTHER_GROUP }, value, search, match, onCopy,
                        Modifier.animateItem(fadeInSpec = tween(150), fadeOutSpec = tween(150), placementSpec = place),
                    )
                }
            }
        }
    }
}

/**
 * [key] with its group's [prefix] and the dot after it in [dim] (null in the Other group: nothing dims), then every
 * match of [search] on [match]'s background over it.
 */
internal fun propertyKeyText(key: String, prefix: String?, search: String, match: Color, dim: Color): AnnotatedString =
    buildAnnotatedString {
        append(key)
        if (prefix != null && key.startsWith(prefix)) addStyle(SpanStyle(color = dim), 0, minOf(prefix.length + 1, key.length))
        if (search.isEmpty()) return@buildAnnotatedString
        var at = key.indexOf(search, ignoreCase = true)
        while (at >= 0) {
            addStyle(SpanStyle(background = match), at, at + search.length)
            at = key.indexOf(search, at + search.length, ignoreCase = true)
        }
    }

/** A group's header: the prefix as `prefix.*` (Other as is), how many rows it shows and a chevron that turns when [open]. */
@Composable
private fun GroupHeader(prefix: String, count: Int, open: Boolean, reduce: Boolean, onToggle: () -> Unit, modifier: Modifier) {
    val turn by animateFloatAsState(if (open) 0f else -90f, if (reduce) snap() else tween(200), label = "chevron")
    val dim = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
    Row(
        modifier.fillMaxWidth()
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics { stateDescription = if (open) "Open" else "Closed" }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.ExpandMore, null, Modifier.size(20.dp).graphicsLayer { rotationZ = turn }, tint = dim)
        Text(if (prefix == OTHER_GROUP) prefix else "$prefix.*", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelLarge, fontFamily = FontFamily.Monospace, color = dim)
        Text("$count", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelSmall, color = dim)
    }
}

/** One property: key beside value, and a copy button at the end while the row is hovered or holds focus. */
@Composable
private fun PropertyRow(
    key: String, prefix: String?, value: String, search: String, match: Color,
    onCopy: (String, String) -> Unit, modifier: Modifier,
) {
    val dim = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
    val keyText = remember(key, prefix, search, match, dim) { propertyKeyText(key, prefix, search, match, dim) }
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    var focused by remember { mutableStateOf(false) }
    val fade by animateFloatAsState(if (hovered || focused) 1f else 0f, tween(150), label = "copy")
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().hoverable(source).onFocusChanged { focused = it.hasFocus }.focusable(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AdaptiveRow(
                text = { Text(keyText, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) },
                control = { Text(highlighted(value, search, match), style = MaterialTheme.typography.bodySmall) },
                modifier = Modifier.weight(1f).padding(start = 16.dp, top = 6.dp, bottom = 6.dp),
                textMin = 180.dp,
            )
            // The slot is always there, so the button showing never moves the text.
            Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) {
                if (fade > 0f) IconButton({ onCopy(key, value) }, Modifier.size(36.dp).graphicsLayer { alpha = fade }) {
                    Icon(Icons.Outlined.ContentCopy, "Copy value", Modifier.size(18.dp))
                }
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    }
}
