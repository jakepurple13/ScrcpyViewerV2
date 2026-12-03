# Share Sheet Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add Share buttons, backed by the Nucleus 3 system share sheet, to seven places that produce something worth sending.

**Architecture:** One small common layer (`ui/common/Share.kt`) wraps `NucleusWindow.share`. Each `AppWindow` provides a `Sharer` through a composition local. Components share from inside their own window, so nothing new is threaded through `MirrorWindow`. Outside an `AppWindow`, the default sharer is unsupported, so every Share button is hidden. Existing tests and wide screenshots therefore stay unchanged unless a test provides a fake. Files that only exist for sharing go in a private cache folder, `share/`, which is cleared on app start.

**Tech Stack:** Kotlin, Compose Desktop, Nucleus 3.0.1 (`dev.nucleusframework:nucleus.share` + `nucleus-application`'s `NucleusWindow.share` / `LayoutCoordinates.shareAnchor(density)`), JUnit scene tests (`ImageComposeScene` / compose ui-test).

**Spec:** Mockup https://claude.ai/artifact/TvdxKvisUEJaBya4G2M6tG (spots 1-7 and section 5a, option A), plus user decisions in this conversation (2026-12-02). Branch `worktree-share-sheet`, based on `origin/main` (Nucleus 3.0.1 merged in PR 123).

## Global Constraints

- Follow repo `CLAUDE.md`. Every UI change works at 360, 520, 700 and 1000 dp. Wide layouts stay the same. Use `layoutSpring()` for size and position changes. Read reduce motion from `LocalReduceMotion.current`, and pass `motion` explicitly in tests.
- `PriorityBar` items: never put position callbacks inside a `BarItem`. Share actions there pass `anchor = null` (macOS then points at the window's top centre).
- Hide every Share button when `LocalSharer.current.supported` is false (Linux without a portal, and tests without a fake).
- The share API gives no result. Don't show "Shared" confirmations. A `ShareException` shows a message through the spot's existing status/snackbar path, worded by `shareErrorText`.
- Share icon: `Icons.Filled.Share` (Outlined in bug-report surfaces, which use Outlined). Label/tooltip/contentDescription: "Share".
- Gradle under load: `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process …`. Never run two Gradle builds at once.
- Commit messages end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Review Focus

1. **Share pressed twice quickly**, or while a previous share is still preparing (rendering, exporting, pulling): only one sheet opens, and the button stays inert until the first share finishes. Covered by `ShareLauncher` single-flight (Task 1 test `secondShareWhileBusyIsIgnored`).
2. **Share-only file left on disk forever**, or deleted before the target app reads it: files stay until the next app start, then `ShareFiles.clearStale()` removes them (Task 1 test `clearStaleEmptiesShareDir`).
3. **Logcat share must not look like a save**: no "Saved … to" toast, and the status bar doesn't claim a saved file (Task 5 test `shareExportShowsNoSavedToast`).
4. **Files selection containing a folder, or Linux with several files**: Share is disabled for folders. On Linux it is hidden when more than one item is selected, because the portal there is a save dialog (Task 7 tests).
5. **A pull fails or is cancelled during Files share**: no sheet opens, and the tray shows the failure (Task 7 test `failedPullDoesNotShare`).

---

### Task 1: Share foundation

**Files:**
- Modify: `gradle/libs.versions.toml` (add `nucleus-share = { module = "dev.nucleusframework:nucleus.share", version.ref = "nucleus" }`)
- Modify: `composeApp/build.gradle.kts:173` (add `implementation(libs.nucleus.share)`)
- Create: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/common/Share.kt`
- Modify: `ui/window/AppWindow.kt:160` (provide `LocalSharer provides remember(self) { NucleusSharer(self) }`)
- Modify: `Main.kt` startup (call `ShareFiles.clearStale()` on `Dispatchers.IO`, next to other startup cache work)
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/common/ShareTest.kt`, plus `RecordingSharer` in `jvmTest/.../ui/common/RecordingSharer.kt` for later tasks

**Interfaces (Produces):**
```kotlin
interface Sharer {
    val supported: Boolean
    suspend fun share(request: ShareRequest, anchor: ShareAnchor?)
}
object UnsupportedSharer : Sharer            // supported = false; share throws ShareException(ShareError.Unsupported)
class NucleusSharer(window: NucleusWindow) : Sharer   // supported = ShareSheet.isSupported; share = window.share(request, anchor)
val LocalSharer: ProvidableCompositionLocal<Sharer>   // staticCompositionLocalOf { UnsupportedSharer }

class ShareAnchorRef {                        // from rememberShareAnchor()
    val modifier: Modifier                    // onGloballyPositioned → keeps coordinates
    fun current(): ShareAnchor?               // coordinates?.takeIf { it.isAttached }?.shareAnchor(density)
}
@Composable fun rememberShareAnchor(): ShareAnchorRef

class ShareLauncher {                         // from rememberShareLauncher(onFailed)
    val supported: Boolean
    val busy: Boolean                         // snapshot state; true while prepare+share runs
    fun share(anchor: ShareAnchorRef? = null, prepare: suspend ShareRequestBuilder.() -> Unit)
}
@Composable fun rememberShareLauncher(onFailed: (String) -> Unit = {}): ShareLauncher

object ShareFiles {
    fun dir(): Path                           // ensurePrivateDir(transferCacheRoot()).resolve("share"), created
    fun newFile(name: String): Path           // dir()/<random 8-char folder>/<name>, so the recipient sees the real name
    fun clearStale()                          // deletes everything under dir(); errors ignored
}
fun mimeFor(path: Path): String
fun shareErrorText(e: ShareException): String
```

- [ ] **Step 1: Add the dependency** and run `./gradlew … :composeApp:compileKotlinJvm`. Expected: BUILD SUCCESSFUL.
- [ ] **Step 2: Write failing tests** in `ShareTest.kt`:
  - `mimeForKnownExtensions`: `png→image/png`, `jpg`/`jpeg→image/jpeg`, `gif→image/gif`, `mp4→video/mp4`, `zip→application/zip`, `txt→text/plain`, `logcat→application/json`, `har→application/json`, `json→application/json`. Unknown `x.bin→application/octet-stream`. Case-insensitive (`A.PNG→image/png`).
  - `shareErrorTextWording`: `NoHandler → "No app can receive this"`, `Unsupported → "Sharing isn't available here"`, `Io → "Couldn't read the file to share"`. Others → `"Couldn't share: ${e.message}"`.
  - `newFileKeepsNameInOwnFolder`: two `newFile("a.png")` calls give different parents. Both end in `a.png`, and both sit under `dir()`. Point the cache root at a temp dir in tests through the existing `transferCacheRoot` test override (check `TransferCacheTest` for how).
  - `clearStaleEmptiesShareDir`: after `newFile` + write, `clearStale()` leaves `dir()` empty and still existing.
  - `secondShareWhileBusyIsIgnored`: a compose test with `LocalSharer provides RecordingSharer(gate)`. Call `launcher.share {}` twice while the first is suspended in `prepare`. Assert `RecordingSharer.requests.size == 1` and that `busy` is true during the call and false after.
  - `failureReportsMessage`: a sharer that throws `ShareException(ShareError.NoHandler)` makes `onFailed` receive `"No app can receive this"`.
- [ ] **Step 3: Run them**, expect compile failure or FAIL.
- [ ] **Step 4: Implement `Share.kt`.** `ShareLauncher.share` launches in the composition's scope. It ignores the call when `busy` or `!supported`, runs `prepare` into a `ShareRequestBuilder` via `shareRequest { }` on `Dispatchers.Default`, then calls `sharer.share(request, anchor?.current())`. It catches `ShareException` (→ `onFailed(shareErrorText(e))`) and `IOException` (→ `onFailed("Couldn't prepare the file to share")`). `CancellationException` is rethrown. Anchor is read on the main thread before launching. Provide `LocalSharer` in `AppWindow` and call `clearStale` at startup.
- [ ] **Step 5: Run the tests**, expect PASS. Also run `:composeApp:jvmTest --tests '*NarrowWidthsTest*'`, expect PASS (no UI change yet).
- [ ] **Step 6: Commit** `feat(share): add Nucleus share sheet foundation`.

### Task 2: Screenshot and recording thumbnail (spot 1)

**Files:**
- Modify: `ui/mirror/shots/ScreenshotThumbnail.kt` (`ScreenshotThumbnail` :195, `ThumbnailCard` :246, action rows :359-421)
- Modify: `ui/mirror/MirrorWindow.kt:1273` (pass `onShareFailed = ::notify`)
- Test: `jvmTest/.../ui/mirror/shots/ScreenshotThumbnailTest.kt`

**Interfaces:** Consumes `rememberShareLauncher`, `rememberShareAnchor`, `mimeFor` (Task 1). New param on both composables, added in the same position in the positional call at :237: `onShareFailed: (String) -> Unit = {}`.

- [ ] **Step 1: Failing tests:**
  - `screenshotShareSendsFile`: with `RecordingSharer`, click "Share" on a screenshot thumbnail. The request has one `ShareItem.File(shot.file.toString(), "image/png")`, and the anchor is non-null.
  - `recordingShareSendsVideo`: same for a recording shot, `"video/mp4"` (use the shot's `file`).
  - `editedShotSharesEditedFile`: an `edited = true` shot shares `file`, not `original`.
  - `noShareWithoutSupport`: with no `LocalSharer` provided, there is no node with contentDescription "Share".
- [ ] **Step 2: Run**, expect FAIL.
- [ ] **Step 3: Implement.** Screenshot row order: Copy, Share, Edit, Show in folder. Recording row: Export GIF, Share, Show in folder. Each is `Tip("Share") { IconButton(Modifier.size(ACTION_SIZE).then(anchor.modifier), enabled = !launcher.busy) { … state.touch(); launcher.share(anchor) { file(currentShot.file.toString(), mimeFor(currentShot.file)) } } }`, with the icon at 20 dp, as its siblings. Leave the existing Crossfade as it is. If four icons don't fit the card width at `SpaceEvenly`, report it and don't shrink icons.
- [ ] **Step 4: Run** the thumbnail tests plus `*MirrorScreenshotTest*`, expect PASS.
- [ ] **Step 5: Commit** `feat(share): share screenshots and recordings from the thumbnail`.

### Task 3: GIF export done state and markup editor (spots 2, 3)

**Files:**
- Modify: `ui/mirror/shots/gif/GifExportContent.kt:592-607`
- Modify: `ui/mirror/shots/markup/MarkupEditor.kt` (`EditorToolbar` :423, `MarkupEditorContent` :242)
- Modify: `ui/mirror/shots/markup/MarkupActions.kt` (add `renderMarkedForShare`)
- Test: `GifExportContentTest.kt`, `MarkupEditorTest.kt`, `MarkupActionsTest.kt`

**Interfaces:**
- `internal suspend fun renderMarkedForShare(shot: Shot, marks: List<Mark>, io: CoroutineDispatcher = Dispatchers.IO): Path`. It calls `renderMarked` on the caller thread, then writes `encodePng` to `ShareFiles.newFile("${shot.original.nameWithoutExtension} (marked).png")` on `io`. `finally` closes the Skia bitmap, as `copyMarked` does. The file is **not** deleted.
- `GifExportContent` and `MarkupEditorContent` take no new params: they call `rememberShareLauncher(say)` inside. `GifExportContent` already has `say`. The markup editor uses its existing failure path: check how `copy()` reports failure and reuse it.

- [ ] **Step 1: Failing tests:**
  - `gifDoneShowsShareAndSharesGif`: a done state with a `RecordingSharer`. "Share" is visible, and clicking it records `File(done.file, "image/gif")`. While exporting, "Share" doesn't exist.
  - `renderMarkedForShareWritesNamedPng`: the result's file name is `"<stem> (marked).png"`, it lives under `ShareFiles.dir()`, it decodes as a PNG of the shot's size, and it still exists afterwards.
  - `markupShareSharesRenderedFile`: clicking Share in the editor records one PNG `File` under `ShareFiles.dir()`. The original file is unchanged (same bytes).
- [ ] **Step 2: Run**, expect FAIL.
- [ ] **Step 3: Implement.**
  - **GIF:** inside the existing `AnimatedVisibility(done != null && !state.exporting)`, after "Show in folder", add a `FilledTonalButton` with `Icons.Filled.Share` + "Share" (anchor on it). It inherits that visibility's enter/exit motion. At 360 dp the row must not clip "Close" or the primary button; check with `GifExportWindowTest`/narrow tests, and if it doesn't fit, drop Share's text to icon-only below the width the row needs.
  - **Markup:** an `IconButton` (Share, tooltip "Share") before "Save" in `TOOLBAR_ACTIONS_TAG`, disabled while `state.busy || launcher.busy`. On click it takes `state.busy` the same way `copy()` does, then `launcher.share(anchor) { file(renderMarkedForShare(shot, marks).toString(), "image/png") }`. Note: `renderMarked` must run on the UI thread, so call it before any dispatcher hop. If `prepare` runs on `Default`, render first in the click coroutine and hand the path to `prepare`.
- [ ] **Step 4: Run** the GIF and markup tests plus `*NarrowWidthsTest*`, expect PASS.
- [ ] **Step 5: Commit** `feat(share): share exported GIFs and marked-up screenshots`.

### Task 4: Bug report (spot 4)

**Files:**
- Modify: `ui/bugreport/ReportWindow.kt:317-323` (menu) and `:494` (crash wiring)
- Modify: `ui/bugreport/ReportsScreen.kt` (`FileRow` :268, Open rows :169, Recent rows :192)
- Modify: `ui/bugreport/sections/CrashesScreen.kt` (`CrashesScreen` :248 and `CrashCard` :515 get `onShare`)
- Test: `ReportWindowSceneTest.kt`, `ReportsScreenSceneTest.kt`, `CrashSummarySceneTest.kt` (or the crash scene test that builds `CrashesScreen`)

**Interfaces:**
- `ReportMenuItem("Share report", Icons.Outlined.Share, toolbar = true) { launcher.share { file(report.zip.toString(), "application/zip") } }`, added only when `launcher.supported`. It sits before the reveal item. Toolbar items fold into ⋮ under 520 dp already, so anchor is null.
- `CrashesScreen(…, onShare: ((CrashEvent) -> Unit)? = null)`. When non-null, `CrashCard` adds `BarItem("share", priority = 3, menuLabel = "Share", onMenuClick = onShare) { Action("Share", Icons.Outlined.Share, onShare) }` after "copy". ReportWindow passes `{ launcher.share { title = "${it.type.badge} ${it.pkg}"; text(crashCopyText(it)) } }` when supported, else null.
- `FileRow(…, onShare: (() -> Unit)? = null)`: a trailing 36 dp `IconButton` (Outlined Share, tooltip "Share"), with its own anchor; `FileRow` isn't in a PriorityBar. `ReportsScreen` shares the row's zip with its own `rememberShareLauncher`. It is hidden when unsupported.

- [ ] **Step 1: Failing tests:**
  - `reportMenuSharesZip`: ReportWindow scene with `RecordingSharer`. Click "Share report" and the request is `File(zip, "application/zip")`.
  - `reportsRowShareSharesZip`: in ReportsScreen, a Recent row's Share records that row's zip. Clicking the Share icon doesn't open the report (`onOpen` is not called).
  - `crashShareSendsText`: CrashesScreen with `onShare`; clicking Share calls it with that crash. In the ReportWindow scene, the request holds one `ShareItem.Text(crashCopyText(e))`.
  - `noShareItemsWithoutSupport`: none of the three appear without a sharer.
- [ ] **Step 2: Run**, expect FAIL.
- [ ] **Step 3: Implement** as in Interfaces. Check the Reports list at 360 dp: the row's name must keep ≥ 40 px (`NarrowWidthsTest` rule).
- [ ] **Step 4: Run** the bug report scene tests plus `*NarrowWidthsTest*`, expect PASS.
- [ ] **Step 5: Commit** `feat(share): share bug reports and crash traces`.

### Task 5: Logcat export menu, option A (spot 5)

**Files:**
- Modify: `logcat/LogcatExport.kt:77` (`Done` gets `shared: Boolean = false`)
- Modify: `ui/mirror/logcat/LogcatController.kt:407` (`export` gets `onDone`)
- Modify: `ui/mirror/logcat/LogcatExportUi.kt` (`ExportMenu` rows get a trailing share icon; `exportStatusText`; the toast skips shared results; `LogcatExportButton` holds the anchor + launcher)
- Test: `LogcatExportControllerTest.kt`, `LogcatExportUiTest.kt`

**Interfaces:**
- `fun export(format: ExportFormat, pick: suspend (String, String) -> Path?, share: Boolean = false, onDone: (Path) -> Unit = {})`. On success it sets `Done(target, rows.size, shared = share)` and then calls `onDone(target)` on the main thread. Cancel and failure never call `onDone`.
- `exportStatusText(Done(shared = true))` = `"Ready to share ${path.fileName}"`.
- `ExportMenu(lines, filter, motion, onPick: (ExportFormat) -> Unit, onShare: ((ExportFormat) -> Unit)?)`. When `onShare` is non-null, each `DropdownMenuItem` gets `trailingIcon = { IconButton(onClick = { onShare(format) }) { Icon(Icons.Filled.Share, "Share ${format.extension}") } }`. Use `".logcat"`/`".txt"` as in the format's extension field, check its exact value. The icon is at alpha 0.6 and goes to 1 on row hover/focus (150 ms tween, snaps under reduce motion). Row click still saves.
- Share pick: `{ name, ext -> ShareFiles.newFile("$name.$ext") }`. Then `onDone = { path -> launcher.share(anchor) { file(path.toString(), mimeFor(path)) } }`, where the anchor is on the export button. If that button sits inside a `BarItem`, pass `null` instead (check `LogcatTab.kt:192`).

- [ ] **Step 1: Failing tests:**
  - Controller `shareExportCallsOnDoneWithFile`: `export(Text, pick = temp, share = true, onDone)`. `onDone` gets the target, the file holds threadtime lines, and the state is `Done(shared = true)`.
  - Controller `canceledShareExportDoesNotCallOnDone`.
  - UI `menuRowsShowShareIcons`: with a sharer, both rows have "Share .logcat"/"Share .txt" nodes; without one, neither exists.
  - UI `shareIconSharesWithoutSaveDialog`: clicking "Share .txt" never calls the save `pick` (it throws if called), and `RecordingSharer` gets one `File` ending `.txt` with `text/plain`.
  - UI `shareExportShowsNoSavedToast`: after a shared export, no node with text starting "Saved" exists. The status text is "Ready to share …".
- [ ] **Step 2: Run**, expect FAIL.
- [ ] **Step 3: Implement** as in Interfaces. The button's ring/check motion is unchanged for shared exports.
- [ ] **Step 4: Run** the logcat export tests plus `*LogcatExport*`, expect PASS.
- [ ] **Step 5: Commit** `feat(share): share logcat exports from the export menu`.

### Task 6: Network detail (spot 6)

**Files:**
- Modify: `ui/mirror/network/NetworkDetail.kt` (`DetailActions` :123, `CopyActions` :254, `FlowCopyActions` :309)
- Modify: `ui/mirror/network/NetworkTab.kt:528-545` (build the share actions)
- Test: `NetworkFlowDetailTest.kt`, `NetworkTabTest.kt`, `NetworkNarrowTest.kt`

**Interfaces:**
- `internal class DetailActions(val copy: (String, String) -> Unit, val saveHar: () -> Unit, val shareText: ((title: String, text: String) -> Unit)? = null, val shareHar: (() -> Unit)? = null)`. They are null when unsupported, and the menu items are hidden then.
- NetworkTab: `shareText = { title, text -> launcher.share { this.title = title; text(text) } }`. `shareHar = { launcher.share { val p = ShareFiles.newFile(harFileName(view.app, LocalDate.now())); Files.writeString(p, harJson(view.appRows, APP_VERSION)); file(p.toString(), "application/json") } }`. Take a snapshot of `view.appRows` on the main thread before `prepare`. `launcher = rememberShareLauncher(say)`.
- Menu (HTTP, `CopyActions`): after the copy items and before the divider, add "Share as cURL" (`shareText("cURL", curlBash(e))`). After "Save all as HAR", add "Share HAR". Both use `leadingIcon = Icons.Filled.Share`. In `FlowCopyActions`, add "Share as mosquitto_pub" next to its copy item, only where that copy exists, plus "Share HAR". Secrets: use exactly the same strings as the Copy items, which are already masked.

- [ ] **Step 1: Failing tests:**
  - `shareCurlSendsMaskedText`: open the ▾ menu, click "Share as cURL", and the request text equals `curlBash(e)`. With a header `authorization: Bearer abc` and masking on, the text doesn't contain `abc`.
  - `shareHarSendsFile`: the request holds one `File` named `harFileName(...)` with `application/json`, and the file parses as JSON with `log.entries` size = rows.
  - `noShareItemsWithoutSupport`.
- [ ] **Step 2: Run**, expect FAIL.
- [ ] **Step 3: Implement** as in Interfaces. The detail toolbar doesn't change, so narrow layouts are unaffected; confirm with `NetworkNarrowTest`.
- [ ] **Step 4: Run** the network tests, expect PASS.
- [ ] **Step 5: Commit** `feat(share): share requests as cURL and captures as HAR`.

### Task 7: Files tab selection (spot 7)

**Files:**
- Modify: `files/FileTransfer.kt` (`TransferRequest` gets `sharesAfter: Boolean = false`, pulled into `tempRoot/<serial>/share/<random>/` like `opensAfter` → `open/`; `hostResult` set)
- Modify: `ui/mirror/files/FilesBrowser.kt` (add `pullForShare`)
- Modify: `ui/mirror/files/SelectionBar.kt` (`SelectionBar` :66 / `Bar` :99 get `onShare: (() -> Unit)?` and `shareEnabled: Boolean`)
- Modify: `ui/mirror/files/FilesTab.kt:619` (wire it)
- Test: `FilesNarrowTest.kt`, `FilesBrowserTest.kt` (or `OpenOnComputerTest.kt` style), `FileTransferTest.kt`

**Interfaces:**
- `fun pullForShare(names: List<String>, onReady: (List<Path>) -> Unit)` in `FilesBrowser`. It enqueues one `TransferRequest(sharesAfter = true)` per name, then watches those job ids like `openWhenDone`. When all are `Done`, it calls `onReady(hostResults in names order)` once. If any job is `Failed` or `Cancelled`, `onReady` is never called; the tray already shows the failure.
- Bar: after Pull, a `TextButton` (inversePrimary colours like Pull) with `Icons.Filled.Share` + "Share", anchored. It is hidden when `onShare == null`. It is disabled with tooltip "Folders can't be shared" when the selection has a directory. On Linux (`OpenPlatform.current() == OpenPlatform.Linux`, check the enum name) with more than one item selected it is hidden. It goes in the same fold logic as Rename/Delete only if the bar overflows at 360 dp. Otherwise it stays visible, as Pull does.
- FilesTab: `onShare = { browser.pullForShare(selectedNames) { paths -> launcher.share(anchor) { paths.forEach { file(it.toString(), mimeFor(it)) } } } }`.

- [ ] **Step 1: Failing tests:**
  - `pullForShareCallsOnReadyWithAllFiles` (fake device/transfer queue as `OpenOnComputerTest` does): three files go into the `share` cache folder, and `onReady` is called once with three paths in order.
  - `failedPullDoesNotShare`: one job fails, and `onReady` is never called.
  - `shareDisabledForFolders` and `shareHiddenOnLinuxMulti`: SelectionBar scene states.
  - `shareSendsPulledFiles`: FilesTab scene with `RecordingSharer` and a fake transfer that completes. The request holds three `File` items with MIME from `mimeFor`.
  - Narrow: at 360 dp the bar shows Pull and Share, and "N selected" text keeps ≥ 40 px, or Share folds by the bar's rule (extend `FilesNarrowTest`).
- [ ] **Step 2: Run**, expect FAIL.
- [ ] **Step 3: Implement** as in Interfaces.
- [ ] **Step 4: Run** the files tests plus `*NarrowWidthsTest*`, expect PASS.
- [ ] **Step 5: Commit** `feat(share): share device files from the Files selection bar`.

### Task 8: Full check and hand test

- [ ] Run the full `:composeApp:jvmTest`, expect PASS. Run `-Pscreenshots` screenshot tests and compare wide renders before and after; they should match, since screenshot tests have no sharer.
- [ ] Launch `./gradlew :composeApp:run` and give the user a numbered hand-check list. It covers one share per spot on macOS, the anchor pointing at the button, the logcat icon fade, Files with 3 photos to AirDrop, and an error path.
