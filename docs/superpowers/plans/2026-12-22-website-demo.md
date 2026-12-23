# Website Demo Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A clickable, animated copy of Scrcpy Vwr at `demo.html` on the website, opened by a **View demo** button.

**Architecture:** One self-contained file. A `Phone` object per device holds state and emits events; the phone screen, sheet tabs and logs read from it. Main screens and sheet tabs register in two tables, and a small window manager places the windows on a desktop backdrop. Themes are CSS custom properties.

**Tech Stack:** Plain HTML, CSS and JavaScript. Playwright with the installed Google Chrome for checks, kept outside the repo's dependencies.

**Spec:** `docs/superpowers/specs/2026-12-22-website-demo-design.md`

## Global Constraints

- One file, `site/demo.html`: no framework, no build step beyond `site/build.sh`, inline SVG icons, the main page's Google Fonts link with a fallback.
- All data is invented: `com.example.*` packages, private or documentation addresses, hosts under `example.com`.
- Nothing stored, nothing sent. No `localStorage`, `fetch` or cookies. A reload starts fresh.
- Every control works or calls `notice()`: "Not in the demo. Download the app to try it.", with a **Download** button to `index.html#download`.
- Labels, icons, layout and motion are read from the Compose source named in each task, never from memory. Paths below are relative to `<module>/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/`.
- Every state change moves. `prefers-reduced-motion` turns movement into short fades.
- App-window widths drive layouts (container queries), not the browser's width. Two panes from an 840 px window.
- User-made text goes in through `textContent`, never `innerHTML`.
- Run `/verify` right before each code commit (not for docs or tests). Commits end with the session's attribution line.
- Nothing is pushed or merged to `main` before the user says the demo is good.

## Review Focus

1. The page left in a hidden tab, or open for a long time: timers stop, lists stay capped (Task 3).
2. HTML or very long text typed in the notes app, a rename field or the shell: shown as plain text, no layout break (Tasks 3 and 5).
3. A mirror window closed while something runs in it (recording, macro, transfer, watch): the work stops, no errors, and it reopens clean (Task 4).
4. The browser resized with windows open, across the 900 px switch: every window stays reachable (Task 2).
5. Fast repeated clicks on the rail, sheet tabs or **Mirror**: one screen, one window per phone, no leftover ghosts (Tasks 2 and 4).

## Files

| File | Responsibility |
|---|---|
| `site/demo.html` | The demo. Script sections in order: helpers, theme, phone, windows, main screens, mirror, sheet tabs, start |
| `site/index.html` | The **View demo** button |
| `site/build.sh` | Copies and fills both pages |
| `site/test/demo.cjs` | Checks, run by hand; not part of CI |

---

### Task 1: Page shell, theme and build

**Files:** Create `site/demo.html`, `site/test/demo.cjs`. Modify `site/build.sh`, `site/index.html:330` (hero buttons).

**Read:** `core/ui` `ui/theme/{Palettes,Oklch,Styles,StyleDecor}.kt`, `ui/common/AdaptiveMotion.kt`; `core/common` `ui/theme/ThemeValues.kt`; `site/index.html` tokens and theme reveal.

**Produces:**
- `el(tag, props, ...kids) -> Element` (`props.on*` are listeners; strings become text nodes)
- `icon(name) -> SVGElement`
- `REDUCE: boolean`
- `swap(host, node, axis: 'x'|'y'|'fade', dir: 1|-1)`: replaces content with shared-axis motion; a second call mid-way finishes the first
- `flip(container, mutate: () => void)`: FLIP for children, plus container height
- `snack(text, {action?, onAction?})` and `notice()`
- `theme: {mode, palette, pureBlack, neon, style}` and `setTheme(patch, originEvent?)`
- `window.demo`: the object tests read; later tasks add to it

- [ ] **Step 1:** Write `site/test/demo.cjs`: opens `_site/demo.html` over `file://` with `chromium.launch({channel: 'chrome'})`, collects console errors and page errors, runs every `check(name, async page => …)`, exits 1 on any failure. A name on the command line filters. First checks:

