package com.programmersbox.scrcpyviewer.ui.traces.tabs

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import com.programmersbox.scrcpyviewer.Os
import com.programmersbox.scrcpyviewer.bugreport.trace.LoadedTrace
import com.programmersbox.scrcpyviewer.bugreport.trace.QueryRows
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceTimeline
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.bugreport.FakeTimelineSource
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceSummary
import com.programmersbox.scrcpyviewer.ui.traces.ReadyViewer
import com.programmersbox.scrcpyviewer.ui.traces.TraceHeader
import com.programmersbox.scrcpyviewer.ui.traces.TraceTab
import com.programmersbox.scrcpyviewer.ui.traces.TraceTabDimmed
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val MS = 1_000_000L

/** The SQL tab on the fake logcat database (SQLite: `android_logs`, `thread`, `process`), alone and in the viewer. */
class SqlTabSceneTest {
    private val dbs = mutableListOf<LogDb>()

    @AfterTest
    fun close() = dbs.forEach { it.close() }

    private fun db() = fakeLogDb().also { dbs += it }

    /** The tab alone in a [width] scene; copies go to [copied]. */
    private fun tab(width: Int, reduce: Boolean = true, copied: MutableList<String> = mutableListOf(), block: SceneDriver.() -> Unit) {
        val db = db()
        tabScene(width, height = 800, reduce = reduce, content = {
            val scope = rememberCoroutineScope()
            val state = remember { SqlState(db::query, scope) }
            SqlTab(state, Modifier.fillMaxSize(), copy = { copied += it })
        }, block = block)
    }

    private fun SceneDriver.type(sql: String) {
        tagged(SqlFieldTag).single().config[SemanticsActions.SetText].action?.invoke(AnnotatedString(sql))
        frames(5)
    }

    private fun SceneDriver.clickTag(tag: String) {
        tagged(tag).first().config[SemanticsActions.OnClick].action?.invoke()
    }

    private fun SceneDriver.run(sql: String) {
        type(sql)
        clickTag(SqlRunTag)
        frames(60)
    }

    /** The row count line ("5 rows · 3 ms"), whatever the time. */
    private fun SceneDriver.countLine(rows: String): Boolean = nodes().any { n -> n.texts().any { it.startsWith("$rows · ") && it.endsWith(" ms") } }

    private fun SceneDriver.alpha(): Float? = tagged(SqlResultsTag).firstOrNull()?.config?.getOrNull(SqlResultsAlpha)

    @Test
    fun runsAndShowsRows() {
        tab(700) {
            run("SELECT tag, msg FROM android_logs ORDER BY ts")
            assertTrue(countLine("5 rows"), "row count and time")
            assertTrue(text("tag").isNotEmpty() && text("msg").isNotEmpty(), "the query's columns")
            assertTrue(text("Sync failed: timeout").isNotEmpty(), "a row")
        }
    }

    @Test
    fun zeroRowsShowsNoRows() {
        tab(700) {
            run("SELECT tag FROM android_logs WHERE 0")
            assertTrue(countLine("0 rows"))
            assertTrue(text(NoRowsText).isNotEmpty())
        }
    }

    @Test
    fun badQueryShowsError() {
        tab(700) {
            run("SELECT * FROM nope")
            assertTrue(nodes().any { n -> n.texts().any { "no such table" in it } }, "the processor's message")
        }
    }

    @Test
    fun refusalShowsInline() {
        tab(700) {
            run("DELETE FROM android_logs")
            assertTrue(text(ReadOnlyQueriesText).isNotEmpty())
            run("SELECT 1; SELECT 2")
            assertTrue(text(OneStatementText).isNotEmpty())
            run("SELECT RUN_METRIC('android/android_startup.sql')")
            assertTrue(text(SessionChangeText).isNotEmpty())
            run("SELECT COUNT(*) AS n FROM android_logs")
            assertTrue(text("5").isNotEmpty(), "nothing was deleted")
        }
    }

    /** Results fade in: part way through, then settled; under reduce motion they show at once. */
    @Test
    fun resultsFadeIn() {
        tab(700, reduce = false) {
            type("SELECT tag FROM android_logs")
            clickTag(SqlRunTag)
            val seen = mutableListOf<Float>()
            repeat(30) {
                frame()
                alpha()?.let { seen += it }
            }
            assertTrue(seen.any { it > 0f && it < 1f }, "part way: $seen")
            frames(30)
            assertEquals(1f, alpha())
        }
        tab(700, reduce = true) {
            type("SELECT tag FROM android_logs")
            clickTag(SqlRunTag)
            val seen = mutableListOf<Float>()
            repeat(30) {
                frame()
                alpha()?.let { seen += it }
            }
            assertTrue(seen.isNotEmpty() && seen.all { it == 1f }, "snaps: $seen")
        }
    }

