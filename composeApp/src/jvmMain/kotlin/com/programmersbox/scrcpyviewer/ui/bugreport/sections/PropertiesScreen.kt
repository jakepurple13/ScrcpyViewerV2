package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.resizing

/** The rows of [props] whose key or value holds [search], ignoring case; all of them for an empty search. */
fun matchingProperties(props: Map<String, String>, search: String): List<Pair<String, String>> =
    props.entries.filter { (k, v) -> search.isEmpty() || k.contains(search, true) || v.contains(search, true) }
        .map { it.key to it.value }

/**
 * The report's system properties, key beside value (the value moves under the key when the key would get less than
 * its share). The window's [search] hides rows without a match and highlights the matches; rows leaving fade out and
 * the rest glide up.
 */
@Composable
fun PropertiesScreen(props: Map<String, String>, search: String, modifier: Modifier = Modifier) {
    val rows = remember(props, search) { matchingProperties(props, search) }
    val reduce = LocalReduceMotion.current
    val match = matchBackground()
    BoxWithConstraints(modifier.fillMaxSize()) {
        val dragging = resizing(maxWidth)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
            item(key = "count") {
                Text(
                    if (search.isEmpty()) "${props.size} properties" else "${rows.size} of ${props.size} properties",
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (rows.isEmpty()) {
                item(key = "none") {
                    Text(
                        "No properties match “$search”",
                        Modifier.animateItem(fadeInSpec = tween(150), fadeOutSpec = tween(120), placementSpec = null)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(rows, key = { it.first }) { (key, value) ->
                Column(
                    Modifier.animateItem(
                        fadeInSpec = tween(150),
                        fadeOutSpec = tween(120),
                        placementSpec = if (reduce || dragging) null else layoutSpring(),
                    ),
                ) {
                        AdaptiveRow(
                            text = {
                                Text(highlighted(key, search, match), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                            },
                            control = {
                                Text(highlighted(value, search, match), style = MaterialTheme.typography.bodySmall)
                            },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                            textMin = 180.dp,
                        )
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                }
            }
        }
    }
}
