# Agent tools part 3: private data tools Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Give agents screenshot, screen recording, app database and file-pull tools, each behind its own Private data switch, with the recording shown in the mirror title bar chip.

**Architecture:** New tool groups under `agent/tools/` as `Registrar` extensions, like the read tools. A small `AgentMirror` interface hides the live mirror (latest frame, recording) so tools are testable without scrcpy. MCP image answers get a new `Reply.Image`. Databases reuse `DeviceDatabases` + the viewer's fingerprint idea; files reuse `files/DeviceListing.kt` and `files/FileTransfer.kt`. None of these tools change the phone, so none meet the gate; recording needs the mirror window (spec 6.3).

**Tech Stack:** Kotlin, Compose Multiplatform Desktop, Kotlin MCP SDK 0.16 (`io.modelcontextprotocol.kotlin.sdk.types.ImageContent(data: String /*base64*/, mimeType: String, …)`), Skia (`Image.encodeToData(EncodedImageFormat.PNG|JPEG, q)`), sqlite-jdbc (`SQLiteConfig().setReadOnly(true)`).

**Spec:** `docs/superpowers/specs/2026-12-03-more-agent-tools-design.md` (4.2 screenshot + recording, 4.3 databases, 4.4 list/pull, 6.3, 6.4 recording row, 7, 10).

