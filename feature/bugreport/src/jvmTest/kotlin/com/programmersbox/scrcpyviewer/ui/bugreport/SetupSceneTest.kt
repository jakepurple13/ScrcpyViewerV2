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
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.ReportSection
import com.programmersbox.scrcpyviewer.bugreport.ReportSource
import com.programmersbox.scrcpyviewer.bugreport.sections.SetupData
import com.programmersbox.scrcpyviewer.bugreport.sections.UserEntry
import com.programmersbox.scrcpyviewer.bugreport.sections.readSetup
import com.programmersbox.scrcpyviewer.bugreport.setupMatches
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ManagedPill
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.SetupFact
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.SetupScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.accountsText
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.changesText
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.setupFacts
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlinx.coroutines.test.runTest
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The Device setup section inside a report window at 360, 520, 700 and 1000 dp, one scene per width (with a matching
 * window size), read off the semantics tree. Motion is off unless a test turns it on: CI runners report reduce motion.
 */
@OptIn(ExperimentalComposeUiApi::class)
class SetupSceneTest {
    private val widths = listOf(360, 520, 700, 1000)

    // The Galaxy A15 report's setup: a Knox device owner, five admins, one work account.
    private val a15 = SetupData(
        users = listOf(UserEntry(0, "Owner", "ADMIN|FULL|INITIALIZED|MAIN|PRIMARY|SYSTEM", true)),
        accountTypes = mapOf("com.google.work" to 1),
        deviceOwner = "com.sds.emm.cloud.knox.samsung",
        profileOwners = emptyList(),
        admins = listOf(
            "com.sds.emm.cloud.knox.samsung", "com.samsung.android.kgclient", "com.sec.enterprise.knox.cloudmdm.smdms",
            "com.samsung.android.knox.efota.plugin", "com.samsung.android.knox.kpu",
        ),
        launchers = listOf("com.sec.android.app.launcher", "com.android.settings"),
        keyboards = listOf("com.samsung.android.honeyboard", "com.google.android.tts"),
        changedSettings = listOf("global/adb_enabled" to 5, "global/adb_wifi_enabled" to 5, "system/font_scale" to 2),
    )

    // The NUU report's: no owner or admins, six keyboards.
    private val nuu = SetupData(
        users = listOf(UserEntry(0, "Owner", "ADMIN|FULL|INITIALIZED|PRIMARY|SYSTEM", true)),
        accountTypes = mapOf("com.gabb.account.type" to 1),
        deviceOwner = null,
        profileOwners = emptyList(),
        admins = emptyList(),
        launchers = listOf("com.gabb.launcherphone", "com.android.settings"),
        keyboards = listOf(
            "com.android.inputmethod.latin", "com.gabb.gabbwatchkeyboard", "com.nuance.swype.trial",
            "com.google.android.inputmethod.latin", "dev.montb.basickeyboard", "com.android.xwkeyboard",
        ),
        changedSettings = listOf("secure/accessibility_enabled" to 11, "global/ota_update_status" to 4),
    )

    private val sub = "Users, accounts, management and input."