```js
check('teal light and dark use the app colors', async p => {
  await p.evaluate(() => demo.setTheme({mode: 'light'}));
  eq(await cssVar(p, '--primary'), '#006A6A');
  await p.evaluate(() => demo.setTheme({mode: 'dark'}));
  eq(await cssVar(p, '--primary'), '#4CDADA');
});
check('every palette and style gives readable text', async p => { /* for each palette × style × mode:
  contrast(on-surface, surface) >= 4.5 and contrast(on-primary, primary) >= 3 */ });
check('notice offers the download', async p => {
  await p.evaluate(() => demo.notice());
  await p.getByText('Not in the demo. Download the app to try it.').waitFor();
  eq(await p.locator('.snack a').getAttribute('href'), 'index.html#download');
});
```

- [ ] **Step 2:** Install the runner outside the repo and run it. `npm i --prefix "$SCRATCH/pw" playwright`, then `NODE_PATH="$SCRATCH/pw/node_modules" node site/test/demo.cjs`. Expected: fails, no `demo.html`.
- [ ] **Step 3:** In `build.sh`, run the existing `sed` over `index.html` and `demo.html`, and run the unfilled-placeholder check over both.
- [ ] **Step 4:** Build the page shell: top bar (icon, name, "Demo with made-up data", theme button, **Download**, link back), the backdrop, helpers and theme. Port `oklch` and the scheme roles from the Kotlin; Teal uses the fixed values. The four styles set shape, border, shadow and backdrop tokens.
- [ ] **Step 5:** Add **View demo** (`btn btn-outline`, `href="demo.html"`) beside **Download** in the hero. **How it works** becomes a text link.
- [ ] **Step 6:** `bash site/build.sh && NODE_PATH=… node site/test/demo.cjs`. Expected: all pass. Commit.

### Task 2: Window manager, main window and Devices

**Files:** Modify `site/demo.html`, `site/test/demo.cjs`.

**Read:** `composeApp` `ui/App.kt` (rail, icons, indicator); `core/ui` `ui/common/AdaptiveListDetail.kt`; `feature/devices` `ui/devices/{DevicesScreen,SimpleDevicePane,MirrorSplitButton,LinkChip,DeviceMotion,ViewSwitchMotion}.kt`, `ui/devices/info/*`, `ui/devices/emulators/*`.

**Consumes:** Task 1 helpers.

**Produces:**
- `wm.open({id, title, node, w, h, from?: DOMRect, onClose?}) -> Win`, `wm.close(id)`, `wm.front(id)`, `wm.get(id)`, `wm.resize(id, w, h)`. Opening an open id fronts it.
- `screens[key] = {label, icon, build(): {node, destroy?}}` and `go(key)`; keys in rail order: `devices presets actions many agents reports traces repros settings`. Unbuilt screens are absent from the rail until their task.
- `listDetail({list, detail, title}) -> {node, push(), back()}`: list first under 840 px, Esc and "Back to list" go back
- `DEVICES`: Pixel 9 Pro (USB, Android 16), Galaxy A15 5G (Wi-Fi, 192.168.1.42), one unauthorized phone, two emulators. Shape: `{id, name, link, android, serial, state, options, preset}`
- `openMirror(deviceId, fromRect)`: a stub window until Task 4

- [ ] **Step 1:** Add checks:

```js
check('rail switches screens under fast clicks', async p => { /* click all rail items 3 times without waiting;
  after 1 s one .screen exists and it is the last one clicked */ });
check('options update the command', async p => { /* Advanced options, tick "Stay awake":
  command contains '--stay-awake'; untick removes it */ });
check('emulator boots through its stages', async p => { /* Start -> each stage label -> Ready */ });
check('windows stay reachable after resizes', async p => { /* open main + mirror at 1440, resize to 600, 1000, 400,
  1440: each title bar intersects the viewport; under 900 the switcher shows both */ });
check('narrow list then detail', async p => { /* 400 px: list shows, select, detail shows, Escape, list shows */ });
```

- [ ] **Step 2:** Run them. Expected: the new checks fail.
- [ ] **Step 3:** Build the window manager: drag by title bar with pointer events, clamped so 80 px of the title bar stays inside; click to front; grow from `from`; under 900 px, one window at a time with the bottom switcher.
- [ ] **Step 4:** Build the rail with its sliding indicator, labels hidden under a 540 px window, and vertical shared-axis screen changes.
- [ ] **Step 5:** Build Devices: list, simple pane, Advanced options with search, groups and live command, Info, preset menu, emulator start, and the first-visit hint at **Mirror**. Pair over Wi-Fi and Restart adb call `notice()`.
- [ ] **Step 6:** Run all checks. Expected: pass. Commit.

