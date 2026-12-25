# Create and Delete Emulators, PR 1: Installed Versions and Delete

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Create an emulator from an Android version already on this computer, and delete an emulator with, optionally, the
Android version only it used.

**Architecture:** Plain file code in `emulator/` reads installed system images and writes or deletes AVD folders, with no Java
tools. `EmulatorLauncher` guards deletes the way it guards wipes. The view model exposes choices; two new dialogs sit beside
`EmulatorSection.kt`.

**Tech Stack:** Kotlin JVM, Compose Multiplatform Material 3, Koin, kotlin.test.

**Spec:** `docs/superpowers/specs/2026-12-25-emulator-create-delete-design.md`. Mockup:
https://claude.ai/artifact/MEPeDPWPZfETFMkmz7FH7b (the "Usual" situation).

PR 2 (downloading Android versions, licenses) and PR 3 (installing the SDK and emulator, Windows and Linux checks) get their
own plans. All three merge into `feat/emulator-create`; that branch goes to main after the user's hand check.

## Global Constraints

- All code is in `:feature:devices` unless a path says otherwise. `internal` unless another module needs it. Paths below are under
  `feature/devices/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/` (main) and the same under `jvmTest` (tests).
- Never run `avdmanager`, `sdkmanager` or Java. Tests never touch the real SDK, AVD home, network or an emulator.
- Links are never followed when deleting. Nothing is deleted unless every check passes first.
- Copy, exact: "New emulator", "Delete emulator…", "Stop it first", "Delete <name>?", "This deletes the emulator with its apps,
  accounts and files. It can't be undone.", "Also delete <Android 14>, <3.1 GB>", "No other emulator uses it. You can download it
  again.", "Frees <5.6 GB>", "Give it a name.", "You already have an emulator with this name.", "<name> is ready" with
  **Start**, "Deleted <name>. Freed <5.6 GB>.", "Couldn't delete <name>: <reason>".
- Works at 360, 520, 700 and 1000 dp. Sizes and positions move with `layoutSpring()`; fades are short tweens. Every composable
  takes `motion: Boolean`, and tests pass it explicitly.
- Run `./gradlew :feature:devices:jvmTest --tests '<pattern>'`. One Gradle build at a time. If the Kotlin daemon runs out of
  memory, add `-Pkotlin.compiler.execution.strategy=in-process -Dorg.gradle.jvmargs=-Xmx6g`.
- Commit messages end with `Co-Authored-By: Claude Opus 5.6 <noreply@anthropic.com>`.

## Review Focus

1. A name with only symbols or non-Latin letters ("テスト", "///") still creates an emulator with a valid id and shows the
   typed name. (Task 2)
2. A name that is a reserved Windows file name ("CON"), or differs from an existing one only in case, never collides with or
   overwrites a folder. (Task 2)
3. A delete that fails halfway (a file in use on Windows) leaves the row listed, and Delete works again. (Task 3)
4. An Android version used only by a Gradle managed device, or by an AVD whose config can't be read, is never offered for
   deletion. (Task 3)
5. The emulator being deleted disappears from disk, or starts elsewhere, while the dialog is open: a clear message, nothing else
   deleted. (Task 3)

---

### Task 1: Installed system images and API levels

**Files:**
- Create: `emulator/SystemImages.kt`
- Modify: `emulator/AvdCatalog.kt` (`Avd`, `versions`, `apiOf`), `ui/devices/emulators/EmulatorSection.kt` (`subtitle`)
- Test: `emulator/SystemImagesTest.kt`, `emulator/AvdCatalogTest.kt`

**Interfaces — produces:**

