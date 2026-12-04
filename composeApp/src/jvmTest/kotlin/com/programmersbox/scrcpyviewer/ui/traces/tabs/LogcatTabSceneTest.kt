package com.programmersbox.scrcpyviewer.ui.traces.tabs

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import com.programmersbox.scrcpyviewer.bugreport.trace.LoadedTrace
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceTimeline
import com.programmersbox.scrcpyviewer.traces.record.TraceSource
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.bugreport.FakeTimelineSource
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TimelineCanvasTag
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TimelineShownWindow
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceSummary
import com.programmersbox.scrcpyviewer.ui.traces.ReadyViewer
import com.programmersbox.scrcpyviewer.ui.traces.TraceHeader
import com.programmersbox.scrcpyviewer.ui.traces.TraceTab
import com.programmersbox.scrcpyviewer.ui.traces.TraceTabDimmed
import com.programmersbox.scrcpyviewer.ui.traces.traceTabTag
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val MS = 1_000_000L

/**
 * A small fake logcat over 1 s: system_server starting a sync app (I), the app's sync failing (E) and retrying (D),
 * an audioserver underrun (W), then a frame note from the app (V).
 */
internal fun fakeLogDb() = LogDb(
    listOf(
        FakeLog(100 * MS, 4, "ActivityManager", "Start proc com.example.sync", 900, "system_server"),
        FakeLog(200 * MS, 6, "SyncJob", "Sync failed: timeout", 1200, "com.example.sync"),
        FakeLog(300 * MS, 3, "SyncJob", "retrying in 5 s", 1200, "com.example.sync"),
        FakeLog(400 * MS, 5, "AudioFlinger", "underrun on track 7", 800, "audioserver"),
        FakeLog(500 * MS, 2, "Choreographer", "frame skipped", 1200, "com.example.sync"),
    ),
)

private val allMessages = listOf("Start proc com.example.sync", "Sync failed: timeout", "retrying in 5 s", "underrun on track 7", "frame skipped")

/** The Logcat tab inside the viewer, on a fake trace (see [LogDb]), at 360, 520, 700 and 1000 dp. */
class LogcatTabSceneTest {
    private val source = FakeTimelineSource()
    private val dbs = mutableListOf<LogDb>()

    @AfterTest
    fun close() = dbs.forEach { it.close() }

    private fun viewer(
        width: Int,
        db: LogDb = fakeLogDb(),
        onRecordAgain: ((TraceSource) -> Unit)? = null,
        reduce: Boolean = true,
        block: SceneDriver.() -> Unit,
    ) {
        dbs += db
        val trace = LoadedTrace(
            db, TraceTimeline(db::query), source.bounds, source.cpuList, source.trackList, hasJank = false,
            TraceSummary(1_000 * MS, 2, 3, 2), "v59.1",
        )
        tabScene(width, height = 800, reduce = reduce, content = {
            ReadyViewer(trace, TraceKey.File(Path.of("/tmp/a15.perfetto-trace")), TraceHeader("a15", "meta"), {}, true, onRecordAgain)
        }, block = block)
    }

    /** Brings [tab] into view in the tab row (it scrolls sideways when narrow), then opens it. */
    private fun SceneDriver.open(tab: TraceTab, width: Int) {
        repeat(40) {
            val node = nodes().firstOrNull { n -> n.config.getOrNull(SemanticsProperties.Role) == Role.Tab && tab.label in n.texts() + n.children.flatMap { it.texts() } }
                ?: return@repeat
            val b = node.bounds()
            if (b.left >= 0f && b.right <= width) return@repeat
            scene.sendPointerEvent(PointerEventType.Scroll, Offset(width / 2f, b.center.y), scrollDelta = Offset(5f, 0f), type = PointerType.Mouse)
            frames(5)
        }
        val node = nodes().first { n -> n.config.getOrNull(SemanticsProperties.Role) == Role.Tab && tab.label in n.texts() + n.children.flatMap { it.texts() } }
        node.config[SemanticsActions.OnClick].action?.invoke()
        frames(60)
    }

    private fun SceneDriver.logcatDimmed(): Boolean? = nodes().single { n ->
        n.config.getOrNull(SemanticsProperties.Role) == Role.Tab &&
            TraceTab.Logcat.label in n.texts() + n.children.flatMap { it.texts() }
    }.config.getOrNull(TraceTabDimmed)

    private fun SceneDriver.clickTag(tag: String) {
        tagged(tag).first().config[SemanticsActions.OnClick].action?.invoke()
        frames(30)
    }

    private fun SceneDriver.shown(): List<String> = allMessages.filter { text(it).isNotEmpty() }

