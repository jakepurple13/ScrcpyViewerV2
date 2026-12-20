package com.programmersbox.scrcpyviewer.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A call site that imports a Material control the skins restyle silently skips the skin. Use the same-name wrapper in
 * `ui.theme` instead (no import needed from other packages that import `ui.theme.*`, or import the wrapper).
 */
class StyledImportsTest {
    private val moved = listOf(
        "IconButton", "IconToggleButton", "FilledIconButton", "RadioButton", "Slider", "Tab", "PrimaryTabRow",
        "PrimaryScrollableTabRow", "SegmentedButton", "SingleChoiceSegmentedButtonRow", "DropdownMenu",
        "DropdownMenuItem", "CircularProgressIndicator", "LinearProgressIndicator", "Badge", "SnackbarHost",
        "Button", "OutlinedButton", "FilledTonalButton", "TextButton", "Switch", "Checkbox", "OutlinedTextField",
        "AlertDialog", "FilterChip", "AssistChip",
    )
    private val import = Regex("""^import androidx\.compose\.material3\.(${moved.joinToString("|")})\s*$""")
    private val sliderState = "import androidx.compose.material3.SliderState"
    private val wrappers = "core/ui/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/theme/"

    @Test
    fun `no moved Material control is imported outside the wrappers`() {
        val root = File("..").canonicalFile
        val offenders = root.walkTopDown()
            .onEnter { it.name != "build" && it.name != ".git" && it.name != "worktrees" && !it.name.startsWith(".gradle") }
            .filter { it.isFile && it.extension == "kt" }
            .filter { it.invariantSeparatorsPath.contains("/src/jvmMain/") }
            .filter { !it.relativeTo(root).invariantSeparatorsPath.startsWith(wrappers) }
            .flatMap { file ->
                val lines = file.readLines()
                // PalettePicker uses the SliderState overload with its own thumb and track.
                val keepSlider = lines.any { it.trim() == sliderState }
                lines.mapIndexedNotNull { i, line ->
                    val name = import.matchEntire(line.trim())?.groupValues?.get(1) ?: return@mapIndexedNotNull null
                    if (name == "Slider" && keepSlider) null else "${file.relativeTo(root).invariantSeparatorsPath}:${i + 1}"
                }
            }
            .toList()
        assertEquals(emptyList(), offenders, "import the ui.theme wrapper instead of Material's control")
    }
}
