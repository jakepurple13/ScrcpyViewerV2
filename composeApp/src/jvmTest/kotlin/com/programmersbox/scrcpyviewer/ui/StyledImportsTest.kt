package com.programmersbox.scrcpyviewer.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A call site that uses a Material control the skins restyle silently skips the skin. Use the same-name wrapper in
 * `ui.theme` instead. Imports (plain, aliased, wildcard) and fully qualified calls are all caught.
 */
class StyledImportsTest {
    private val wrappers = "core/ui/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/theme/"

    @Test
    fun `no moved Material control is used outside the wrappers`() {
        val root = File("..").canonicalFile
        assertTrue(File(root, wrappers).isDirectory, "run from composeApp: $wrappers not found under $root")
        val files = root.walkTopDown()
            .onEnter { it.name != "build" && it.name != ".git" && it.name != "worktrees" && !it.name.startsWith(".gradle") }
            .filter { it.isFile && it.extension == "kt" && it.invariantSeparatorsPath.contains("/src/jvmMain/") }
            .filter { !it.relativeTo(root).invariantSeparatorsPath.startsWith(wrappers) }
            .toList()
        assertTrue(files.size > 100, "scan found only ${files.size} jvmMain files under $root")
        val offenders = files.flatMap { file ->
            val rel = file.relativeTo(root).invariantSeparatorsPath
            StyledImportsMatcher.violations(file.readLines()).map { "$rel:$it" }
        }
        assertEquals(emptyList(), offenders, "use the ui.theme wrapper instead of Material's control")
    }

    @Test
    fun `matcher flags what it should and passes what it should`() {
        fun v(vararg lines: String) = StyledImportsMatcher.violations(lines.toList())
        val m = "import androidx.compose.material3"
        assertEquals(listOf(1), v("$m.Button"))
        assertEquals(listOf(1), v("$m.Button as MButton"))
        assertEquals(listOf(1), v("$m.*"))
        assertEquals(listOf(2), v("fun f() {", "    androidx.compose.material3.IconButton(onClick = {}) {}"))
        assertEquals(listOf(1), v("$m.Slider"))
        assertEquals(emptyList(), v("$m.Slider", "$m.SliderState"))
        assertEquals(emptyList(), v("$m.ButtonDefaults"))
        assertEquals(emptyList(), v("$m.ButtonColors", "$m.Text", "$m.MaterialTheme"))
        assertEquals(emptyList(), v("val c = androidx.compose.material3.ButtonDefaults.buttonColors()"))
        assertEquals(emptyList(), v("import com.programmersbox.scrcpyviewer.ui.theme.Button"))
    }
}

internal object StyledImportsMatcher {
    private val moved = listOf(
        "IconButton", "IconToggleButton", "FilledIconButton", "RadioButton", "Slider", "Tab", "PrimaryTabRow",
        "PrimaryScrollableTabRow", "SegmentedButton", "SingleChoiceSegmentedButtonRow", "DropdownMenu",
        "DropdownMenuItem", "CircularProgressIndicator", "LinearProgressIndicator", "Badge", "SnackbarHost",
        "Button", "OutlinedButton", "FilledTonalButton", "TextButton", "Switch", "Checkbox", "OutlinedTextField",
        "AlertDialog", "FilterChip", "AssistChip",
    )
    private val names = moved.joinToString("|")
    private val import = Regex("""^import androidx\.compose\.material3\.($names)(\s+as\s+\w+)?\s*$""")
    private val wildcard = Regex("""^import androidx\.compose\.material3\.\*\s*$""")
    private val qualifiedCall = Regex("""androidx\.compose\.material3\.($names)\s*\(""")
    private const val SLIDER_STATE = "import androidx.compose.material3.SliderState"

    /** 1-based line numbers that use a moved Material control. */
    fun violations(lines: List<String>): List<Int> {
        // A file using the SliderState overload keeps Material's Slider (its own thumb and track).
        val keepSlider = lines.any { it.trim() == SLIDER_STATE }
        return lines.mapIndexedNotNull { i, raw ->
            val line = raw.trim()
            val bad = when {
                line.startsWith("import ") -> {
                    val name = import.matchEntire(line)?.groupValues?.get(1)
                    wildcard.matches(line) || (name != null && !(name == "Slider" && keepSlider))
                }
                else -> qualifiedCall.containsMatchIn(line)
            }
            if (bad) i + 1 else null
        }
    }
}
