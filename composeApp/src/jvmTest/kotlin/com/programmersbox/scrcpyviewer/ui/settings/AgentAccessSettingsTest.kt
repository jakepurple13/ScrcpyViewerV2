package com.programmersbox.scrcpyviewer.ui.settings

import com.programmersbox.scrcpyviewer.ui.bugreport.FakeTraceTool

import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.actions.AiSkillInstaller
import com.programmersbox.scrcpyviewer.actions.AiTool
import com.programmersbox.scrcpyviewer.agent.ActivityEvent
import com.programmersbox.scrcpyviewer.agent.AgentAccess
import com.programmersbox.scrcpyviewer.agent.AgentConfigStatus
import com.programmersbox.scrcpyviewer.agent.AgentGroup
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.SwitchKind
import com.programmersbox.scrcpyviewer.agent.withGroup
import com.programmersbox.scrcpyviewer.agent.withSwitch
import com.programmersbox.scrcpyviewer.agent.ChangeLevel
import com.programmersbox.scrcpyviewer.agent.level
import com.programmersbox.scrcpyviewer.agent.withAllChanges
import com.programmersbox.scrcpyviewer.agent.withLevel
import com.programmersbox.scrcpyviewer.agent.AgentSession
import com.programmersbox.scrcpyviewer.agent.AgentSettings
import com.programmersbox.scrcpyviewer.agent.AgentToolConfigs
import com.programmersbox.scrcpyviewer.agent.ServerState
import com.programmersbox.scrcpyviewer.agent.StubAgentToolConfigs
import com.programmersbox.scrcpyviewer.presets.PresetStore
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.state.Settings
import com.programmersbox.scrcpyviewer.telemetry.Telemetry
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.endlessAnimationsHeld
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.update.UpdateUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Settings › AI › Let AI agents use network captures. */
class AgentAccessSettingsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val dir = Files.createTempDirectory("agent-settings")
    private val settings = AppSettings(dir.resolve("settings.json"))

    private class FakeAccess(override val configs: AgentToolConfigs = StubAgentToolConfigs) : AgentAccess {
        override val state = MutableStateFlow<ServerState>(ServerState.Off)
        override val sessions = MutableStateFlow<List<AgentSession>>(emptyList())
        override val activity = MutableStateFlow<List<ActivityEvent>>(emptyList())
        var disconnects = 0
        override fun disconnectAll() {
            disconnects++
        }
    }

    private fun vm(access: AgentAccess = FakeAccess()) = SettingsViewModel(
        settings, PresetStore(dir.resolve("presets.json"), scope),
        object : SettingsAdb {
            override fun bundledAdb(): Path = dir.resolve("adb")
            override suspend fun version(path: Path): String? = null
            override fun restartTracker() = Unit
        },
        AiSkillInstaller(dir.resolve("home"), dir.resolve("inbox"), dir.resolve("actions.json")), Telemetry.Noop, access, FakeTraceTool(), com.programmersbox.scrcpyviewer.ui.settings.testSkins(scope), com.programmersbox.scrcpyviewer.ui.settings.NoSettingsDialogs, com.programmersbox.scrcpyviewer.skins.editor.SkinEditorWindows(), scope,
    )

    private fun <T> StateFlow<T>.await(until: (T) -> Boolean): T = runBlocking { withTimeout(5_000) { first(until) } }

    // The view model.

    @Test
    fun turningOnMakesTheKeyOnceAndKeepsIt() {
        val vm = vm()
        assertNull(settings.settings.value.agent.key)
        vm.setAgentEnabled(true)
        val key = assertNotNull(settings.settings.value.agent.key)
        assertTrue(key.startsWith("sv_"))
        vm.setAgentEnabled(false)
        vm.setAgentEnabled(true)
        assertEquals(key, settings.settings.value.agent.key)
        vm.newAgentKey()
        assertNotEquals(key, settings.settings.value.agent.key)
    }

    @Test
    fun portOutsideTheRangeIsIgnored() {
        val vm = vm()
        vm.setAgentPort(80)
        assertEquals(47321, settings.settings.value.agent.port)
        vm.setAgentPort(70000)
        assertEquals(47321, settings.settings.value.agent.port)
        vm.setAgentPort(50123)
        assertEquals(50123, settings.settings.value.agent.port)
        assertEquals("Use a port from 1024 to 65535", agentPortError("80"))
        assertEquals("Use a port from 1024 to 65535", agentPortError(""))
        assertNull(agentPortError("1024"))
        assertNull(agentPortError("65535"))
    }

    @Test
    fun secretNamesAreCleanedAndNotRepeated() {
        val vm = vm()
        vm.addAgentSecretName(" ?X-Api-Key ")
        vm.addAgentSecretName("x-api-key")
        vm.addAgentSecretName("Authorization")
        vm.addAgentSecretName("two words")
        vm.addAgentSecretName("")
        assertEquals(listOf("X-Api-Key"), settings.settings.value.agent.extraSecretNames)
        vm.removeAgentSecretName("X-Api-Key")
        assertEquals(emptyList(), settings.settings.value.agent.extraSecretNames)
    }

    @Test
    fun theOtherSwitchesPersist() {
        val vm = vm()
        vm.setAllAgentChanges(ChangeLevel.Allow)
        vm.setAgentSwitch(AgentSwitch.AllApps, true)
        vm.setAgentSwitch(AgentSwitch.ClearSave, false)
        vm.setAgentHideSecrets(false)
        vm.setAgentBodyLimit(256)
        vm.setAgentBodyLimit(100)
        vm.setAgentPortFallback(false)
        vm.setAgentNotifyControl(false)
        assertEquals(
            AgentSettings(hideSecrets = false, bodyLimitKb = 256, portFallback = false, notifyControl = false)
                .withAllChanges(ChangeLevel.Allow).withSwitch(AgentSwitch.AllApps, true).withSwitch(AgentSwitch.ClearSave, false),
            settings.settings.value.agent,
        )
    }

    @Test
    fun stateFollowsTheServerAndDisconnectAllReachesIt() {
        val access = FakeAccess()
        val vm = vm(access)
        access.state.value = ServerState.Listening(47321, fellBack = false)
        assertEquals(ServerState.Listening(47321, false), vm.state.await { it.agent.server is ServerState.Listening }.agent.server)
        vm.disconnectAgents()
        assertEquals(1, access.disconnects)
    }

    @Test
    fun toolRowsAndSnippetFollowTheListeningPortAndKey() {
        val urls = mutableListOf<String>()
        val configs = object : AgentToolConfigs by StubAgentToolConfigs {
            override fun status(tool: AiTool, url: String, key: String): AgentConfigStatus {
                urls += url
                return if (url.contains("50000")) AgentConfigStatus.Added else AgentConfigStatus.NeedsUpdate
            }
        }
        val access = FakeAccess(configs)
        val vm = vm(access)
        vm.setAgentEnabled(true)
        access.state.value = ServerState.Listening(50000, fellBack = true)
        val s = vm.state.await { it.agent.tools.all { r -> r.status == AgentConfigStatus.Added } }
        assertTrue(s.agent.snippet.contains("http://127.0.0.1:50000/mcp"))
        assertTrue(s.agent.snippet.contains(settings.settings.value.agent.key!!))
    }

    @Test
    fun addToToolsReportsEachTool() {
        val vm = vm()
        vm.setAgentEnabled(true)
        vm.addAgentToTools(AiTool.entries)
        val result = assertNotNull(vm.state.await { it.agent.addResult != null }.agent.addResult)
        assertEquals(AiTool.entries.map { it.label }, result.map { it.label })
        assertTrue(result.all { it.error == StubAgentToolConfigs.NOT_YET })
        vm.dismissAgentAddResult()
        assertNull(vm.state.await { it.agent.addResult == null }.agent.addResult)
    }

    @Test
    fun addWritesOnlyTheCheckedToolsAndCreatesNoOtherFolders() {
        val home = dir.resolve("home")
        Files.createDirectories(home.resolve(".claude"))
        val vm = vm(FakeAccess(com.programmersbox.scrcpyviewer.actions.AgentConfigInstaller(home)))
        vm.setAgentEnabled(true)
        val rows = vm.state.await { s -> s.agent.tools.any { it.found } }.agent.tools
        assertEquals(setOf(AiTool.Claude), agentPreChecked(rows))
        vm.addAgentToTools(listOf(AiTool.Claude))
        val result = assertNotNull(vm.state.await { it.agent.addResult != null }.agent.addResult)
        assertEquals(listOf(AgentAddLine("Claude Code")), result)
        assertTrue(Files.exists(home.resolve(".claude.json")))
        listOf(".gemini", ".codex", ".grok").forEach { assertFalse(Files.exists(home.resolve(it)), it) }
        val after = vm.state.await { s -> s.agent.tools.first { it.tool == AiTool.Claude }.status == AgentConfigStatus.Added }.agent.tools
        assertEquals(emptySet(), agentPreChecked(after), "an added tool starts unchecked")
    }

    @Test
    fun updateActsOnlyOnToolsThatHaveTheEntry() {
        val home = dir.resolve("home")
        val vm = vm(FakeAccess(com.programmersbox.scrcpyviewer.actions.AgentConfigInstaller(home)))
        vm.setAgentEnabled(true)
        vm.state.await { s -> s.settings.agent.key != null }
        vm.updateAgentTool(AiTool.Gemini)
        Thread.sleep(200)
        assertNull(vm.state.value.agent.addResult)
        assertFalse(Files.exists(home.resolve(".gemini")))
    }

    @Test
    fun addLineShowsTheNoteOnlyOnSuccess() {
        assertEquals("✓ Codex · Made it private", agentAddLineText(AgentAddLine("Codex", note = "Made it private")))
        assertEquals("✗ Codex: broken", agentAddLineText(AgentAddLine("Codex", error = "broken", note = "x")))
    }

    @Test
    fun removeFromToolUsesTheRealInstallerInATempHome() {
        val installer = com.programmersbox.scrcpyviewer.actions.AgentConfigInstaller(dir.resolve("home"))
        val vm = vm(FakeAccess(installer))
        vm.setAgentEnabled(true)
        vm.addAgentToTools(AiTool.entries)
        vm.state.await { it.agent.addResult != null }
        vm.dismissAgentAddResult()
        assertTrue(vm.state.await { it.agent.tools.all { r -> r.status == AgentConfigStatus.Added } }.agent.tools.isNotEmpty())
        vm.removeAgentFromTool(AiTool.Codex)
        val s = vm.state.await { it.agent.tools.first { r -> r.tool == AiTool.Codex }.status == AgentConfigStatus.NotAdded }
        assertEquals(AgentConfigStatus.Added, s.agent.tools.first { it.tool == AiTool.Claude }.status)
        assertNull(s.agent.addResult)
    }

    @Test
    fun statusCopy() {
        assertEquals("Off", agentStatusText(false, ServerState.Listening(1, false), 0, 47321))
        assertEquals("Listening on 127.0.0.1:47321 · 2 tools connected", agentStatusText(true, ServerState.Listening(47321, false), 2, 47321))
        assertEquals("Listening on 127.0.0.1:47321 · 1 tool connected", agentStatusText(true, ServerState.Listening(47321, false), 1, 47321))
        assertTrue(agentStatusText(true, ServerState.Listening(50000, true), 0, 47321).startsWith("47321 was taken; listening on 50000"))
        assertEquals("Port 47321 is in use by another app. Pick another port.", agentStatusText(true, ServerState.Failed("Port 47321 is in use by another app. Pick another port."), 0, 47321))
        assertEquals("Tools set up for 47321 need Update.", agentFallbackNote(47321))
        assertEquals("sv_••••••••3f9a", maskedAgentKey("sv_abcdefghijklmnop3f9a"))
    }

    @Test
    fun activityIsNewestFirst() {
        val a = ActivityEvent(Instant.parse("2026-12-01T10:00:00Z"), "claude-code", "list_requests", "2 requests", false)
        val b = ActivityEvent(Instant.parse("2026-12-01T10:00:05Z"), null, "auth", "Refused (wrong key)", true, count = 3)
        assertEquals(listOf(b, a), agentActivityShown(listOf(a, b)))
        assertEquals(" · 3 times", activityCount(3))
        assertEquals("", activityCount(1))
    }

    @Test
    fun aRepeatedRefusalKeepsItsId() {
        val log = com.programmersbox.scrcpyviewer.agent.AgentActivity()
        val t = Instant.parse("2026-12-01T10:00:00Z")
        log.record(ActivityEvent(t, null, "connect", "Refused (wrong key)", true))
        val first = log.events.value.single()
        log.record(ActivityEvent(t.plusSeconds(1), null, "connect", "Refused (wrong key)", true))
        val again = log.events.value.single()
        assertNotEquals(0L, first.id)
        assertEquals(first.id, again.id)
        assertEquals(2, again.count)
        log.record(ActivityEvent(t.plusSeconds(2), "codex", "ping", "ok", false))
        assertNotEquals(first.id, log.events.value.last().id)
    }

    @Test
    fun aBurstOfActivityReachesSettingsAFewTimes() {
        val access = FakeAccess()
        val vm = vm(access)
        val seen = mutableListOf<Int>()
        val job = kotlinx.coroutines.CoroutineScope(Dispatchers.Default).launch {
            vm.state.collect { s -> if (seen.lastOrNull() != s.agent.activity.size) seen += s.agent.activity.size }
        }
        try {
            val t = Instant.parse("2026-12-01T10:00:00Z")
            repeat(1000) { i ->
                access.activity.value = access.activity.value + ActivityEvent(t.plusMillis(i.toLong()), "codex", "call$i", "s", false, id = i + 1L)
            }
            vm.state.await { it.agent.activity.size == 1000 }
            // The first value at once, then at most one every 250 ms: a burst a few hundred ms long gives a handful.
            assertTrue(seen.size <= 6, "state updates for 1,000 events: ${seen.size}")
        } finally {
            job.cancel()
        }
    }

    @Test
    fun aBurstOfCallsStampsSessionsInSettingsAFewTimes() {
        val access = FakeAccess()
        val vm = vm(access)
        val seen = mutableListOf<Instant?>()
        val job = kotlinx.coroutines.CoroutineScope(Dispatchers.Default).launch {
            vm.state.collect { s ->
                val last = s.agent.sessions.singleOrNull()?.lastCallAt
                if (seen.lastOrNull() != last) seen += last
            }
        }
        try {
            val t = Instant.parse("2026-12-01T10:00:00Z")
            repeat(1000) { i ->
                access.sessions.value = listOf(AgentSession("s1", "codex", t, lastCallAt = t.plusMillis(i + 1L)))
            }
            vm.state.await { it.agent.sessions.singleOrNull()?.lastCallAt == t.plusMillis(1000) }
            // Each call stamps the session; Settings redraws at most every 250 ms, not per call.
            assertTrue(seen.size <= 6, "state updates for 1,000 calls: ${seen.size}")
        } finally {
            job.cancel()
        }
    }

    @Test
    fun uiStateNeverPrintsTheKey() {
        val key = "sv_abcdefghijklmnopqrstuvwxyz3f9a"
        val state = SettingsUiState(settings = Settings(agent = AgentSettings(key = key)), agent = AgentUiState(snippet = "Bearer $key"))
        assertFalse(key in state.toString())
        assertFalse(key in state.agent.toString())
    }

    @Test
    fun searchFindsAgentAccess() {
        for (q in listOf("mcp", "agent", "claude", "codex", "gemini", "port", "key")) {
            val hit = searchSettings(settingsCategories, q).firstOrNull { it.category.id == SettingsCategoryId.Ai }
            assertNotNull(hit, q)
            assertTrue("agent-access" in hit.entries.map { it.id }, q)
        }
        // The AI skill keeps its own row, shown with access off too, so a search for it lands on a visible row.
        assertEquals(listOf("ai-skill", "agent-access"), settingsCategories.single { it.id == SettingsCategoryId.Ai }.entries.map { it.id })
        val skill = assertNotNull(searchSettings(settingsCategories, "skill").firstOrNull { it.category.id == SettingsCategoryId.Ai })
        assertEquals("ai-skill", skill.entries.first().id)
    }

    // Scenes.

    private val on = Settings(agent = AgentSettings(enabled = true, key = "sv_abcdefghijklmnopqrstuvwxyz3f9a"))
    private val listening = AgentUiState(
        server = ServerState.Listening(47321, fellBack = false),
        sessions = listOf(
            AgentSession("1", "claude-code", Instant.now(), null),
            AgentSession("2", "codex", Instant.now(), null),
        ),
        activity = listOf(
            ActivityEvent(Instant.parse("2026-12-01T10:00:00Z"), "claude-code", "list_requests", "com.example.shop → 2 requests", false),
            ActivityEvent(Instant.parse("2026-12-01T10:00:05Z"), null, "auth", "Refused (wrong key)", true, count = 3),
        ),
        snippet = "{}",
    )

    private fun scene(
        state: () -> SettingsUiState,
        actions: SettingsActions = SettingsActions(),
        reduceMotion: Boolean = false,
        height: Int = 2400,
        block: SceneDriver.() -> Unit,
    ) = onEdt {
        val driver = SceneDriver(ImageComposeScene(1280, height, Density(1f), endlessAnimationsHeld) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides reduceMotion) {
                    Surface { SettingsContent(state(), UpdateUiState(), SettingsNav(selected = SettingsCategoryId.Ai), actions) }
                }
            }
        })
        try {
            driver.framesUntilStill(60)
            driver.block()
        } finally {
            driver.scene.close()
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

    private fun SemanticsNode.texts() =
        config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            listOfNotNull(config.getOrNull(SemanticsProperties.EditableText)?.text)
    private fun SemanticsNode.has(label: String): Boolean = texts().any { label in it } || children.any { it.has(label) }
    private fun SceneDriver.text(label: String) = nodes().filter { n -> n.texts().any { label in it } }
    private fun SceneDriver.shown(label: String) = text(label).any { it.boundsInRoot.height > 0f }

    private fun SemanticsNode.described(label: String): Boolean =
        config.getOrNull(SemanticsProperties.ContentDescription)?.any { label in it } == true

    /** Opens the [label] tab of Settings › AI (named by its description, as narrow tabs show only an icon). */
    private fun SceneDriver.tab(label: String) {
        val node = assertNotNull(
            nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab && it.described(label) },
            "no $label tab",
        )
        node.config[SemanticsActions.OnClick].action?.invoke()
        framesUntilStill(60)
    }

    private fun SceneDriver.groupSwitch(group: AgentGroup = AgentGroup.Capture): SemanticsNode = assertNotNull(
        nodes().firstOrNull { it.described("All ${group.title} tools") && SemanticsProperties.ToggleableState in it.config },
        "no switch for ${group.title}",
    )

    /** The row of [s]'s own switch. */
    private fun SceneDriver.toolSwitch(s: AgentSwitch): SemanticsNode = assertNotNull(
        nodes().firstOrNull { SemanticsProperties.ToggleableState in it.config && it.has(s.title) && !it.described("All ") },
        "no switch row for ${s.title}",
    )

    /** The [l] segment of [s]'s Off / Ask / Allow. */
    private fun SceneDriver.segment(s: AgentSwitch, l: ChangeLevel): SemanticsNode = assertNotNull(
        nodes().firstOrNull { it.described("${s.title}: ${l.name}") && SemanticsActions.OnClick in it.config },
        "no ${l.name} for ${s.title}",
    )

    /** The level [s]'s row shows selected. */
    private fun SceneDriver.level(s: AgentSwitch): ChangeLevel = assertNotNull(
        ChangeLevel.entries.firstOrNull { l ->
            nodes().any { it.described("${s.title}: ${l.name}") && it.config.getOrNull(SemanticsProperties.Selected) == true }
        },
        "no level selected for ${s.title}",
    )

    private fun SceneDriver.click(label: String) {
        val node = assertNotNull(nodes().lastOrNull { SemanticsActions.OnClick in it.config && it.has(label) }, "no $label to click")
        node.config[SemanticsActions.OnClick].action?.invoke()
        framesUntilStill(60)
    }

    @Test
    fun offShowsOnlyTheSwitchAndOff() = scene({ SettingsUiState(settings = Settings()) }) {
        assertTrue(shown(AGENT_ACCESS_TITLE))
        assertTrue(text("Off").isNotEmpty(), "the status line")
        val row = assertNotNull(nodes().lastOrNull { SemanticsProperties.ToggleableState in it.config && it.has(AGENT_ACCESS_TITLE) })
        assertEquals(ToggleableState.Off, row.config[SemanticsProperties.ToggleableState])
        for (group in listOf("AI tools", "Overview", "Recent activity", "Access key", "Read captures")) {
            assertFalse(shown(group), "$group is hidden while off")
        }
    }

    @Test
    fun theSwitchCallsBack() {
        val calls = mutableListOf<Boolean>()
        scene({ SettingsUiState(settings = Settings()) }, SettingsActions(onAgentEnabled = { calls += it })) {
            click(AGENT_ACCESS_TITLE)
            assertEquals(listOf(true), calls)
        }
    }

    @Test
    fun onShowsEveryTab() = scene({ SettingsUiState(settings = on, agent = listening) }) {
        assertTrue(shown("Listening on 127.0.0.1:47321 · 2 tools connected"))
        // Overview.
        for (label in listOf(
            "Tools on", "33 of 36", "Server", "Listening", "AI tools", "2 connected", "Set every change tool at once",
            "All ask", "All allow", "Preview the prompt", "Claude Code", "Gemini CLI", "Codex", "Grok CLI", "Add to an AI tool…",
            "Copy settings", "Recent activity", "Disconnect all",
        )) {
            assertTrue(shown(label), "Overview: $label")
        }
        for (label in listOf("Read captures", "Access key", "Hide secrets")) assertFalse(shown(label), "not on Overview: $label")
        tab("Network")
        for (label in listOf(
            "Network capture", "1 allowed · 3 on · 1 off", "Read captures", "Start, stop and pick apps", "Watch every app",
            "Clear and save captures", "Copy as curl or mosquitto_pub", "Reads", "Private data", "Changes", "What agents see in captures", "Hide secrets",
            "Authorization", "?api_key", "Largest body an agent reads", "64 KB",
            "Network conditions",
        )) {
            assertTrue(shown(label), "Network: $label")
        }
        tab("Connection")
        for (label in listOf(
            "Port", "Use a free port if this one is taken", "Access key", "sv_••••••••3f9a",
        )) {
            assertTrue(shown(label), "Connection: $label")
        }
    }

    @Test
    fun `group switch shows mixed when some tools are off`() {
        val s = on.copy(agent = on.agent.withSwitch(AgentSwitch.Export, false))
        scene({ SettingsUiState(settings = s, agent = listening) }) {
            tab("Network")
            assertEquals(ToggleableState.Indeterminate, groupSwitch().config[SemanticsProperties.ToggleableState])
            // Watch every app starts off, and Copy as curl is off here.
            assertTrue(shown("1 allowed · 2 on · 2 off"))
            assertEquals(ToggleableState.Off, toolSwitch(AgentSwitch.Export).config[SemanticsProperties.ToggleableState])
            assertEquals(ToggleableState.On, toolSwitch(AgentSwitch.CaptureRead).config[SemanticsProperties.ToggleableState])
        }
    }

    @Test
    fun `group count says all on and all off`() {
        val allOn = on.copy(agent = on.agent.withGroup(AgentGroup.Capture, true))
        scene({ SettingsUiState(settings = allOn, agent = listening) }) {
            tab("Network")
            assertTrue(shown("1 allowed · 1 asks · 3 on"), "Watch every app comes on at Ask, never past it")
            assertEquals(ToggleableState.On, groupSwitch().config[SemanticsProperties.ToggleableState])
        }
        val allOff = on.copy(agent = on.agent.withGroup(AgentGroup.Capture, false))
        scene({ SettingsUiState(settings = allOff, agent = listening) }) {
            tab("Network")
            assertTrue(shown("All off"))
            assertEquals(ToggleableState.Off, groupSwitch().config[SemanticsProperties.ToggleableState])
        }
        assertEquals("All 4 on", groupCountText(emptyList(), 4, 0))
        assertEquals("2 of 3 on", groupCountText(emptyList(), 2, 1))
        assertEquals("All off", groupCountText(emptyList(), 0, 3))
        assertEquals("2 allowed · 2 on · 1 off", groupCountText(listOf(ChangeLevel.Allow, ChangeLevel.Allow, ChangeLevel.Off), 2, 0))
        assertEquals("1 asks · 1 on", groupCountText(listOf(ChangeLevel.Ask), 1, 0))
        assertEquals("All off", groupCountText(listOf(ChangeLevel.Off), 0, 2))
    }

    @Test
    fun `group switch turns all on when mixed`() {
        val calls = mutableListOf<Pair<AgentGroup, Boolean>>()
        val actions = SettingsActions(onAgentGroup = { g, v -> calls += g to v })
        scene({ SettingsUiState(settings = on, agent = listening) }, actions) {
            tab("Network")
            groupSwitch().config[SemanticsActions.OnClick].action?.invoke()
            assertEquals(listOf(AgentGroup.Capture to true), calls)
        }
        calls.clear()
        val allOn = on.copy(agent = on.agent.withGroup(AgentGroup.Capture, true))
        scene({ SettingsUiState(settings = allOn, agent = listening) }, actions) {
            tab("Network")
            groupSwitch().config[SemanticsActions.OnClick].action?.invoke()
            assertEquals(listOf(AgentGroup.Capture to false), calls, "all on: the group switch turns them off")
        }
    }

    @Test
    fun `a tool's switch calls back with its switch`() {
        val calls = mutableListOf<Pair<AgentSwitch, Boolean>>()
        scene({ SettingsUiState(settings = on, agent = listening) }, SettingsActions(onAgentSwitch = { s, v -> calls += s to v })) {
            tab("Network")
            toolSwitch(AgentSwitch.ClearSave).config[SemanticsActions.OnClick].action?.invoke()
            assertEquals(listOf(AgentSwitch.ClearSave to false), calls)
        }
    }

    @Test
    fun `a change row is Off, Ask or Allow`() {
        val calls = mutableListOf<Pair<AgentSwitch, ChangeLevel>>()
        var state by mutableStateOf(SettingsUiState(settings = on, agent = listening))
        scene({ state }, SettingsActions(onAgentLevel = { s, l -> calls += s to l })) {
            tab("Network")
            assertEquals(ChangeLevel.Allow, level(AgentSwitch.CaptureControl))
            assertEquals(ChangeLevel.Off, level(AgentSwitch.AllApps))
            segment(AgentSwitch.AllApps, ChangeLevel.Ask).config[SemanticsActions.OnClick].action?.invoke()
            assertEquals(listOf(AgentSwitch.AllApps to ChangeLevel.Ask), calls)
            state = state.copy(settings = on.copy(agent = on.agent.withLevel(AgentSwitch.CaptureControl, ChangeLevel.Ask)))
            framesUntilStill(60)
            assertEquals(ChangeLevel.Ask, level(AgentSwitch.CaptureControl))
        }
    }

    @Test
    fun `All allow sets every change tool that isn't Off, and Undo puts the levels back`() {
        val calls = mutableListOf<ChangeLevel>()
        scene({ SettingsUiState(settings = on, agent = listening) }, SettingsActions(onAgentAllChanges = { calls += it })) {
            click("All allow")
            click("All ask")
            assertEquals(listOf(ChangeLevel.Allow, ChangeLevel.Ask), calls)
        }
        val vm = vm()
        vm.setAgentLevel(AgentSwitch.Input, ChangeLevel.Off)
        vm.setAgentLevel(AgentSwitch.LogcatClear, ChangeLevel.Ask)
        val before = settings.settings.value.agent.changeLevels
        val previous = vm.setAllAgentChanges(ChangeLevel.Allow)
        assertEquals(before, previous)
        assertEquals(ChangeLevel.Off, settings.settings.value.agent.level(AgentSwitch.Input))
        assertEquals(ChangeLevel.Allow, settings.settings.value.agent.level(AgentSwitch.LogcatClear))
        vm.restoreAgentLevels(previous)
        assertEquals(before, settings.settings.value.agent.changeLevels)
    }

    @Test
    fun `an old Off shows Start, stop and pick apps off`() {
        val migrated = AgentSettings(enabled = true, key = "sv_x", control = com.programmersbox.scrcpyviewer.agent.AgentControl.Off).normalized()
        scene({ SettingsUiState(settings = Settings(agent = migrated), agent = listening) }) {
            tab("Network")
            assertEquals(ChangeLevel.Off, level(AgentSwitch.CaptureControl))
            assertEquals(ChangeLevel.Off, level(AgentSwitch.AllApps))
            assertEquals(ToggleableState.On, toolSwitch(AgentSwitch.CaptureRead).config[SemanticsProperties.ToggleableState])
        }
    }

    @Test
    fun `a change tool's tag says Changes`() {
        assertEquals("Reads", kindTag(SwitchKind.Reads))
        assertEquals("Private data", kindTag(SwitchKind.PrivateData))
        assertEquals("Changes", kindTag(SwitchKind.Changes))
    }

    @Test
    fun `tiles open their tab`() = scene({ SettingsUiState(settings = on, agent = listening) }) {
        click("Tools on")
        assertTrue(shown("Read logcat"), "Tools on opens Phone, the first tab with tools")
        assertFalse(shown("Read captures"))
        tab("Overview")
        click("Server")
        assertTrue(shown("Access key"), "Server opens Connection")
    }

    @Test
    fun `the AI skill row shows with access off`() = scene({ SettingsUiState(settings = Settings()) }) {
        assertTrue(shown("AI skill for custom actions"))
        assertTrue(shown("Add skill to an AI tool…"))
    }

    @Test
    fun `the AI skill row is in one place only`() = scene({ SettingsUiState(settings = on, agent = listening) }) {
        for (t in listOf("Overview", "Phone", "Network", "Connection")) {
            tab(t)
            assertEquals(1, text("AI skill for custom actions").size, "on $t")
        }
    }

    @Test
    fun `the Phone tab shows the tag legend, then its groups with the first open`() =
        scene({ SettingsUiState(settings = on, agent = listening) }) {
            tab("Phone")
            for (label in listOf(
                "Reads", "only looks.", "Private data", "can show private things.", "Changes",
                "changes the phone or your emulators. Each one is Off, Ask or Allow.",
            )) {
                assertTrue(shown(label), "legend: $label")
            }
            for (g in listOf(AgentGroup.Logs, AgentGroup.Screen, AgentGroup.Apps, AgentGroup.Files, AgentGroup.Device, AgentGroup.QuickActions, AgentGroup.Macros, AgentGroup.Repro, AgentGroup.Emulators)) {
                assertTrue(shown(g.title), "group ${g.title}")
            }
            assertTrue(shown("1 allowed · 2 on"), "the Logs count")
            assertTrue(shown("Read logcat"), "the first group starts open")
            assertTrue(shown("Bug reports"))
            assertFalse(shown("Screen layout"), "the other groups start closed")
            assertFalse(shown("See your quick actions"))
            assertFalse(shown("Read captures"), "Network's tools stay on Network")
        }

    @Test
    fun `the Emulators group shows its four tools at their levels`() = scene({ SettingsUiState(settings = on, agent = listening) }) {
        tab("Phone")
        assertTrue(shown("1 allowed · 1 asks · 1 on · 1 off"), "the Emulators count")
        nodes().first { it.described("Show Emulators tools") }.config[SemanticsActions.OnClick].action?.invoke()
        framesUntilStill(90)
        assertEquals(ToggleableState.On, toolSwitch(AgentSwitch.EmulatorsList).config[SemanticsProperties.ToggleableState])
        assertEquals(ChangeLevel.Allow, level(AgentSwitch.EmulatorsRun))
        assertEquals(ChangeLevel.Ask, level(AgentSwitch.EmulatorsCreate))
        assertEquals(ChangeLevel.Off, level(AgentSwitch.EmulatorsDelete))
        assertTrue(shown("Delete an emulator with its data. Asks every time, also on Allow"))
    }

    @Test
    fun `the Phone group switch flips its tools`() {
        val calls = mutableListOf<Pair<AgentGroup, Boolean>>()
        val actions = SettingsActions(onAgentGroup = { g, v -> calls += g to v })
        scene({ SettingsUiState(settings = on, agent = listening) }, actions) {
            tab("Phone")
            assertEquals(ToggleableState.On, groupSwitch(AgentGroup.Logs).config[SemanticsProperties.ToggleableState])
            groupSwitch(AgentGroup.Logs).config[SemanticsActions.OnClick].action?.invoke()
            assertEquals(listOf(AgentGroup.Logs to false), calls, "all on: the group switch turns them off")
        }
        calls.clear()
        val some = on.copy(agent = on.agent.withSwitch(AgentSwitch.BugReports, false))
        scene({ SettingsUiState(settings = some, agent = listening) }, actions) {
            tab("Phone")
            assertTrue(shown("1 allowed · 1 on · 1 off"))
            assertEquals(ToggleableState.Indeterminate, groupSwitch(AgentGroup.Logs).config[SemanticsProperties.ToggleableState])
            assertEquals(ToggleableState.Off, toolSwitch(AgentSwitch.BugReports).config[SemanticsProperties.ToggleableState])
            groupSwitch(AgentGroup.Logs).config[SemanticsActions.OnClick].action?.invoke()
            assertEquals(listOf(AgentGroup.Logs to true), calls, "mixed: the group switch turns them all on")
        }
    }

    @Test
    fun `the tab goes back to Overview when access turns on again`() {
        var state by mutableStateOf(SettingsUiState(settings = on, agent = listening))
        scene({ state }) {
            tab("Connection")
            assertTrue(shown("Access key"))
            state = state.copy(settings = Settings())
            framesUntilStill(90)
            state = state.copy(settings = on)
            // From the first frame of the unfold: Overview, and no Connection sliding away.
            repeat(12) {
                frame()
                assertTrue(text("Access key").isEmpty(), "frame ${it + 1}: Connection is not composed")
                assertTrue(text("Set every change tool at once").isNotEmpty(), "frame ${it + 1}: Overview")
            }
            framesUntilStill(90)
            assertTrue(shown("Set every change tool at once"))
            assertFalse(shown("Access key"))
        }
    }

    @Test
    fun `the prompt preview fades out when it closes`() = scene({ SettingsUiState(settings = on, agent = listening) }) {
        click("Preview the prompt")
        val prompt = agentPromptPreview()
        val close = nodes().last { SemanticsActions.OnClick in it.config && it.has(prompt.dismiss) }
        close.config[SemanticsActions.OnClick].action?.invoke()
        frames(2)
        assertTrue(text(prompt.title).isNotEmpty(), "still there, fading out")
        framesUntilStill(60)
        assertTrue(text(prompt.title).isEmpty(), "gone")
    }

    @Test
    fun `the notify switch sits on Overview and flips the setting`() {
        val flips = mutableListOf<Boolean>()
        scene({ SettingsUiState(settings = on, agent = listening) }, SettingsActions(onAgentNotifyControl = { flips += it })) {
            assertTrue(shown(NOTIFY_CONTROL_TITLE), "on Overview")
            click(NOTIFY_CONTROL_TITLE)
            assertEquals(listOf(false), flips, "on by default, so a click turns it off")
        }
    }

    @Test
    fun `preview the prompt shows the real prompt and changes nothing`() {
        val modes = mutableListOf<ChangeLevel>()
        scene({ SettingsUiState(settings = on, agent = listening) }, SettingsActions(onAgentAllChanges = { modes += it })) {
            click("Preview the prompt")
            val prompt = agentPromptPreview()
            assertTrue(shown(prompt.title), prompt.title)
            assertTrue(shown(prompt.message.take(30)))
            click(prompt.dismiss)
            assertFalse(shown(prompt.title), "closed")
            click("Preview the prompt")
            click(prompt.action)
            assertFalse(shown(prompt.title), "closed")
            assertEquals(emptyList(), modes)
        }
    }

    /** The tab content's height before, a few frames into, and after [change]. */
    private fun SceneDriver.heights(change: SceneDriver.() -> Unit): Triple<Float, Float, Float> {
        fun height(): Float = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == AgentTabContentTag }.size.height.toFloat()
        val before = height()
        change()
        frames(4)
        val mid = height()
        framesUntilStill(150)
        return Triple(before, mid, height())
    }

    private fun SceneDriver.openTab(label: String) {
        val node = nodes().first { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab && it.described(label) }
        node.config[SemanticsActions.OnClick].action?.invoke()
    }

    @Test
    fun `switching tabs glides the height`() = scene({ SettingsUiState(settings = on, agent = listening) }) {
        val (before, mid, after) = heights { openTab("Connection") }
        assertTrue(after < before - 50f, "Connection is shorter than Overview: $before -> $after")
        assertTrue(mid < before && mid > after, "mid-switch $mid strictly between $before and $after")
    }

    @Test
    fun `under reduce motion switching tabs snaps the height`() = scene({ SettingsUiState(settings = on, agent = listening) }, reduceMotion = true) {
        val (before, mid, after) = heights { openTab("Connection") }
        assertTrue(after < before - 50f, "$before -> $after")
        assertEquals(after, mid, "no glide")
    }

    @Test
    fun `a group folds with a spring`() = scene({ SettingsUiState(settings = on, agent = listening) }) {
        tab("Network")
        fun chevron() = nodes().first { it.described("Network capture tools") && SemanticsActions.OnClick in it.config && SemanticsProperties.ToggleableState !in it.config }
        val (open, mid, closed) = heights { chevron().config[SemanticsActions.OnClick].action?.invoke() }
        assertTrue(closed < open - 150f, "folded: $open -> $closed")
        assertTrue(mid < open && mid > closed, "mid-fold $mid strictly between $open and $closed")
        assertFalse(shown("Read captures"))
        val (_, midOpen, reopened) = heights { chevron().config[SemanticsActions.OnClick].action?.invoke() }
        assertTrue(midOpen > closed && midOpen < reopened, "mid-unfold $midOpen")
        assertEquals(open, reopened)
    }

    @Test
    fun `change tools start at Allow, apps at Ask and Watch every app Off`() = scene({ SettingsUiState(settings = on, agent = listening) }) {
        tab("Network")
        assertEquals(ChangeLevel.Allow, level(AgentSwitch.CaptureControl))
        assertEquals(ChangeLevel.Off, level(AgentSwitch.AllApps))
        tab("Phone")
        assertNotNull(nodes().firstOrNull { it.described("Show Apps tools") }).config[SemanticsActions.OnClick].action?.invoke()
        framesUntilStill(60)
        assertEquals(ChangeLevel.Ask, level(AgentSwitch.AppControl))
    }

    @Test
    fun port80IsRejected() {
        val ports = mutableListOf<Int>()
        scene({ SettingsUiState(settings = on, agent = listening) }, SettingsActions(onAgentPort = { ports += it })) {
            tab("Connection")
            val field = assertNotNull(nodes().firstOrNull { SemanticsActions.SetText in it.config && it.texts().contains("47321") }, "the port field")
            field.config[SemanticsActions.SetText].action?.invoke(AnnotatedString("80"))
            frames(30)
            assertTrue(shown("Use a port from 1024 to 65535"))
            val apply = nodes().last { SemanticsActions.OnClick in it.config && it.has("Apply") }
            assertTrue(SemanticsProperties.Disabled in apply.config, "Apply is off for port 80")
            val again = nodes().first { SemanticsActions.SetText in it.config && it.texts().contains("80") }
            again.config[SemanticsActions.SetText].action?.invoke(AnnotatedString("50123"))
            frames(30)
            assertFalse(shown("Use a port from 1024 to 65535"))
            click("Apply")
            assertEquals(listOf(50123), ports)
        }
    }

    @Test
    fun fallbackSaysToolsNeedUpdate() = scene({ SettingsUiState(settings = on, agent = listening.copy(server = ServerState.Listening(50000, fellBack = true))) }) {
        assertTrue(shown("47321 was taken; listening on 50000"))
        assertTrue(shown("Tools set up for 47321 need Update."))
    }

    @Test
    fun failedShowsTheMessage() = scene({ SettingsUiState(settings = on, agent = listening.copy(server = ServerState.Failed("Port 47321 is in use by another app. Pick another port."))) }) {
        assertTrue(shown("Port 47321 is in use by another app. Pick another port."))
    }

    @Test
    fun newKeyAsksFirst() {
        var made = 0
        scene({ SettingsUiState(settings = on, agent = listening) }, SettingsActions(onAgentNewKey = { made++ })) {
            tab("Connection")
            click("New key")
            assertTrue(shown(NEW_KEY_WARNING), "asks first")
            assertEquals(0, made)
            click("Cancel")
            assertFalse(shown(NEW_KEY_WARNING))
            click("New key")
            click("Make new key")
            assertEquals(1, made)
        }
    }

    @Test
    fun activityNewestFirstWithCountAndDisconnectAll() {
        var disconnects = 0
        scene({ SettingsUiState(settings = on, agent = listening) }, SettingsActions(onAgentDisconnectAll = { disconnects++ })) {
            val refused = text("Refused (wrong key) · 3 times").single()
            val call = text("com.example.shop → 2 requests").single()
            assertTrue(refused.positionInRoot.y < call.positionInRoot.y, "newest first")
            click("Disconnect all")
            assertEquals(1, disconnects)
        }
    }

    @Test
    fun secretNamesAddAndRemove() {
        val added = mutableListOf<String>()
        val removed = mutableListOf<String>()
        val s = on.copy(agent = on.agent.copy(extraSecretNames = listOf("X-Api-Key")))
        scene(
            { SettingsUiState(settings = s, agent = listening) },
            SettingsActions(onAgentAddSecretName = { added += it }, onAgentRemoveSecretName = { removed += it }),
        ) {
            tab("Network")
            fun SemanticsNode.described(): Boolean =
                config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Remove X-Api-Key") == true || children.any { it.described() }
            val remove = nodes().last { SemanticsActions.OnClick in it.config && it.described() }
            remove.config[SemanticsActions.OnClick].action?.invoke()
            assertEquals(listOf("X-Api-Key"), removed)
            click("+ Add header or query name")
            val field = nodes().first { SemanticsActions.SetText in it.config && it.has("Header or query name") }
            field.config[SemanticsActions.SetText].action?.invoke(AnnotatedString("X-Session"))
            frames(10)
            click("Add")
            assertEquals(listOf("X-Session"), added)
        }
    }

    /** How far the Recent activity title sits below the switch's title mid-unfold and settled, after turning on. */
    private fun unfold(reduceMotion: Boolean): Triple<Float, Float, Float> {
        var out = Triple(0f, 0f, 0f)
        onEdt {
            var state by mutableStateOf(SettingsUiState(settings = Settings()))
            val driver = SceneDriver(ImageComposeScene(1280, 2400, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides reduceMotion) {
                        Surface { SettingsContent(state, UpdateUiState(), SettingsNav(selected = SettingsCategoryId.Ai), SettingsActions()) }
                    }
                }
            })
            // The lowest text of the page (not the sidebar beside it), clipped while folding, below the switch's title.
            fun height(): Float {
                val top = driver.text(AGENT_ACCESS_TITLE).first().boundsInRoot.top
                return driver.nodes().filter { it.texts().isNotEmpty() && it.boundsInRoot.left > 240f }.maxOf { it.boundsInRoot.bottom } - top
            }
            try {
                driver.frames(30)
                val before = height()
                state = SettingsUiState(settings = on, agent = listening)
                driver.frames(4)
                val mid = height()
                driver.framesUntilStill(150)
                out = Triple(before, mid, height())
            } finally {
                driver.scene.close()
            }
        }
        return out
    }

    @Test
    fun theSectionUnfoldsWithASpring() {
        val (before, mid, after) = unfold(reduceMotion = false)
        assertTrue(after > before + 500f, "unfolded: $before -> $after")
        assertTrue(mid > before && mid < after, "mid-unfold $mid strictly between $before and $after")
    }

    @Test
    fun underReduceMotionTheSectionOnlyFades() {
        val (before, mid, after) = unfold(reduceMotion = true)
        assertTrue(after > before + 500f)
        assertEquals(after, mid, "full height at once")
    }

    @Test
    fun aRepeatedRefusalUpdatesItsRowInPlace() {
        val refusal = ActivityEvent(Instant.parse("2026-12-01T10:00:05Z"), null, "connect", "Refused (wrong key)", true, count = 3, id = 7)
        val call = ActivityEvent(Instant.parse("2026-12-01T10:00:00Z"), "claude-code", "list_requests", "2 requests", false, id = 6)
        onEdt {
            var state by mutableStateOf(SettingsUiState(settings = on, agent = listening.copy(activity = listOf(call, refusal))))
            val driver = SceneDriver(ImageComposeScene(1280, 2400, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides false) {
                        Surface { SettingsContent(state, UpdateUiState(), SettingsNav(selected = SettingsCategoryId.Ai), SettingsActions()) }
                    }
                }
            })
            try {
                driver.framesUntilStill(60)
                val y = driver.text("Refused (wrong key)").single().positionInRoot.y
                state = state.copy(agent = state.agent.copy(activity = listOf(call, refusal.copy(time = refusal.time.plusSeconds(1), count = 4))))
                driver.frames(4)
                val rows = driver.text("Refused (wrong key)")
                assertEquals(1, rows.size, "one row, not one leaving and one arriving")
                assertTrue(rows.single().texts().any { it.endsWith(" · 4 times") })
                assertEquals(y, rows.single().positionInRoot.y, "the row stays where it was")
            } finally {
                driver.scene.close()
            }
        }
    }

    @Test
    fun portFieldAndKeyCopyAreNamedForScreenReaders() = scene({ SettingsUiState(settings = on, agent = listening) }) {
        tab("Connection")
        fun described(label: String) = nodes().any { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true }
        assertTrue(described("Port"))
        assertTrue(described("Copy access key"))
    }

    @Test
    fun aNewActivityLinePushesTheOthersDown() {
        val newer = ActivityEvent(Instant.parse("2026-12-01T10:01:00Z"), "codex", "get_request", "POST /api/checkout 422", false)
        onEdt {
            var state by mutableStateOf(SettingsUiState(settings = on, agent = listening))
            val driver = SceneDriver(ImageComposeScene(1280, 2400, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides false) {
                        Surface { SettingsContent(state, UpdateUiState(), SettingsNav(selected = SettingsCategoryId.Ai), SettingsActions()) }
                    }
                }
            })
            fun y() = driver.text("Refused (wrong key) · 3 times").single().positionInRoot.y
            try {
                driver.framesUntilStill(60)
                val before = y()
                state = SettingsUiState(settings = on, agent = listening.copy(activity = listening.activity + newer))
                driver.frames(4)
                val mid = y()
                driver.framesUntilStill(150)
                val after = y()
                assertTrue(after > before, "pushed down: $before -> $after")
                assertTrue(mid > before && mid < after, "mid-push $mid strictly between $before and $after")
                assertTrue(driver.shown("POST /api/checkout 422"))
            } finally {
                driver.scene.close()
            }
        }
    }

    @Test
    fun `a window drag resizes the tab content in the same frame`() {
        onEdt {
            var width by mutableStateOf(1280)
            // Many secret names: their chips wrap onto more lines as the window narrows, which nothing animates.
            val names = (1..24).map { "X-Secret-Header-$it" }
            val s = on.copy(agent = on.agent.copy(extraSecretNames = names))
            val driver = SceneDriver(ImageComposeScene(1280, 2400, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides false) {
                        Surface {
                            Box(Modifier.width(width.dp)) {
                                SettingsContent(SettingsUiState(settings = s, agent = listening), UpdateUiState(), SettingsNav(selected = SettingsCategoryId.Ai), SettingsActions())
                            }
                        }
                    }
                }
            })
            fun height() = driver.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == AgentTabContentTag }.size.height
            try {
                driver.framesUntilStill(60)
                driver.tab("Network")
                val wide = height()
                // Narrower, but still wide enough that no row stacks: the chips only wrap.
                width = 1000
                driver.frame()
                val next = height()
                assertTrue(next > wide, "the chips wrapped onto more lines: $wide -> $next")
                driver.framesUntilStill(60)
                assertEquals(height(), next, "the height lands in the drag's frame")
            } finally {
                driver.scene.close()
            }
        }
    }
}
