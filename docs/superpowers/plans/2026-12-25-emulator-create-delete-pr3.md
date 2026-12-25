# Create and Delete Emulators, PR 3: Installing the SDK and Emulator

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** On a computer with no Android SDK, New emulator downloads everything it needs from Google and the emulator starts. An SDK that is
already there is used as it is, and only what it lacks is added.

**Architecture:** Google's tools list is read beside the image lists, and `PackageInstaller` learns to install `emulator` and
`platform-tools`. `EmulatorDownloads` runs a list of packages for each new emulator instead of one, and can also fetch the tools for an
emulator that exists already. The launcher checks once whether this computer can run emulators.

**Tech Stack:** Kotlin JVM, Ktor client (CIO in the app, mock in tests), `java.util.zip`, Compose Multiplatform Material 3, Koin, kotlin.test.

**Spec:** `docs/superpowers/specs/2026-12-25-emulator-create-delete-design.md`, sections Create, Downloads and Computers that can't run it.
Mockup: https://claude.ai/artifact/MEPeDPWPZfETFMkmz7FH7b (situations "No Android SDK" and "Windows setting off").

This is the last part. After it: a hand check on macOS and Windows, `feat/emulator-create` into `main`, then the release.

## Which SDK is used

| What the app finds (`findSdk`, unchanged order: chosen folder, `ANDROID_HOME`, `ANDROID_SDK_ROOT`, the default) | What it does |
|---|---|
| An SDK with an emulator and platform-tools | Uses it. Downloads only the Android version, as today. |
| An SDK without one of them | Uses it, and adds what is missing. |
| An SDK whose emulator is too old for the chosen version | Uses it, and updates the emulator. |
| No folder | Installs into the platform's default folder. |
| An empty folder | Installs into it. |
| A folder with other things in it, or one that can't be written | Installs nothing, names the folder, offers to choose another. |

## Facts, checked 2026-12-25

- `https://dl.google.com/android/repository/repository2-3.xml` (450 KB, root `sdk-repository`) lists `emulator` and `platform-tools`. Each is
  there more than once; only `channel-0` counts: emulator 37.3.10 and platform-tools 37.0.3, both `android-sdk-license`. Zip URLs are
  relative to `https://dl.google.com/android/repository/`.
- Archives have `<host-os>`, and the emulator's also `<host-arch>` (`x64`, `aarch64`). Emulator archives exist for macOS on both, and for
  Linux and Windows on `x64` only.
- Emulator zips: 351 to 488 MB, up to 3.15 times that unpacked. **More than the 2 times the installer assumes today.**
- Each zip has one top folder, `emulator` or `platform-tools`, with plain files, no links and no `package.xml`. macOS and Linux zips hold Unix
  modes (`0755`, `0644`); Windows zips hold none that matter.
- `java.util.zip` doesn't give an entry's mode. The JDK's zip file system does, but its module (`jdk.zipfs`) isn't in the packaged app, so
  using it would only fail there. Read the modes from the zip's central directory instead.
- `emulator -accel-check` works in an SDK that holds nothing else. Exit code 0 means yes. The other codes, from Android Studio's
  `AccelerationErrorCode`: 6 not installed, 7 obsolete, 8 no device, 9 off in the BIOS, 11 no permission, 12 open failed, 13 call failed, 14 too
  old, 138 the check broke. On Windows, 6 to 8 and 11 to 14 all mean Windows Hypervisor Platform is off.

## Global Constraints

- All code is in `:feature:devices` unless a path says otherwise. `internal` unless another module needs it. Paths are under
  `feature/devices/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/` (main) and the same under `jvmTest` (tests).
- The app never runs `sdkmanager`, `avdmanager` or Java. Tests never touch the real SDK, AVD home, network, an emulator, PowerShell or
  `dism`: mock engine, temp folders, zips made by the test, and a trimmed `repository2-3.xml` in `jvmTest/resources/sdk-lists/`.