    /** Waits (up to 5 s of real time) for the lines filtered off the UI thread to be [expected], then checks them. */
    private fun SceneDriver.awaitShown(expected: List<String>, message: String) {
        awaitUntil { shown() == expected }
        assertEquals(expected, shown(), message)
    }

    private fun SceneDriver.awaitUntil(done: () -> Boolean) {
        val until = System.nanoTime() + 5_000_000_000L
        while (!done() && System.nanoTime() < until) {
            Thread.sleep(5)
            frames(2)
        }
        frames(10)
    }

    @Test
    fun linesAtEveryWidth() {
        for (w in TabWidths) {
            viewer(w) {
                assertEquals(false, logcatDimmed(), "$w: Logcat lit")
                open(TraceTab.Logcat, w)
                assertEquals(allMessages, shown(), "$w: every line, oldest first")
                assertTrue(text("system_server").isNotEmpty() && text("ActivityManager").isNotEmpty(), "$w: process and tag")
                assertTrue(text("0.100 s").isNotEmpty(), "$w: time from the trace's start")
                val tops = allMessages.map { text(it).first().bounds().top }
                assertEquals(tops.sorted(), tops, "$w: in time order")
                for (m in allMessages) {
                    val b = text(m).first().bounds()
                    assertTrue(b.left >= 0f && b.right <= w + 0.5f, "$w: \"$m\" inside")
                }
                assertTextsFit(w, 800, inside = false)
            }
        }
    }

    /** The chips pick a minimum level: W shows W, E and F; V shows everything again. Selected reads as a range. */
    @Test
    fun levelChipFilters() {
        for (w in TabWidths) {
            viewer(w) {
                open(TraceTab.Logcat, w)
                for (l in LogLevelLetters) assertTrue(tagged(logLevelChipTag(l)).isNotEmpty(), "$w: chip $l")
                assertEquals(LogLevelLetters, selectedChips(), "$w: V and up by default")
                clickTag(logLevelChipTag('W'))
                awaitShown(listOf("Sync failed: timeout", "underrun on track 7"), "$w: warnings and up")
                assertEquals("WEF", selectedChips(), "$w: W and every chip above it")
                clickTag(logLevelChipTag('E'))
                awaitShown(listOf("Sync failed: timeout"), "$w: errors and up")
                assertEquals("EF", selectedChips(), "$w: E and F")
                clickTag(logLevelChipTag('D'))
                awaitShown(allMessages - "frame skipped", "$w: debug and up")
                clickTag(logLevelChipTag('V'))
                awaitShown(allMessages, "$w: everything again")
                assertTextsFit(w, 800, inside = false)
            }
        }
    }

    /** The chips whose Selected state is on, as level letters. */
    private fun SceneDriver.selectedChips(): String =
        LogLevelLetters.filter { tagged(logLevelChipTag(it)).first().config.getOrNull(SemanticsProperties.Selected) == true }

    /** A line of an unknown level ("?") shows only at V. */
    @Test
    fun unknownLevelOnlyAtVerbose() {
        val db = LogDb(
            listOf(
                FakeLog(100 * MS, 0, "Odd", "no level", 1, "p"),
                FakeLog(200 * MS, 7, "Fatal", "fatal line", 1, "p"),
            ),
        )
        viewer(700, db) {
            open(TraceTab.Logcat, 700)
            awaitUntil { text("no level").isNotEmpty() && text("fatal line").isNotEmpty() }
            assertTrue(text("no level").isNotEmpty(), "V shows the unknown level")
            clickTag(logLevelChipTag('D'))
            awaitUntil { text("no level").isEmpty() }
            assertTrue(text("no level").isEmpty() && text("fatal line").isNotEmpty(), "D hides it, keeps F")
            clickTag(logLevelChipTag('V'))
            awaitUntil { text("no level").isNotEmpty() }
            assertTrue(text("no level").isNotEmpty(), "back at V")
        }
    }

    /** The package menu lists the processes in the trace; picking one shows only its lines. Kept across tab switches. */
    @Test
    fun packageFilter() {
        for (w in TabWidths) {
            viewer(w) {
                open(TraceTab.Logcat, w)
                clickTag(LogPackageMenuTag)
                for (p in listOf("audioserver", "com.example.sync", "system_server")) {
                    assertTrue(tagged(logPackageItemTag(p)).isNotEmpty(), "$w: menu has $p")
                }
                clickTag(logPackageItemTag("com.example.sync"))
                frames(30)
                awaitShown(listOf("Sync failed: timeout", "retrying in 5 s", "frame skipped"), "$w: only the app's lines")
                open(TraceTab.Overview, w)
                open(TraceTab.Logcat, w)
                assertEquals(listOf("Sync failed: timeout", "retrying in 5 s", "frame skipped"), shown(), "$w: kept after a tab switch")
                clickTag(LogPackageMenuTag)
                clickTag(logPackageItemTag(null))
                frames(30)
                awaitShown(allMessages, "$w: all apps again")
                assertTextsFit(w, 800, inside = false)
            }
        }
    }

