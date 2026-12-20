# Custom skins, sub-PR 1: format, resolver and repository — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Read, validate, resolve, check and store skin files, with no UI change, so sub-PRs 2–4 can draw and edit skins.

**Architecture:** A pure model and parser for format 1 (`SkinModel.kt`, `SkinParser.kt`), a writer that emits the
canonical file (`SkinJson.kt`), a resolver that applies `extends` chains and the dark rules over Material's colors
(`SkinResolver.kt`), contrast checks (`SkinContrast.kt`), and a `SkinRepository` that lists the built-in samples and
`<data dir>/skins/*.json`, watches the folder, keeps the last good look, and does create, save, import, export,
duplicate and delete. Everything lives in `:core:common`, package `com.programmersbox.scrcpyviewer.skins`. Colors
stay plain ARGB `Long`s here; sub-PR 2 turns them into Compose types in `:core:ui`.

**Tech Stack:** Kotlin/JVM, kotlinx.serialization JSON (`JsonElement` tree, parsed by hand for diagnostics),
kotlinx.coroutines `StateFlow`, `java.nio.file.WatchService`, kotlin.test.

**Spec:** `docs/superpowers/specs/2026-12-19-custom-style-skins-design.md`

## Global Constraints

- Branch: `feat/custom-skins` off `main`; this sub-PR targets `feat/custom-skins` and merges on green CI.
- New worktrees need `local.properties` copied from the main checkout. If Kotlin compile hits `OutOfMemoryError`,
  run Gradle with `-Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process`.
- Test command for this sub-PR: `./gradlew :core:common:jvmTest --tests 'com.programmersbox.scrcpyviewer.skins.*'`.
- A file is at most 1 MB (1_048_576 bytes); larger is refused.
- `format` 1 is the only format read; a higher number is refused with the message
  `Made for a newer version of Scrcpy Vwr (format N).`
- `extends` chains are at most 4 levels; a missing parent or a cycle is an error.
- `type.scale` is clamped to 0.9–1.15, `brightness` to 0.6–1.4, every dp value to at least 0. A corner of 999 or more
  means a pill.
- Color grammar: `#RRGGBB`, `#RRGGBBAA`, `$token`, `$token/NN` (0–100), `transparent`. Values in the top-level
  `colors` and `dark.colors` maps may only be `#RRGGBB`, `#RRGGBBAA` or `transparent` (no tokens), so palettes
  never chain through each other.
- Unknown keys, slots, states a slot doesn't support, and unknown fill types (such as format 2's `image`) are notes,
  never errors.
- Written files: 2-space indent, keys in this order: `format`, `name`, `author`, `extends`, `colors`, `dark`,
  `type`, `shape`, `components`; trailing newline.
- Built-in ids are `builtin:<slug>`; user ids are the file name (`my-skin.json`). Sample names are reserved: a
  created or imported skin with a sample's name gets ` 2` appended. Two user files with the same name: the one whose
  file name sorts later gets the `NameTaken` error.
- Contrast thresholds: 4.5 for body text on panes, selected row text and field text; 3.0 for filled button text and
  title bar text.
- Tests that wait on the folder watcher use a 10 s timeout (slow CI runners), never a fixed sleep.

## Review Focus

- A skin file saved half-way by another editor (truncated JSON) while it is the picked skin: `resolve` keeps
  returning the last good look and the entry shows a `Parse` error with a line number. Test in Task 6.
- A file renamed or deleted while picked: the last good look stays for the session. Test in Task 6.
- A file with a UTF-8 BOM or Windows line endings: parses, and error lines are still right. Test in Task 2.
- Two files edited by hand to the same `name`, one of them extended by a third: the later one is `NameTaken`, the
  third resolves through the earlier one. Test in Task 6.
- Import of a file whose `extends` names a skin this computer doesn't have: refused as `MissingParent`, nothing
  copied. Test in Task 7.

---

### Task 1: The model

