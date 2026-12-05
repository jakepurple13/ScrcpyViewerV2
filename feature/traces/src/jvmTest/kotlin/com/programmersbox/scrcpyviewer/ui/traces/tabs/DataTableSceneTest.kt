package com.programmersbox.scrcpyviewer.ui.traces.tabs

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.traces.tabs.common.DataTable
import com.programmersbox.scrcpyviewer.ui.traces.tabs.common.TableColumn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DataTableSceneTest {
    private data class Proc(val name: String, val pid: Long, val cpuMs: Double)

    private val rows = listOf(
        Proc("surfaceflinger", 612, 48.5),
        Proc("com.example.app", 4021, 310.0),
        Proc("system_server", 1203, 120.25),
    )

    private val columns = listOf(
        TableColumn<Proc>("Process", { it.name }, sortKey = { it.name }, minWidth = 140.dp),
        TableColumn("Pid", { it.pid.toString() }, sortKey = { it.pid }, numeric = true),
        TableColumn("CPU time", { "${it.cpuMs} ms" }, sortKey = { it.cpuMs }, numeric = true, minWidth = 96.dp),
    )

    /** Six wide columns: 6 × 120 = 720 dp, wider than 360, 520 and 700. */
    private val wide = listOf(
        TableColumn<Proc>("Process name", { it.name }, minWidth = 120.dp),
        TableColumn("Process id", { it.pid.toString() }, numeric = true, minWidth = 120.dp),
        TableColumn("CPU time", { "${it.cpuMs} ms" }, numeric = true, minWidth = 120.dp),
        TableColumn("Runnable", { "${it.cpuMs / 2} ms" }, numeric = true, minWidth = 120.dp),
        TableColumn("Sleeping", { "${it.cpuMs * 3} ms" }, numeric = true, minWidth = 120.dp),
        TableColumn("Threads x", { "${it.pid % 17} threads" }, numeric = true, minWidth = 120.dp),
    )

    private fun SceneDriver.order(): List<String> =
        rows.map { r -> r.name to text(r.name).single().bounds().top }.sortedBy { it.second }.map { it.first }

    @Test
    fun sortsByHeaderClick() {
        tabScene(1000, content = { DataTable(rows, columns, key = { it.pid }, Modifier.fillMaxSize()) }) {
            assertEquals(rows.map { it.name }, order(), "the rows' own order until a header is clicked")
            click("CPU time")
            frames(60)
            assertEquals(listOf("surfaceflinger", "system_server", "com.example.app"), order(), "ascending")
            click("CPU time")
            frames(60)
            assertEquals(listOf("com.example.app", "system_server", "surfaceflinger"), order(), "descending")
            click("Process")
            frames(60)
            assertEquals(listOf("com.example.app", "surfaceflinger", "system_server"), order(), "another column starts ascending")
        }
    }

    /** The sorted column is remembered by its title: a new column set never sorts by whatever sits at the old place. */
    @Test
    fun sortFollowsTheColumnWhenColumnsChange() {
        val shown = androidx.compose.runtime.mutableStateOf(columns)
        tabScene(1000, content = { DataTable(rows, shown.value, key = { it.pid }, Modifier.fillMaxSize()) }) {
            click("CPU time")
            frames(60)
            val byCpu = listOf("surfaceflinger", "system_server", "com.example.app")
            assertEquals(byCpu, order())
            // CPU time moves to the front; Process now sits where CPU time was.
            shown.value = listOf(columns[2], columns[1], columns[0])
            frames(60)
            assertEquals(byCpu, order(), "still by CPU time")
            // A set without the sorted column: the rows' own order.
            shown.value = listOf(columns[0], columns[1])
            frames(60)
            assertEquals(rows.map { it.name }, order())
        }
    }

    @Test
    fun scrollsSidewaysAt360NoShortText() {
        for (w in TabWidths) {
            tabScene(w, content = { DataTable(rows, wide, key = { it.pid }, Modifier.fillMaxSize()) }) {
                val range = nodes().firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) }
                val max = range?.maxValue?.invoke() ?: 0f
                if (w < 720) {
                    assertTrue(max > 0f, "$w: scrolls sideways")
                } else {
                    assertEquals(0f, max, "$w: fits, no scroll")
                    // The columns share the spare width: the last header ends near the right edge.
                    val last = text("Threads x").single().bounds()
                    assertTrue(last.right > w - 40, "$w: columns fill the width ($last)")
                }
                // Every column keeps its minimum width: no text squeezed under 40 px.
                assertTextsFit(w, 700, inside = false)
                assertTrue(text("Process name").single().bounds().width >= 40f)
            }
        }
    }

    @Test
    fun capNoteShows() {
        val note = "Showing the first 3 of 120,000 rows"
        tabScene(520, content = { DataTable(rows, columns, key = { it.pid }, Modifier.fillMaxSize(), capNote = note) }) {
            assertTrue(text(note).isNotEmpty(), "cap note")
        }
        tabScene(520, content = { DataTable(rows, columns, key = { it.pid }, Modifier.fillMaxSize()) }) {
            assertTrue(nodes().none { n -> n.texts().any { it.startsWith("Showing") } }, "no note without a cap")
        }
    }

    @Test
    fun rowClickFires() {
        val clicked = mutableListOf<Proc>()
        tabScene(700, content = { DataTable(rows, columns, key = { it.pid }, Modifier.fillMaxSize(), onRowClick = { clicked += it }) }) {
            click("system_server")
            frames(5)
            assertEquals(listOf(rows[2]), clicked)
        }
    }

    private fun many(n: Int) = List(n) { Proc("process $it", 10_000L + it, it.toDouble()) }

    private fun SceneDriver.tableHeight() = tagged("table").single().bounds().height

    /** With a maxHeight the table is as tall as its rows, never taller than the cap (then its rows scroll). */
    @Test
    fun maxHeightSizesToRows() {
        for (w in TabWidths) {
            tabScene(w, content = { DataTable(rows, columns, key = { it.pid }, Modifier.testTag("table"), maxHeight = 400.dp) }) {
                val h = tableHeight()
                val lastRow = text("system_server").single().bounds()
                assertTrue(h < 200f, "$w: three rows, a short table ($h)")
                assertEquals(lastRow.bottom, tagged("table").single().bounds().bottom, 8f, "$w: no blank block under the rows")
            }
            tabScene(w, content = { DataTable(many(60), columns, key = { it.pid }, Modifier.testTag("table"), maxHeight = 400.dp) }) {
                assertEquals(400f, tableHeight(), 0.5f, "$w: capped at the max height")
            }
        }
    }

    /** More rows: the height glides there on the spring (strictly between, then settled); a snap under reduce motion. */
    @Test
    fun rowCountChangeGlidesHeight() {
        for (reduce in listOf(false, true)) {
            val shown = mutableStateOf(rows)
            tabScene(700, reduce = reduce, content = {
                DataTable(shown.value, columns, key = { it.pid }, Modifier.testTag("table"), maxHeight = 500.dp)
            }) {
                val before = tableHeight()
                shown.value = many(30)
                val heights = mutableListOf<Float>()
                repeat(60) {
                    frame()
                    heights += tableHeight()
                }
                frames(60)
                val after = tableHeight()
                assertEquals(500f, after, 0.5f, "settled at the cap")
                if (reduce) {
                    assertEquals(after, heights.first(), 0.5f, "reduce motion: snaps")
                } else {
                    assertTrue(heights.any { it > before + 1f && it < after - 1f }, "glides between: $heights")
                }
            }
        }
    }
}