- Nothing is downloaded, and no folder or license written, before the user presses Create, Start or Retry with every license box ticked.
- Cancel or failure at any step leaves the SDK as it was. A working emulator is never left missing: the old one goes back.
- Only `emulator`, `platform-tools`, an empty `platforms`, `system-images/…`, `licenses` and `.scrcpy-vwr` are ever written in an SDK.
- Tools are only fetched when missing, or when the chosen Android version needs a newer emulator. Never updated for its own sake.
- The app never restarts the computer, and asks for administrator rights only after the user presses **Turn on**.
- Copy, exact:
  - Card: "No emulators yet", "Create a virtual phone, tablet, watch or TV to use without a real device. Scrcpy Vwr downloads what it needs
    from Google.", **New emulator**, **I already have the Android SDK**.
  - Card for a wrong folder: "This isn't an Android SDK", "<folder> has other files in it, so nothing is installed there.", **Choose another
    folder**. For one that can't be written: "Scrcpy Vwr can't write to <folder>."
  - Footer: "Downloads <2.7 GB> from Google first: Android Emulator and <Android 17>.", "Downloads <2.7 GB> from Google first, with an
    update of Android Emulator."
  - Row: "Stop all emulators to update Android Emulator.", "Installing Android Emulator…".
  - Start dialog: "Download Android Emulator?", "<name> needs it to start. Downloads <420 MB> from Google.", **Download and start**.
  - "Google has no Android Emulator for this computer."
  - "Windows Hypervisor Platform is off." with **Fix…**; "Turn on Windows Hypervisor Platform?", "Emulators need this Windows feature. Windows
    asks for permission, then needs a restart.", **Turn on**; then "Restart Windows to finish."
  - "This computer can't use KVM." with **Fix…**; "Virtualization is off in this computer's BIOS."
- UI rules in `CLAUDE.md`: works at 360, 520, 700 and 1000 dp; sizes and positions move with `layoutSpring()`; every composable takes
  `motion: Boolean` and tests pass it explicitly. Wide layouts that aren't part of this stay as they are.
- Run `./gradlew :feature:devices:jvmTest --tests '<pattern>'`. One Gradle build at a time, and none while the app runs from Gradle. If the Kotlin
  daemon runs out of memory, add `-Pkotlin.compiler.execution.strategy=in-process -Dorg.gradle.jvmargs=-Xmx6g`.
- Commit messages end with `Co-Authored-By: Claude Opus 5.6 <noreply@anthropic.com>`.

## Review Focus

1. The user's own SDK holds an emulator that is running, or is started while the update is being put in place: the update waits, and a start at
   that moment is refused with a notice. (Tasks 2 and 4)
2. The app is killed between moving the old emulator aside and moving the new one in: the next start puts the old one back. (Task 2)
3. The SDK folder is chosen by mistake, such as Documents: nothing is written to it. (Task 3)
4. Android Studio installs the emulator while ours is downloading: theirs is kept, ours is dropped, and the new emulator is still created. (Task 2)
5. The tools are in but the image download fails, or is canceled: Retry downloads only the image, and the tools stay. (Task 4)

---

### Task 1: The tools in Google's list, and file modes

**Files:** Modify `emulator/packages/PackageList.kt`, `RemoteImages.kt`, `Unpack.kt`. Create `emulator/packages/ZipModes.kt`. Tests: `PackageListTest`,
`RemoteImagesTest`, `UnpackTest`, new `ZipModesTest`; add `repository2-3.xml` (trimmed: both tools in channels 0 and 2, one other package).

**Interfaces, produces:**
- `const val EMULATOR = "emulator"`, `const val PLATFORM_TOOLS = "platform-tools"`: the `RemotePackage.path` of each.
- `parsePackageList(xml, baseUrl, os, arch: String = System.getProperty("os.arch"))` also takes an `sdk-repository` list, from which it keeps
  only those two paths. `RemoteImages.load()` returns them in the same list as the images. `offeredImages` already skips them.
- `fun hasEmulator(os: OpenPlatform, arch: String): Boolean`: false only for Windows and Linux on ARM.
- `fun executables(zip: Path): Set<String>`: the names of entries whose Unix mode has the owner's execute bit.

- [ ] **Step 1: Failing tests.** The list gives emulator 37.3.10 and platform-tools 37.0.3, never 37.4.5 or 37.0.4; the archive matches OS and
  arch (`aarch64` and `arm64` are one, `x86_64` and `amd64` are `x64`); no emulator for Windows or Linux on ARM, but platform-tools stay; an
  archive with no `host-arch` fits all. `load()` fails when the tools list can't be loaded, and asks for six addresses.
  `executables`: a zip with modes, one made on Windows (host 0: empty set), a zip comment, a broken directory (`ZipException`).
- [ ] **Step 2:** Run them. Expected: FAIL.
- [ ] **Step 3: Implement.** `ZipModes.kt` finds the end record in the last 65,557 bytes and walks the directory. Zip64 isn't needed under
  4 GB: refuse it with a `ZipException`. `unpack` sets the execute bit for owner, group and others on those files where the disk has POSIX
  permissions, before the file is forced to disk. Never any other bit: no setuid, nothing writable by others.
