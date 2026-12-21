package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.bugreport.ReportSection
import com.programmersbox.scrcpyviewer.bugreport.ReportSource
import com.programmersbox.scrcpyviewer.bugreport.sections.EntryKind
import com.programmersbox.scrcpyviewer.bugreport.sections.ReportEntry
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.AllServicesScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.EntryReaderTag
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.common.revealLabel
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The All services section inside a report window at 360, 520, 700 and 1000 dp, one scene per width, over a real
 * report (its [ReportViewModel] opens a fixture zip), read off the semantics tree. Motion is off: CI runners report
 * reduce motion on.
 */
@OptIn(ExperimentalComposeUiApi::class)
class AllServicesSceneTest {
    private val widths = listOf(360, 520, 700, 1000)

    /** Critical activity; activity and battery; SYSTEM LOG and KERNEL LOG; three files. */
    private val main = """
        == dumpstate: 2026-01-02 03:04:05
        ------ DUMPSYS CRITICAL (/system/bin/dumpsys) ------
        ----------------------------------------------------------------------------
        DUMP OF SERVICE CRITICAL activity:
        critical activity text
        ----------------------------------------------------------------------------
        ------ 0.1s was the duration of 'DUMPSYS CRITICAL' ------
        ------ DUMPSYS (/system/bin/dumpsys) ------
        ----------------------------------------------------------------------------
        DUMP OF SERVICE activity:
        normal activity text
        ----------------------------------------------------------------------------
        DUMP OF SERVICE battery:
        battery level 87 from the battery block
        ----------------------------------------------------------------------------
        ------ 0.2s was the duration of 'DUMPSYS' ------
        ------ SYSTEM LOG (logcat -v threadtime -d *:v) ------
        some system log
        ------ 0.1s was the duration of 'SYSTEM LOG' ------
        ------ KERNEL LOG (dmesg) ------
        some kernel log
        ------ 0.1s was the duration of 'KERNEL LOG' ------
    """.trimIndent() + "\n"

    private lateinit var dir: Path
    private lateinit var scope: CoroutineScope
    private lateinit var vm: ReportViewModel
    private lateinit var entries: List<ReportEntry>

    @BeforeTest
    fun open() = runBlocking {
        dir = createTempDirectory("all-services")
        val zip = writeFixtureZip(
            dir.resolve("r.zip"),
            "main_entry.txt" to "bugreport-main.txt",
            "bugreport-main.txt" to main,
            "dumpstate_log.txt" to "dumpstate log line\n",
            "proto/activity.proto" to "\u0000\u0001pb",
            "FS/data/anr/anr_1" to "anr stack line\n",
        )
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        vm = ReportViewModel(zip, dir.resolve("cache"), scope, ReportSection.Services)
        withTimeout(30_000) { vm.state.first { it is ReportState.Ready } }
        @Suppress("UNCHECKED_CAST")
        entries = withTimeout(30_000) {
            (vm.section(ReportSection.Services).first { it is SectionState.Ready<*> } as SectionState.Ready<*>).data
        } as List<ReportEntry>
    }

    @AfterTest
    fun close() {
        vm.close()
        scope.cancel()
        dir.toFile().deleteRecursively()
    }

