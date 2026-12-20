# Custom skins sub-PR 6: AI skin skill Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A user tells their AI tool "make Scrcpy Vwr look vaporwave"; the installed Scrcpy Vwr skill writes a full
skin into a skins inbox, and the running app checks it, adds it and picks it.

**Architecture:** Same shape as the Actions skill. The app polls `<data dir>/skins-inbox/` (`SkinInbox`, `:core:common`).
A clean skin goes into the skins folder through `SkinRepository` and becomes the current look in one settings update.
A skin with any error or warning goes to `rejected/` with a `.error.txt` the AI reads and fixes. The existing
`scrcpy-vwr-actions` skill gains a skins section and a second file, `skins.md`: the format reference, rendered from the
code's own slot, state and role lists, plus mood-to-skin guidance. Settings › AI installs both files.

**Tech Stack:** Kotlin, kotlinx.coroutines, Koin, the existing skin model/parser/resolver (`:core:common` `skins/`),
the Actions skill installer (`:feature:actions`).

**Spec:** `docs/superpowers/specs/2026-12-19-custom-style-skins-design.md` (Delivery item 6, updated in this plan's commit).

## Global Constraints

- Gradle: `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process …`; one run at a time.
- Inbox folder: `<data dir>/skins-inbox`; rejected files in `<data dir>/skins-inbox/rejected`, reason in
  `rejected/<file>.error.txt`. Only `*.json` is read (the AI writes `<slug>.json.tmp`, then renames). Poll every 1000 ms.
- A skin is accepted only when it parses with no notes, resolves in light and dark, and has no warnings in either mode
  (contrast, missing font, note). Otherwise the whole file is rejected; settings and skins are untouched.
- Name rules: a name equal (ignoring case) to a user skin replaces that skin's text and keeps its id; a name equal to a
  sample is saved under the next free name (`Equalizer 2`); any other name is a new skin.
- On accept: one `AppSettings.update` sets `themeStyle = ThemeStyle.Custom.name` and `customSkin = id.value`. Nothing
  else in settings changes (mode, palette, the user's built-in style choice stay as stored).
- Snackbar copy: `✦ <author> made the skin <name>` for a new skin, `✦ <author> updated the skin <name>` for a replace;
  `<author>` is the skin's `author`, or `AI` when blank.
- Skill: stays one skill, folder `scrcpy-vwr-actions`; `AiSkill.VERSION` goes from 6 to 7; Settings › AI already shows
  "update available" for older installs. Frontmatter `description` stays ≤ 1024 characters.
- Description sentence to append, verbatim: `Also use it to change how Scrcpy Vwr looks: make, edit or pick a custom
  skin (theme) from a mood or style, such as "make Scrcpy Vwr look vaporwave" or "give it a Game Boy look".`
- Never touch the built-in styles' drawing; no screenshot outside the skins inbox may change.

## Review Focus

1. The AI names its skin after a sample ("Equalizer"): the sample stays, the new skin is `Equalizer 2` and is picked.
2. The AI edits a skin the user has open in the editor with unsaved edits: the file is replaced (same id); the editor's
   existing "Reload from disk / Keep my edits" prompt handles it. Nothing is lost silently.
3. A half-written or non-JSON file: `.tmp` is never read; a `*.json` that doesn't parse within 2 s of its last change
   waits (writer may be mid-write), after that it is rejected with the parser's reason; settings untouched.
4. Two skins land in one poll: both are added; the one with the newest modified time is picked last, so it wins.
5. The inbox folder can't be created: reported once on stderr, retried each poll, the app keeps running.

---

### Task 1: `SkinRepository.check` and `SkinInbox`

**Files:**
- Modify: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/SkinRepository.kt`
- Create: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/SkinInbox.kt`
- Test: `core/common/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/skins/SkinRepositoryTest.kt`,
  `core/common/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/skins/SkinInboxTest.kt`

**Interfaces:**
- Produces:
  - `data class SkinCheck(val file: SkinFile?, val problems: List<String>)` (empty `problems` = clean).
  - `fun SkinRepository.check(text: String): SkinCheck`. Parses, resolves light and dark with `lookup()`, collects
    parse notes, resolve errors (`SkinError.label()`), and the warnings of both modes. Each problem is one readable
    line; dark-only ones start with `Dark: `.
  - `fun SkinWarning.describe(): String` in `:core:common`. If the Settings row or the editor already has warning text,
    move it here and reuse it so both say the same thing.
  - `fun SkinRepository.putFromInbox(file: SkinFile): Result<Pair<SkinId, Boolean>>` (`true` = replaced). It follows
    the name rules in Global Constraints. A replace goes through `save(id, SkinJson.encode(file))`; a new skin goes
    through `createFrom(file)`.
  - `class SkinInbox(dir: Path, skins: SkinRepository, settings: AppSettings, clock: () -> Long = System::currentTimeMillis)`
    with `val messages: SharedFlow<String>`, `fun start(scope: CoroutineScope)` and `fun processOnce()`.
    Model it on `ActionInbox` (`feature/actions/.../ActionInbox.kt`): poll loop, `RETRY_WINDOW_MS`, `reject()`,
    and the mkdir failure reported once.

- [ ] **Step 1: Write the failing tests**

  `SkinRepositoryTest`:
  - `checkCleanSkinHasNoProblems`: a minimal skin (`format`, `version`, `name`, `colors` for both modes with readable
    pairs) gives `problems.isEmpty()` and `file != null`.
  - `checkReportsNotesErrorsAndDarkWarnings`: an unknown key leads to a problem line; `extends: "Nope"` leads to a
    problem line; a dark block whose `onSurface` equals `surface` leads to a line starting `Dark: `.
  - `putFromInboxReplacesUserSkinByName`: the same id, the new text on disk, `second == true`.
  - `putFromInboxNeverReplacesSample`: `name = "Equalizer"` gives a new id; the entry is named `Equalizer 2`; the sample
    is unchanged.

  `SkinInboxTest` (temp dirs, a real `SkinRepository` and `AppSettings`, and `processOnce()` called directly):
  - `cleanSkinIsAddedAndPicked`: the file is gone, the entry exists, `themeStyle == "Custom"`, `customSkin == id.value`,
    and the message is `✦ AI made the skin Vaporwave`.
  - `authorNamesTheMessage`: `author = "Claude"` gives `✦ Claude made the skin Vaporwave`.
  - `sameNameUpdates`: a second file with the same name gives one entry, and the message is
    `✦ AI updated the skin Vaporwave`.
  - `warningRejectsAndChangesNothing`: the file moves to `rejected/`, `.error.txt` holds the problem line, and the
    settings equal the settings before.
  - `tmpFileIgnored`: `x.json.tmp` is untouched after `processOnce()`.
  - `badJsonWaitsThenRejects`: with the clock at modified + 1 s the file stays; at + 3 s it is rejected.
  - `newestPickedWhenTwoArrive`: two files with modified times t and t+1; both are added, and `customSkin` is the
    t+1 skin.
  - `otherSettingsUntouched`: start from `themeMode = Dark`, `themePalette = Indigo`; after a pick both are unchanged.

- [ ] **Step 2: Run them and see them fail**
  Run: `./gradlew … :core:common:jvmTest --tests '*SkinInboxTest*' --tests '*SkinRepositoryTest*'`. Expected: compile
  failure (missing symbols).

- [ ] **Step 3: Implement** `check`, `describe`, `putFromInbox` and `SkinInbox` as in Interfaces. Process files in
  ascending modified-time order. Read one file at a time, and delete it only after the skin is written and the settings
  are updated.

- [ ] **Step 4: Run the tests and see them pass** (same command), then `:core:common:jvmTest` in full.

- [ ] **Step 5: Commit** `feat(skins): skins inbox checks, adds and picks a skin`

### Task 2: Start the inbox in the app

**Files:**
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/di/AppModule.kt` (next to `actionInbox`, ~line 189)
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/Main.kt` (next to `ActionInbox` start, ~line 153)
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/App.kt` (next to `inbox.messages`, ~line 550)
- Test: `composeApp/src/jvmTest/.../FullGraphTest` (existing; must still pass), new `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/SkinInboxWiringTest.kt`

**Interfaces:**
- Consumes: `SkinInbox` from Task 1.
- Produces: the singleton `SkinInbox(dataDir.path.resolve("skins-inbox"), skins, appSettings)`, started with
  `AppScope`; its `messages` go to the main window's snackbar like the actions inbox's.

- [ ] **Step 1: Write the failing test** `SkinInboxWiringTest.inboxIsBoundAtSkinsInbox`: start the app graph
  (`startAppKoin`, as the other composeApp graph tests do), then get `SkinInbox`, drop a clean skin into
  `<data dir>/skins-inbox`, call `processOnce()`, and assert that `AppSettings.settings.value.customSkin` is set.
- [ ] **Step 2: Run it and see it fail.** `./gradlew … :composeApp:jvmTest --tests '*SkinInboxWiring*'`
- [ ] **Step 3: Add the binding, the start and the snackbar collector.**
- [ ] **Step 4: Run** `--tests '*SkinInboxWiring*' --tests '*FullGraph*'`. Both must pass.
- [ ] **Step 5: Commit** `feat(skins): app watches the skins inbox`

### Task 3: The skill teaches skins

**Files:**
- Create: `feature/actions/src/jvmMain/resources/ai-skill/skins.md`
- Modify: `feature/actions/src/jvmMain/resources/ai-skill/SKILL.md` (frontmatter description and a new section "Change how Scrcpy Vwr looks")
- Modify: `feature/actions/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/actions/AiSkill.kt`, `AiSkillInstaller.kt`
- Modify: `composeApp/.../di/AppModule.kt` (`aiSkillInstaller` passes the two new paths) and the test call sites that build `AiSkillInstaller`
- Test: `feature/actions/src/jvmTest/.../AiSkillTest.kt`, `AiSkillInstallerTest.kt`

**Interfaces:**
- Consumes: `SkinRepository.check` (Task 1) in tests; `SkinSlot`, `SkinState`, the fill/pattern and border kinds,
  `MaterialBase.light.keys` and `BuiltinSkins` from `:core:common`.
- Produces:
  - `AiSkill.render(inbox: Path, actionsFile: Path, skinInbox: Path, skinsDir: Path): String`
  - `AiSkill.renderSkins(skinInbox: Path, skinsDir: Path): String`
  - `AiSkillInstaller(home, inbox, actionsFile, skinInbox, skinsDir)`. `install` writes `SKILL.md` and `skins.md`.
    `status` still reads only `SKILL.md`, because both files are always written together.

What goes in the skill text:
- **`SKILL.md` section** (short): "Skins inbox: {{SKIN_INBOX_DIR}}" and "Skins folder (read only): {{SKINS_DIR}}".
  For any look request, read `skins.md` in this folder first. Then the steps: write `<slug>.json.tmp`, rename it to
  `.json`, wait about 5 s, check gone / `rejected` / still there, the same as the actions inbox. Never write into
  the skins folder. To edit a skin, read it from the skins folder and keep its `name`. Deleting is done in the app
  (Settings › Appearance).
- **`skins.md`**:
  1. Turning a mood into a skin:
     - Pick 3 to 5 key colors from the mood and set them in both `colors` and `dark.colors`.
     - Every text/background pair needs at least the app's contrast ratio; a rejection names the pair.
     - Choose one corner value, a font and a display font. Prefer fonts most systems have (Arial, Georgia, Courier New,
       Verdana, Trebuchet MS, Tahoma, Times New Roman, Impact, Comic Sans MS); a missing font is rejected, so pick
       another.
     - Use patterns and gradients for strong eras (scanlines, dither, gradients for vaporwave).
     - Give recipes to button, card, panel, titleBar and field at least.
     - Name the skin after the mood, and set `author` to your tool's name.
  2. The format: every top-level key; `colors`/`dark`; values (hex `#RRGGBB`/`#AARRGGBB`, `$role` references, gradients
     with `angle`, patterns). Then the slots: {{SLOTS}}. The states: {{STATES}}. The border kinds: {{BORDERS}}. The
     patterns: {{PATTERNS}}. The color roles: {{ROLES}}. `extends` takes a sample name or `"Material"`.
  3. One complete example in a ```json block, hand-written, vaporwave-ish, using both modes, a gradient title bar and a
     pattern.
  4. The sample skins as a second example: {{EXAMPLE}} (the Equalizer sample's text).
  5. A check list before finishing, like actions section 7.

- [ ] **Step 1: Write the failing tests** in `AiSkillTest`:
  - `skinsDocFillsEveryPlaceholder`: the rendered text has no `{{`.
  - `skinsDocListsEverySlotAndState`: every `SkinSlot` and `SkinState` JSON name appears.
  - `skinsDocExamplesAreClean`: every ```json block in the rendered `skins.md` passes `SkinRepository(temp).check(it)`
    with no problems.
  - `skillMentionsSkinInbox`: the rendered `SKILL.md` contains the skin inbox path and `skins.md`.
  - `descriptionUnder1024`: frontmatter `description` length ≤ 1024 and it contains `vaporwave`.
  - `versionIs7`.

  In `AiSkillInstallerTest`:
  - `installWritesBothFiles`.
  - `version6InstallShowsUpdate`.
- [ ] **Step 2: Run them and see them fail.** `./gradlew … :feature:actions:jvmTest --tests '*AiSkill*'`
- [ ] **Step 3: Write `skins.md`, the `SKILL.md` section, and the render and installer changes.** Fill the
  placeholders from the enums and lists named in Interfaces, so the document can't drift from the code.
- [ ] **Step 4: Run** `:feature:actions:jvmTest`, then `:composeApp:jvmTest --tests '*AiSkill*' --tests '*Settings*' --tests '*PrivacyPrompt*'`.
- [ ] **Step 5: Run the full `jvmTest` once in the background**, then read the result XMLs for failures and `@Flaky`
  retries.
- [ ] **Step 6: Commit** `feat(skins): AI skill makes and picks skins through the skins inbox`