### Task 3: The phone

**Files:** Modify `site/demo.html`, `site/test/demo.cjs`.

**Consumes:** `DEVICES`, helpers.

**Produces:**
- `phone(deviceId) -> Phone`, one instance per device
- `Phone.state: {app: null|'notes'|'shop'|'photos'|'settings', dark, wifi, airplane, showTaps, autoRotate, landscape, on, volume, battery, notes: [{id, title, body, updated}], files, running: Set, recents: []}`
- `Phone.set(patch)`, `Phone.openApp(id)`, `Phone.stopApp(id)`, `Phone.press('back'|'home'|'recents'|'volup'|'voldown'|'rotate'|'power')`, `Phone.notify({title, text})`, `Phone.toast(text)`, `Phone.tapAt(xPct, yPct)`
- `Phone.on(type, fn) -> off()`; events: `state`, `tap {x, y, target}`, `key {name}`, `text {value}`, `app {id, from}`, `log {time, level, tag, pkg, text}`, `request {id, method, url, status, type, size, ms, reqHeaders, resHeaders, body, time}`, `notify`
- `Phone.logs` (last 2000) and `Phone.requests` (last 300)
- `Phone.view() -> {node, destroy}`: the live screen; elements carry `data-ui="<label>"`, `data-class="<Android class>"`
- `every(ms, fn) -> stop()`: a timer that pauses while `document.hidden`; all repeating work uses it

- [ ] **Step 1:** Add checks:

```js
check('shop use makes logs and requests', async p => { /* openApp('shop'), tap a product:
  requests include GET https://api.shop.example.com/v1/products and a product detail; logs grew */ });
check('html in a note stays text', async p => { /* type '<img src=x onerror=demo.bad=1>' plus 500 'a':
  demo.bad undefined, note list shows the literal text, no horizontal overflow */ });
check('history is capped and hidden tabs rest', async p => { /* emit 5000 logs: logs.length === 2000;
  override document.hidden, dispatch visibilitychange, wait 2 s: length unchanged */ });
check('nav buttons', async p => { /* shop -> home -> recents -> back to shop; rotate swaps width and height;
  power blanks, power wakes */ });
```

- [ ] **Step 2:** Run them. Expected: the new checks fail.
- [ ] **Step 3:** Build `Phone`, its home screen, status bar, four apps, toast, notification shade entry and tap ripple. Idle phones log about one line a second; using the phone logs more. With Wi-Fi off and airplane mode on, shop requests fail and the app says it is offline.
- [ ] **Step 4:** Run all checks. Expected: pass. Commit.

### Task 4: Mirror window, sheet shell, Actions, Apps and Shell

**Files:** Modify `site/demo.html`, `site/test/demo.cjs`.

**Read:** `feature/mirror` `ui/mirror/{MirrorWindow,MirrorSideToolbar,MirrorTopStrip,MirrorContent,QuickActionsSheet,SheetWidths,SheetGrowth,SheetShellMotion,ActionTiles,AppsTab,AppExplorer,ShellTab}.kt`; `feature/shots` `ui/mirror/shots/ScreenshotThumbnail.kt`.

**Consumes:** `wm`, `phone()`, helpers.

**Produces:**
- `openMirror(deviceId, fromRect)`, replacing the stub
- `tabs[key] = {label, icon, hint, width, build(phone, ctx): {node, destroy}}`; keys in order: `actions apps files data network logcat send macros shell inspect`. `ctx = {width(): number, showTab(key, arg?), overlay: Element}`; `overlay` sits over the phone screen
- `CUSTOM_ACTIONS: [{id, name, icon, kind: 'toggle'|'once', command, output}]`, shared with the Actions screen

- [ ] **Step 1:** Add checks:

