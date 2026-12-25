# Create and Delete Emulators, PR 2: Downloading Android Versions

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The New emulator dialog also offers Android versions that aren't on this computer yet, downloads the chosen one from
Google after its license is accepted, and creates the emulator.

**Architecture:** `emulator/packages/` holds plain code that reads Google's package lists, keeps accepted licenses and installs a
package into the SDK. An app-wide `EmulatorDownloads` queues new emulators: install the image, then call the launcher's existing
create. A version to download is a `SystemImage` whose `download` is set, so the form keeps its rules.

**Tech Stack:** Kotlin JVM, Ktor client (CIO in the app, mock in tests), `java.util.zip`, the JDK's XML parser, Compose Multiplatform
Material 3, Koin, kotlin.test.

**Spec:** `docs/superpowers/specs/2026-12-25-emulator-create-delete-design.md`, sections Create, Downloads and Testing. Mockup:
https://claude.ai/artifact/MEPeDPWPZfETFMkmz7FH7b (situations "Usual", "Download fails", "Disk almost full").

**Left for PR 3:** installing or updating the emulator and platform-tools (with executable bits), no SDK at all, rows for an SDK
without an emulator, Windows or Linux on ARM, `-accel-check`, Windows Hypervisor Platform, KVM.

## Google's lists, checked 2026-12-25

- Base `https://dl.google.com/android/repository/sys-img/`. Five lists, each `<dir>/sys-img2-4.xml`: `android` (tag `default`),
  `google_apis`, `google_apis_playstore`, `android-wear`, `android-tv`. There is **no** list named `default` or
  `android-wear-signed`: signed Wear images are in `android-wear`, with `android-wear-signed` in their path. A zip's URL is relative to
  its list's folder.
- `path` is `system-images;<api>;<tag>;<abi>`. Take the version from it, not from `<api-level>`, which can read `34x`.
- The same path can be listed more than once, with different `<revision>`s. An archive can have a `<host-os>` (`macosx`, `linux`,
  `windows`).
- `channel-0` also holds 16 KB page images; betas are in other channels today but were once in `channel-0`.
- Every checksum is SHA-1. Licenses used: `android-sdk-license`, `android-sdk-arm-dbt-license` and `android-sdk-preview-license`.
- Android 17 (37.2) needs emulator 36.5.11. Wear images name no emulator version.
- An image zip has one top folder named after the ABI, only plain files and folders, and no `package.xml`. Measured unpacked sizes: 1.3 and
  1.9 times the zip.

## Global Constraints

- All code is in `:feature:devices` unless a path says otherwise. `internal` unless another module needs it. Paths below are under
  `feature/devices/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/` (main) and the same under `jvmTest` (tests).
- The app never runs `avdmanager`, `sdkmanager` or Java (Task 8 uses `sdkmanager` once, by hand, to check our work). Tests never touch the real SDK, AVD home, network or an emulator: Ktor's mock engine,
  temp folders, small zips made by the test, and trimmed copies of Google's lists in `jvmTest/resources/sdk-lists/`.
- Requests to Google carry no name, id or app data: a plain GET with Ktor's default headers.
- Nothing is downloaded, and no license is written, before the user presses Create with the license box ticked (or accepted before).
- Cancel or failure at any step leaves the SDK as it was. An existing SDK file is never overwritten in place.
- Copy, exact: "On this computer", "<2.2 GB>" on a row, "Downloads <2.2 GB> from Google first.", "Ready in a few seconds. Nothing to
  download.", "Needs about <9 GB> free. This computer has <4.1 GB>.", "Needs emulator <36.5>", "Couldn't load the versions to download."
  with **Retry**, "Loading more versions…", "I accept the <Android SDK License>", "Downloading <1.1> of <2.2 GB>", "Waiting", "Unpacking…",
  "Creating…", "Download stopped. Check your connection.", "The download was damaged. Try again.", "The disk is full.",
  "Download canceled".
- UI rules in `CLAUDE.md`: works at 360, 520, 700 and 1000 dp; sizes and positions move with `layoutSpring()`; every composable takes
  `motion: Boolean` and tests pass it explicitly.