    @OptIn(InternalComposeUiApi::class)
    private fun SceneDriver.enter(meta: Boolean, ctrl: Boolean) {
        for (type in listOf(KeyEventType.KeyDown, KeyEventType.KeyUp)) {
            scene.sendKeyEvent(KeyEvent(key = Key.Enter, type = type, isMetaPressed = meta, isCtrlPressed = ctrl))
            frame()
        }
    }

    /** ⌘↩ on macOS, Ctrl+Enter elsewhere runs the query; the other platform's key doesn't. */
    @Test
    fun ctrlEnterRuns() {
        tab(700) {
            type("SELECT tag FROM android_logs")
            tagged(SqlFieldTag).single().config[SemanticsActions.RequestFocus].action?.invoke()
            frames(5)
            enter(meta = !Os.isMac, ctrl = Os.isMac)
            frames(30)
            assertTrue(!countLine("5 rows"), "the other platform's key doesn't run")
            enter(meta = Os.isMac, ctrl = !Os.isMac)
            frames(30)
            assertTrue(countLine("5 rows"), "runs")
        }
    }

    @Test
    fun copyCsv() {
        val copied = mutableListOf<String>()
        tab(700, copied = copied) {
            run("SELECT tag, msg FROM android_logs WHERE prio = 6")
            clickTag(SqlCopyTag)
            frames(5)
            assertEquals(listOf("tag,msg\r\nSyncJob,Sync failed: timeout\r\n"), copied)
            assertTrue(text(sqlCopiedText(1, 1)).isNotEmpty(), "says what it copied")
        }
    }

    /** Over the cap: the first 10,000 rows show and copy, and both say so; the count is the real total. */
    @Test
    fun cappedRows() {
        val copied = mutableListOf<String>()
        tab(700, copied = copied) {
            run("WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c WHERE x < 10005) SELECT x FROM c")
            assertTrue(countLine("10,005 rows"), "the real total")
            assertTrue(text(sqlCapNote(SqlRowCap, 10_005)).isNotEmpty(), "the cap note")
            clickTag(SqlCopyTag)
            frames(5)
            assertEquals(SqlRowCap + 1, copied.single().split("\r\n").filter { it.isNotEmpty() }.size, "header and the shown rows")
            assertTrue(text(sqlCopiedText(SqlRowCap, 10_005)).isNotEmpty())
        }
    }

    /**
     * A query that never answers: Running fades in, Cancel stops it, and when the probe gets no answer the trace is
     * reloaded once and the note shows. With and without reduce motion.
     */
    @Test
    fun stuckCancelReloadsAndSaysSo() {
        for (reduce in listOf(false, true)) {
            var restarts = 0
            tabScene(700, height = 800, reduce = reduce, content = {
                val scope = rememberCoroutineScope()
                val state = remember {
                    SqlState({ kotlinx.coroutines.awaitCancellation() }, scope, reloader = { { restarts++ } }, probeTimeout = kotlin.time.Duration.ZERO)
                }
                SqlTab(state, Modifier.fillMaxSize(), copy = {})
            }) {
                type("WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x+1 FROM c) SELECT max(x) FROM c")
                clickTag(SqlRunTag)
                frames(30)
                assertTrue(tagged(SqlRunningTag).isNotEmpty() && text(CancelText).isNotEmpty(), "$reduce: running")
                clickTag(SqlRunTag) // Cancel
                frames(60)
                assertTrue(tagged(SqlRunningTag).isEmpty(), "$reduce: running gone")
                assertEquals(1, restarts, "$reduce: one reload")
                assertTrue(text(StuckReloadedText).isNotEmpty(), "$reduce: the note")
            }
        }
    }

    /** An example chip fills the box. */
    @Test
    fun exampleFillsBox() {
        tab(700) {
            clickTag(sqlExampleTag(4))
            frames(5)
            val field = tagged(SqlFieldTag).single()
            val shown = field.config.getOrNull(SemanticsProperties.EditableText)?.text
            assertEquals(SqlExamples[4].sql, shown)
        }
    }

    private val source = FakeTimelineSource()