- [ ] **Step 4:** Run the tests, plus an unpack test that a `0755` entry can be executed and a `0644` one can't (skipped on Windows). PASS.
- [ ] **Step 5: Commit** `feat(emulators): read Google's emulator and platform-tools packages`.

### Task 2: Install and update a tool

**Files:** Modify `emulator/packages/PackageInstaller.kt`; move what an installed package looks like to a new `emulator/packages/PackageKind.kt`.
Create `emulator/RunningEmulators.kt`. Tests: `PackageInstallerTest`, new `RunningEmulatorsTest`.

**Interfaces, produces:**
- `PackageInstaller.install(pkg, sdkRoot, target, beforeReplace: suspend (move: suspend () -> Unit) -> Unit = { it() }, onStep)`. For a tool, `target`
  is `<sdkRoot>/<path>`. `beforeReplace` is only called when something installed is replaced, and must call `move`.
- `fun installedRevision(sdkRoot: Path, tool: String): Revision?`, from `source.properties`; null when the tool is missing or incomplete.
- `fun emulatorsRunningFrom(sdkRoot: Path, processes: () -> List<Path> = ::processPaths): Boolean`: whether any process runs a file inside
  `<sdk>/emulator`, by real path. This also sees emulators that adb doesn't list.

- [ ] **Step 1: Failing tests.** For each tool: installs into a missing SDK root (created), with `package.xml` and working execute bits; complete
  means the binary (`emulator`, `adb`, with `.exe` on Windows) and `source.properties` have content; same or newer revision already there
  returns at once; an older one is replaced; an incomplete one is replaced without `beforeReplace`; a wrong top folder is refused.
  Replace: a failed second move puts the old one back; killed after the first move, `deleteLeftovers` puts it back; cancel while
  `beforeReplace` waits leaves the old one; a newer one that appears while waiting is kept. The space check uses 4 times a tool's zip.
  Platform-tools also makes an empty `platforms` when there is none. Every image test still passes unchanged.
- [ ] **Step 2:** Run them. Expected: FAIL.
- [ ] **Step 3: Implement.** One `PackageKind` for each of image and tool decides the target, the expected top folder, the files that must have
  content and whether what is there will do. What is moved aside keeps its path relative to the **SDK root** in `previous/`, so that putting
  it back works for both.
- [ ] **Step 4:** Run `PackageInstallerTest`, `RunningEmulatorsTest`. PASS.
- [ ] **Step 5: Commit** `feat(emulators): install and update the emulator and platform-tools`.

### Task 3: Decide where to install and what is missing

**Files:** Modify `emulator/AndroidSdk.kt`. Create `emulator/SdkSetup.kt`. Tests: `AndroidSdkTest`, new `SdkSetupTest`.

**Interfaces, produces:**
- `SdkLookup.NotFound(defaultPath: String, root: Path?)`: the folder an install would make; null only on Windows without `LOCALAPPDATA`.
- `sealed interface InstallFolder { Ready(root: Path); NotAnSdk(root: Path); ReadOnly(root: Path); None }` and
  `fun installFolder(sdk: SdkLookup): InstallFolder`, which writes nothing.
- `fun missingTools(sdkRoot: Path, remote: List<RemotePackage>, needed: Revision?): List<RemotePackage>?`: platform-tools first, then the emulator,
  each only when missing or, for the emulator, older than `needed`. Null when one is needed and Google's list doesn't have a fitting one.

- [ ] **Step 1: Failing tests.** An SDK is a folder with at least one of `platform-tools`, `platforms`, `build-tools`, `system-images`,
  `cmdline-tools`, `tools`, `emulator`, `licenses` or `.scrcpy-vwr` in it. Empty ignores `.DS_Store`, `desktop.ini` and `Thumbs.db`. A missing
  root is Ready when its nearest existing parent can be written. A linked SDK folder is Ready at its real path. `missingTools` for every row of
  the table above, and offline (`remote` empty: an empty list when nothing is needed, else null).
- [ ] **Step 2:** Run them, FAIL. **Step 3:** Implement. **Step 4:** Run them, PASS.
- [ ] **Step 5: Commit** `feat(emulators): decide where the SDK goes and what it lacks`.

### Task 4: The queue installs several packages

**Files:** Modify `emulator/EmulatorDownloads.kt`, `emulator/EmulatorLauncher.kt`, `composeApp/…/di/AppModule.kt`. Tests: `EmulatorDownloadsTest`,
`EmulatorLauncherTest`.