    /** Search filters the lines in memory: message, tag or process, ignoring case. */
    @Test
    fun searchFilters() {
        viewer(700) {
            open(TraceTab.Logcat, 700)
            val field = tagged(LogSearchFieldTag).single()
            field.config[SemanticsActions.SetText].action?.invoke(AnnotatedString("SYNCJOB"))
            frames(30)
            awaitShown(listOf("Sync failed: timeout", "retrying in 5 s"), "by tag")
            tagged(LogSearchFieldTag).single().config[SemanticsActions.SetText].action?.invoke(AnnotatedString("underrun"))
            frames(30)
            awaitShown(listOf("underrun on track 7"), "by message")
            tagged(LogSearchFieldTag).single().config[SemanticsActions.SetText].action?.invoke(AnnotatedString("nothing like it"))
            frames(30)
            awaitShown(emptyList(), "no match")
            assertTrue(text(NoMatchingLinesText).isNotEmpty(), "no match says so")
        }
    }

    @Test
    fun timelineLinkJumps() {
        for (w in listOf(360, 1000)) {
            viewer(w) {
                open(TraceTab.Logcat, w)
                clickTag(logTimelineLinkTag(4))
                frames(90)
                assertTrue(tagged(traceTabTag(TraceTab.Timeline)).isNotEmpty(), "$w: Timeline open")
                val shown = tagged(TimelineCanvasTag).single().config[TimelineShownWindow]
                assertEquals(250.0 * MS, shown.first, MS.toDouble(), "$w: starts 250 ms before the line")
                assertEquals(750.0 * MS, shown.second, MS.toDouble(), "$w: ends 250 ms after")
            }
        }
    }

    @Test
    fun noDataShowsCard() {
        for (w in TabWidths) {
            val asked = mutableListOf<TraceSource>()
            viewer(w, LogDb(logsTable = false), onRecordAgain = { asked += it }) {
                assertEquals(true, logcatDimmed(), "$w: Logcat dimmed")
                open(TraceTab.Logcat, w)
                assertTrue(text(noDataText(LogcatMissing)).isNotEmpty(), "$w: the card")
                assertTrue(text("${recordsText(TraceSource.Logcat)}.").isNotEmpty(), "$w: which presets record it")
                click(recordAgainText(TraceSource.Logcat))
                frames(5)
                assertEquals(listOf(TraceSource.Logcat), asked, "$w: record again with logcat")
                assertTextsFit(w, 800, inside = false)
            }
        }
    }

    /** More lines than the tab reads: the note says how many it shows. */
    @Test
    fun cappedNote() {
        viewer(700, LogDb((1..LogLinesLimit + 2).map { FakeLog(it.toLong(), 4, "T", "line $it", 1, "p") })) {
            open(TraceTab.Logcat, 700)
            frames(60)
            assertTrue(text(logCapNote(LogLinesLimit)).isNotEmpty(), "the cap note")
        }
    }

    /**
     * Quick successive search changes over many lines: each change cancels the pass in flight, and the list ends on
     * the newest text's lines (and stays there).
     */
    @Test
    fun newestSearchWins() {
        val total = 20_000
        val db = LogDb((1..total).map { FakeLog(it.toLong() * 1_000, 4, "T", "line $it", 1, "p") })
        viewer(700, db) {
            open(TraceTab.Logcat, 700)
            frames(30)
            for (t in listOf("line 1", "line 12", "line 123", "line 1234")) {
                tagged(LogSearchFieldTag).single().config[SemanticsActions.SetText].action?.invoke(AnnotatedString(t))
                frame()
            }
            // "line 1234" and "line 12340" to "line 12349".
            val newest = logCountText(11, total)
            awaitUntil { text(newest).isNotEmpty() }
            assertTrue(text(newest).isNotEmpty(), "the newest search's count")
            assertTrue(text("line 1234").isNotEmpty() && text("line 12349").isNotEmpty(), "the newest search's lines")
            Thread.sleep(200)
            frames(30)
            assertTrue(text(newest).isNotEmpty(), "no stale pass lands later")
        }
    }

    /** Without reduce motion the tab settles with its lines shown. */
    @Test
    fun settlesWithMotion() {
        viewer(700, reduce = false) {
            open(TraceTab.Logcat, 700)
            frames(120)
            clickTag(logLevelChipTag('W'))
            frames(120)
            awaitShown(listOf("Sync failed: timeout", "underrun on track 7"), "warnings and up")
        }
    }
}