```js
check('one window per phone', async p => { /* click Mirror 5 times fast: one mirror window */ });
check('sheet grows the window, phone keeps its size', async p => { /* phone rect equal before and after, ±1 px */ });
check('dark mode tile changes the phone', async p => { /* tile on: state.dark true, screen background changes */ });
check('launch from Apps opens on the phone', async p => { /* Launch Shop: state.app === 'shop' */ });
check('shell answers known and unknown commands', async p => { /* 'dumpsys battery' prints 'level: ';
  'foo' prints 'The demo doesn't know this command.' */ });
check('closing mid-recording is clean', async p => { /* Record, close, reopen: not recording, no page errors */ });
```

- [ ] **Step 2:** Run them. Expected: the new checks fail.
- [ ] **Step 3:** Build the mirror window: title bar, stage, navigation buttons, side toolbar, zoom, screenshot flash and thumbnail, recording timer and saved message. Closing calls every `destroy`. Bug report, trace, repro, arrange, send input, install and push call `notice()`.
- [ ] **Step 4:** Build the sheet: tab strip that folds as in the app, drag to resize, each tab's width, tab-switch motion.
- [ ] **Step 5:** Build Actions, Apps and Shell. Shell knows `getprop`, `ls`, `pm list packages`, `dumpsys battery`, `help`.
- [ ] **Step 6:** Run all checks. Expected: pass. Commit.

### Task 5: Network, Logcat, Files and Data

**Files:** Modify `site/demo.html`, `site/test/demo.cjs`.

**Read:** `feature/network` `ui/mirror/network/{NetworkTab,NetworkBars,NetworkList,NetworkDetail,ConditionsPicker,AddedTime}.kt`; `feature/logcat` `ui/mirror/logcat/{LogcatTab,LogcatRow,LogcatFilterField,LogcatStatusBar,LogcatColors}.kt`; `feature/files` `ui/mirror/files/{FilesTab,FilesToolbar,FileRow,FilesMenus,SelectionBar,TransfersTray}.kt`; `feature/database` `ui/mirror/database/{DatabaseTab,DatabaseViews,TableGrid}.kt`.

**Consumes:** `tabs`, `Phone` events and state. **Produces:** `tabs.network`, `tabs.logcat`, `tabs.files`, `tabs.data`; `parseLogFilter(text) -> (log) => boolean`.

- [ ] **Step 1:** Add checks:

```js
check('watching shows new requests', async p => { /* Start watching Shop, use the shop: rows appear;
  open one: Headers, Response and Timing show its data */ });
check('conditions slow new requests', async p => { /* Slow 3G: next row shows '+' ms; Offline: next row fails */ });
check('log filter', async p => { /* parseLogFilter('level:warn tag:OkHttp') keeps W and E lines tagged OkHttp only;
  'tag:' and 'level:nope' do not throw */ });
check('pause holds the list', async p => { /* pause, emit 10: rows same; resume: rows there */ });
check('rename keeps text plain and refuses clashes', async p => { /* rename to '<b>x</b>': literal text;
  rename to an existing name: error shown, no change */ });
check('typed notes reach the table after Pull again', async p => { /* add note, not in grid; Pull again, in grid */ });
```

- [ ] **Step 2:** Run them. Expected: the new checks fail.
- [ ] **Step 3:** Build Network: app picker, Start watching, kind chips, search, list, detail tabs, Conditions, clear. HAR and cURL copy call `notice()`.
- [ ] **Step 4:** Build Logcat: live list, filter field, pause, clear, level colors, stick to bottom.
- [ ] **Step 5:** Build Files (browse, sort, select, rename, new folder, delete, Pull with the transfers tray) and Data (app, tables, grid, filter, Pull again). Cell editing calls `notice()`.
- [ ] **Step 6:** Run all checks. Expected: pass. Commit.

### Task 6: Send, Macros and Inspect

**Files:** Modify `site/demo.html`, `site/test/demo.cjs`.

**Read:** `feature/send` `ui/mirror/send/*`; `feature/mirror` `ui/mirror/links/LinksTab.kt`; `feature/macros` `macros/ui/{MacrosTab,StepRow}.kt`; `feature/inspect` `ui/mirror/inspect/{InspectTab,LayoutSegment,AccessibilitySegment,PerformanceSegment,PerfHud}.kt`.

**Consumes:** `tabs`, `Phone.view()` `data-ui` elements, `ctx.overlay`. **Produces:** `tabs.send`, `tabs.macros`, `tabs.inspect`.