**Interfaces, produces:**
- `EmulatorDownloads.add(new: NewAvd, sdkRoot: Path, avdHome: Path, tools: List<RemotePackage> = emptyList())`.
- `EmulatorDownloads.installTools(avdId: String, sdkRoot: Path, tools: List<RemotePackage>, cold: Boolean)` and
  `val installing: StateFlow<Map<String, PendingState>>` by AVD id; `cancelInstall(avdId)`, `retryInstall(avdId)`. Once installed, it starts that AVD.
- `PendingState.WaitingForStop` (its row says "Stop all emulators to update Android Emulator.") and `PendingState.Unpacking(tool: Boolean = false)`.
- `EmulatorLauncher.whileNoneStarts(action: suspend () -> Unit)`: starts are refused meanwhile with "Android Emulator is being updated. Try again
  in a moment."

- [ ] **Step 1: Failing tests.** Order: platform-tools, emulator, image. `Downloading` counts all of an entry's packages: its total stays the same
  from start to end and its bytes never go down. Two entries that need the same tool share its install; canceling one leaves it running for
  the other. After a failed image, Retry installs only what is still missing. Every distinct license is saved before the first download.
  An update waits as `WaitingForStop` while `emulatorsRunningFrom` is true, checks again every 2 seconds and right after an emulator stops, can be
  canceled, and does the move inside `whileNoneStarts`, after one more check. `installTools` starts the AVD once, and not after a cancel. All
  existing tests pass, changed only where a constructor changed.
- [ ] **Step 2:** Run them, FAIL.
- [ ] **Step 3: Implement.** An `Install` stays one package. An `Entry` holds the packages it still needs, and its total from when it began.
- [ ] **Step 4:** Run both test classes, PASS. **Step 5: Commit** `feat(emulators): download the emulator along with the Android version`.

### Task 5: The view model and the form

**Files:** Modify `ui/devices/emulators/EmulatorsViewModel.kt`, `NewEmulatorForm.kt`, `NewEmulatorFooter.kt` (text only). Tests: `EmulatorsViewModelTest`,
`NewEmulatorFormTest`.

**Interfaces, produces:**
- `EmulatorsUiState`: `installFolder: InstallFolder?`, `supported: Boolean`, `toolsNeeded: List<RemotePackage>?` (to start anything), `installing:
  Map<String, PendingState>`.
- `fun toolsFor(image: SystemImage): List<RemotePackage>?` on the state: what creating with it downloads besides the image; null when it can't be used.
- `EmulatorEvent.Create(new, acceptedLicenses: Set<License>)`; `EmulatorEvent.InstallAndStart(avdId, cold, acceptedLicenses: Set<License>)`;
  `EmulatorEvent.CancelInstall(avdId)`, `RetryInstall(avdId)`.
- `spaceNeeded` takes the packages: 3 times an image's zip, 4 times a tool's, plus 4 GB.

- [ ] **Step 1: Failing tests.** With no SDK: versions are offered, Create passes the default folder and both tools, and nothing is created on disk
  before it. `NoEmulator`: AVDs are listed and can be deleted. "Needs emulator <36.5>" only when Google's emulator is too old as well, or the
  lists aren't loaded. A new emulator isn't canceled when its own install turns `NotFound` into an SDK (`keepOnly` compares with the install folder,
  not only a found SDK), but is when another folder is chosen. Create is refused with a notice for `NotAnSdk`, `ReadOnly` and a missing license.
  Start with `toolsNeeded` not empty does nothing by itself: the dialog in Task 6 sends `InstallAndStart`.
- [ ] **Step 2:** Run them, FAIL. **Step 3:** Implement. **Step 4:** Run them, PASS.
- [ ] **Step 5: Commit** `feat(emulators): offer new emulators without an SDK`.

### Task 6: The screens

**Files:** Modify `EmulatorSection.kt`, `EmulatorRowItem.kt`, `PendingRow.kt`, `NewEmulatorDialog.kt`, `NewEmulatorFooter.kt`, `LicenseText.kt` in
`ui/devices/emulators/`. Create `InstallEmulatorDialog.kt` there. Tests: `EmulatorSectionTest`, `NewEmulatorDialogTest`, `PendingRowTest`,
`EmulatorRowNarrowTest`, new `InstallEmulatorDialogTest`, and `NarrowWidthsTest` in `composeApp`.

