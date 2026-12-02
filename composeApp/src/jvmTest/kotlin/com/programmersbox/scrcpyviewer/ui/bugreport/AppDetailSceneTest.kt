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
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.bugreport.ReportSection
import com.programmersbox.scrcpyviewer.bugreport.ReportSource
import com.programmersbox.scrcpyviewer.bugreport.sections.AppDetail
import com.programmersbox.scrcpyviewer.bugreport.sections.AppInfo
import com.programmersbox.scrcpyviewer.bugreport.sections.AppJank
import com.programmersbox.scrcpyviewer.bugreport.sections.AppOp
import com.programmersbox.scrcpyviewer.bugreport.sections.AppPermission
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashEvent
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashSource
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashType
import com.programmersbox.scrcpyviewer.bugreport.sections.ProcessExit
import com.programmersbox.scrcpyviewer.bugreport.sections.WakeLock
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.AppsScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.PickAnAppText
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.appFoundTag
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.appRowTag
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.noActivityText
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The Apps section as a list and an app's page, inside a report window at 360, 520, 700 and 1000 dp, one scene per
 * width, read off the semantics tree. Motion is off: CI runners report reduce motion on.
 */
@OptIn(ExperimentalComposeUiApi::class)
class AppDetailSceneTest {
    private val busy = "com.gabb.services"
    private val quiet = "com.example.quiet"
    private val apps = listOf(
        AppInfo(busy, "2.1", 21, "2026-11-01 10:00:00", 33, debuggable = false, system = false),
        AppInfo(quiet, "1.0", 1, null, 34, debuggable = false, system = false),
    )
    private val crash = CrashEvent(CrashType.Anr, LocalDateTime.of(2026, 12, 1, 3, 50), busy, "Input dispatching timed out", emptyList(), CrashSource.MainText(0))
    private val permissions = (1..14).map { AppPermission("android.permission.PERM_$it", granted = it % 3 != 0) }

    private fun detailOf(pkg: String): AppDetail {
        val app = apps.first { it.pkg == pkg }
        return if (pkg == busy) {
            AppDetail(
                app, listOf(crash),
                listOf(ProcessExit(busy, busy, 1_000L, "Other", null, "remove task", 42_000, sharedWith = listOf("com.gabb.other"))),
                AppJank(busy, 12, 216, 78, 36.11), 50_000, 0, null,
                listOf(WakeLock(busy, "*job*/x", 60_000)), null, null,
                permissions, listOf(AppOp("RUN_IN_BACKGROUND", "ignore")) + (1..14).map { AppOp("OP_$it", "allow") },
            )
        } else {
            AppDetail(app, emptyList(), emptyList(), null, null, 0, null, emptyList(), null, null, emptyList(), emptyList())
        }
    }

