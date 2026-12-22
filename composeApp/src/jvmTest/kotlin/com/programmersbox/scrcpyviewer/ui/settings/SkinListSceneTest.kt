package com.programmersbox.scrcpyviewer.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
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
import com.programmersbox.scrcpyviewer.skins.BuiltinSkins
import com.programmersbox.scrcpyviewer.skins.SkinEntry
import com.programmersbox.scrcpyviewer.skins.SkinError
import com.programmersbox.scrcpyviewer.skins.SkinFile
import com.programmersbox.scrcpyviewer.skins.SkinId
import com.programmersbox.scrcpyviewer.state.Settings
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.common.revealLabel
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.update.UpdateUiState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The skin list under the Custom tile, at 360, 520, 700 and 1000 dp, read off the semantics tree. Motion is passed
 * explicitly: CI runners report reduce motion on.
 */
@OptIn(ExperimentalComposeUiApi::class)
class SkinListSceneTest {
    private val widths = listOf(360, 520, 700, 1000)

    private fun sample(id: SkinId, name: String) =
        SkinEntry(id, name, null, "", SkinFile(name = name), null, emptyList())

    private val samples = listOf(
        sample(BuiltinSkins.ids[0], "Equalizer"), sample(BuiltinSkins.ids[1], "Brutal"),
        sample(BuiltinSkins.ids[2], "Candy"), sample(BuiltinSkins.ids[3], "Mainframe"),
    ).map { SkinRow(it, listOf(0xFF111111, 0xFF222222, 0xFF3366FF, 0xFFCCDDFF, 0xFFFFFFFF), null) }

    private fun user(file: String, name: String, extends: String? = null, error: SkinError? = null) = SkinRow(
        SkinEntry(SkinId(file), name, file, "", SkinFile(name = name, extends = extends), error, emptyList()),
        if (error == null) listOf(0xFF111111, 0xFF222222, 0xFF3366FF, 0xFFCCDDFF, 0xFFFFFFFF) else emptyList(),
        extends,
    )

    private fun settings(style: ThemeStyle = ThemeStyle.Custom, skin: String? = null) =
        Settings().copy(themeStyle = style.name, customSkin = skin)

    private var shown by androidx.compose.runtime.mutableIntStateOf(1000)

    /** The rows the scene shows; a test changes it to insert or remove one. */
    private var liveRows by androidx.compose.runtime.mutableStateOf<List<SkinRow>>(emptyList())