**Branch:** `worktree-more-mcp` (PR #135 holds every part). Base: the head after the read-tools final fix wave.

## Global Constraints

- All read-tools Global Constraints still bind (`docs/superpowers/plans/2026-12-03-agent-tools-pr2.md`): serial defaulting via `phoneSerial()`, switch-off refusal copy, summaries never carry content, `Switch:` line added by the Registrar, IO dispatcher, fixed caps with notes, UI rules from `CLAUDE.md`, one Gradle at a time, commit attribution.
- Every new switch is `SwitchKind.PrivateData`, default on.
- Screen recording needs the mirror window open; it never asks first (user decision 2026-12-03). No tool here uses the gate.
- Files the agent pulls go under `~/Downloads/Scrcpy Vwr/agent/`, never elsewhere (spec 7).
- Every agent-supplied value that reaches a shell string is validated or quoted with `files/DevicePath.kt` `shellQuote`.
- Never trigger a root prompt on the phone: use `RootProbe.detect()`, never `RootProbe.ask()`.

## Switches and groups (exact values)

New group (declare between `Apps` and `Device`): `Files("Files", AgentTab.Phone)`, icon `Icons.Outlined.Folder`.

| AgentSwitch | id | title | description | group |
|---|---|---|---|---|
| `Screenshots` | `screenshot` | "Screenshots" | "See what's on the phone's screen" | Screen |
| `ScreenRecording` | `recording` | "Screen recording" | "Record the mirror window to your Recordings folder" | Screen |
| `AppDatabases` | `db` | "App databases" | "Read databases of debuggable apps, or any app on a rooted phone" | Apps |
| `FilesPull` | `files_pull` | "Copy files from the phone" | "List folders and copy files to Downloads/Scrcpy Vwr/agent" | Files |

Within a group, declare after the existing switches.

## Review Focus

1. `screenshot` with the window closed and no `screencap` support (old or locked phone) → readable error, not a crash or an empty image. (Task 2 `screencapFailureIsExplained`.)
2. `db_query` with a writing statement (`DELETE`, `UPDATE`, `ATTACH`, `PRAGMA journal_mode=WAL`, two statements `SELECT 1; DELETE …`) → refused; the cached copy is unchanged. (Task 4 `writesAreRefused`.)
3. `pull_file` with a path that escapes (`../`, a name with a newline or quote) or a target name that clashes → stays inside the agent folder, unique name, no shell breakout. (Task 5 `pullStaysInTheAgentFolder`.)
4. Agent session ends (client disconnects) while recording → recording stops and the file is kept. (Task 3 `recordingStopsWhenTheSessionCloses`.)
5. The user started a recording; the agent calls `recording_stop` → refused, the user's recording keeps running. (Task 3 `agentCannotStopTheUsersRecording`.)

---

### Task 1: Groundwork — `AgentMirror`, image replies, adb bytes, deps, session close

**Files:**
- Modify: `agent/tools/PhoneDeps.kt`, `agent/AgentToolsImpl.kt` (`Reply.Image`, mapping to `ImageContent`), `di/AppModule.kt`, agent session plumbing (`agent/AgentServer.kt` / `AgentSessionContext`) for a close callback
- Create: `agent/tools/AgentMirror.kt`; tests `agent/tools/FakeAgentMirror.kt`, `agent/tools/ImageReplyTest.kt`

**Interfaces (produces):**
```kotlin
interface AgentMirror {
    fun isOpen(serial: String): Boolean
    fun latestFrame(serial: String): ImageBitmap?          // Screenshot.copyLatest on the session's frames
    fun recording(serial: String): RecordingInfo?           // ScrcpySession.recording.value
    fun startRecording(serial: String, file: Path)          // ScrcpySession.startRecording(file, ext)
    fun stopRecording(serial: String)
    fun results(serial: String): Flow<RecordResult>         // ScrcpySession.recordingResults
    fun model(serial: String): String?
}
class MirrorControllerAgentMirror(private val mirrors: MirrorController) : AgentMirror  // over MirrorController.open
```
- `AgentAdb` gains `suspend fun execOut(serial: String, cmd: String): ByteArray` (→ `AdbClient.execOut`) and `suspend fun pull(serial: String, source: String, target: Path): String?` (→ `AdbClient.exec(*pullArgs(...).toTypedArray())`; returns null on success, else `adbErrorLine`). `FakeAgentAdb` gets matching fakes.
- `PhoneDeps` gains `mirror: AgentMirror`, `captureDir: () -> Path` (`AppSettings.captureDir`), `agentDownloads: () -> Path` (`~/Downloads/Scrcpy Vwr/agent`), `databases: (serial: String) -> DeviceDatabases`, `rootProbe: (serial: String) -> RootProbe`. `PhoneDeps.None` gets inert versions.
- `Reply.Image(val bytes: ByteArray, val mime: String, override val summary: String, val caption: String? = null)` → `CallToolResult(content = listOfNotNull(ImageContent(base64, mime), caption?.let { TextContent(it) }))`.
- Session close: `AgentSessionContext` gains `fun onClose(block: () -> Unit)`; the server calls the blocks when the MCP session ends (transport closed or the server stops). If a hook already exists, use it.

- [ ] Tests: `imageReplyIsBase64ImageContent` (a 2×2 PNG through a throwaway test tool registered by the harness, or via a unit test of the mapping function), `sessionCloseRunsTheHooks` (connect, register a hook, disconnect → runs once).
- [ ] FAIL → implement → PASS (`*ImageReplyTest`, `*Agent*`).
- [ ] Commit `feat(agent): mirror access, image replies and session close hooks for phone tools`

### Task 2: `screenshot`

**Files:** Create `agent/tools/ScreenshotTools.kt`, `agent/tools/ImageScale.kt` (pure: scale + encode); modify `AgentSwitches.kt`, `TOOL_NAMES`, `ACTION_WORDS` (`"took a screenshot"`); test `ScreenshotToolsTest.kt`.

Behavior:
- `screenshot(serial?, max_size?)`: `max_size` default 1280, 64–4096. Window open and a frame available → `mirror.latestFrame`; else `adb.execOut(serial, "screencap -p")` decoded with Skia (`Image.makeFromEncoded`). Bytes that don't decode, or are empty → `Reply.Error("The phone didn't return a screenshot (it may be locked or showing a secure screen).")`.
- `fun encodeForAgent(image: Image, maxSize: Int): Pair<ByteArray, String>`: scale so the longest side ≤ `maxSize` (never upscale), encode PNG; if the PNG is over 1,000,000 bytes, encode JPEG quality 85 instead (`image/jpeg`).
- Caption: `"<w>×<h> from the mirror window"` or `"… from screencap"`. Summary: `"$serial · <w>×<h>"`. Nothing is saved to disk.

- [ ] Tests: `usesTheMirrorFrameWhenOpen` (no adb call recorded), `fallsBackToScreencap`, `scalesToMaxSizeKeepingAspect`, `largeShotsBecomeJpeg`, `screencapFailureIsExplained`, switch-off refusal.
- [ ] FAIL → implement → PASS → commit `feat(agent): screenshot tool`

### Task 3: Recording — `recording_start`, `recording_stop`, auto-stop

**Files:** Create `agent/tools/RecordingTools.kt`, `agent/tools/AgentRecordings.kt`; modify `AgentSwitches.kt`, `TOOL_NAMES`, `ACTION_WORDS` (`"started recording"`, `"stopped recording"`), `agent/DeviceWindow.kt` (`fun noteAgentRecording(tool: String, startedAtMillis: Long?)` — null = ended); test `RecordingToolsTest.kt`.

**Interfaces (produces):** `class AgentRecordings(mirror: AgentMirror, clock: () -> Long, scope: CoroutineScope, maxMs: Long = 30 * 60_000L)` with `start(serial, tool, sessionId, file): Result`, `stop(serial, tool): Path?`, `ownedBy(serial): Owner?` (`Owner(tool, sessionId, file, startedAtMillis)`), `stopAllFor(sessionId)`. One per server (Koin singleton or held by `AgentToolsImpl`).

Behavior:
- `recording_start(serial?, format?)`: window must be open → else `Reply.Refused("Screen recording needs the phone's mirror window open in Scrcpy Vwr. Ask the user to open it.")`. `format` ∈ `mp4` (default), `mkv`. Already recording (anyone) → `Reply.Error("<serial> is already recording to <file name>.")`. File: `Screenshot.captureFile(captureDir(), model, format)`. Calls `mirror.startRecording` on IO, records the owner, calls `DeviceWindow.noteAgentRecording(tool, now)`, schedules the 30-minute stop, registers `session.onClose { stopAllFor(sessionId) }`. Answer: file path and "Call recording_stop when you're done; it stops by itself after 30 minutes."
- `recording_stop(serial?)`: no recording → `Reply.Error("Nothing is recording on <serial>.")`; recording not owned by this tool (user started it, or another agent) → `Reply.Refused("The user started this recording; only they can stop it.")` (or "Another agent started…"). Else stop, wait up to 10 s for `RecordResult` (`Saved` → path; `Failed` → error with its message), `noteAgentRecording(tool, null)`.
- Auto-stop (30 min or session close) does the same stop without an answer; the file is kept.
- If the user stops it from the window, `AgentRecordings` notices (recording flow goes null) and clears the owner + chip.

- [ ] Tests (fake mirror + virtual clock): `startRecordsIntoTheCaptureDir`, `needsTheWindow`, `alreadyRecordingIsAnError`, `stopReturnsTheSavedFile`, `agentCannotStopTheUsersRecording`, `recordingStopsAfterThirtyMinutes`, `recordingStopsWhenTheSessionCloses`, `userStopClearsTheOwner`.
- [ ] FAIL → implement → PASS → commit `feat(agent): screen recording tools that stop on their own`

### Task 4: Chip recording row (spec 6.4)

**Files:** `ui/mirror/agent/AgentChip.kt`, `ui/mirror/network/NetworkController.kt` (implements `noteAgentRecording`: `agentRecording: StateFlow<Map<String /*tool*/, Long /*startedAtMillis*/>>`), the chip's popover; tests `AgentChipTest.kt` + mirror narrow scenes.

Behavior (spec 6.4): while an agent's recording runs, the chip shows a red dot and the timer (`mm:ss`, ticking each second) next to the agent dot; under 520 dp the chip still shrinks to the dot alone but the dot turns red. The popover gains a recording row per agent recording: "Recording · mm:ss" and a **Stop** button that stops it (through a callback the mirror window wires to `ScrcpySession.stopRecording()`; `AgentRecordings` then sees it ended). Motion: the red dot and timer widen in with `layoutSpring()` (width via `layoutDp`), timer digits don't jitter (tabular figures); reduce motion fades.

- [ ] Tests: `recordingShowsRedDotAndTimer` (1000 dp), `narrowChipTurnsRed` (344), `popoverStopStopsTheRecording`, reduce-motion snap; wide mirror screenshot with no agent unchanged.
- [ ] FAIL → implement → PASS (`*AgentChip*`, `*Mirror*Narrow*`, `-Pscreenshots --tests '*Mirror*Screenshot*'`) → commit `feat(mirror): agent recording dot, timer and Stop in the title bar chip`

### Task 5: Databases — `list_databases`, `db_query`

**Files:** Create `agent/tools/DatabaseTools.kt`, `agent/tools/ReadOnlyQuery.kt`; modify `AgentSwitches.kt`, `TOOL_NAMES`, `ACTION_WORDS`; test `DatabaseToolsTest.kt` (+ a small fixture `.db` built in the test with sqlite-jdbc).

Behavior:
- Access: `app_info`'s `parseAppInfo` for `debuggable` (one `dumpsys package <pkg>`), `rootProbe(serial).detect()`; `accessFor`-equivalent: debuggable → `RunAs`; else `AdbRoot`/`Su` when detect says rooted/available-without-prompt; else `Reply.Refused("<pkg> isn't debuggable and the phone isn't rooted, so its databases can't be read.")`.
- `list_databases(serial?, package)`: `DeviceDatabases.list(access)` → `[{name, size, walSize}]`.
- `db_query(serial?, package, db, sql, limit?)`: `limit` default 100, max 200. Pull with the viewer's fingerprint-before-and-after rule (up to 3 attempts; "…is writing to <db>; try again" otherwise) into `cacheDir/db/<serial>/<pkg>/<localFileName>/<fingerprint>/`; reuse that copy when the fingerprint matches; keep only the newest copy per db. Checkpoint the WAL into the cached copy once after pulling (`PRAGMA wal_checkpoint(TRUNCATE)` on a writable connection), then query on a read-only connection (`SQLiteConfig().setReadOnly(true)`), `queryTimeout = 10` s.
- Refuse before running: more than one statement, or a first keyword other than `SELECT`, `WITH`, `EXPLAIN`, or `PRAGMA` without `=` → `Reply.Refused("db_query only reads: use one SELECT (or WITH, EXPLAIN, a read-only PRAGMA).")`. The read-only connection is the second guard.
- Answer: `{columns, rows, truncated, note}`; cells over 2048 chars cut with `…`; BLOBs as `"<blob N bytes>"`. Summary `"$serial · $pkg/$db · N rows"`.

- [ ] Tests (fake `DeviceDatabases`/`RootProbe`): `listsDebuggableAppDatabases`, `notDebuggableNotRootedIsRefused`, `queryReturnsRowsAndCaps`, `writesAreRefused` (each case in Review Focus 2; checksum of the cached file unchanged), `cachedCopyIsReusedByFingerprint`, `busyDatabaseSaysTryAgain`, `longCellsAndBlobs`.
- [ ] FAIL → implement → PASS → commit `feat(agent): list_databases and read-only db_query`

### Task 6: Files — `list_dir`, `pull_file`

**Files:** Create `agent/tools/FileTools.kt`; modify `AgentSwitches.kt` (+ group `Files` and its icon), `TOOL_NAMES`, `ACTION_WORDS`; test `FileToolsTest.kt`.

Behavior:
- Paths: absolute device paths, or relative to an app's data folder when `package` is given (debuggable apps only, through `run-as`). Reject NUL, newline, and (for `package` paths) `..` segments. Quote with `shellQuote`.
- `list_dir(serial?, path, package?)`: `listCommand(path)` (wrapped in `run-as <pkg> sh -c …` for app paths) + `; echo __svwr_exit=$?`, parsed with `parseListing`. Entries capped at 500 with a note. `Blocked`/`Failed` → readable error.
- `pull_file(serial?, path, package?)`: files only (a directory → `BadArgs`). Target `hostUniquePath(agentDownloads(), hostFileName(name), false)`, creating the folder. Shared storage: `adb.pull`. App paths: `execOut("run-as <pkg> cat <quoted>")` written to the file. Size cap 200 MB (check `stat -c %s` first) → refuse over it. Answer: `{path, size, text?}` with `text` when ≤ 64 KB and valid UTF-8 with no NUL. Summary `"$serial · <file name> · <size>"`.

- [ ] Tests: `listsAFolder`, `appFolderNeedsDebuggable`, `pullSavesIntoTheAgentFolder`, `pullStaysInTheAgentFolder` (Review Focus 3), `smallTextComesBackInline`, `binaryHasNoText`, `tooBigIsRefused`, `directoryIsBadArgs`.
- [ ] FAIL → implement → PASS → commit `feat(agent): list_dir and pull_file`

### Task 7: Phone tab, instructions, skill recording example

**Files:** `ui/settings/*` tests for counts (new Files group; Private data tags now appear on the Phone tab), `agent/AgentServer.kt` `INSTRUCTIONS` (new tools; "record this device while you test it" → `recording_start` before, `recording_stop` after), `resources/ai-skill/SKILL.md` (short "Agent tools" section with recording around a test as the worked example; bump `AiSkill.VERSION`), `ui/NarrowWidthsTest.kt` / `AgentSettingsNarrowTest` at 360/520/700/1000 for the Phone tab with six groups.

- [ ] Tests updated/added; `-Pscreenshots --tests '*Settings*Screenshot*'` (Phone render updated, other tabs unchanged).
- [ ] Commit `feat(settings): private data tools on the Phone tab; recording in the agent instructions`
