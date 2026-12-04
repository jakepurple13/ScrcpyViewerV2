package com.programmersbox.scrcpyviewer.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.programmersbox.scrcpyviewer.agent.AgentSession
import com.programmersbox.scrcpyviewer.agent.BoardState
import com.programmersbox.scrcpyviewer.agent.ControlRow
import com.programmersbox.scrcpyviewer.agent.RunMode
import com.programmersbox.scrcpyviewer.ui.agents.AgentsActions
import com.programmersbox.scrcpyviewer.ui.agents.AgentsScreen
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import java.nio.file.Files
import java.nio.file.Paths
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertTrue

/** Excluded from the default `jvmTest` run; run with `./gradlew :composeApp:jvmTest -Pscreenshots`. */
class AgentsScreenshotTest {
    private val outDir = Paths.get(System.getProperty("user.dir")).resolve("build/screenshots")
    private val now = Instant.parse("2026-12-04T07:10:00Z").toEpochMilli()

    private val board = BoardState(
        controlling = listOf(
            ControlRow("R5CX12GDWPZ", "Galaxy A15", "claude-code", "Claude Code", RunMode.Background, "tapped “Search”", now - 42_000),
            ControlRow("39121FDJH004AB", "Pixel 8", "codex", "Codex", RunMode.Window, "read logcat", null),
        ),
        connected = listOf(
            AgentSession("s1", "claude-code", Instant.parse("2026-12-04T07:02:00Z"), null),
            AgentSession("s2", "codex", Instant.parse("2026-12-04T06:48:00Z"), null),
        ),
    )

    private fun shot(name: String, mode: ThemeMode, width: Int, content: @Composable () -> Unit) {
        val out = outDir.resolve(name)
        renderToPng(width, 700, out, settleMillis = 1_000) {
            ScrcpyViewerTheme(mode) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) { content() } }
        }
        assertTrue(Files.size(out) > 10_000, "$name should not be blank")
    }

    private fun screen(state: BoardState, pushed: Boolean = false) = @Composable {
        AgentsScreen(
            state, frames = { null }, actions = AgentsActions({}, { _, _ -> }, {}),
            panes = screenshotPanes(pushed = pushed), now = { now },
        )
    }

    @Test
    fun `agents light`() = shot("agents-light.png", ThemeMode.Light, 1100, screen(board))

    @Test
    fun `agents dark`() = shot("agents-dark.png", ThemeMode.Dark, 1100, screen(board))

    @Test
    fun `agents empty`() = shot("agents-light-empty.png", ThemeMode.Light, 1100, screen(BoardState()))

    @Test
    fun `agents phone width list`() = shot("agents-light-phone-list.png", ThemeMode.Light, 360, screen(board))

    @Test
    fun `agents phone width detail`() = shot("agents-light-phone-detail.png", ThemeMode.Light, 360, screen(board, pushed = true))
}