- [ ] **Step 1: Failing tests** at 360, 520, 700 and 1000 dp, with and without motion: the first card with both buttons; the wrong folder and
  read-only cards; New disabled with its reason as tooltip where Google has no emulator, while existing rows keep working; the footer's two new
  texts; one checkbox for each license not yet accepted, each with its own link, Create off until all are ticked; Start on a row without the
  tools opens the dialog, and the row then shows the download with Cancel; the `WaitingForStop` row. Esc and focus as in `DeleteEmulatorDialog`.
- [ ] **Step 2:** Run them, FAIL.
- [ ] **Step 3: Implement.** The two cards for "No Android SDK found" and "Android Emulator isn't installed" go away. The SDK line shows as soon as
  there is a folder, also without an emulator. The row of an existing emulator uses the same progress as a new one's.
- [ ] **Step 4:** Run them, then `-Pscreenshots` before and after at 1000 dp: screens with an SDK must match. PASS.
- [ ] **Step 5: Commit** `feat(emulators): set up emulators from an empty computer`.

### Task 7: Computers that can't run it yet

**Files:** Create `emulator/Acceleration.kt`, `ui/devices/emulators/AccelerationDialog.kt`. Modify `emulator/EmulatorLauncher.kt`, `EmulatorRowItem.kt`.
Tests: new `AccelerationTest`, `AccelerationDialogTest`, and `EmulatorLauncherTest`.

**Interfaces, produces:**
- `enum class AccelProblem { WindowsFeatureOff, KvmMissing, KvmNoAccess, FirmwareOff }`; `fun accelProblem(exitCode: Int, os: OpenPlatform): AccelProblem?`.
- `AvdState.Failed(reason, cold, problem: AccelProblem? = null)`.
- `suspend fun turnOnHypervisorPlatform(run: suspend (List<String>) -> Int): TurnOn` with `enum class TurnOn { RestartNeeded, Done, Refused, Failed }`.

- [ ] **Step 1: Failing tests.** Codes as in Facts. 0, 138, unknown codes, a check that can't start and one that takes over 10 seconds all let the
  start go ahead. The check runs before the first start and is kept once it passes; after a problem, Retry checks again. A Stop during the
  check wins. macOS is never checked. Turning on: exit 0 is Done, 3010 RestartNeeded, 1223 Refused (the permission was declined), others Failed.
- [ ] **Step 2:** Run them, FAIL.
- [ ] **Step 3: Implement.** Windows runs, through PowerShell's `Start-Process -Verb RunAs -Wait -PassThru`, exactly `dism.exe /Online
  /Enable-Feature /FeatureName:HypervisorPlatform /All /NoRestart`, with `dism.exe` by its full path in `%SystemRoot%\System32`. The command is
  fixed text with nothing from the user in it. On Linux the dialog only shows text to copy: for `KvmNoAccess`, `sudo gpasswd -a $USER kvm` and
  "Then log out and in again."; for `KvmMissing`, that KVM has to be installed or turned on in the BIOS, with a link to
  `https://developer.android.com/studio/run/emulator-acceleration`.
- [ ] **Step 4:** Run them, PASS. **Step 5: Commit** `feat(emulators): say how to turn on virtualization`.

### Task 8: Docs, demo and a check for real

**Files:** `README.md` (the "For now this needs…" lines go; say that an SDK already there is used, else it is downloaded into the standard folder),
`site/demo.html` and its test if the first card is shown there, the spec's Status.

- [ ] **Step 1:** Docs and demo, then `node site/test/demo.cjs`. Commit `docs(emulators): emulators no longer need an SDK`.
- [ ] **Step 2: From nothing, on this Mac.** A throwaway test, not committed, with `EmulatorEnvironment` on temporary folders, so the real SDK and
  emulators aren't touched (compare a listing of both before and after). No SDK, create a phone, boot it to the home screen, stop it. Start
  an AVD in an SDK without an emulator. Update an old emulator while one runs from that SDK, then stop it. Point the user's `sdkmanager
  --list_installed` at the new SDK: it lists all three packages. Then delete the temporary folders.
- [ ] **Step 3:** Run `./gradlew jvmTest` once, with the app closed. Then the final review, the PR into `feat/emulator-create`, and green CI.

## By hand before main

- macOS and Windows, with no SDK: New emulator to a running emulator, then open that SDK in Android Studio.
- Windows with Windows Hypervisor Platform off: Fix, restart, start. **Only a real Windows computer can show this works.**
- Windows: update the emulator while one runs, and with a virus scanner on.
- Linux, if there is one: no access to KVM.