**Files:**
- Create: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/SkinModel.kt`
- Test: `core/common/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/skins/SkinModelTest.kt`

**Interfaces:**
- Produces (all `@Immutable`-free plain data classes, public):
  - `sealed interface SkinColor { data class Hex(val argb: Long); data class Token(val name: String, val alphaPercent: Int? = null); data object Transparent }`
  - `enum class PatternKind(val json: String) { Scanlines("scanlines"), Dither("dither"), Checker("checker"), Dots("dots"), Noise("noise") }`
  - `sealed interface SkinFill { data class Solid(val color: SkinColor); data class Gradient(val colors: List<SkinColor>, val angle: Float = 180f); data class Pattern(val kind: PatternKind, val color: SkinColor, val on: SkinColor? = null, val sizeDp: Float = 2f) }`
  - `enum class BorderKind(val json: String) { None("none"), Outline("outline"), Bevel("bevel"), BevelIn("bevelIn"), Soft("soft"), SoftIn("softIn") }`
  - `enum class LineStyle(val json: String) { Solid("solid"), Dashed("dashed"), Dotted("dotted"), Double("double") }`
  - `data class SkinBorder(val kind: BorderKind, val widthDp: Float? = null, val style: LineStyle? = null, val color: SkinColor? = null)`
  - `data class SkinShadow(val x: Float = 0f, val y: Float = 0f, val blur: Float = 0f, val spread: Float = 0f, val color: SkinColor = SkinColor.Hex(0x44000000), val inset: Boolean = false)`
  - `data class SkinOffset(val x: Float, val y: Float)`
  - `enum class SkinState(val json: String) { Hover("hover"), Pressed("pressed"), Selected("selected"), Checked("checked"), Focus("focus"), Disabled("disabled") }`
  - `data class Recipe(val fill: SkinFill? = null, val text: SkinColor? = null, val border: SkinBorder? = null, val corner: Float? = null, val shadow: List<SkinShadow>? = null, val offset: SkinOffset? = null, val brightness: Float? = null, val font: String? = null, val states: Map<SkinState, Recipe> = emptyMap())`
  - `fun Recipe.overlay(top: Recipe): Recipe` — every non-null field of `top` wins; `states` merge per state with `overlay`.
  - `fun Recipe.forState(state: SkinState?): Recipe` — `this` without `states`, overlaid with `states[state]` when present.
  - `enum class SkinSlot(val json: String, val states: Set<SkinState>)` with the 29 slots and the state table from the spec's "Recipe slots" section, in the spec's order.
  - `data class SkinType(val font: String? = null, val display: String? = null, val titleWeight: Int? = null, val scale: Float? = null)`
  - `data class SkinFile(val format: Int = 1, val name: String, val author: String? = null, val extends: String? = null, val colors: Map<String, SkinColor> = emptyMap(), val darkColors: Map<String, SkinColor>? = null, val type: SkinType = SkinType(), val corner: Float? = null, val components: Map<SkinSlot, Recipe> = emptyMap())`

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun `overlay keeps the bottom where the top is null and merges states`() {
    val bottom = Recipe(text = SkinColor.Token("onSurface"), corner = 4f,
        states = mapOf(SkinState.Hover to Recipe(brightness = 1.1f)))
    val top = Recipe(corner = 0f, states = mapOf(SkinState.Hover to Recipe(text = SkinColor.Token("primary"))))
    val r = bottom.overlay(top)
    assertEquals(SkinColor.Token("onSurface"), r.text)
    assertEquals(0f, r.corner)
    assertEquals(Recipe(text = SkinColor.Token("primary"), brightness = 1.1f), r.states[SkinState.Hover])
}
@Test fun `forState lays the state over normal and drops states`() {
    val r = Recipe(corner = 4f, states = mapOf(SkinState.Pressed to Recipe(offset = SkinOffset(1f, 1f))))
    assertEquals(Recipe(corner = 4f, offset = SkinOffset(1f, 1f)), r.forState(SkinState.Pressed))
    assertEquals(Recipe(corner = 4f), r.forState(SkinState.Hover))
    assertEquals(Recipe(corner = 4f), r.forState(null))
}
@Test fun `slots match the spec`() {
    assertEquals(29, SkinSlot.entries.size)
    assertEquals(emptySet(), SkinSlot.Window.states)
    assertEquals(setOf(SkinState.Hover, SkinState.Checked, SkinState.Focus, SkinState.Disabled), SkinSlot.SwitchThumb.states)
    assertEquals("outlinedButton", SkinSlot.OutlinedButton.json)
}
```