- Run `./gradlew :feature:devices:jvmTest --tests '<pattern>'`. One Gradle build at a time. If the Kotlin daemon runs out of
  memory, add `-Pkotlin.compiler.execution.strategy=in-process -Dorg.gradle.jvmargs=-Xmx6g`.
- Commit messages end with `Co-Authored-By: Claude Opus 5.6 <noreply@anthropic.com>`.

## Review Focus

1. A zip whose entries point outside its folder (`../`, an absolute path, a drive letter), or with two top folders: refused, nothing written
   outside the temporary folder. (Task 4)
2. Two copies of the app (the installed one and a dev run) share one SDK: neither deletes nor reuses the other's download. (Task 4)
3. The Android version is deleted, or installed by Android Studio, while its download is queued or running. (Tasks 4 and 5)
4. The network drops at 90 percent, or a hotel login page answers instead of Google: a clear reason, Retry works, no half-installed
   version. (Tasks 2 and 4)
5. Two new emulators on the same version, and canceling the first while the second still needs the download. (Task 5)

---

### Task 1: Split `EmulatorSection.kt`

**Files:** Modify `ui/devices/emulators/EmulatorSection.kt` (834 lines). Create `ui/devices/emulators/EmulatorRowItem.kt` (the row, its controls,
subtitle and progress) and `ui/devices/emulators/EmulatorMenu.kt` (the ⋮ menu and its items). Moves only: no behavior or name changes, and
visibility only from `private` to `internal` where a move needs it.

- [ ] **Step 1:** Move the code. `EmulatorSection.kt` keeps the header, the section body, the empty cards and the SDK line.
- [ ] **Step 2:** Run `./gradlew :feature:devices:jvmTest`. Expected: PASS with no test changed.
- [ ] **Step 3:** Commit `refactor(emulators): split the section file`

### Task 2: Read Google's lists

**Files:** Create `emulator/packages/PackageList.kt`, `emulator/packages/RemoteImages.kt`. Modify `emulator/SystemImages.kt`, `feature/devices/build.gradle.kts`
(`libs.ktor.client.core`; `libs.ktor.client.mock` for tests). Test: `emulator/packages/PackageListTest.kt`, `emulator/packages/RemoteImagesTest.kt`,
`jvmTest/resources/sdk-lists/*.xml`.

**Interfaces — produces:**

```kotlin
data class Revision(val major: Int, val minor: Int = 0, val micro: Int = 0) : Comparable<Revision>   // label "36.5" or "36.5.11"
data class License(val id: String, val text: String)
/** [details] is the package's own XML, for package.xml. */
data class RemotePackage(val path: String, val revision: Revision, val displayName: String, val license: License, val url: String,
    val size: Long, val sha1: String, val minEmulator: Revision?, val details: String)
data class SystemImage(/* as today */, val download: RemotePackage? = null)   // dir is where it will be installed

internal fun parsePackageList(xml: ByteArray, baseUrl: String, os: OpenPlatform): List<RemotePackage>
internal fun offeredImages(remote: List<RemotePackage>, installed: List<SystemImage>, sdkRoot: Path, abis: List<String>): List<SystemImage>
class RemoteImages(client: HttpClient) { suspend fun load(): Result<List<RemotePackage>> }   // the five lists, at the same time, kept for the session
```

- [ ] **Step 1: Write the failing tests**
  - `a list is read`: 37.2 Play arm64 gives revision 8, 2326003186 bytes, sha1 `b8a193f175c25f0bd2041380a23999ca66c182b5`, emulator 36.5.11,
    license `android-sdk-arm-dbt-license`, and a full URL under `sys-img/google_apis_playstore/`
  - `only stable releases`: other channels, `37.2-beta1`, `38.0-beta2`, code names, 16 KB page and obsolete packages are left out
  - `a path listed twice keeps the highest revision`; `an archive for another system is not used`
  - `one row per Android version`: 36, 36.1 and 36-ext19 give 36.1; 37.0 and 37.2 give 37.2; Wear 35, only out as `35-ext15`, gives that one
  - `an installed version is not offered again`; `an installed 37.0 keeps its row beside 37.2`
  - `x86_64 wins over x86, and x86 is offered when it is all there is`
  - `nothing older than API 21`, the oldest scrcpy supports
  - `one list that fails fails the load, and the next load tries again`; `a page that isn't a package list is a failure, not an empty list`
  - `a list never loads outside entities` (XXE), and one over 16 MB is refused