- [ ] **Step 1:** Add checks:

```js
check('a sent notification shows on the phone', async p => { /* title 'Hi' appears in the phone's shade */ });
check('record and play a macro', async p => { /* record: open shop, tap a product, stop, save as 'Mine';
  Home; play 'Mine': state.app === 'shop' and the product is open */ });
check('leaving mid-play stops the macro', async p => { /* play, close window: no more tap events, no errors */ });
check('tree and phone outline agree', async p => { /* click a tree row: outline rect equals that element's rect ±1 */ });
```

- [ ] **Step 2:** Run them. Expected: the new checks fail.
- [ ] **Step 3:** Build Send (Link, Notification, Broadcast, Activity, with the generated command), Macros (two saved, record, review, play with step progress) and Inspect (Layout from the live phone view, prepared Accessibility findings, Performance graph).
- [ ] **Step 4:** Run all checks. Expected: pass. Commit.

### Task 7: The other main screens

**Files:** Modify `site/demo.html`, `site/test/demo.cjs`.

**Read:** `feature/devices` `ui/presets/PresetsScreen.kt`; `feature/actions` `ui/actions/{ActionsScreen,ActionEditor}.kt`; `feature/runmany` `ui/runmany/{RunManyScreen,PhoneList,CommandCard,RunConsole}.kt`; `feature/agent` `ui/agents/AgentsScreen.kt`; `feature/bugreport` `ui/bugreport/ReportsScreen.kt`; `feature/traces` `ui/traces/TracesScreen.kt`; `feature/repro` `repro/library/ReprosScreen.kt`; `composeApp` `ui/settings/{SettingsScreen,SettingsNav,SettingsRegistry,StylePicker,PalettePicker,AgentTabs}.kt`.

**Consumes:** `screens`, `listDetail`, `setTheme`, `CUSTOM_ACTIONS`, `phone()`. **Produces:** the eight remaining `screens` entries.

- [ ] **Step 1:** Add checks:

```js
check('rail matches the app', async p => { /* labels === ['Devices','Presets','Actions','Many','Agents','Reports',
  'Traces','Repros','Settings'] */ });
check('delete a preset and undo', async p => { /* row leaves, Undo, row back in the same place */ });
check('run on many groups equal answers', async p => { /* two phones, 'getprop ro.build.version.sdk': one result each */ });
check('style and palette change the whole demo', async p => { /* Retro 95: window radius 0; Ocean: --primary changed,
  open mirror window included */ });
```

- [ ] **Step 2:** Run them. Expected: the new checks fail.
- [ ] **Step 3:** Build Presets, Actions and Many.
- [ ] **Step 4:** Build Agents, Reports, Traces and Repros. Opening a report, trace or repro calls `notice()`.
- [ ] **Step 5:** Build Settings with every section. Appearance works; other switches flip; other controls call `notice()`.
- [ ] **Step 6:** Run all checks. Expected: pass. Commit.

### Task 8: Full sweep and preview

**Files:** Modify `site/demo.html`, `site/test/demo.cjs`.

- [ ] **Step 1:** Add sweep checks: every screen and tab at 360, 520, 700, 1000 and 1440 px, light and dark: `document.documentElement.scrollWidth <= innerWidth`, no text element narrower than 40 px with wrapped text, no errors. A second sweep clicks every visible `button` on each screen and tab: the DOM, `Phone.state` or the snackbar changes. A third tabs through each screen: focus is visible, and every button has a name. A fourth runs with `reducedMotion: 'reduce'`: no running animation changes `transform`.
- [ ] **Step 2:** Run, fix what fails, run again. Expected: all pass.
- [ ] **Step 3:** Save sweep screenshots to the scratchpad. Render the app's screens (`./gradlew :composeApp:jvmTest -Pscreenshots`, then the mirror, network and runmany modules, one at a time) and compare side by side. Fix differences in layout, labels, icons and color.
- [ ] **Step 4:** Commit.
- [ ] **Step 5:** Read the artifact guide's `pages` topic and publish the built `demo.html` as a private page. Give the user the link, the command `bash site/build.sh && open _site/index.html`, and the list of anything dropped. Stop there until the user answers.