- [ ] **Step 2: Run them to verify they fail** — `./gradlew :core:common:jvmTest --tests '*SkinModelTest'`; expected: compile failure, types missing.
- [ ] **Step 3: Write `SkinModel.kt`** with the types above.
- [ ] **Step 4: Run the tests** — expected: PASS.
- [ ] **Step 5: Commit** — `feat(skins): skin file model`

### Task 2: Parser

**Files:**
- Create: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/SkinParser.kt`
- Test: `core/common/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/skins/SkinParserTest.kt`

**Interfaces:**
- Consumes: Task 1 types.
- Produces:
  - `sealed interface SkinParse { data class Ok(val file: SkinFile, val notes: List<String>) : SkinParse; data class Failed(val message: String, val line: Int?) : SkinParse }`
  - `object SkinParser { const val MAX_BYTES = 1_048_576; const val FORMAT = 1; fun parse(text: String): SkinParse; fun parseColor(value: String): SkinColor? }`

- [ ] **Step 1: Write the failing tests** (one `@Test` each):
  - `parses the four sample skins without notes`: each of `docs/superpowers/specs/2026-12-19-custom-style-skins/{equalizer,brutal,candy,mainframe}.json` (copied to test resources `skins/samples/` in this task) gives `Ok` with `notes` empty, and Equalizer's `components[SkinSlot.Button]!!.states[SkinState.Pressed]!!.border` equals `SkinBorder(BorderKind.BevelIn)`.
  - `color grammar`: `parseColor("#5dff86") == Hex(0xFF5DFF86)`, `parseColor("#5dff8680") == Hex(0x805DFF86)`, `parseColor("$primary/12") == Token("primary", 12)`, `parseColor("$primary") == Token("primary")`, `parseColor("transparent") == Transparent`; `parseColor("$primary/101")`, `parseColor("#12")`, `parseColor("red")` are null.
  - `fills`: `{"gradient":["#000000","$surface"],"angle":90}` → `Gradient(listOf(Hex(0xFF000000), Token("surface")), 90f)`; `{"pattern":"dither","color":"$outline","size":1}` → `Pattern(Dither, Token("outline"), null, 1f)`; `{"image":"x.png"}` → fill null and a note containing `image`.
  - `missing name or format fails`: `{}` → `Failed` whose message names `format`; `{"format":1}` → names `name`.
  - `newer format is refused`: `{"format":2,"name":"X"}` → `Failed("Made for a newer version of Scrcpy Vwr (format 2).", null)`.
  - `palette colors must be plain`: `"colors":{"primary":"$surface"}` → `Failed` naming `colors.primary`.
  - `bad JSON reports the line`: a 5-line file with a missing comma on line 3 → `Failed` with `line == 3`; same file with `\r\n` endings and a leading BOM → `line == 3`.
  - `unknown keys, slots and unsupported states are notes`: `"wobble":1`, `"components":{"spaceship":{}}`, `"components":{"window":{"states":{"hover":{}}}}` → `Ok` with three notes naming `wobble`, `components.spaceship`, `components.window.states.hover`.
  - `clamps`: `"type":{"scale":2}` → `1.15f`; recipe `"brightness":0.1` → `0.6f`; `"corner":-3` → `0f`.
  - `too large`: a string of `MAX_BYTES + 1` UTF-8 bytes → `Failed("The file is larger than 1 MB.", null)`.
- [ ] **Step 2: Run them to verify they fail.**
- [ ] **Step 3: Implement `SkinParser`.** Strip a leading U+FEFF; decode with `Json.parseToJsonElement`; on
  `SerializationException`, take the offset from the message (`at offset (\d+)` / `at path` forms; null if absent)
  and count `\n` before it for the 1-based line. Walk the tree by hand so every unknown key becomes a note with its
  dotted path. Sizes and clamps per Global Constraints.
- [ ] **Step 4: Run the tests** — PASS.
- [ ] **Step 5: Commit** — `feat(skins): parse skin files`

### Task 3: Writer

**Files:**
- Create: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/SkinJson.kt`
- Test: `core/common/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/skins/SkinJsonTest.kt`