    private fun scene(width: Int, opened: MutableList<CrashEvent> = mutableListOf(), went: MutableList<ReportSection> = mutableListOf(), block: SceneDriver.() -> Unit) = onEdt {
        val d = SceneDriver(ImageComposeScene(width, 700, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    Surface {
                        Box(Modifier.width(width.dp).height(700.dp)) {
                            ReportWindowContent(
                                source = ReportSource.Imported, fileName = "bugreport.zip",
                                selected = ReportSection.Apps, onSelect = {}, badges = emptyMap(), counts = emptyMap(),
                                search = "", onSearch = {}, onEnter = {}, menu = emptyList(),
                            ) {
                                AppsScreen(
                                    apps, "",
                                    detailFor = { MutableStateFlow(SectionState.Ready(detailOf(it))) },
                                    onOpenCrash = { opened += it },
                                    onGo = { went += it },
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
    private fun SemanticsNode.tag() = config.getOrNull(SemanticsProperties.TestTag)
    private fun SemanticsNode.described(label: String) = config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
    private fun SemanticsNode.hasDescribed(label: String): Boolean = described(label) || children.any { it.hasDescribed(label) }

    private fun SemanticsNode.shown(width: Int): Boolean {
        val b = Rect(positionInRoot, size.toSize())
        return b.width > 0f && b.height > 0f && boundsInRoot.width > 0f && boundsInRoot.height > 0f &&
            b.left >= -0.5f && b.right <= width + 0.5f
    }

    private fun SceneDriver.shownText(label: String, width: Int) = nodes().any { label in it.texts() && it.shown(width) }
    private fun SceneDriver.allTexts() = nodes().flatMap { it.texts() }

    private fun SceneDriver.click(node: SemanticsNode) {
        node.config[SemanticsActions.OnClick].action!!.invoke()
        frames(60)
    }

    private fun SceneDriver.clickTag(tag: String, width: Int) =
        click(assertNotNull(nodes().lastOrNull { it.tag() == tag && SemanticsActions.OnClick in it.config && it.shown(width) }, "$tag (${allTexts()})"))

    private fun SceneDriver.backShown(width: Int) = nodes().any { it.described("Back to list") && it.shown(width) }

    @Test
    fun narrowWindowsPushThePageAndBackReturns() {
        for (w in listOf(360, 520, 700)) scene(w) {
            assertTrue(shownText(busy, w), "$w: the list first (${allTexts()})")
            assertTrue(!shownText(PickAnAppText, w), "$w: no empty page beside the list")
            clickTag(appRowTag(busy), w)
            assertTrue(backShown(w), "$w: Back to list")
            assertTrue(shownText("janky frames", w), "$w: the page (${allTexts()})")
            assertTrue(nodes().none { it.tag() == appRowTag(quiet) && it.shown(w) }, "$w: the list is covered")
            click(nodes().last { SemanticsActions.OnClick in it.config && it.hasDescribed("Back to list") && it.shown(w) })
            assertTrue(!backShown(w), "$w: Back gone")
            assertTrue(nodes().any { it.tag() == appRowTag(quiet) && it.shown(w) }, "$w: the list again")
        }
    }

    @Test
    fun wideWindowShowsTwoPanes() {
        scene(1000) {
            assertTrue(shownText(PickAnAppText, 1000), "the hint before a pick (${allTexts()})")
            clickTag(appRowTag(busy), 1000)
            assertTrue(!backShown(1000), "two panes: no Back")
            assertTrue(shownText("janky frames", 1000), "the page")
            assertTrue(nodes().any { it.tag() == appRowTag(quiet) && it.shown(1000) }, "the list beside it")
        }
    }

    @Test
    fun anAppWithNothingSaysSo() {
        for (w in listOf(360, 1000)) scene(w) {
            clickTag(appRowTag(quiet), w)
            assertTrue(shownText(noActivityText(quiet), w), "$w: the plain line (${allTexts()})")
            assertTrue(!shownText("From the report", w), "$w: no empty cards")
            assertTrue(nodes().none { it.tag()?.startsWith("appFound:") == true }, "$w: no found cards")
        }
    }

    @Test
    fun foundCardsJumpToWhereTheyCameFrom() {
        val opened = mutableListOf<CrashEvent>()
        val went = mutableListOf<ReportSection>()
        scene(1000, opened, went) {
            clickTag(appRowTag(busy), 1000)
            assertTrue(shownText("crash · ANR", 1000), "one crash: singular (${allTexts()})")
            assertTrue(shownText("remove task · Shared with 1 app", 1000), "the exit other apps listed too (${allTexts()})")
            clickTag(appFoundTag("crashes · ANRs"), 1000)
            assertEquals(listOf(crash), opened)
            clickTag(appFoundTag("janky frames"), 1000)
            clickTag(appFoundTag("last exit: other"), 1000)
            assertEquals(listOf(ReportSection.Graphics, ReportSection.Timeline), went)
        }
    }

    @Test
    fun permissionsFoldAfterTwelve() {
        scene(1000) {
            clickTag(appRowTag(busy), 1000)
            assertTrue("PERM_12" in allTexts(), "the twelfth is listed (${allTexts()})")
            assertTrue(allTexts().none { it == "PERM_13" }, "the thirteenth is folded")
            fun SemanticsNode.has(label: String): Boolean = label in texts() || children.any { it.has(label) }
            click(nodes().last { SemanticsActions.OnClick in it.config && it.has("Show all 14") })
            assertTrue(allTexts().any { it == "PERM_13" }, "Show all unfolds them")
            assertTrue("RUN_IN_BACKGROUND" in allTexts(), "app ops listed")
            assertTrue("OP_11" in allTexts() && "OP_12" !in allTexts(), "app ops fold after twelve too")
            click(nodes().last { SemanticsActions.OnClick in it.config && it.has("Show all 15") })
            assertTrue("OP_14" in allTexts(), "Show all unfolds the app ops")
        }
    }

    @Test
    fun appRowsAreSelectableNotButtons() {
        scene(1000) {
            clickTag(appRowTag(busy), 1000)
            val row = nodes().first { it.tag() == appRowTag(busy) }
            assertEquals(null, row.config.getOrNull(SemanticsProperties.Role), "no button role")
            assertEquals(true, row.config.getOrNull(SemanticsProperties.Selected), "selected")
        }
    }
}
