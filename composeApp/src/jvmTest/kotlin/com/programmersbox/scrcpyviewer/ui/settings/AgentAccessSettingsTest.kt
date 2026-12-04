package com.programmersbox.scrcpyviewer.ui.settings

import com.programmersbox.scrcpyviewer.capture.noCompanionSaver
import com.programmersbox.scrcpyviewer.ui.bugreport.FakeTraceTool

import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import com.programmersbox.scrcpyviewer.actions.AiSkillInstaller
import com.programmersbox.scrcpyviewer.actions.AiTool
import com.programmersbox.scrcpyviewer.agent.ActivityEvent
import com.programmersbox.scrcpyviewer.agent.AgentAccess
import com.programmersbox.scrcpyviewer.agent.AgentConfigStatus
import com.programmersbox.scrcpyviewer.agent.AgentControl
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
        AiSkillInstaller(dir.resolve("home"), dir.resolve("inbox"), dir.resolve("actions.json")), Telemetry.Noop, access, FakeTraceTool(), noCompanionSaver(), com.programmersbox.scrcpyviewer.remote.RemoteDevices.None, scope,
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
        vm.setAgentControl(AgentControl.Allow)
        vm.setAgentAllApps(true)
        vm.setAgentClearAndSave(false)
        vm.setAgentHideSecrets(false)
        vm.setAgentBodyLimit(256)
        vm.setAgentBodyLimit(100)
        vm.setAgentPortFallback(false)
        assertEquals(
            AgentSettings(control = AgentControl.Allow, allApps = true, clearAndSave = false, hideSecrets = false, bodyLimitKb = 256, portFallback = false),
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
        assertEquals(listOf("ai-skill", "agent-access"), settingsCategories.single { it.id == SettingsCategoryId.Ai }.entries.map { it.id })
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
        val driver = SceneDriver(ImageComposeScene(1280, height, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides reduceMotion) {
                    Surface { SettingsContent(state(), UpdateUiState(), SettingsNav(selected = SettingsCategoryId.Ai), actions) }
                }
            }
        })
        try {
            driver.frames(60)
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

    private fun SceneDriver.click(label: String) {
        val node = assertNotNull(nodes().lastOrNull { SemanticsActions.OnClick in it.config && it.has(label) }, "no $label to click")
        node.config[SemanticsActions.OnClick].action?.invoke()
        frames(60)
    }

    @Test
    fun offShowsOnlyTheSwitchAndOff() = scene({ SettingsUiState(settings = Settings()) }) {
        assertTrue(shown(AGENT_ACCESS_TITLE))
        assertTrue(text("Off").isNotEmpty(), "the status line")
        val row = assertNotNull(nodes().lastOrNull { SemanticsProperties.ToggleableState in it.config && it.has(AGENT_ACCESS_TITLE) })
        assertEquals(ToggleableState.Off, row.config[SemanticsProperties.ToggleableState])
        for (group in listOf("Connect a tool", "What agents can do", "Recent agent activity", "Access key")) {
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
    fun onShowsEveryGroup() = scene({ SettingsUiState(settings = on, agent = listening) }) {
        assertTrue(shown("Listening on 127.0.0.1:47321 · 2 tools connected"))
        for (group in listOf("Connect a tool", "What agents can do", "Privacy", "Connection", "Recent agent activity")) {
            assertTrue(shown(group), group)
        }
        for (label in listOf(
            "Claude Code", "Gemini CLI", "Codex", "Grok CLI", "Add to an AI tool…", "Copy settings", "Read captures", "Allowed",
            "Start, stop and pick apps", "Watch every app (All apps)", "Clear and save captures", "Hide secrets from agents",
            "Authorization", "?api_key", "Largest body an agent reads", "64 KB", "Port", "Use a free port if this one is taken",
            "Access key", "sv_••••••••3f9a", "Disconnect all",
        )) {
            assertTrue(shown(label), label)
        }
    }

    @Test
    fun controlDefaultsToAskMe() = scene({ SettingsUiState(settings = on, agent = listening) }) {
        val selected = nodes().filter { it.config.getOrNull(SemanticsProperties.Selected) == true }
        assertTrue(selected.any { it.has("Ask me") }, "Ask me is selected")
        assertFalse(selected.any { it.has("Allow") && !it.has("Ask me") }, "Allow is not")
    }

    @Test
    fun port80IsRejected() {
        val ports = mutableListOf<Int>()
        scene({ SettingsUiState(settings = on, agent = listening) }, SettingsActions(onAgentPort = { ports += it })) {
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
                driver.frames(150)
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
                driver.frames(60)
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
                driver.frames(60)
                val before = y()
                state = SettingsUiState(settings = on, agent = listening.copy(activity = listening.activity + newer))
                driver.frames(4)
                val mid = y()
                driver.frames(150)
                val after = y()
                assertTrue(after > before, "pushed down: $before -> $after")
                assertTrue(mid > before && mid < after, "mid-push $mid strictly between $before and $after")
                assertTrue(driver.shown("POST /api/checkout 422"))
            } finally {
                driver.scene.close()
            }
        }
    }
}