**Interfaces:**
- Consumes: Tasks 1–2.
- Produces: `object SkinJson { fun encode(file: SkinFile): String; fun formatColor(color: SkinColor): String }`

- [ ] **Step 1: Write the failing tests:**
  - `round trip`: for each sample, `SkinParser.parse(SkinJson.encode(f))` is `Ok` with a file equal to `f`.
  - `canonical order and indent`: `encode(SkinFile(name = "X", extends = "Material", corner = 6f))` equals
    `"{\n  \"format\": 1,\n  \"name\": \"X\",\n  \"extends\": \"Material\",\n  \"shape\": {\n    \"corner\": 6\n  }\n}\n"`
    (whole numbers written without `.0`; empty maps and null fields left out).
  - `colors are lower-case hex, alpha only when not opaque`: `Hex(0xFF5DFF86)` → `#5dff86`, `Hex(0x805DFF86)` → `#5dff8680`.
- [ ] **Step 2: Run them to verify they fail.**
- [ ] **Step 3: Implement `SkinJson`** with `buildJsonObject` in the Global Constraints key order and
  `Json { prettyPrint = true; prettyPrintIndent = "  " }`, plus a trailing `\n`.
- [ ] **Step 4: Run the tests** — PASS.
- [ ] **Step 5: Commit** — `feat(skins): write skin files in canonical form`

### Task 4: Resolver and Material base colors

**Files:**
- Create: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/SkinResolver.kt`
- Create: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/MaterialBase.kt`
- Test: `core/common/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/skins/SkinResolverTest.kt`

