# AI Agent Access (MCP Server) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A local MCP server inside Scrcpy Vwr that lets AI agents on this computer read network captures and, with the user's permission, control them.

**Architecture:** A Ktor (CIO) server bound to `127.0.0.1` hosts the official Kotlin MCP SDK's Streamable HTTP endpoint `/mcp`, guarded by a bearer key and Origin/Host checks. MCP tools call a small `AgentCaptures` facade over `CaptureRegistry`/`NetworkController`, which gains per-tool agent watch lists that never touch the user's views. A permission gate (Off / Ask me / Allow) and a secret masker sit between tools and data.

**Tech Stack:** Kotlin/JVM, Compose Desktop, Ktor server 3.6.x (CIO), `io.modelcontextprotocol:kotlin-sdk-server` (+ `kotlin-sdk-client` for tests), kotlinx.serialization.

**Spec:** `docs/superpowers/specs/2026-12-01-mcp-agent-access-design.md`

## Global Constraints

- Server binds `127.0.0.1` only; endpoint `/mcp`; server name `scrcpy-vwr`, version = app version.
- Off by default. Port default **47321**, editable 1024–65535; "Use a free port if this one is taken" default **on**; off → don't start, status "Port <p> is in use by another app. Pick another port."
- Every request needs `Authorization: Bearer <key>`; key = `sv_` + base64url of ≥ 32 random bytes; wrong/missing → 401. Any request with a non-null `Origin` header → 403. `Host` must be `127.0.0.1:<port>` or `localhost:<port>` → else 403.
- Control setting **Off / Ask me / Allow**, default **Ask me**. "Watch every app" default **off**. "Clear and save captures" default **on**. Hide secrets default **on**. Body limit **16 / 64 / 256 KB**, default **64 KB**. Per-call result cap ~1 MB with paging. `wait_for_request` timeout ≤ 120 s. Activity list keeps last **200**, in memory only.
- Ask me: Allow grants that tool control of that device's mirror window until it closes; Don't allow refuses that tool for **60 s**; unanswered prompt → "No answer from the user" after **60 s**. Under Allow with "Watch every app" on, All apps needs no click; under Ask me the whole-phone confirm shows.
- Masked names (hide secrets on): headers Authorization, Proxy-Authorization, Cookie, Set-Cookie + user list; query params token, access_token, api_key, key, password + user list; mask value `•••`; MQTT passwords always `•••`. JSON body fields are not masked.
- Agent watch lists are per tool per device, separate from the user's views; agents never change views, filters or picked apps; an agent's stop/clear affects only its own apps/rows; the user's capture is never ended by an agent.
- Capture tools need an open mirror window and an installed companion; otherwise a plain error saying what the user must do. Companion install/update/uninstall is never an agent action.
- All tool work off the UI thread. UI follows CLAUDE.md (360/520/700/1000 dp tests, layoutSpring, LocalReduceMotion).
- Error copy for Off: "The user turned off agent control in Scrcpy Vwr Settings › AI".

## Review Focus