- [ ] **Step 2: Run** `--tests '*PackageListTest' --tests '*RemoteImagesTest'`. Expected: compile failure.
- [ ] **Step 3: Implement.** Use `DocumentBuilderFactory` with DTDs and external entities off. A package that can't be read is skipped; a document
  whose root isn't `sdk-sys-img` is an error. Refuse a URL that isn't `https` on `dl.google.com`, and sizes of 0 or less.
- [ ] **Step 4: Run the same tests.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(emulators): read Google's list of Android versions`

### Task 3: Licenses

**Files:** Create `emulator/packages/Licenses.kt`. Test: `emulator/packages/LicensesTest.kt`.

**Interfaces — produces:**

```kotlin
internal fun licenseHash(text: String): String
internal fun isAccepted(license: License, sdkRoot: Path): Boolean
internal fun accept(license: License, sdkRoot: Path)
internal val License.title: String   // "Android SDK License", "Android SDK Arm DBT License"; an unknown id gives "Android license"
```

The hash is the SHA-1 of the text after these replacements, in order: `(?<=\s)[ \t]*` with nothing, `(?<!\n)\n(?!\n)` with a space, ` +` with one
space, then trim.

- [ ] **Step 1: Write the failing tests**
  - `hashes match Google's`: `android-sdk-license` gives `24333f8a63b6825ea9c5514f83c2829b004d1fee`, `android-sdk-arm-dbt-license` gives
    `859f317696f67ef3d7f30a50a5560e7834b43903` (texts from the saved lists)
  - `accept adds a line and keeps the ones there`; `accepting twice writes once`; `an older hash alone is not accepted`
  - `a licenses folder that can't be written throws`, so nothing is downloaded
- [ ] **Step 2: Run** `--tests '*LicensesTest'`. Expected: compile failure.
- [ ] **Step 3: Implement.** The file is `<sdk>/licenses/<id>`, one hash a line.
- [ ] **Step 4: Run the same tests.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(emulators): keep accepted licenses where Android Studio does`

### Task 4: Install a package

**Files:** Create `emulator/packages/PackageInstaller.kt`, `emulator/packages/Unpack.kt`, `emulator/packages/PackageXml.kt`. Test: the same names with `Test`.

**Interfaces — consumes:** `RemotePackage`. **Produces:**

```kotlin
sealed interface InstallStep { data class Downloading(val bytes: Long, val total: Long) : InstallStep; data object Unpacking : InstallStep }
enum class InstallProblem { Offline, Damaged, DiskFull, Busy, Other }
class InstallException(val problem: InstallProblem, cause: Throwable? = null) : IOException()
class PackageInstaller(client: HttpClient, freeSpace: (Path) -> Long = …) {
    /** Returns at once when [target] is already installed. */
    suspend fun install(pkg: RemotePackage, sdkRoot: Path, target: Path, onStep: (InstallStep) -> Unit)
    fun deleteLeftovers(sdkRoot: Path)
}
internal fun unpack(zip: Path, into: Path, ensureActive: () -> Unit): Path   // the single top folder
internal fun packageXml(pkg: RemotePackage): String
internal fun spaceNeeded(downloadBytes: Long): Long   // 3 x the zip (itself, and twice that unpacked), plus 4 GB for the emulator's own files
```

Everything temporary is in `<sdk>/.scrcpy-vwr/`: a `lock` file, held with a `FileLock` for the whole install, and one folder per install. Steps:
take the lock (or `Busy`), check free space, download while hashing, check size and SHA-1, unpack, check that `system.img` and
`source.properties` are there, write `package.xml`, move into place.

- [ ] **Step 1: Write the failing tests**
  - `a package is installed`: the target holds the files and `package.xml`, `installedImages` lists it, and `.scrcpy-vwr` holds no install folder
  - `package.xml names the package`: parsed back, it has the path, revision, `type-details` with its `xsi:type` namespace declared, dependencies, and
    the license with its text. Compare the structure with the saved `package.xml` of an installed image.
  - for each of `a wrong hash`, `a short body`, `a longer body than listed`, `HTTP 404`, `a dropped connection`, `a full disk`, `a cancel while downloading`,
    `a cancel while unpacking`, `a failed move`: the SDK's file tree is the same as before, and the problem is the right one
  - `unsafe zips are refused`: `../x`, `/x`, `C:\x`, two top folders, an entry unpacking to more than its listed size
  - `a folder that isn't a complete install is replaced, and put back when the move fails`
  - `an install that appeared meanwhile is kept`; `a second installer is Busy`; `leftovers go only while nobody holds the lock`
