package com.programmersbox.scrcpyviewer.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.programmersbox.scrcpyviewer.agent.AppQuestion
import com.programmersbox.scrcpyviewer.agent.createQuestion
import com.programmersbox.scrcpyviewer.agent.deleteQuestion
import com.programmersbox.scrcpyviewer.ui.agents.AppQuestionDialog
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import java.nio.file.Files
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertTrue

/** Excluded from the default `jvmTest` run; run with `./gradlew :composeApp:jvmTest -Pscreenshots`. */
class AppQuestionScreenshotTest {
    private val outDir = Paths.get(System.getProperty("user.dir")).resolve("build/screenshots")

    private fun shots(name: String, question: AppQuestion) {
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) for (width in listOf(360, 1000)) {
            val file = "agent-question-$name-${mode.name.lowercase()}-$width.png"
            val out = outDir.resolve(file)
            renderToPng(width, 640, out, settleMillis = 1_000) {
                ScrcpyViewerTheme(mode) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                        AppQuestionDialog(question.copy(id = 1), { _, _ -> }, motion = false)
                    }
                }
            }
            assertTrue(Files.size(out) > 5_000, "$file should not be blank")
        }
    }

    @Test
    fun create() = shots("create", createQuestion("claude-code", "Pixel 9 Android 15", 1_932_735_283, "Android 15"))

    @Test
    fun delete() = shots("delete", deleteQuestion("claude-code", "Pixel 9 Android 15"))
}