```kotlin
data class ApiLevel(val major: Int, val minor: Int = 0, val extension: Int? = null) : Comparable<ApiLevel> {
    val label: String        // "36", "36.1", "36 ext 19"
    val folder: String       // "android-36", "android-36.1", "android-36-ext19"
}
internal fun parseApiFolder(name: String): ApiLevel?   // null for betas, canaries and code names

data class SystemImage(val api: ApiLevel, val tag: String, val tagDisplay: String, val abi: String, val dir: Path) {
    val sysdir: String       // "system-images/android-34/google_apis/arm64-v8a/", always forward slashes
    val title: String        // "Android 14"; for wear and TV images, see step 3
}
internal fun hostAbi(arch: String = System.getProperty("os.arch")): String   // "arm64-v8a" or "x86_64"
internal fun installedImages(sdkRoot: Path, abi: String): List<SystemImage>  // newest first
```

`Avd` gains `ini: Path`, `apiLabel: String?` and `sysdir: String?` (normalized to forward slashes with one trailing slash), each with a
default so existing constructors compile (`ini` defaults to `<id>.ini` beside `dir`). `Avd.api` stays the major level.

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun `api folders`() {
    assertEquals(ApiLevel(37, 2), parseApiFolder("android-37.2"))
    assertEquals(ApiLevel(37), parseApiFolder("android-37.0"))
    assertEquals(ApiLevel(36, extension = 19), parseApiFolder("android-36-ext19"))
    listOf("android-38.0-beta2", "android-CANARY", "android-canary-20261209", "android-Baklava", "junk")
        .forEach { assertNull(parseApiFolder(it), it) }
    assertEquals(listOf("37.2", "36.1", "36", "9"),
        listOf(ApiLevel(9), ApiLevel(36), ApiLevel(37, 2), ApiLevel(36, 1)).sortedDescending().map { it.label })
}
```

  Note `android-37.0`: `folder` must return the name it was parsed from, so a `SystemImage` builds `sysdir` from its real path,
  not from `ApiLevel.folder`.
  Also: `images are listed newest first and only for this abi`; `a folder without system img or source properties is skipped`;
  `a missing system-images folder lists nothing`; `an avd keeps its minor api level` (`android-36.1` gives `api == 36`,
  `apiLabel == "36.1"`, subtitle starts "API 36.1 · Android 16"); `android 17 has a name`.
- [ ] **Step 2: Run** `--tests '*SystemImagesTest' --tests '*AvdCatalogTest'`. Expected: compile failure on the new names.
- [ ] **Step 3: Implement.** `versions` gains `37 to "17"`. `tagDisplay` comes from `SystemImage.TagDisplay` in the image's
  `source.properties`. `title`: `android-wear*` uses `tagDisplay` when it starts with "Wear OS", else "Wear OS"; `android-tv` is
  "Android TV <version>"; others are "Android <version>", or "API <label>" when the version is unknown.
- [ ] **Step 4: Run the same tests.** Expected: PASS. Then `--tests '*Emulator*'`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(emulators): read installed Android versions`

### Task 2: Device list and writing an AVD

**Files:**
- Create: `emulator/DeviceProfiles.kt`, `emulator/AvdCreate.kt`
- Test: `emulator/AvdCreateTest.kt`

**Interfaces — consumes:** `SystemImage`, `Avd`, `AvdKind`, `parseIni`. **Produces:**

```kotlin
data class DeviceProfile(val id: String, val name: String, val kind: AvdKind, val inches: String,
    val width: Int, val height: Int, val density: Int, val manufacturer: String, val heapMb: Int)
val deviceProfiles: List<DeviceProfile>

data class NewAvd(val name: String, val device: DeviceProfile, val image: SystemImage, val storageGb: Int = 6, val memoryMb: Int = 2048)

internal fun avdIdFor(name: String, taken: Set<String>): String
internal fun avdConfig(new: NewAvd, id: String, cores: Int): String
internal fun createAvd(new: NewAvd, avdHome: Path, cores: Int = Runtime.getRuntime().availableProcessors(),
    write: (Path, String) -> Unit = { file, text -> Files.writeString(file, text) }): Avd
```

Device values, read from AVDs Google's `avdmanager` made on 2026-12-25:

| id | name | kind | inches | width × height | density | maker | heap |
|---|---|---|---|---|---|---|---|
| pixel_9 | Pixel 9 | Phone | 6.3 | 1080 × 2424 | 420 | Google | 228 |
| pixel_9_pro | Pixel 9 Pro | Phone | 6.3 | 1280 × 2856 | 480 | Google | 256 |
| pixel_9_pro_fold | Pixel 9 Pro Fold | Phone | 8.0 | 2076 × 2152 | 390 | Google | 288 |
| pixel_8a | Pixel 8a | Phone | 6.1 | 1080 × 2400 | 420 | Google | 228 |
| medium_phone | Medium phone | Phone | 6.4 | 1080 × 2400 | 420 | Generic | 228 |
| small_phone | Small phone | Phone | 4.7 | 720 × 1280 | 320 | Generic | 80 |
| pixel_tablet | Pixel Tablet | Tablet | 11.0 | 2560 × 1600 | 320 | Google | 192 |
| medium_tablet | Medium tablet | Tablet | 10.1 | 2560 × 1600 | 320 | Generic | 192 |
| wearos_large_round | Large round watch | Watch | 1.4 | 454 × 454 | 320 | Google | 48 |
| wearos_small_round | Small round watch | Watch | 1.2 | 384 × 384 | 320 | Google | 48 |
| tv_1080p | TV 1080p | Tv | 55 | 1920 × 1080 | 320 | Google | 128 |
| tv_4k | TV 4K | Tv | 55 | 3840 × 2160 | 640 | Google | 512 |

`config.ini` keys (this set booted in the spike; `<…>` filled in):

```
AvdId=<id>
PlayStore.enabled=<true when tag is google_apis_playstore, else false>
abi.type=<abi>
avd.ini.displayname=<name>
avd.ini.encoding=UTF-8
disk.dataPartition.size=<storageGb>G
hw.accelerometer=yes
hw.audioInput=yes
hw.battery=yes
hw.cpu.arch=<arm64 | x86_64>
hw.cpu.ncore=<min(4, cores)>
hw.dPad=<yes for TV, else no>
hw.device.manufacturer=<manufacturer>
hw.device.name=<device id>
hw.gps=yes
hw.gpu.enabled=yes
hw.gpu.mode=auto
hw.keyboard=yes
hw.lcd.density=<density>
hw.lcd.height=<height>
hw.lcd.width=<width>
hw.mainKeys=<yes for watch and TV, else no>
hw.ramSize=<memoryMb>
hw.sdCard=no
image.sysdir.1=<sysdir>
tag.display=<tagDisplay>
tag.id=<tag>
vm.heapSize=<heap>
```

`<id>.ini`: `avd.ini.encoding=UTF-8`, `path=<absolute .avd dir>`, `path.rel=avd/<id>.avd`, `target=<image's API folder name>`.

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun `ids are safe and unique`() {
    assertEquals("Pixel_9_Android_17", avdIdFor("Pixel 9 Android 17", emptySet()))
    assertEquals("Pixel_9_2", avdIdFor("Pixel 9", setOf("pixel_9")))
    assertEquals("Emulator", avdIdFor("テスト", emptySet()))
    assertEquals("Emulator", avdIdFor("///", emptySet()))
    assertEquals("CON_2", avdIdFor("CON", emptySet()))
    assertEquals("Emulator", avdIdFor("..", emptySet()))
}
```

  Also: `a created avd reads back through readAvds` (name "テスト", kind, `api`, `apiLabel`, `sysdir`); `create makes a missing avd
  home`; `an existing avd folder is never overwritten` (a leftover `X.avd` with no `.ini` makes the new id `X_2`, and the leftover's
  files are unchanged); `a name with a line break is one line in config`; `a failed create leaves nothing behind` (`createAvd`
  takes a last parameter `write: (Path, String) -> Unit`, defaulting to a UTF-8 file write; the test's throws on the `.ini`);
  `every kind has a device and ids are unique`; `config matches the table` for `pixel_9` and `tv_4k`.
- [ ] **Step 2: Run** `--tests '*AvdCreateTest'`. Expected: compile failure.
- [ ] **Step 3: Implement.** `createAvd` gathers taken ids from every `*.ini` and `*.avd` name in `avdHome`, writes the folder first and
  the `.ini` last (`readAvds` lists by `.ini`), and removes both on failure.
- [ ] **Step 4: Run the same tests.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(emulators): write a new emulator's files`