- [ ] **Step 2: Run** `--tests '*PackageInstallerTest' --tests '*UnpackTest' --tests '*PackageXmlTest'`. Expected: compile failure.
- [ ] **Step 3: Implement.** Read `TraceProcessorTool.kt` first and follow its `fetch` and failure sorting; copy the small parts instead of
  depending on its internals. `deleteTree` from `EmulatorLauncher.kt` does the cleanup.
- [ ] **Step 4: Run the same tests.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(emulators): install an Android version from Google`

### Task 5: The queue of new emulators

**Files:** Create `emulator/EmulatorDownloads.kt`. Modify `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/di/AppModule.kt` (a singleton, with an `HttpClient(CIO)`
set up like `traceProcessorTool`'s). Test: `emulator/EmulatorDownloadsTest.kt`; `FullGraphTest` in `composeApp`.

**Interfaces — consumes:** Tasks 3 and 4, `EmulatorLauncher.launchCreate`. **Produces:**

```kotlin
sealed interface PendingState {
    data object Waiting : PendingState
    data class Downloading(val bytes: Long, val total: Long) : PendingState
    data object Unpacking : PendingState
    data object Creating : PendingState
    data class Failed(val reason: String) : PendingState
}
/** [avdId] is set once it is created, so its row can carry on as the real one. */
data class PendingEmulator(val key: Long, val new: NewAvd, val state: PendingState, val avdId: String? = null)
class EmulatorDownloads(/* installer, launcher, scope */) {
    val pending: StateFlow<List<PendingEmulator>>
    fun add(new: NewAvd, sdkRoot: Path, avdHome: Path)
    fun retry(key: Long)
    fun cancel(key: Long)   // also removes a failed one
    fun settled(key: Long)  // the catalog lists its AVD now
}
```

- [ ] **Step 1: Write the failing tests**
  - `a new emulator downloads, unpacks and is created`; `one download at a time, the second waits`
  - `two on the same version share one download`; `canceling the first of two keeps the download for the second`; `canceling the only one stops it`
  - `a failure says why and retry starts again`, for each problem's text; `a license that can't be saved fails before any request`
  - `a version installed meanwhile is not downloaded`; `one deleted before the create is downloaded again on retry`
  - `it goes on without a collector`, since the screen may be gone
- [ ] **Step 2: Run** `--tests '*EmulatorDownloadsTest'`. Expected: compile failure.
- [ ] **Step 3: Implement.** It runs in the app scope. `accept` is called in `add`'s job, before the download. A failed create shows only in the row:
  give the launcher's create a way to skip its failure notice.
- [ ] **Step 4: Run the same tests and** `./gradlew :composeApp:jvmTest --tests '*FullGraphTest'`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(emulators): queue new emulators behind their download`

### Task 6: Form and view model

**Files:** Modify `ui/devices/emulators/NewEmulatorForm.kt`, `ui/devices/emulators/EmulatorsViewModel.kt`. Test: `NewEmulatorFormTest.kt`, `EmulatorsViewModelTest.kt`.

**Interfaces — produces:**

```kotlin
enum class RemoteState { NotLoaded, Loading, Loaded, Failed }
// EmulatorsUiState gains: offers: List<SystemImage> (installed and downloadable, newest first), remote: RemoteState,
//   pending: List<PendingEmulator>, freeSpace: Long?, emulatorVersion: Revision?, licensesToAccept: Map<String, License> (by license id)
// EmulatorEvent gains: LoadVersions, CancelPending(key: Long), RetryPending(key: Long)
internal fun createProblem(form: NewEmulatorForm, freeSpace: Long?): String?      // "Needs about 9 GB free. …"
internal fun needsNewerEmulator(image: SystemImage, installed: Revision?): Revision?
```

- [ ] **Step 1: Write the failing tests**
  - `it opens on the newest version, on this computer or not`; `a version this emulator is too old for can't be picked`, and the newest one that can is picked
  - `too little space`: with and without a download (4 GB is needed even for an installed version); `space that can't be read doesn't block`
  - `versions that load while the dialog is open keep the user's choice`, but an untouched form moves to the newest
  - view model: `opening the dialog loads the lists once`; `offline keeps the installed ones, and Retry loads`; `Create with a download goes to the queue,
    without one straight to the launcher`; `pending names count as taken`; `an image a pending emulator needs isn't deletable`; `a finished one
    is listed once`