    private fun viewer(width: Int, height: Int = 800, reduce: Boolean = true, block: SceneDriver.() -> Unit) {
        val db = db()
        val trace = LoadedTrace(
            db, TraceTimeline(db::query), source.bounds, source.cpuList, source.trackList, hasJank = false,
            TraceSummary(1_000 * MS, 2, 3, 2), "v59.1",
        )
        tabScene(width, height = height, reduce = reduce, content = {
            ReadyViewer(trace, TraceKey.File(Path.of("/tmp/a15.perfetto-trace")), TraceHeader("a15", "meta"), {}, true)
        }, block = block)
    }

    private fun SceneDriver.open(tab: TraceTab, width: Int) {
        fun node() = nodes().firstOrNull { n -> n.config.getOrNull(SemanticsProperties.Role) == Role.Tab && tab.label in n.texts() + n.children.flatMap { it.texts() } }
        repeat(60) {
            val b = node()?.bounds() ?: return@repeat
            if (b.left >= 0f && b.right <= width) return@repeat
            scene.sendPointerEvent(PointerEventType.Scroll, Offset(width / 2f, b.center.y), scrollDelta = Offset(5f, 0f), type = PointerType.Mouse)
            frames(5)
        }
        node()!!.config[SemanticsActions.OnClick].action?.invoke()
        frames(60)
    }

    /** At every width: the tab is lit, the box sits above the results, Run is inside, no text squeezed. */
    @Test
    fun widths() {
        for (w in TabWidths) {
            viewer(w) {
                val sqlTab = nodes().single { n ->
                    n.config.getOrNull(SemanticsProperties.Role) == Role.Tab && TraceTab.Sql.label in n.texts() + n.children.flatMap { it.texts() }
                }
                assertEquals(false, sqlTab.config.getOrNull(TraceTabDimmed), "$w: SQL lit")
                open(TraceTab.Sql, w)
                run("SELECT l.ts, l.tag, l.msg, p.name AS process FROM android_logs l JOIN thread USING (utid) JOIN process p USING (upid) ORDER BY l.ts")
                assertTrue(countLine("5 rows"), "$w: rows")
                val run = tagged(SqlRunTag).single().bounds()
                assertTrue(run.left >= 0f && run.right <= w, "$w: Run inside ($run)")
                val copy = tagged(SqlCopyTag).single().bounds()
                assertTrue(copy.left >= 0f && copy.right <= w, "$w: Copy as CSV inside ($copy)")
                val box = tagged(SqlFieldTag).single().bounds()
                val results = tagged(SqlResultsTag).single().bounds()
                assertTrue(box.bottom <= results.top, "$w: box above the results")
                assertTextsFit(w, 800, inside = false)
            }
        }
    }

    /**
     * In short windows (the trace window's 360 x 400 minimum, the main window's 360 x 480, and 400 less a title bar),
     * a run scrolls the page to the results: the header and rows are inside the window and the table keeps a readable
     * height. With and without reduce motion.
     */
    @Test
    fun shortWindowsShowResults() {
        for (h in listOf(360, 400, 480)) for (reduce in listOf(true, false)) {
            viewer(360, height = h, reduce = reduce) {
                open(TraceTab.Sql, 360)
                run("SELECT tag, msg FROM android_logs ORDER BY ts")
                frames(60)
                val results = tagged(SqlResultsTag).single().bounds()
                assertTrue(results.height >= SqlResultsMinHeight.value - 0.5f, "$h/$reduce: results keep their height ($results)")
                for (t in listOf("tag", "msg", "Start proc com.example.sync", "Sync failed: timeout", "retrying in 5 s")) {
                    val b = text(t).first().bounds()
                    assertTrue(b.top >= 0f && b.bottom <= h + 0.5f && b.left >= 0f, "$h/$reduce: \"$t\" inside the window ($b)")
                }
                assertTextsFit(360, h, inside = false)
            }
        }
    }

    /** The text and the result survive a tab switch. */
    @Test
    fun keptAcrossTabSwitch() {
        viewer(1000) {
            open(TraceTab.Sql, 1000)
            run("SELECT tag FROM android_logs")
            open(TraceTab.Overview, 1000)
            open(TraceTab.Sql, 1000)
            assertEquals("SELECT tag FROM android_logs", tagged(SqlFieldTag).single().config.getOrNull(SemanticsProperties.EditableText)?.text)
            assertTrue(countLine("5 rows"), "the result kept")
            assertEquals(1f, alpha(), "shown at once")
        }
    }

    @Test
    fun csvOfRowsMatchesTable() {
        val q = QueryRows(listOf("a", "b"), listOf(listOf(1L, null)))
        assertEquals("a,b\r\n1,\r\n", q.toCsv())
    }
}