    private fun scene(width: Int, data: SetupData?, reduce: Boolean = true, block: SceneDriver.() -> Unit) = onEdt {
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(width, 700)
        }
        val d = SceneDriver(ImageComposeScene(width, 700, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides reduce, LocalWindowInfo provides info) {
                    Surface {
                        Box(Modifier.width(width.dp).height(700.dp)) {
                            ReportWindowContent(
                                source = ReportSource.FromDevice,
                                fileName = "bugreport.zip",
                                selected = ReportSection.Setup,
                                onSelect = {},
                                badges = emptyMap(),
                                counts = emptyMap(),
                                search = "",
                                onSearch = {},
                                onEnter = {},
                                menu = emptyList(),
                            ) { SetupScreen(data) }
                        }
                    }
                }
            }
        })
        try {
            d.frames(120)
            d.block()
        } finally {
            d.scene.close()
        }
    }

    private fun SceneDriver.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            out += node
            node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    /** Every text and description in the tree, placed or not (probe copies included). */
    private fun SceneDriver.allTexts(): List<String> {
        val out = mutableListOf<String>()
        fun walk(node: SemanticsNode) {
            out += node.texts()
            node.config.getOrNull(SemanticsProperties.ContentDescription)?.let { out += it }
            node.config.getOrNull(SemanticsProperties.StateDescription)?.let { out += it }
            node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SemanticsNode.bounds() = Rect(positionInRoot, size.toSize())

    /** The section's own nodes: right of the sidebar, from the sub line's left edge on (sidebar names collide). */
    private fun SceneDriver.content(): List<SemanticsNode> {
        val left = nodes().single { n -> n.texts().any { it == sub } }.bounds().left
        return nodes().filter { it.bounds().left >= left - 0.5f }
    }

    private fun SceneDriver.text(label: String) = content().filter { n -> n.texts().any { it == label } }

    /** Clicks the fact row that opens a list, the one holding [value]. */
    private fun SceneDriver.clickRow(value: String) {
        val target = text(value).single().bounds()
        val row = content().filter {
            it.config.getOrNull(SemanticsActions.OnClick) != null && it.bounds().contains(target.center)
        }.minBy { it.bounds().width * it.bounds().height }
        row.config[SemanticsActions.OnClick].action?.invoke()
    }

    private fun SemanticsNode.layout(): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
        return out.single()
    }

    /** Every visible text of six or more characters is inside the window and at least 40 px wide, or shown whole. */
    private fun SceneDriver.assertTextsFit(w: Int) {
        for (n in nodes()) {
            val t = n.texts().firstOrNull() ?: continue
            val b = n.bounds()
            if (t.length < 6 || b.top > 700 || b.bottom < 0) continue
            assertTrue(b.left >= -0.5f && b.right <= w + 0.5f, "$w: \"$t\" inside the window ($b)")
            if (b.width >= 40f) continue
            val layout = n.layout()
            val natural = layout.multiParagraph.intrinsics.maxIntrinsicWidth
            assertTrue(
                layout.lineCount == 1 && !layout.isLineEllipsized(0) && b.width >= natural - 0.5f,
                "$w: \"$t\" not squeezed (${b.width} px, needs $natural)",
            )
        }
    }

    @Test
    fun factsAndSettingsAt360To1000() {
        for (w in widths) scene(w, a15) {
            for (label in listOf(
                "Users", "1 · owner", "Accounts", "1 · com.google.work", "Device owner", "com.sds.emm.cloud.knox.samsung",
                ManagedPill, "Device admins", "5 admins", "Allowed launchers",
                "com.sec.android.app.launcher, com.android.settings", "Keyboards", "2 keyboards",
                "Changed settings", "global/adb_enabled", "5 changes", "system/font_scale", "2 changes",
            )) {
                assertTrue(text(label).isNotEmpty(), "$w: \"$label\" shown")
            }
            assertTrue(text("com.samsung.android.kgclient").isEmpty(), "$w: admins listed only when opened")
            assertTextsFit(w)
        }
    }

    @Test
    fun noOwnerReadsNone() {
        for (w in widths) scene(w, nuu) {
            assertEquals(2, text("None").size, "$w: device owner and admins read None")
            assertTrue(text(ManagedPill).isEmpty(), "$w: no Managed pill")
            assertTrue(text("1 · com.gabb.account.type").isNotEmpty())
            assertTrue(text("6 keyboards").isNotEmpty())
            assertTextsFit(w)
        }
    }

    @Test
    fun keyboardsOpenAndClose() {
        for (w in widths) scene(w, nuu) {
            clickRow("6 keyboards")
            frames(30)
            for (k in nuu.keyboards) assertTrue(text(k).isNotEmpty(), "$w: \"$k\" listed when opened")
            assertTextsFit(w)
            clickRow("6 keyboards")
            frames(30)
            assertTrue(text("com.gabb.gabbwatchkeyboard").isEmpty(), "$w: closed again")
        }
    }

    @Test
    fun listOpeningGlidesTheCardsBelow() {
        scene(1000, nuu, reduce = false) {
            fun top() = text("Changed settings").single().bounds().top
            val before = top()
            clickRow("6 keyboards")
            frames(4)
            val mid = top()
            frames(90)
            val after = top()
            assertTrue(after > before, "the settings card moves down ($before to $after)")
            assertTrue(mid > before && mid < after, "strictly between while opening ($before, $mid, $after)")
        }
    }

    @Test
    fun accountNamesNeverShown() {
        val dir = createTempDirectory("setup-scene")
        val secret = "someone.private@example.com"
        val text = "== dumpstate: 2026-12-01 04:06:31\n\n" +
            "------ DUMPSYS (/system/bin/dumpsys) ------\n" +
            "-------------------------------------------------------------------------------\n" +
            "DUMP OF SERVICE account:\n" +
            "User UserInfo{0:Owner:4c13}:\n" +
            "  Accounts: 1\n" +
            "    Account {name=$secret, type=com.google.work}\n" +
            "  \n" +
            "  Account visibility:\n    $secret\n      com.google.android.gm, 2\n" +
            "Account event dump: \n" +
            "  description=Account Session {Session: getAuthToken, Account {name=$secret, type=com.google.work}, x}\n" +
            "--------- 0.003s was the duration of dumpsys account, ending at: 2026-12-01 04:08:15\n" +
            "------ 0.5s was the duration of 'DUMPSYS' ------\n"
        val zip = writeFixtureZip(dir.resolve("r.zip"), "main_entry.txt" to "m.txt", "m.txt" to text)
        var data: SetupData? = null
        runTest { BugReportFile.open(zip, dir.resolve("cache")).use { data = readSetup(it) } }
        val parsed = assertNotNull(data)
        assertEquals(0, setupMatches(parsed, "example.com"), "search never counts an account name")
        assertEquals(1, setupMatches(parsed, "google.work"))
        for (w in widths) scene(w, parsed) {
            assertTrue(text("1 · com.google.work").isNotEmpty())
            val leaks = allTexts().filter { "example.com" in it || "someone" in it }
            assertTrue(leaks.isEmpty(), "$w: no account name anywhere in semantics: $leaks")
        }
    }

    @Test
    fun notInReport() {
        scene(520, null) { assertTrue(nodes().any { n -> n.texts().any { it == "Not in this report" } }) }
    }

    @Test
    fun factText() {
        assertEquals("1 · com.google.work", accountsText(mapOf("com.google.work" to 1)))
        assertEquals("3 · com.google ×2, com.whatsapp", accountsText(mapOf("com.google" to 2, "com.whatsapp" to 1)))
        assertEquals("None", accountsText(emptyMap()))
        assertEquals("1 change", changesText(1))
        assertEquals("11 changes", changesText(11))
        val users = a15.copy(users = listOf(UserEntry(0, "Owner", null, true), UserEntry(10, "Work profile", null, false), UserEntry(12, null, null, null)))
        assertEquals(SetupFact("Users", "3 · owner, work profile, user 12"), setupFacts(users).first())
        val bare = SetupData(emptyList(), emptyMap(), null, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), hasPolicy = false, hasAccounts = false)
        assertEquals(emptyList(), setupFacts(bare), "no None rows for sources the report lacks")
        val one = setupFacts(bare.copy(profileOwners = listOf("com.google.android.apps.work.clouddpc"), keyboards = listOf("com.x")))
        assertEquals(
            listOf(SetupFact("Profile owner", "com.google.android.apps.work.clouddpc"), SetupFact("Keyboards", "com.x")),
            one,
            "one package reads as itself, with no list",
        )
        assertFalse(setupFacts(a15).any { "@" in it.value })
    }
}