### Task 3: Delete an AVD and an unused Android version

**Files:**
- Create: `emulator/AvdDelete.kt` (uses `heldAvdLock` and `deleteTree` from `EmulatorLauncher.kt`; `deleteTree` becomes `internal`)
- Modify: `emulator/EmulatorLauncher.kt` (`delete`, `launchDelete`, `deleting`, `start`, `runWipe`)
- Test: `emulator/AvdDeleteTest.kt`, `emulator/EmulatorLauncherTest.kt`

**Interfaces — produces:**

```kotlin
enum class ImageUse { OnlyThis, Shared, Unknown }
internal fun imageUse(avd: Avd, avdHome: Path): ImageUse
internal fun deleteAvdFiles(avd: Avd)
internal fun deleteSystemImage(image: SystemImage, sdkRoot: Path)

// EmulatorLauncher
val deleting: StateFlow<Set<String>>
internal suspend fun delete(avd: Avd, image: SystemImage?, sdkRoot: Path, avdHome: Path): Result<Long>   // bytes freed
internal fun launchDelete(avd: Avd, image: SystemImage?, sdkRoot: Path, avdHome: Path): Deferred<Result<Long>>
```

- [ ] **Step 1: Write the failing tests** in `AvdDeleteTest`:
  - `delete removes the folder and the ini, and nothing else` (a second AVD is byte-for-byte unchanged)
  - `delete refuses a folder without config ini`, and `delete refuses while a lock is held` (nothing removed)
  - `a link inside the avd is removed, its target kept`; `a linked avd folder loses its content and the link`
  - `config ini and the ini go last`: with a delete that fails on `userdata-qemu.img`, `readAvds` still lists the AVD, and a
    second `deleteAvdFiles` succeeds
  - `image use`: `OnlyThis` for a sole user; `Shared` when another AVD, or one in `avdHome/gradle-managed`, has the same
    `image.sysdir.1` (also written with backslashes or no trailing slash); `Unknown` when any AVD there has an unreadable
    `config.ini` or a missing folder; `Unknown` when `avd.sysdir` is null
  - `only a system image folder can be deleted`: refuses a dir outside `<sdk>/system-images`, one not exactly three levels deep,
    and one reached through a link; after a delete, empty `<tag>` and `<api>` parents go too, non-empty ones stay

  In `EmulatorLauncherTest`: `delete refuses while running or listed` (the cases of `wipe refuses while running or listed`, reasons
  the same, prefix "Couldn't delete Pixel 9: "); `start and wipe are refused while deleting`; `an avd that is already gone
  says so` ("Couldn't delete Pixel 9: it's already gone."); `the image is checked again before it goes` (an AVD using it
  appears after the dialog opened: the emulator is deleted, the image kept, notice "Deleted Pixel 9. Android 14 was kept:
  another emulator uses it."); `delete forgets the saved prefs`.
- [ ] **Step 2: Run** `--tests '*AvdDeleteTest' --tests '*EmulatorLauncherTest'`. Expected: compile failure.
- [ ] **Step 3: Implement.** Pull the checks in `runWipe` into one private function that both use, keeping every existing wipe
  message. Freed bytes are measured before deleting with `avdSize`; unknown sizes count as 0, and the notice then leaves out "Freed".
- [ ] **Step 4: Run the same tests.** Expected: PASS, including every existing wipe test unchanged.
- [ ] **Step 5: Commit** `feat(emulators): delete an emulator and an unused Android version`

### Task 4: Form rules and view model

**Files:**
- Create: `ui/devices/emulators/NewEmulatorForm.kt`
- Modify: `ui/devices/emulators/EmulatorsViewModel.kt`, `emulator/EmulatorLauncher.kt` (`EmulatorNotice` gains `startAvdId: String? = null`,
  plus a way to post a notice), and `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/App.kt:543`, which shows emulator notices as snackbars
- Test: `ui/devices/emulators/NewEmulatorFormTest.kt`, `ui/devices/emulators/EmulatorsViewModelTest.kt`

**Interfaces — produces:**

```kotlin
data class NewEmulatorForm(val kind: AvdKind, val device: DeviceProfile, val image: SystemImage?, val playStore: Boolean,
    val name: String, val nameEdited: Boolean, val storageGb: Int, val memoryMb: Int)
internal fun newEmulatorForm(images: List<SystemImage>, names: Set<String>): NewEmulatorForm
internal fun NewEmulatorForm.choices(images: List<SystemImage>): List<SystemImage>   // one per version row, newest first
internal fun NewEmulatorForm.withKind(kind: AvdKind, images: …, names: …): NewEmulatorForm   // and withDevice, withImage, withPlayStore, withName
internal fun NewEmulatorForm.memoryChoices(): List<Int>   // MB: 2048, 4096, 8192, or 4096, 8192 from API 37
internal fun NewEmulatorForm.nameError(names: Set<String>): String?

// EmulatorsUiState gains: images: List<SystemImage>, imageSizes: Map<String, Long> (by sysdir), deletableImages: Map<String, SystemImage> (by AVD id)
// EmulatorRow gains: deleting: Boolean = false
// EmulatorEvent gains: Create(val new: NewAvd), Delete(val avdId: String, val withImage: Boolean)
```

- [ ] **Step 1: Write the failing tests**
  - `opens filled in`: Phone, Pixel 9, newest image, Play Store on, name "Pixel 9 Android 14", 6 GB, 2048 MB
  - `API 37 and up offers 4 and 8 GB`: choosing such an image raises 2048 to 4096; going back to an older one keeps the choice
  - `with no Play image it opens with Play Store off`
  - `Play Store off offers google_apis, then default`: one row per API level, `google_apis` winning over `default`
  - `watch and TV use their own images and have no Play Store choice`
  - `changing kind or Play Store keeps the version when it still exists, else the newest`
  - `the name follows until edited, and again after it is cleared`; `a taken name gets (2)`; `name errors` (blank, and a match
    ignoring case and outer spaces)
  - view model: `create lists the new avd and offers Start`; `a failed create says why` ("Couldn't create <name>: <reason>.");
    `delete removes the row and measures nothing it need not`; `deletableImages leaves out shared and unknown ones`
- [ ] **Step 2: Run** `--tests '*NewEmulatorFormTest' --tests '*EmulatorsViewModelTest'`. Expected: compile failure.
- [ ] **Step 3: Implement.** Images, their sizes and `imageUse` are read in `reload`, off the main thread, with the catalog. Create and
  delete run in the launcher's scope so they finish if the screen goes away.
- [ ] **Step 4: Run the same tests.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(emulators): create and delete from the view model`

### Task 5: Dialogs, menu and motion

**Files:**
- Create: `ui/devices/emulators/EmulatorDialog.kt` (the scrim, card motion, Esc and focus handling taken out of `WipeDialog`),
  `ui/devices/emulators/NewEmulatorDialog.kt`, `ui/devices/emulators/DeleteEmulatorDialog.kt`
- Modify: `ui/devices/emulators/EmulatorSection.kt`, `ui/devices/emulators/EmulatorMotion.kt`, `README.md:40-44`, `site/demo.html`
- Test: `ui/devices/emulators/NewEmulatorDialogTest.kt`, `EmulatorSectionTest.kt`, `EmulatorRowNarrowTest.kt`, and in `composeApp`
  `ui/NarrowWidthsTest.kt` and `ui/DevicesScreenshotTest.kt`

**Interfaces — consumes:** Task 4's form functions, state and events. **Produces:**

```kotlin
@Composable fun NewEmulatorDialog(visible: Boolean, images: List<SystemImage>, names: Set<String>,
    onCreate: (NewAvd) -> Unit, onDismiss: () -> Unit, motion: Boolean = !LocalReduceMotion.current)
@Composable fun DeleteEmulatorDialog(visible: Boolean, row: EmulatorRow, image: SystemImage?, imageSize: Long?,
    onDelete: (withImage: Boolean) -> Unit, onDismiss: () -> Unit, motion: Boolean = !LocalReduceMotion.current)
```

- [ ] **Step 1: Write the failing tests**
  - header: `New sits before the chevron and does not fold the section`; `New is off with no installed Android version`, tooltip
    "No Android versions on this computer yet" (PR 2 replaces this)
  - menu: `Delete emulator is last, off while running with Stop it first`; enabled exactly when `canWipe(row)`
  - new dialog: `Create sends what the form shows`; `more than three versions fold behind Older versions`; `Create is off with a
    name error`; `Esc, Cancel and the scrim create nothing`; `title and Create stay in view at 360 x 480`
  - delete dialog: `focus starts on Cancel`; `the checkbox is off, and only shown with an image`; `Frees follows the checkbox`
  - motion, each with `motion = true` (strictly between, then settled) and `motion = false`: a new row grows in, a deleted row
    shrinks away while the count changes, the version list and footer change height
  - `NarrowWidthsTest`: New emulator dialog at 360, 520, 700 and 1000 dp, primary action "Create"
- [ ] **Step 2: Run** `--tests '*NewEmulatorDialogTest' --tests '*EmulatorSectionTest' --tests '*EmulatorRowNarrowTest'`. Expected: compile failure.
- [ ] **Step 3: Implement.** Use `dialogWidth(460.dp)`, `AdaptiveSegmentedButtons` for the type, storage and memory, and the styled
  `OutlinedTextField`, `Switch`, `RadioButton`, `Checkbox` and `DropdownMenu` from `ui/theme`. Only the middle of the dialog scrolls.
  Wipe data's icon becomes `Icons.Filled.Replay`; Delete emulator takes `Icons.Filled.Delete`. Rows leaving the list stay composed
  until their exit ends.
- [ ] **Step 4: Run the same tests**, then `./gradlew :composeApp:jvmTest --tests '*NarrowWidthsTest'`, then
  `./gradlew :composeApp:jvmTest -Pscreenshots --tests '*DevicesScreenshotTest'`. Expected: PASS. Open each PNG and compare it with
  the mockup; wide renders without the new pieces match the old ones.
- [ ] **Step 5: Update** the README's Emulators entry and the demo's emulator list with New and Delete emulator.
- [ ] **Step 6: Commit** `feat(emulators): New emulator and Delete emulator dialogs`

### Task 6: Prove it with a real emulator

**Files:** none, unless this finds a bug (then a failing test comes first).

- [ ] **Step 1:** Run `./gradlew jvmTest`. Expected: BUILD SUCCESSFUL.
- [ ] **Step 2:** Run `./gradlew :composeApp:run -PdevLabel="Emulators: create and delete"`. Create "PR1 check" (Pixel 9, an installed version), press
  Start and wait for Running. Expected: it boots and mirrors.
- [ ] **Step 3:** Stop it and delete it without ticking the Android version. Expected: `~/.android/avd/PR1_check.avd` and `.ini` are gone, every other
  entry in `~/.android/avd` and `~/Library/Android/sdk/system-images` is unchanged (compare `ls -la` from before and after).
- [ ] **Step 4:** Open the pull request into `feat/emulator-create`.