    private fun scene(
        width: Int,
        rows: List<SkinRow> = samples,
        settings: Settings = settings(),
        reduceMotion: Boolean = true,
        block: SceneDriver.() -> Unit,
    ) = onEdt {
        shown = width
        liveRows = rows
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(shown, 3000)
        }
                val driver = SceneDriver(ImageComposeScene(1280, 3000, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides reduceMotion, LocalWindowInfo provides info) {
                    Surface {
                        Box(Modifier.width(shown.dp).height(3000.dp)) {
                            SettingsContent(SettingsUiState(settings = settings, skins = liveRows), UpdateUiState(), SettingsNav(selected = SettingsCategoryId.Appearance), SettingsActions())
                        }
                    }
                }
            }
        })
        try {
            driver.framesUntilStill(150)
            driver.block()
        } finally {
            driver.scene.close()
        }
    }

    private fun SceneDriver.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            out += node
            if (!node.config.isClearingSemantics) node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SemanticsNode.described(label: String) = config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
    private fun SemanticsNode.holds(label: String): Boolean = label in texts() || described(label) || children.any { it.holds(label) }
    private fun SceneDriver.text(label: String) = nodes().filter { label in it.texts() }

    /** Opens the ⋮ of the row named [name] and returns the menu's item labels. */
    private fun SceneDriver.menuOf(name: String): List<String> {
        val button = assertNotNull(nodes().firstOrNull { it.described("Actions for $name") }, "⋮ of $name")
        button.config[SemanticsActions.OnClick].action?.invoke()
        frames(30)
        return nodes().flatMap { it.texts() }.distinct()
    }

    @Test
    fun customShowsSamplesFirst() = widths.forEach { w ->
        val rows = samples + listOf(user("zed.json", "Zed"), user("alpha.json", "Alpha"))
            .sortedBy { it.entry.name }
        scene(w, rows) {
            val ordered = nodes().filter { n -> n.texts().any { it in listOf("Equalizer", "Brutal", "Candy", "Mainframe", "Alpha", "Zed") } }
                .sortedBy { it.positionInRoot.y }.flatMap { it.texts() }.distinct()
            assertEquals(listOf("Equalizer", "Brutal", "Candy", "Mainframe", "Alpha", "Zed"), ordered, "$w dp")
        }
    }

    @Test
    fun sampleMenuHasDuplicateAndExportOnly() = widths.forEach { w ->
        scene(w) {
            val labels = menuOf("Brutal")
            assertTrue("Duplicate" in labels && "Export…" in labels, "$w dp: $labels")
            assertTrue(listOf("Edit", "Delete", "Show in folder", "Show in Finder").none { it in labels }, "$w dp: $labels")
        }
    }

    @Test
    fun userMenuHasFiveItems() = widths.forEach { w ->
        scene(w, samples + user("mine.json", "Mine")) {
            val labels = menuOf("Mine")
            val expected = listOf("Edit", "Duplicate", "Export…", revealLabel(OpenPlatform.current()), "Delete")
            assertTrue(labels.containsAll(expected), "$w dp: $labels")
        }
    }

    @Test
    fun noTextSqueezed() = scene(360, samples + user("mine.json", "Mine", extends = "Equalizer")) {
        val squeezed = nodes().filter { node ->
            if (node.size.width !in 1..39 || node.size.height <= 0 || node.texts().none { it.length > 3 }) return@filter false
            val layouts = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            layouts.isEmpty() || layouts.any { l -> l.lineCount > 1 || (0 until l.lineCount).any(l::isLineEllipsized) }
        }
        assertTrue(squeezed.isEmpty(), "texts squeezed under 40 px: ${squeezed.map { it.texts() to it.size.width }}")
    }

    @Test
    fun childOfDeletedParentShowsErrorBanner() = widths.forEach { w ->
        val child = user("child.json", "Child", extends = "Gone", error = SkinError.MissingParent("Gone"))
        scene(w, samples + child, settings(skin = "child.json")) {
            assertTrue(nodes().any { n -> n.texts().any { it.startsWith("child.json has an error: Extends missing Gone") } }, "$w dp: banner")
            val row = assertNotNull(nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.Role) != null && it.holds("Child") }, "the row")
            assertTrue(SemanticsProperties.Disabled in row.config, "$w dp: the row can't be picked")
        }
    }

    private val note = "Pure black, Neon and Color palette are hidden while Custom is on: the skin sets every color."

    @Test
    fun customHidesColorRows() = widths.forEach { w ->
        scene(w) {
            listOf("Pure black", "Neon", "Color palette").forEach { assertTrue(text(it).isEmpty(), "$w dp: $it hidden") }
            assertTrue(text(note).isNotEmpty(), "$w dp: note shown")
        }
    }

    @Test
    fun materialShowsColorRows() = widths.forEach { w ->
        scene(w, settings = settings(ThemeStyle.Material)) {
            listOf("Pure black", "Neon", "Color palette").forEach { assertTrue(text(it).isNotEmpty(), "$w dp: $it shown") }
            assertTrue(text(note).isEmpty(), "$w dp: no note")
        }
    }

    @Test
    fun hiddenUnderOtherStyles() = widths.forEach { w ->
        scene(w, settings = settings(ThemeStyle.Material)) {
            assertTrue(text("Brutal").isEmpty() && text("Equalizer").isEmpty(), "$w dp: no skin rows")
        }
    }

    @Test
    fun missingPickedSkinShowsBanner() = widths.forEach { w ->
        val gone = SkinRow(
            SkinEntry(SkinId("gone.json"), "gone", "gone.json", "", null, SkinError.Missing, emptyList()), emptyList(), null,
        )
        scene(w, samples + gone, settings(skin = "gone.json")) {
            assertTrue(
                nodes().any { n -> n.texts().contains("gone.json is gone. Using its last look until Scrcpy Vwr restarts, then Material.") },
                "$w dp: banner",
            )
            val edit = assertNotNull(nodes().firstOrNull { SemanticsActions.OnClick in it.config && it.holds("Edit skin") }, "$w dp: the edit button")
            assertTrue(SemanticsProperties.Disabled in edit.config, "$w dp: edit is disabled")
            assertTrue(nodes().none { it.described("Actions for gone") }, "$w dp: no ⋮ for a missing file")
        }
    }

    @Test
    fun tagsGlideBetweenInlineAndStacked() {
        val fontWarn = user("mine.json", "Mine").let {
            it.copy(entry = it.entry.copy(warnings = listOf(com.programmersbox.scrcpyviewer.skins.SkinWarning.FontMissing("Fira"))))
        }
        scene(1000, samples + fontWarn, reduceMotion = false) {
            fun offset(): Float {
                val name = nodes().first { it.texts().contains("Mine") }
                val tag = nodes().first { n -> n.texts().any { it.startsWith("Font missing") } }
                return tag.positionInRoot.y - name.positionInRoot.y
            }
            val inline = offset()
            shown = 360
            frames(3)
            val mid = offset()
            framesUntilStill(200)
            val stacked = offset()
            assertTrue(stacked > inline, "stacked tags sit lower: $inline -> $stacked")
            assertTrue(mid > inline && mid < stacked, "mid-glide is strictly between: $inline < $mid < $stacked")
        }
    }

    @Test
    fun brokenAtLaunchBannerSaysMaterial() = widths.forEach { w ->
        val parse = user("bad.json", "Bad", error = SkinError.Parse("oops", 3)).copy(hasLastGood = false)
        scene(w, samples + parse, settings(skin = "bad.json")) {
            assertTrue(nodes().any { n -> "bad.json has an error on line 3. Showing Material." in n.texts() }, "$w dp: banner")
        }
        val gone = SkinRow(
            SkinEntry(SkinId("gone.json"), "gone", "gone.json", "", null, SkinError.Missing, emptyList()), emptyList(), null,
            hasLastGood = false,
        )
        scene(w, samples + gone, settings(skin = "gone.json")) {
            assertTrue(nodes().any { n -> "gone.json is gone. Showing Material." in n.texts() }, "$w dp: banner")
        }
    }

    @Test
    fun parseBannerWithLastGoodKeepsOldCopy() = widths.forEach { w ->
        val parse = user("bad.json", "Bad", error = SkinError.Parse("oops", 3))
        scene(w, samples + parse, settings(skin = "bad.json")) {
            assertTrue(nodes().any { n -> "bad.json has an error on line 3. Showing its last good version." in n.texts() }, "$w dp: banner")
        }
    }

    @Test
    fun listHasLabelAndSubtitle() = widths.forEach { w ->
        scene(w) {
            assertTrue(text("Skin").isNotEmpty(), "$w dp: title")
            assertTrue(text("Files in the skins folder. Pick one, or make your own.").isNotEmpty(), "$w dp: subtitle")
        }
    }

    @Test
    fun darkModeShowsDarkSwatches() {
        val light = SkinRow(sample(BuiltinSkins.ids[0], "Equalizer"), listOf(1L), null, darkSwatches = listOf(2L))
        // Only checks that the row renders with both sets; the colors are read in SettingsSkinsTest.
        scene(1000, listOf(light)) { assertTrue(text("Equalizer").isNotEmpty()) }
    }

    /** y of the Open skins folder button, which sits under the list. */
    private fun SceneDriver.buttonY() = nodes().first { it.holds("Open skins folder") && SemanticsActions.OnClick in it.config }.positionInRoot.y

    @Test
    fun insertedRowGrowsThenSettles() {
        val mine = user("mine.json", "Mine")
        scene(1000, samples + mine, reduceMotion = false) {
            val before = buttonY()
            liveRows = samples + user("aardvark.json", "Aardvark") + mine
            frames(3)
            val mid = buttonY()
            framesUntilStill(250)
            val after = buttonY()
            assertTrue(after > before + 20f, "the list grew: $before -> $after")
            assertTrue(mid > before && mid < after, "mid-growth is strictly between: $before < $mid < $after")
            assertTrue(text("Aardvark").isNotEmpty())
        }
    }

    @Test
    fun insertedRowUnderReduceMotionDoesNotSlide() {
        val mine = user("mine.json", "Mine")
        scene(1000, samples + mine, reduceMotion = true) {
            val before = buttonY()
            liveRows = samples + user("aardvark.json", "Aardvark") + mine
            framesUntilStill(250)
            val after = buttonY()
            assertTrue(after > before + 20f, "the list grew: $before -> $after")
        }
    }

    @Test
    fun removedRowFoldsAway() {
        val mine = user("mine.json", "Mine")
        scene(1000, samples + mine, reduceMotion = false) {
            val before = buttonY()
            liveRows = samples
            frames(10)
            val mid = buttonY()
            framesUntilStill(250)
            val after = buttonY()
            assertTrue(text("Mine").isEmpty(), "the row is gone")
            assertTrue(mid < before && mid > after, "mid-fold is strictly between: $after < $mid < $before")
        }
    }

    @Test
    fun openMenuStaysOnItsSkinAfterAnInsertAbove() {
        val mine = user("mine.json", "Mine")
        scene(1000, samples + mine, reduceMotion = true) {
            val button = nodes().first { it.described("Actions for Mine") }
            button.config[SemanticsActions.OnClick].action?.invoke()
            frames(30)
            liveRows = samples + user("aardvark.json", "Aardvark") + mine
            framesUntilStill(250)
            val menuY = nodes().first { it.texts().contains("Delete") }.positionInRoot.y
            val mineY = nodes().first { it.described("Actions for Mine") }.positionInRoot.y
            val aardvarkY = nodes().first { it.described("Actions for Aardvark") }.positionInRoot.y
            assertTrue(kotlin.math.abs(menuY - mineY) < kotlin.math.abs(menuY - aardvarkY), "menu at $menuY, Mine at $mineY, Aardvark at $aardvarkY")
        }
    }

    @Test
    fun searchUnderCustomFindsNoFoldedRows() {
        val nav = SettingsNav(selected = SettingsCategoryId.Appearance, query = "neon")
        for ((style, expectCard) in listOf(ThemeStyle.Custom to false, ThemeStyle.Material to true)) onEdt {
            val driver = SceneDriver(ImageComposeScene(1280, 800, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true) {
                        Surface { SettingsContent(SettingsUiState(settings = settings(style), skins = samples), UpdateUiState(), nav, SettingsActions()) }
                    }
                }
            })
            try {
                driver.framesUntilStill(150)
                val appearance = driver.nodes().any { it.texts().contains("Appearance") }
                assertEquals(expectCard, appearance, "$style: Appearance in the sidebar for 'neon'")
            } finally {
                driver.scene.close()
            }
        }
    }
}