1. A browser page POSTing to `http://127.0.0.1:47321/mcp` (Origin set, or Host = attacker domain via DNS rebinding) → 403, nothing executed. Test in Task 4.
2. Secrets in every output path (list rows' URLs, request detail headers in any letter case, cURL/mosquitto_pub exports, saved HAR) masked when on. Test in Task 3.
3. Two tools on one device: one tool's stop/Take back leaves the other's apps and the user's capture running. Test in Task 2.
4. Turning the server off, changing the port, or quitting while a `wait_for_request` is pending → the call ends cleanly, port freed. Test in Task 4.
5. A 10 MB or binary body → cut at the limit with "N more bytes not shown", no UI-thread work. Test in Task 3.

---

### Task 1: Settings, access key, secret masking

**Files:**
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/state/AppSettings.kt`
- Create: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/agent/AgentSettings.kt`, `agent/SecretMask.kt`, `agent/AccessKey.kt`
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/agent/SecretMaskTest.kt`, `AccessKeyTest.kt`, settings round-trip test beside existing settings tests

**Interfaces — Produces:**
- `enum class AgentControl { Off, Ask, Allow }`
- `data class AgentSettings(val enabled: Boolean = false, val control: AgentControl = AgentControl.Ask, val allApps: Boolean = false, val clearAndSave: Boolean = true, val hideSecrets: Boolean = true, val extraSecretNames: List<String> = emptyList(), val bodyLimitKb: Int = 64, val port: Int = 47321, val portFallback: Boolean = true, val key: String? = null)` stored as a field `agent: AgentSettings = AgentSettings()` of the settings data class (serialized; old files load with defaults).
- `object AccessKey { fun generate(random: SecureRandom = SecureRandom()): String; fun matches(expected: String, header: String?): Boolean }` (constant-time compare; header form `Bearer <key>`).
- `class SecretMask(hide: Boolean, extraNames: List<String>) { fun header(name: String, value: String): String; fun url(url: String): String; fun headers(h: List<Pair<String,String>>): List<Pair<String,String>> }` — `MASK = "•••"`.

- [ ] Step 1: tests — `generate` starts `sv_`, ≥ 43 chars, two calls differ; `matches("sv_x","Bearer sv_x")` true, `"Bearer sv_y"`/null/`"sv_x"` false. `SecretMask(true, listOf("X-Api-Key"))`: `header("authorization","Bearer a")=="•••"`, `header("x-api-key","k")=="•••"`, `header("Accept","json")=="json"`; `url("https://h/p?token=abc&q=1&API_KEY=z")=="https://h/p?token=•••&q=1&API_KEY=•••"`; `SecretMask(false, …)` returns inputs unchanged. Settings: a file without `agent` loads defaults; round-trip keeps every field.
- [ ] Step 2: run `./gradlew :composeApp:jvmTest --tests '*agent*' --tests '*AppSettings*' -Pkotlin.compiler.execution.strategy=in-process -Dorg.gradle.jvmargs=-Xmx4g` → FAIL (unresolved).
- [ ] Step 3: implement; port validation helper `fun validPort(p: Int) = p in 1024..65535`.
- [ ] Step 4: run → PASS.
- [ ] Step 5: commit `feat(agent): settings, access key and secret masking`.

### Task 2: Agent watch lists in the capture controller

**Files:**
- Modify: `ui/mirror/network/NetworkController.kt` (watched(), launchStart, mode, clear), `ui/mirror/network/CaptureRegistry.kt`
- Test: `composeApp/src/jvmTest/.../ui/mirror/network/AgentWatchTest.kt`

**Interfaces — Produces (on `NetworkController`):**
- `val agentApps: StateFlow<Map<String, Set<String>>>` (tool id → packages)
- `fun setAgentApps(tool: String, apps: Set<String>)` — replaces; starts capture if needed via the existing start path **without** resetting any view's `appFilter`.
- `fun removeAgent(tool: String)` — drops its apps; restores mode if this tool set All; stops only if `watched()` is empty and no user-started capture.
- `fun setAgentMode(tool: String, mode: CaptureMode)` — no WholePhone confirm (gate decides before calling); remembers the user's prior mode for restore.
- `fun clearAgentRows(tool: String): Int` — removes stored rows whose app is in that tool's list (All mode with empty list: rows stored since the tool switched to All); returns count.
- `watched()` = existing views' apps ∪ all agents' apps.
- `val userStarted: Boolean` (capture started by the user's Start/auto-start).
- On `CaptureRegistry`: `fun controller(serial: String): NetworkController?`.

- [ ] Step 1: tests (fake capture as in existing controller tests): `setAgentApps("claude", {shop})` → capture Start with `shop` in watched; every view's `app`, `appFilter` unchanged. Two tools: `removeAgent("claude")` keeps codex's apps watched and capture running. User started capture + agent added app; `removeAgent` → capture still running. `setAgentMode("claude", All)` then `removeAgent` → mode back to Picked. `clearAgentRows("claude")` removes only `shop` rows; user's other app rows stay.
- [ ] Step 2: run targeted → FAIL.
- [ ] Step 3: implement.
- [ ] Step 4: targeted + existing `NetworkControllerTest` → PASS.
- [ ] Step 5: commit `feat(network): per-tool agent watch lists`.

### Task 3: Capture queries for agents (read model)

**Files:**
- Create: `agent/AgentCaptures.kt` (facade), `agent/AgentDto.kt` (serializable results), `agent/RequestQuery.kt`
- Modify: `NetworkController.kt` (snapshot + new-exchange flow)
- Test: `agent/AgentCapturesTest.kt`

**Interfaces — Produces:**
- On controller: `fun snapshot(): List<Exchange>` (copy, newest last) and `val appended: SharedFlow<Exchange>` (emitted after a flush stores/updates a finished exchange).
- `data class RequestFilter(val apps: Set<String> = emptySet(), val kinds: Set<Kind> = emptySet(), val text: String? = null, val method: String? = null, val statusMin: Int? = null, val statusMax: Int? = null, val errorsOnly: Boolean = false, val sinceId: Long? = null)` and `fun RequestFilter.matches(e: Exchange): Boolean`.
- `class AgentCaptures(registry: CaptureRegistry, devices: () -> List<DeviceInfo>, settings: () -> AgentSettings, io: CoroutineDispatcher)` with `suspend fun listDevices(): List<DeviceDto>`, `captureStatus(serial)`, `appsSeen(serial)`, `listRequests(serial, filter, limit: Int = 50, cursor: String?): RequestPage`, `getRequest(serial, id, parts: Set<Part>?): RequestDetailDto`, `waitForRequest(serial, filter, timeoutS: Int): RequestRowDto?`, `exportCurl(serial,id)`, `exportMosquittoPub(serial,id,packetIndex)`. Errors as `AgentError(message)` (a result, not an exception), e.g. "No mirror window is open for <serial>. Ask the user to open it."
- Bodies through the existing off-thread decode; cut at `bodyLimitKb*1024` with `"… N more bytes not shown"`; binary → base64 of the kept part + `binary: true`. All strings pass `SecretMask`. Page size so a result stays ≤ ~1 MB.

- [ ] Step 1: tests: filter combos (apps+kinds+text+status range+errorsOnly); paging cursor returns next page without duplicates; detail masks `authorization`/`Cookie` headers and `?token=` (on) and not (off); 10 MB body cut at 64 KB with note; binary flagged; `waitForRequest` returns the first matching exchange appended after the call, and null after timeout (use virtual time); cURL export masked; unknown serial → AgentError.
- [ ] Step 2: run → FAIL. Step 3: implement. Step 4: run → PASS.
- [ ] Step 5: commit `feat(agent): capture queries for agents`.

### Task 4: MCP server (transport, auth, lifecycle)

**Files:**
- Modify: `gradle/libs.versions.toml`, `composeApp/build.gradle.kts` (ktor-server-core/cio 3.6.x, `kotlin-sdk-server` pinned; `kotlin-sdk-client` test)
- Create: `agent/AgentServer.kt`, `agent/AgentActivity.kt`
- Modify: `di/AppModule.kt`, `AppShutdown.kt`, app start (start if `agent.enabled`)
- Test: `agent/AgentServerTest.kt`

**Interfaces — Produces:**
- `sealed interface ServerState { data object Off; data class Listening(val port: Int, val fellBack: Boolean); data class Failed(val message: String) }`
- `class AgentServer(settings: StateFlow<AgentSettings>, tools: AgentTools, activity: AgentActivity, appVersion: String)` with `val state: StateFlow<ServerState>`, `val sessions: StateFlow<List<AgentSession>>` (`AgentSession(id, toolName, connectedAt, lastCallAt)`), `suspend fun start()`, `suspend fun stop()`, `fun disconnectAll()`. Reacts to settings: enabled/port/fallback/key change → restart.
- `class AgentActivity { val events: StateFlow<List<ActivityEvent>>; fun record(e: ActivityEvent) }` — `ActivityEvent(time, tool, call, summary, refused: Boolean)`, max 200.
- `interface AgentTools { fun register(server: io.modelcontextprotocol.kotlin.sdk.server.Server, session: AgentSessionContext) }` (Task 5 implements; here a stub registering one `ping` tool for tests).
- Check SDK ↔ Ktor 3.6.1 compatibility first; if the SDK pins an incompatible Ktor, align versions or note it in the report.

- [ ] Step 1: tests (real server on a free port): no key → 401 and an activity "Refused (wrong key)" without the key; right key + SDK client `listTools` includes `ping`; `Origin: https://evil.example` → 403; `Host: evil.example:<port>` → 403; port taken + fallback on → Listening(other, fellBack=true); fallback off → Failed("Port <p> is in use by another app. Pick another port."); `stop()` while a client call is pending → call ends, port can be re-bound; `disconnectAll()` drops sessions; binds only 127.0.0.1 (connect via a non-loopback local address fails or is skipped if none).
- [ ] Step 2: FAIL. Step 3: implement (middleware order: Host → Origin → key → MCP). Step 4: PASS.
- [ ] Step 5: commit `feat(agent): local MCP server with key and origin checks`.

### Task 5: MCP tools and permission gate

**Files:**
- Create: `agent/AgentToolsImpl.kt`, `agent/PermissionGate.kt`
- Modify: `NetworkController.kt` (new `NetConfirm.AgentControl(tool, action, app)` and answer funs), `CaptureRegistry`
- Test: `agent/AgentToolsTest.kt` (SDK client against `AgentServer` + fake controllers), `agent/PermissionGateTest.kt`

**Interfaces — Consumes:** Tasks 2–4. **Produces:**
- Tool names (contract): `list_devices`, `capture_status`, `apps_seen`, `list_requests`, `get_request`, `wait_for_request`, `export_curl`, `export_mosquitto_pub`, `start_capture`, `stop_capture`, `set_apps`, `set_mode`, `clear_capture`, `save_har`. Each with a JSON schema and a one-line description written for an agent.
- `class PermissionGate(settings, clock) { suspend fun allowControl(tool: String, serial: String, action: String, app: String?): Gate; suspend fun allowAllApps(tool, serial): Gate; fun takeBack(serial: String, tool: String); fun onWindowClosed(serial) }`, `sealed interface Gate { Allowed; Refused(message) }`.
- Tool id = MCP client info name; label map for known clients (claude-code → "Claude Code", gemini-cli → "Gemini CLI", codex → "Codex", grok → "Grok CLI"; else the raw name).
- `save_har` writes `<Downloads>/<app or 'capture'>-<yyyyMMdd-HHmmss>.har` (existing naming), masked per setting, returns the path.
- Server `instructions` text: short summary of tools, that capture needs an open mirror window and installed companion, the permission model, never ask to install the companion.

- [ ] Step 1: tests: control Off → each control tool returns the Off copy; Ask → first `start_capture` sets `NetConfirm.AgentControl`, answering Allow proceeds and later calls don't ask; Don't allow → refused, a second call within 60 s refused without a new prompt; no answer 60 s → "No answer from the user"; window closed → grant gone. `set_mode(All)`: allApps off → refused with copy naming the setting; Allow+allApps on → no WholePhone confirm; Ask+allApps on → WholePhone confirm shown. `clear_capture`/`save_har` refused when clearAndSave off. Two tools: codex's `stop_capture` doesn't affect claude. Every call records an activity event; summaries contain no header values or bodies. No mirror window → AgentError copy.
- [ ] Step 2: FAIL. Step 3: implement. Step 4: PASS.
- [ ] Step 5: commit `feat(agent): MCP tools with Ask me / Allow permissions`.

### Task 6: Settings › AI section

**Files:**
- Create: `ui/settings/AgentAccessSection.kt`
- Modify: `ui/settings/SettingsRegistry.kt` (AI category entries + search keywords: mcp, agent, claude, codex, gemini, port, key), `SettingsViewModel.kt`
- Test: `ui/settings/AgentAccessSettingsTest.kt`, add to `ui/NarrowWidthsTest.kt`

Matches the mockup (https://claude.ai/artifact/Bt256f7JFyzZwgWB1jy7s5) except Connection: Port number field (validated, Apply restarts) + switch "Use a free port if this one is taken". Copy from the spec §3/§5. Status line copy: "Off" / "Listening on 127.0.0.1:<port> · N tools connected" / "<p> was taken; listening on <q>" / the Failed message. Section below the master switch expands with layoutSpring (reduce motion: fade). Activity list newest first, animated insert. "New key" asks first ("Every connected tool disconnects until you add it again"). Connect-a-tool rows come from Task 7 (`AgentConfigInstaller`); until then render with a stub.

- [ ] Step 1: scene tests: off shows only switch + "Off"; on shows all groups; control segmented default Ask me; port 80 rejected with "Use a port from 1024 to 65535"; narrow 360/520/700/1000: switch and primary actions inside the window, no text under 40 px; motion test strictly-between then settled; reduce motion snaps/fades.
- [ ] Step 2: FAIL. Step 3: implement. Step 4: PASS.
- [ ] Step 5: commit `feat(settings): agent access section`.

### Task 7: Connect a tool (config installer) and AI skill section

**Files:**
- Create: `actions/AgentConfigInstaller.kt`
- Modify: `resources/ai-skill/SKILL.md` (new "Debug network requests" section; bump `scrcpy-vwr-skill-version`), `actions/AiSkill.kt` if placeholders needed, `AgentAccessSection.kt`
- Test: `actions/AgentConfigInstallerTest.kt` (temp home with fixture configs)

**Interfaces — Produces:** `enum class AgentConfigStatus { NotAdded, Added, NeedsUpdate }`; `class AgentConfigInstaller(home: Path) { fun status(tool: AiTool, url: String, key: String): AgentConfigStatus; fun add(tool: AiTool, url: String, key: String): Result<Unit>; fun remove(tool: AiTool): Result<Unit>; fun snippet(url: String, key: String): String }`. Entry name `scrcpy-vwr`; URL `http://127.0.0.1:<port>/mcp`; header `Authorization: Bearer <key>`.
- Research each tool's current user-level MCP config (Claude Code user config, Gemini CLI `~/.gemini/settings.json` `mcpServers`, Codex `~/.codex/config.toml` `[mcp_servers.*]`, Grok CLI) and record sources in the report. Merge rules: parse, change only the `scrcpy-vwr` entry, keep everything else byte-for-byte where the format allows; back up the file to `<file>.bak` once before the first write; never write if parsing fails (return the reason).

- [ ] Step 1: tests per tool: add into a config with other servers keeps them; status Added; port change → NeedsUpdate; remove removes only ours; malformed file → failure, file untouched; snippet contains URL and key.
- [ ] Step 2: FAIL. Step 3: implement + wire rows/buttons in the section. Step 4: PASS.
- [ ] Step 5: commit `feat(agent): add the MCP server to AI tools; skill learns network debugging`.

### Task 8: Mirror window: Ask me prompt, agent banner and chips

**Files:**
- Modify: `ui/mirror/network/NetworkTab.kt`, `NetworkBars.kt` (chip row, banner, Whole phone chip label), confirm dialog host
- Test: `ui/mirror/network/AgentUiTest.kt`, narrow tests

Copy: dialog title "Let <tool> control capture?", body "<tool> wants to <action> on <device>. It can then start, stop and change apps in this window until you close it." buttons "Don't allow" / "Allow". Banner "<tool> started watching <app> · N agents reading" with "Take back" (shown while an agent controls or read this device in the last 30 s). Chip row "<tool> is watching: <app> ×" (× removes that app via `setAgentApps`). Whole phone chip: "Whole phone · <tool>" when an agent set All. Chips/banner animate in/out; PriorityBar rule: no dialogs/effects inside bar items.

- [ ] Step 1: scene tests: prompt answers call the gate; Take back calls `PermissionGate.takeBack` + `removeAgent`; × removes one app; banner disappears 30 s after the last agent call (virtual time); narrow 360–1000; motion strictly-between; reduce motion fades.
- [ ] Step 2: FAIL. Step 3: implement. Step 4: PASS.
- [ ] Step 5: commit `feat(network): show and take back agent control in the mirror window`.

### Task 9: Docs, end-to-end test, CI

**Files:** README (AI section: agent access, setup, permissions, privacy, port/key), `site/index.html`, `composeApp/src/jvmTest/.../agent/AgentEndToEndTest.kt` (`-PdeviceTests`), CI unchanged unless needed.

- [ ] Step 1: e2e device test on the emulator: enable server, SDK client connects with the key, `start_capture` (Allow) on a probe app, `wait_for_request` sees its HTTP call, `get_request` masks Authorization, `stop_capture` stops; Origin request refused.
- [ ] Step 2: run full `:composeApp:jvmTest` once, then the device test.
- [ ] Step 3: hand-check with a real tool: add to Claude Code via Settings, ask it to list requests.
- [ ] Step 4: commit `docs,test: agent access docs and end-to-end test`.