    private fun scene(
        width: Int,
        search: String = "",
        textFor: (ReportEntry) -> RawTextState? = vm::textFor,
        height: Int = 700,
        listed: List<ReportEntry> = entries,
        block: SceneDriver.() -> Unit,
    ) = onEdt {
        val d = SceneDriver(ImageComposeScene(width, height, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    Surface {
                        Box(Modifier.width(width.dp).height(height.dp)) {
                            ReportWindowContent(
                                source = ReportSource.Imported,
                                fileName = "bugreport.zip",
                                selected = ReportSection.Services,
                                onSelect = {},
                                badges = emptyMap(),
                                counts = emptyMap(),
                                search = search,
                                onSearch = {},
                                onEnter = {},
                                menu = emptyList(),
                            ) {
                                AllServicesScreen(
                                    listed, search, textFor, onOpenRaw = {}, onShowInFinder = {},
                                    modifier = Modifier.testTag(SectionTag),
                                )
                            }
                        }
                    }
                }
            }
        })
        try {
            d.frames(60)
            d.block()
        } finally {
            d.scene.close()
        }
    }

    private fun SceneDriver.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            out += node
            // The list covered by a pushed detail is out of the semantics tree.
            if (!node.config.isClearingSemantics) node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SemanticsNode.described(label: String) =
        config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
    private fun SemanticsNode.bounds() = Rect(positionInRoot, size.toSize())
    private fun SemanticsNode.tag() = config.getOrNull(SemanticsProperties.TestTag)
    private fun SemanticsNode.has(label: String): Boolean = label in texts() || children.any { it.has(label) }
    private fun SemanticsNode.hasDescribed(label: String): Boolean = described(label) || children.any { it.hasDescribed(label) }
    private fun SceneDriver.text(label: String) = nodes().filter { label in it.texts() }
    private fun SceneDriver.described(label: String) = nodes().filter { it.described(label) }
    private fun SceneDriver.allTexts() = nodes().flatMap { it.texts() }

    /** Inside 0..[width] with a size and not clipped away. */
    private fun SemanticsNode.shown(width: Int): Boolean {
        val b = bounds()
        return b.width > 0f && b.height > 0f && boundsInRoot.width > 0f && boundsInRoot.height > 0f &&
            b.left >= -0.5f && b.right <= width + 0.5f
    }

    /** The entry names listed now. */
    private fun SceneDriver.rowNames(): Set<String> {
        val names = entries.map { it.name }.toSet()
        return nodes().filter { n -> n.texts().any { it in names } && n.boundsInRoot.height > 0f }
            .flatMap { it.texts() }.filter { it in names }.toSet()
    }

    private fun SceneDriver.click(node: SemanticsNode) {
        node.config[SemanticsActions.OnClick].action!!.invoke()
        frames(60)
    }

    /** Clicks the listed row whose name is [name] (the last one: Services below Critical for "activity"). */
    private fun SceneDriver.clickRow(name: String) {
        val row = nodes().lastOrNull { SemanticsActions.OnClick in it.config && it.has(name) && it.boundsInRoot.height > 0f }
        click(assertNotNull(row, "a row named $name (${allTexts()})"))
    }

    /** Frames, with short waits for background work, until [done] or about four seconds. */
    private fun SceneDriver.waitFor(what: String, done: SceneDriver.() -> Boolean) {
        var n = 0
        while (!done() && n++ < 400) {
            frames(2)
            Thread.sleep(10)
        }
        assertTrue(done(), "$what (${allTexts().distinct().take(60)})")
    }

    private fun SemanticsNode.layout(): TextLayoutResult? {
        val out = mutableListOf<TextLayoutResult>()
        config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(out)
        return out.firstOrNull()
    }

    @Test
    fun chipsShowCountsAndFilter() {
        scene(1000) {
            for (chip in listOf("Critical 1", "Services 2", "Sections 2", "Files 3")) {
                assertTrue(text(chip).isNotEmpty(), "chip $chip (${allTexts()})")
            }
            assertTrue(allTexts().none { it.startsWith("High") }, "no High chip: there are no HIGH services")
            assertTrue("FS/data/anr/anr_1" in rowNames(), "file rows listed")
            click(nodes().last { SemanticsActions.OnClick in it.config && it.has("Files 3") })
            val names = rowNames()
            assertTrue(names.none { it in setOf("FS/data/anr/anr_1", "dumpstate_log.txt", "proto/activity.proto") }, "no file rows: $names")
            assertTrue("battery" in names, "services stay: $names")
        }
    }

    @Test
    fun findFieldFilters() {
        scene(1000) {
            val field = described(FindInListLabel).single()
            field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("batt"))
            frames(30)
            assertEquals(setOf("battery"), rowNames())
        }
    }

    @Test
    fun windowSearchFilters() {
        scene(1000, search = "anr") {
            assertEquals(setOf("FS/data/anr/anr_1"), rowNames())
        }
    }

    @Test
    fun selectingServiceShowsItsText() {
        scene(1000) {
            clickRow("battery")
            waitFor("the battery block's line") { text("battery level 87 from the battery block").any { it.shown(1000) } }
            assertTrue(described("Back to list").isEmpty(), "two panes: no Back")
            assertTrue((text("Open in raw text window") + described("Open in raw text window")).any { it.shown(1000) })
        }
    }

    @Test
    fun narrowPushesAndBackReturns() {
        scene(520) {
            clickRow("battery")
            frames(60)
            val back = described("Back to list").singleOrNull { it.shown(520) }
            assertNotNull(back, "Back to list shown")
            waitFor("the battery block's line") { text("battery level 87 from the battery block").any { it.shown(520) } }
            // The button around the arrow takes the click.
            click(nodes().last { n -> SemanticsActions.OnClick in n.config && n.hasDescribed("Back to list") && n.shown(520) })
            frames(60)
            assertTrue(described("Back to list").none { it.shown(520) }, "Back gone")
            assertTrue(text("battery").any { it.shown(520) }, "the list again")
        }
    }

    @Test
    fun binaryEntryShowsMessage() {
        scene(1000) {
            clickRow("proto/activity.proto")
            waitFor("the binary message") { allTexts().any { it.startsWith("Binary file") } }
            val reveal = revealLabel(OpenPlatform.current())
            assertTrue((text(reveal) + described(reveal)).isNotEmpty(), "$reveal shown")
            assertTrue(described("Open in default app").isEmpty() && text("Open in default app").isEmpty(), "no raw text reader")
        }
    }

    @Test
    fun lastPickWins() {
        val made = mutableMapOf<String, RawTextState>()
        val slowFirst: (ReportEntry) -> RawTextState? = { e ->
            if (e.name == "dumpstate_log.txt") Thread.sleep(400)
            val file = Files.writeString(dir.resolve(e.name.substringAfterLast('/') + ".txt"), "text of ${e.name}\n")
            RawTextState(e.name.substringAfterLast('/'), scope) {
                delay(100)
                RawSource(file, emptyList())
            }.also { synchronized(made) { made[e.name] = it } }
        }
        scene(1000, textFor = slowFirst) {
            clickRow("dumpstate_log.txt")
            clickRow("FS/data/anr/anr_1")
            waitFor("the second file's text") { text("text of FS/data/anr/anr_1").any { it.shown(1000) } }
            // The first pick finishes late; it never replaces the second.
            Thread.sleep(500)
            frames(60)
            assertTrue(text("text of dumpstate_log.txt").isEmpty(), "the first pick is not shown")
            assertTrue(text("text of FS/data/anr/anr_1").any { it.shown(1000) }, "the second still shown")
            // Both picks made their reader: the first was let finish and closed, not left running. The first reader is
            // made after a 400 ms read that a slow runner stretches, so wait for it rather than a fixed sleep.
            waitFor("the first pick's reader, closed") {
                synchronized(made) { made["dumpstate_log.txt"]?.isClosed == true }
            }
            val readers = synchronized(made) { made.toMap() }
            assertEquals(setOf("dumpstate_log.txt", "FS/data/anr/anr_1"), readers.keys)
            assertTrue(readers.getValue("dumpstate_log.txt").isClosed, "the cancelled pick's reader is closed")
            assertTrue(!readers.getValue("FS/data/anr/anr_1").isClosed, "the shown reader stays open")
        }
    }

    @Test
    fun entryMissingFromZipSaysCouldNotRead() {
        val missing = ReportEntry("gone.txt", EntryKind.File, null, "gone.txt", 12)
        scene(1000, listed = entries + missing) {
            clickRow("gone.txt")
            waitFor("the failure message") { text("Couldn't read gone.txt.").isNotEmpty() }
            assertTrue(allTexts().none { it.startsWith("Binary file") }, "not called binary")
        }
    }

    @Test
    fun pushedDetailGetsTheFullHeightAt360x400() {
        scene(360, height = 400) {
            assertTrue(described(FindInListLabel).any { it.shown(360) }, "the find field before the push")
            clickRow("battery")
            frames(60)
            // The reader's lines scroll sideways, so a long one runs past 360: only its being on screen counts here.
            waitFor("the battery block's line") {
                text("battery level 87 from the battery block").any { it.boundsInRoot.height > 0f }
            }
            assertTrue(described(FindInListLabel).none { it.shown(360) }, "the find field is covered")
            val section = nodes().single { it.tag() == SectionTag }.bounds()
            val reader = nodes().single { it.tag() == EntryReaderTag }.bounds()
            assertTrue(
                reader.height >= section.height * 0.6f,
                "the reader is at least 60% of the section (${reader.height} of ${section.height})",
            )
        }
    }

    @Test
    fun primaryActionInsideWindowAt360To1000() {
        for (w in widths) scene(w) {
            assertTrue(described(FindInListLabel).any { it.shown(w) }, "$w: the find field (${allTexts()})")
            assertTrue(text("battery").any { it.shown(w) }, "$w: the battery row")
            clickRow("battery")
            frames(60)
            assertTrue(
                (text("Open in raw text window") + described("Open in raw text window")).any { it.shown(w) },
                "$w: Open in raw text window inside the window",
            )
            val squeezed = nodes().filter { n ->
                n.size.width in 1..39 && n.size.height > 0 && n.texts().any { it.length > 3 } &&
                    (n.layout()?.let { l -> l.lineCount > 1 || (0 until l.lineCount).any(l::isLineEllipsized) } ?: true)
            }
            assertTrue(squeezed.isEmpty(), "$w: texts squeezed under 40 px: ${squeezed.map { it.texts() to it.size.width }}")
        }
    }

    private companion object {
        const val FindInListLabel = "Find in list"
        const val SectionTag = "allServicesSection"
    }
}