- [ ] **Step 2: Run** `--tests '*NewEmulatorFormTest' --tests '*EmulatorsViewModelTest'`. Expected: compile failure.
- [ ] **Step 3: Implement.** `freeSpace` and accepted licenses are read off the main thread when the dialog opens and after each install.
- [ ] **Step 4: Run the same tests.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(emulators): offer Android versions to download`

### Task 7: Dialog and rows

**Files:** Create `ui/devices/emulators/PendingRow.kt`, `ui/devices/emulators/LicenseText.kt`. Modify `AndroidVersionList.kt`, `NewEmulatorDialog.kt`, `EmulatorRows.kt`,
`EmulatorSection.kt`, `README.md`, `site/demo.html`. Test: `NewEmulatorDialogTest.kt`, `EmulatorSectionTest.kt`, `PendingRowTest.kt`, and in `composeApp`
`NarrowWidthsTest.kt` and `DevicesScreenshotTest.kt`.

- [ ] **Step 1: Write the failing tests**
  - version list: a row shows "On this computer" or its size; one that needs a newer emulator is off and says so; "Loading more versions…", then the
    failure text with Retry
  - footer: the download size, "Nothing to download" and the space problem, each with Create on or off as it should be
  - license: `the box shows only for a license not accepted yet`, `Create is off until it is ticked`, `another license clears the tick`, `its link shows
    the text, and Esc closes only that`
  - pending row: each state's text; the bar follows the bytes; Cancel while waiting or downloading; Retry and, in its ⋮ menu, Delete when failed
  - `a pending row becomes the real one in place`: same key, so no exit and no entrance
  - `New is on with no installed version`; with no emulators, the card always offers "New emulator"
  - motion, each with `motion = true` (strictly between, then settled) and `motion = false`: the license row, the footer and the pending row's states
  - `NarrowWidthsTest`: the dialog with a download and a license, and a downloading row, at 360, 520, 700 and 1000 dp
- [ ] **Step 2: Run** `--tests '*NewEmulatorDialogTest' --tests '*EmulatorSectionTest' --tests '*PendingRowTest'`. Expected: failures.
- [ ] **Step 3: Implement.** The license box sits in the footer, so it never scrolls out of view. The text opens in its own `EmulatorDialog` above the
  first. The list is a sealed `ListedRow` (an AVD or a pending emulator), ordered by name with `avdOrder`, keyed as said above. A pending row's percent is
  spoken as a progress value, not on every change.
- [ ] **Step 4: Run the same tests**, then `NarrowWidthsTest` and the screenshots, and compare them with the mockup.
- [ ] **Step 5:** Update the README (what is downloaded, from where, and when) and the demo.
- [ ] **Step 6: Commit** `feat(emulators): download an Android version from the New emulator dialog`

### Task 8: Prove it with a real download

- [ ] **Step 1:** Run `./gradlew jvmTest`. Expected: BUILD SUCCESSFUL.
- [ ] **Step 2:** With the app's own code and the real SDK, install Android TV 12 (`android-31;android-tv`, 763 MB, the smallest TV image) through
  `EmulatorDownloads`, create a TV 1080p, start it and wait for Running. Record the time each step took.
- [ ] **Step 3:** If Android Studio's `sdkmanager` is on this Mac, run `sdkmanager --list_installed` (reading only) and check that it lists the new
  image. This is the only check that Android Studio accepts our `package.xml`.
- [ ] **Step 4:** Cancel a second download partway: `.scrcpy-vwr` holds no install folder.
- [ ] **Step 5:** Delete the TV emulator with its Android version. Compare the size and date of every file in the AVD home and
  `system-images` with a list taken before Step 2: no differences but the folders' own dates.
- [ ] **Step 6:** Open the pull request into `feat/emulator-create`.
