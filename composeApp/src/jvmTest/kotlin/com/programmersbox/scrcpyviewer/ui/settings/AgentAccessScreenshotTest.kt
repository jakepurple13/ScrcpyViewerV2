package com.programmersbox.scrcpyviewer.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.agent.ActivityEvent
import com.programmersbox.scrcpyviewer.agent.AgentConfigStatus
import com.programmersbox.scrcpyviewer.agent.AgentSession
import com.programmersbox.scrcpyviewer.agent.AgentSettings
import com.programmersbox.scrcpyviewer.agent.ServerState
import com.programmersbox.scrcpyviewer.actions.AiTool
import com.programmersbox.scrcpyviewer.state.Settings
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.update.UpdateUiState
import java.nio.file.Files
import java.nio.file.Paths
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Settings › AI with agent access off, and on at each tab, at 360, 700 and 1000 dp windows
 * (`build/screenshots/agent-access-*`).
 */
class AgentAccessScreenshotTest {
    private val outDir = Paths.get(System.getProperty("user.dir")).resolve("build/screenshots")

    private val now = Instant.now()
    private val on = SettingsUiState(
        settings = Settings(agent = AgentSettings(enabled = true, key = "sv_abcdefghijklmnopqrstuvwxyz3f9a", extraSecretNames = listOf("X-Api-Key"))),
        agent = AgentUiState(
            server = ServerState.Listening(47321, fellBack = false),
            sessions = listOf(AgentSession("1", "claude-code", now, now), AgentSession("2", "codex", now, now.minusSeconds(60))),
            activity = listOf(
                ActivityEvent(now.minusSeconds(30), "claude-code", "list_requests", "com.example.shop · status ≥ 400 → 2 requests", false),
                ActivityEvent(now.minusSeconds(20), "codex", "search", "\"checkout\" in api.example.com → 14 requests", false),
                ActivityEvent(now.minusSeconds(10), null, "auth", "Refused (wrong key)", true, count = 3),
                ActivityEvent(now, "claude-code", "start_capture", "com.example.shop on S6003L", false),
            ),
            tools = listOf(
                AgentToolRow(AiTool.Claude, AgentConfigStatus.Added),
                AgentToolRow(AiTool.Gemini, AgentConfigStatus.NeedsUpdate),
                AgentToolRow(AiTool.Codex, AgentConfigStatus.Added),
                AgentToolRow(AiTool.Grok, AgentConfigStatus.NotAdded),
            ),
            snippet = "{}",
        ),
    )

    /** Opens Settings › AI's [label] tab, found by its description. */
    private fun ImageComposeScene.openTab(label: String) {
        fun walk(n: SemanticsNode): List<SemanticsNode> = listOf(n) + n.children.flatMap(::walk)
        val tab = semanticsOwners.flatMap { walk(it.unmergedRootSemanticsNode) }.first { n ->
            n.config.getOrNull(SemanticsProperties.Role) == Role.Tab &&
                n.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
        }
        tab.config[SemanticsActions.OnClick].action?.invoke()
    }

    private fun shot(name: String, window: Int, height: Int, state: SettingsUiState, tab: String? = null) = onEdt {
        val content = window - 61
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(window, height)
        }
        val scene = ImageComposeScene(content, height, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                    Surface {
                        Box(Modifier.width(content.dp).height(height.dp)) {
                            SettingsContent(state, UpdateUiState(), SettingsNav(selected = SettingsCategoryId.Ai), SettingsActions())
                        }
                    }
                }
            }
        }
        try {
            var t = 0L
            repeat(120) { scene.render(t).close(); t += 16_000_000 }
            if (tab != null) {
                scene.openTab(tab)
                repeat(120) { scene.render(t).close(); t += 16_000_000 }
            }
            val image = scene.render(t)
            val out = outDir.resolve(name)
            Files.createDirectories(out.parent)
            Files.write(out, image.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes)
        } finally {
            scene.close()
        }
    }

    /**
     * The group switch (off, mixed, on) beside the themed Switch (off, on) in each style, neon on so the glow shows
     * (`build/screenshots/agent-mixed-switch-<style>.png`).
     */
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    @Test
    fun mixedSwitchInEveryStyle() {
        for (style in com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle.entries) onEdt {
            val theme = com.programmersbox.scrcpyviewer.ui.theme.AppTheme(mode = ThemeMode.Dark, style = style, neon = true)
            val scene = ImageComposeScene(420, 80, Density(1f)) {
                ScrcpyViewerTheme(theme) {
                    CompositionLocalProvider(LocalReduceMotion provides true) {
                        Surface {
                            androidx.compose.foundation.layout.Row(
                                Modifier.padding(16.dp),
                                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp),
                                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                            ) {
                                for (s in listOf(ToggleableState.Off, ToggleableState.Indeterminate, ToggleableState.On)) {
                                    MixedSwitch(s, rememberMixedSwitchLook(s), onClick = {})
                                }
                                com.programmersbox.scrcpyviewer.ui.theme.Switch(checked = false, onCheckedChange = null)
                                com.programmersbox.scrcpyviewer.ui.theme.Switch(checked = true, onCheckedChange = null)
                            }
                        }
                    }
                }
            }
            try {
                var t = 0L
                repeat(30) { scene.render(t).close(); t += 16_000_000 }
                val states = mutableListOf<ToggleableState>()
                fun walk(node: SemanticsNode) {
                    node.config.getOrNull(SemanticsProperties.ToggleableState)?.let { states += it }
                    node.children.forEach(::walk)
                }
                scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
                assertEquals(
                    listOf(ToggleableState.Off, ToggleableState.Indeterminate, ToggleableState.On),
                    states.take(3), "$style: the group switch's three states",
                )
                val out = outDir.resolve("agent-mixed-switch-${style.name.lowercase()}.png")
                Files.createDirectories(out.parent)
                Files.write(out, scene.render(t).encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes)
            } finally {
                scene.close()
            }
        }
    }

    @Test
    fun renders() {
        for ((window, height) in listOf(360 to 3200, 700 to 2000, 1000 to 1400)) {
            shot("agent-access-$window-off.png", window, 800, SettingsUiState())
            shot("agent-access-$window-on.png", window, height, on)
            shot("agent-access-$window-phone.png", window, height, on, tab = "Phone")
            shot("agent-access-$window-network.png", window, height, on, tab = "Network")
            shot("agent-access-$window-connection.png", window, height, on, tab = "Connection")
        }
    }
}
