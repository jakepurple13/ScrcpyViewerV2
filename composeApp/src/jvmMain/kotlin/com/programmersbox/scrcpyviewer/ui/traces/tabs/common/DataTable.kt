package com.programmersbox.scrcpyviewer.ui.traces.tabs.common

import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.resizing

/**
 * One column of a [DataTable]: its [title] (unique in the table: a sorted column is remembered by it), the [cell] text
 * for a row, and a [sortKey] when a click on the title sorts by it. Every key one column's [sortKey] returns must be of
 * the same type (all Long, or all String, …): they are compared with each other, and mixed types throw
 * ClassCastException. A [numeric] column lines its text up on the right. It is never narrower than [minWidth].
 */
data class TableColumn<R>(
    val title: String,
    val cell: (R) -> String,
    val sortKey: ((R) -> Comparable<*>)? = null,
    val numeric: Boolean = false,
    val minWidth: Dp = 72.dp,
)

/** Each cell's padding on either side. */
private val CellPadding = 8.dp

/** The order a sorted column puts its rows in. */
private enum class SortOrder { Ascending, Descending }

/**
 * The columns' widths in [available]: each its [TableColumn.minWidth], with the spare width shared in proportion to
 * them. When the minimums don't fit, the table keeps them and scrolls sideways (so no text is squeezed).
 */
internal fun columnWidths(minWidths: List<Dp>, available: Dp): List<Dp> {
    val total = minWidths.fold(0.dp) { a, w -> a + w }
    if (total >= available || total <= 0.dp) return minWidths
    val scale = available / total
    return minWidths.map { it * scale }
}

/**
 * Rows under a header of [columns], in the rows' own order until a title with a sort key is clicked: then by that
 * column, ascending, and a second click turns it descending. The columns share the width, never narrower than their
 * minimums; when those don't fit, the table scrolls sideways. [capNote], when given, shows above the rows (a query
 * that stopped at its limit: "Showing the first …"). A click on a row calls [onRowClick].
 *
 * [key] must be unique across [rows] (two rows with one key crash the lazy list): key on a stable id such as a
 * process's upid or a thread's utid, never on a pid or a name, which can repeat. The sorted column is remembered by
 * its title, so a new set of [columns] never sorts by another column at the same place.
 *
 * The rows are a lazy list that fills the height the table is given: give it a bounded height (not inside a vertical
 * scroll). Rows glide to their new places on the layout spring when the order changes (instant under reduce motion and
 * while the window is dragged).
 */
@Composable
fun <R> DataTable(
    rows: List<R>,
    columns: List<TableColumn<R>>,
    key: (R) -> Any,
    modifier: Modifier = Modifier,
    onRowClick: ((R) -> Unit)? = null,
    capNote: String? = null,
) {
    // The sorted column's title: an index would point at another column once the columns change.
    var sortBy by remember { mutableStateOf<String?>(null) }
    var order by remember { mutableStateOf(SortOrder.Ascending) }
    val sorted = remember(rows, columns, sortBy, order) {
        val col = columns.firstOrNull { it.title == sortBy }?.sortKey ?: return@remember rows
        @Suppress("UNCHECKED_CAST")
        val by = compareBy<R> { col(it) as Comparable<Any> }
        rows.sortedWith(if (order == SortOrder.Ascending) by else by.reversed())
    }
    val reduce = LocalReduceMotion.current
    val scheme = MaterialTheme.colorScheme
    BoxWithConstraints(modifier) {
        val widths = columnWidths(columns.map { it.minWidth }, maxWidth)
        val tableWidth = widths.fold(0.dp) { a, w -> a + w }
        val place = if (reduce || resizing(maxWidth)) null else layoutSpring<IntOffset>()
        Column(Modifier.fillMaxHeight().horizontalScroll(rememberScrollState())) {
            if (capNote != null) {
                Text(
                    capNote, Modifier.width(tableWidth).padding(horizontal = CellPadding, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant,
                )
            }
            Row(Modifier.width(tableWidth), verticalAlignment = Alignment.CenterVertically) {
                columns.forEachIndexed { i, column ->
                    val sorting = sortBy == column.title
                    val click = if (column.sortKey != null) {
                        Modifier.clickable(role = Role.Button, onClickLabel = "Sort by ${column.title}") {
                            if (sorting) {
                                order = if (order == SortOrder.Ascending) SortOrder.Descending else SortOrder.Ascending
                            } else {
                                sortBy = column.title
                                order = SortOrder.Ascending
                            }
                        }
                    } else {
                        Modifier
                    }
                    Row(
                        click.width(widths[i]).padding(horizontal = CellPadding, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = if (column.numeric) Arrangement.End else Arrangement.Start,
                    ) {
                        Text(
                            column.title, Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.labelLarge,
                            color = if (sorting) scheme.primary else scheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (sorting) {
                            Icon(
                                if (order == SortOrder.Ascending) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward,
                                contentDescription = if (order == SortOrder.Ascending) "Ascending" else "Descending",
                                tint = scheme.primary,
                                modifier = Modifier.padding(start = 4.dp).size(14.dp),
                            )
                        }
                    }
                }
            }
            HorizontalDivider(Modifier.width(tableWidth), color = scheme.outlineVariant)
            LazyColumn(Modifier.width(tableWidth).weight(1f)) {
                items(sorted, key = key) { row ->
                    val click = if (onRowClick != null) Modifier.clickable { onRowClick(row) } else Modifier
                    Row(
                        Modifier.animateItem(fadeInSpec = tween(150), fadeOutSpec = tween(120), placementSpec = place)
                            .then(click).width(tableWidth),
                    ) {
                        columns.forEachIndexed { i, column ->
                            Text(
                                column.cell(row),
                                Modifier.width(widths[i]).padding(horizontal = CellPadding, vertical = 6.dp),
                                style = MaterialTheme.typography.bodySmall,
                                textAlign = if (column.numeric) TextAlign.End else TextAlign.Start,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