**Interfaces:**
- Consumes: Tasks 1–2.
- Produces:
  - `object MaterialBase { val light: Map<String, Long>; val dark: Map<String, Long> }` — the Teal Material 3 roles
    the app uses plus `bevelHi`, `bevelLight`, `bevelShadow`, `bevelDark`, `softLight`, `softDark`, `ok`. Values: the
    mockup's `BASE.colors` and `BASE_DARK` (`docs/superpowers/specs/2026-12-19-custom-style-skins/mockup/index.html`).
    Sub-PR 2 adds a test that these match `colorSchemeFor(Teal)`.
  - `data class ResolvedSkinSpec(val name: String, val colors: Map<String, Long>, val type: SkinType, val corner: Float, val recipes: Map<SkinSlot, Recipe>, val oneLook: Boolean)` — `type` fields filled with defaults (`font` and `display` null means the app's default font, `titleWeight` 600, `scale` 1f); `corner` default 12f.
  - `fun ResolvedSkinSpec.argb(color: SkinColor): Long?` — Hex as is; Token from `colors` with `alphaPercent` applied to the alpha byte; Transparent → 0; unknown token → null.
  - `sealed interface SkinResolve { data class Ok(val spec: ResolvedSkinSpec) : SkinResolve; data class MissingParent(val name: String) : SkinResolve; data class Cycle(val names: List<String>) : SkinResolve; data object TooDeep : SkinResolve }`
  - `object SkinResolver { fun resolve(file: SkinFile, dark: Boolean, lookup: (name: String) -> SkinFile?): SkinResolve }` — `lookup` returns built-ins first, then user skins; `"Material"` (any case) means no parent.

- [ ] **Step 1: Write the failing tests:**
  - `extends chain lays child over parent over Material`: parent sets `colors.primary` and a `button` corner 0;
    child sets `button.text`; resolved `button` has both, `colors.primary` is the parent's, `colors.error` is
    `MaterialBase.light["error"]`.
  - `own palette without dark keeps one look`: a skin setting `colors.background` and no `dark`, resolved with
    `dark = true` → `oneLook == true` and `colors["background"]` is the skin's.
  - `dark block wins in dark`: Candy resolved dark has `colors["primary"] == 0xFFFF8AB8`.
  - `tweak-only skin rides Material dark`: `{"extends":"Material","colors":{"onSurface":"#9aa4a3"}}` resolved dark
    → `colors["surface"] == MaterialBase.dark["surface"]`, `colors["onSurface"] == 0xFF9AA4A3`, `oneLook == false`.
  - `missing parent, cycle, too deep`: `extends: "Nope"` → `MissingParent("Nope")`; A→B→A → `Cycle(["A","B","A"])`;
    a chain of 5 → `TooDeep`.
  - `argb applies token alpha`: `argb(Token("primary", 50))` on a primary of `0xFF006A6A` → `0x80006A6A`.
- [ ] **Step 2: Run them to verify they fail.**
- [ ] **Step 3: Implement.** Own palette = any skin in the chain sets `background` or `surface` in `colors`.
  Light: `MaterialBase.light` ⊕ each chain skin's `colors`, parent first. Dark: if any chain skin has `darkColors` →
  light result ⊕ each `darkColors`; else if no own palette → `MaterialBase.dark` ⊕ each chain skin's `colors`; else
  the light result with `oneLook = true`. Recipes: `overlay` per slot, parent first. `type` and `corner`: last
  non-null wins.
- [ ] **Step 4: Run the tests** — PASS.
- [ ] **Step 5: Commit** — `feat(skins): resolve extends chains and dark mode`

### Task 5: Contrast checks

**Files:**
- Create: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/SkinContrast.kt`
- Test: `core/common/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/skins/SkinContrastTest.kt`

**Interfaces:**
- Consumes: Task 4.
- Produces:
  - `enum class ContrastCheck(val label: String, val slot: SkinSlot, val state: SkinState?, val needed: Double)`:
    `PaneText("Body text on panes", Panel, null, 4.5)`, `ButtonText("Filled button text", Button, null, 3.0)`,
    `SelectedRow("Selected row text", ListRow, Selected, 4.5)`, `FieldText("Text field text", Field, null, 4.5)`,
    `TitleBar("Title bar text", TitleBar, null, 3.0)`.
  - `data class ContrastWarning(val check: ContrastCheck, val ratio: Double)`
  - `fun contrastRatio(a: Long, b: Long): Double` (WCAG relative luminance, alpha ignored)
  - `fun contrastWarnings(spec: ResolvedSkinSpec): List<ContrastWarning>`

- [ ] **Step 1: Write the failing tests:**
  - `ratio math`: `contrastRatio(0xFF000000, 0xFFFFFFFF)` is 21.0 within 0.01; same color is 1.0.
  - `samples pass, Fog fails all five`: Equalizer, Brutal, Candy, Mainframe (light and dark) give no warnings; the
    mockup's Fog skin (`{"format":1,"name":"Fog","extends":"Material","colors":{"onSurface":"#9aa4a3","onSurfaceVariant":"#aab3b2","primary":"#9fd6d6","onPrimary":"#ffffff","onSecondaryContainer":"#7fa3a2"},"shape":{"corner":6}}`)
    resolved light gives exactly these, ratios within 0.01: `PaneText` 2.44, `ButtonText` 1.61, `SelectedRow` 2.12,
    `FieldText` 2.44, `TitleBar` 2.20. If a sample fails a check, fix the sample's colors (in the resource and the
    spec's copy), not the threshold.
  - `skips what it can't compute`: a button text of `$onPrimary/50` gives no `ButtonText` warning.
- [ ] **Step 2: Run them to verify they fail.**
- [ ] **Step 3: Implement.** Missing pieces fall back to the Material control's colors: pane fill `surface`, text
  `onSurface`; button `primary` / `onPrimary`; selected row `secondaryContainer` / `onSecondaryContainer`; field and
  any `transparent` fill → the pane's fill; title bar `surfaceContainer` / `onSurface`. A gradient uses its first
  stop, a pattern its `color`. A token with alpha below 100 skips the check.
- [ ] **Step 4: Run the tests** — PASS.
- [ ] **Step 5: Commit** — `feat(skins): contrast checks`

### Task 6: Repository — listing, watching, last good look

**Files:**
- Create: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/SkinRepository.kt`
- Create: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/BuiltinSkins.kt`
- Create resources: `core/common/src/jvmMain/resources/skins/builtin/{equalizer,brutal,candy,mainframe}.json`
  (copies of the spec's sample files; the test resources from Task 2 point here instead and are removed)
- Test: `core/common/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/skins/SkinRepositoryTest.kt`

**Interfaces:**
- Consumes: Tasks 1–5.
- Produces:
  - `@JvmInline value class SkinId(val value: String) { val isBuiltin: Boolean get() = value.startsWith("builtin:") }`
  - `sealed interface SkinError { data class Parse(val message: String, val line: Int?); data class MissingParent(val name: String); data class Cycle(val names: List<String>); data object TooDeep; data class NameTaken(val by: String); data object Missing }` (each `: SkinError`)
  - `sealed interface SkinWarning { data class Contrast(val warning: ContrastWarning); data class FontMissing(val family: String); data class Note(val text: String) }`
  - `data class SkinEntry(val id: SkinId, val name: String, val fileName: String?, val text: String, val file: SkinFile?, val error: SkinError?, val warnings: List<SkinWarning>)`
  - `object BuiltinSkins { val ids: List<SkinId>; fun load(): List<SkinEntry> }` — order Equalizer, Brutal, Candy, Mainframe; `val first: SkinId = SkinId("builtin:equalizer")`.
  - `class SkinRepository(dir: Path, scope: CoroutineScope, installedFonts: () -> Set<String> = ::systemFontFamilies)`:
    - `val entries: StateFlow<List<SkinEntry>>` — built-ins first, then user skins sorted by name, case-insensitive.
    - `fun start()` — create `dir` if missing, scan, then watch it on `Dispatchers.IO`, rescanning 300 ms after the last change.
    - `fun rescan()`
    - `fun resolve(id: SkinId, dark: Boolean): ResolvedSkinSpec?` — the current resolution, or the last good one for `id` this session when the entry now errors or is gone; null when there never was one.
  - `fun systemFontFamilies(): Set<String>` (from `GraphicsEnvironment.getLocalGraphicsEnvironment().availableFontFamilyNames`).

- [ ] **Step 1: Write the failing tests** (temp dir per test, `runBlocking`, waits via
  `entries.first { … }` inside `withTimeout(10_000)`):
  - `lists built-ins first then files by name`: two files `b.json` (`name` "beta") and `a.json` (`name` "Alpha")
    → names `Equalizer, Brutal, Candy, Mainframe, Alpha, beta`.
  - `picks up a new file and a change`: write after `start()`; entry appears; rewrite with another name; entry
    updates.
  - `broken picked file keeps the last good look`: resolve `my.json`, overwrite it with truncated JSON → entry error
    is `Parse` with a line; `resolve(SkinId("my.json"), false)` still returns the earlier spec's colors.
  - `deleted picked file keeps the last good look`: delete it → entry gone from `entries`; `resolve` still non-null.
  - `duplicate names`: `a.json` and `b.json` both named "Same", `c.json` extends "Same" → `b.json` has
    `NameTaken("a.json")`; `c.json` resolves.
  - `missing font is a warning`: `installedFonts = { setOf("Geist") }` and a skin with `"font":"Pixelify Sans"` →
    `FontMissing("Pixelify Sans")`.
  - `notes and contrast become warnings`: Fog in the folder has `Contrast` warnings; a file with `"wobble":1` has
    a `Note`.
- [ ] **Step 2: Run them to verify they fail.**
- [ ] **Step 3: Implement.** Lookup for `extends` and resolution: built-ins by name first, then user skins by name,
  skipping `NameTaken` entries. Warnings are computed with `dark = false`. Keep `lastGood: MutableMap<SkinId,
  Pair<ResolvedSkinSpec, ResolvedSkinSpec?>>` (light, dark) updated on every successful resolution.
- [ ] **Step 4: Run the tests** — PASS.
- [ ] **Step 5: Commit** — `feat(skins): skin repository with folder watching`

### Task 7: Repository — create, save, import, export, duplicate, delete

**Files:**
- Modify: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/SkinRepository.kt`
- Test: `core/common/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/skins/SkinRepositoryWriteTest.kt`

**Interfaces:**
- Consumes: Task 6.
- Produces (methods on `SkinRepository`, all writes atomic: temp file in `dir`, then `ATOMIC_MOVE`, falling back to a
  plain move, as `JsonFile.save` does):
  - `fun create(name: String, startFrom: String): SkinId` — writes `SkinFile(name = unique(name), author = "You", extends = startFrom)`.
  - `fun save(id: SkinId, text: String): Result<Unit>` — refuses built-ins and text that doesn't parse.
  - `sealed interface ImportResult { data class Imported(val id: SkinId); data class Clash(val existing: String); data class Invalid(val error: SkinError) }`
  - `enum class ClashChoice { Replace, KeepBoth }`
  - `fun import(source: Path, onClash: ClashChoice? = null): ImportResult`
  - `fun export(id: SkinId, target: Path): Result<Unit>` — flattens parents that aren't built in.
  - `fun duplicate(id: SkinId): SkinId` — name `"<name> copy"`, made unique.
  - `fun delete(id: SkinId): Result<Unit>` — refuses built-ins.
  - `fun slug(name: String): String` — lower case, runs of other characters to `-`, trimmed, `skin` when empty; file
    `<slug>.json`, then `<slug>-2.json`, … when taken.

- [ ] **Step 1: Write the failing tests:**
  - `create writes a minimal file`: `create("My skin", "Equalizer")` → file `my-skin.json` whose text equals
    `SkinJson.encode(SkinFile(name = "My skin", author = "You", extends = "Equalizer"))`.
  - `reserved and taken names get a number`: `create("Candy", "Material")` → name `Candy 2`, file `candy-2.json`.
  - `import clash asks, then keeps both or replaces`: import a file named "Alpha" when "Alpha" exists → `Clash("Alpha")`;
    again with `KeepBoth` → new entry "Alpha 2" in `alpha-2.json`; with `Replace` → `alpha.json` text replaced.
  - `import refuses bad files and missing parents`: a `.txt` with `hello` → `Invalid(Parse(…, 1))`; a skin extending
    `"Nowhere"` → `Invalid(MissingParent("Nowhere"))`; folder unchanged in both.
  - `export flattens user parents only`: `child` extends user skin `parent` which extends `Equalizer` → exported file
    has no `extends` on `parent`'s level: its `extends` is `Equalizer`, and it carries `parent`'s colors and recipes.
  - `save and delete refuse built-ins`: both return failure for `BuiltinSkins.first`.
  - `saved text that doesn't parse is refused`: `save(id, "{")` fails and the file is unchanged.
- [ ] **Step 2: Run them to verify they fail.**
- [ ] **Step 3: Implement** the methods; each ends with `rescan()`.
- [ ] **Step 4: Run the whole sub-PR's tests** — `./gradlew :core:common:jvmTest --tests 'com.programmersbox.scrcpyviewer.skins.*'`; PASS.
- [ ] **Step 5: Commit** — `feat(skins): create, import, export and delete skins`
- [ ] **Step 6: Open the sub-PR** into `feat/custom-skins` titled `Custom skins 1/5: format, resolver, repository`.

---

## Later sub-PRs

Each gets its own plan after the one before it merges, because each depends on what the previous one exposes and on
an audit of the code it touches:

2. **Drawing from skins** (`:core:ui`): `ThemeStyle.Custom`, `Settings.customSkin`, `ResolvedSkin` (Compose types)
   and `LocalSkin`, the Custom branch in `StyledControls.kt` and `StyleDecor.kt` for all 29 slots, pattern brushes,
   the audit of the 31 files that branch on `currentStyle`, the `MaterialBase` vs `colorSchemeFor(Teal)` test,
   `SkinRepository` in the Koin graph, screenshot tests of the samples.
3. **Settings** (`composeApp`): Custom tile, skin list, New/Import/Export/Duplicate/Delete, folding rows, drop to
   import, search keywords, the tray "Use Material look" item, narrow scene tests.
4. **Skin editor window** (`:feature:skins`).
5. **Save this look as a skin…**
