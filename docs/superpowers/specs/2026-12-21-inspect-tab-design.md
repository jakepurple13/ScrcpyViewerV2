# Inspect tab: layout inspector, accessibility check, performance overlay

Features 5, 6 and 7 of the December 2026 list. Mockup: https://claude.ai/artifact/6mJQxCTesbgKNRz75ThfB1 (Layout inspector, Performance overlay and Accessibility check entries).

## Why

The app's audience is everyone who looks at a phone through Scrcpy Vwr: developers, QA, creators.

- **Developers** want to know what's on screen without opening Android Studio: which view this is, its id, its size, whether it is clickable.
- **QA** wants accessibility problems as a list they can paste into a ticket, and frame rate numbers when a screen "feels slow".
- **AI agents** want the same answers through MCP.

All of it reads the phone the mirror already shows, so it belongs in the mirror window.

## Goals

- One new **Inspect** tab in the mirror window's side panel, with three segments: **Layout**, **Performance** and **Accessibility**.
- Each tool has its own on/off switch, **off by default**. Off costs nothing on the phone or in the app.
- Each tool turns itself off when its mirror window is minimized or closed.
- While any tool is on, a green dot shows on the Inspect tab and a title-bar chip names what is running ("Layout · Perf HUD on").
- Each tool's off state says what it costs, in the mockup's words (the "On the phone, while on" / "In Scrcpy Vwr, while on" cards).
- Agent tools for accessibility and performance, each behind its own Settings › AI switch.

## Non-goals

- Editing the phone's layout or values (no live attribute edits).
- A full profiler. **Record trace** hands off to the existing Traces window.
- Reading the tree through an accessibility service in the companion app. It is deferred, but the tree reader is built so that source can plug in later (see Approaches).
- Checking whole apps or flows. Accessibility checks the current screen only.

## Anti-goals

- Any read while a tool is off, or while its window is minimized.
- A tree read on every hover or every frame. Reads follow screen changes, at most once a second, and **Freeze screen** stops them.
- The performance HUD showing up in screenshots or recordings. It is drawn by the desktop over the mirror, never on the phone.
- Wide layouts changing for this. Like everything else, Inspect must work from the mirror window's minimum size up, and only narrow layouts may change.

## Decisions (the user's, 2026-12-21)

1. One **Inspect** tab with three segments, not three tabs.
2. **Freeze screen** is off by default.
3. **Copy selector** gives both formats: UiAutomator `By.res("pkg:id/x")` (or `By.text(...)` without an id), plus the Compose test tag when the node has one. Compose test tags show up as resource ids when `testTagsAsResourceId` is on.
4. The performance HUD starts **Compact**. A small handle at its bottom switches to **Graph** (the rest of the HUD passes clicks, drags and scrolls to the phone: its top sits over the status bar), and a segmented control picks Compact, Graph or Off.
5. The HUD **stays over the mirror** while other side-panel tabs are open.
6. **Check again when the screen changes** (accessibility) is off by default.
7. The accessibility issue list **exports as Markdown** (copy, and save to a file).
8. Build order: shared tree reader and Layout, then Accessibility, then Performance, then agent tools.
9. The tree comes from `uiautomator dump`, behind an interface (approach C below).
10. While picking, **only clicks pick**. Scrolling, drags (swipes) and the keyboard still reach the phone, so the user can scroll and pick the next item without leaving Inspect.

## Approaches (tree source)

| | Approach | Trade-off |
|---|---|---|
| A | `uiautomator dump` over adb | Works on any phone with nothing to install. A read costs 0.5–2 s and can interrupt running UI tests. |
| B | An accessibility service in the companion app | Live reads in tens of ms, no clash with UI tests. Needs a companion update, a new protocol message, and the user enabling the service (Android warns, managed phones often block it). |
| **C (picked)** | A now, behind a `TreeSource` interface, B later | Ships soon on every phone. B plugs in later without UI changes. |

B is saved for after all the December features ship.

## Design

### Modules

- **New `:feature:inspect`**: the Inspect tab, the three tools, and the HUD composable. It depends on core and `:core:mirror-api`, plus `:feature:traces` for Record trace.
- **The tree reader moves down** to `:core:device`, package `com.programmersbox.scrcpyviewer.inspect`. That covers the `uiautomator dump` command (today in `feature/agent/.../tools/ScreenTools.kt`) and XML parsing into a **full** tree.
  - Each node keeps its class, resource id, text, content-desc, bounds, package, and the clickable, long-clickable, focusable, checkable, checked, enabled and scrollable flags.
  - The agent's pruned `parseUiTree` / `UiNodeDto` (`UiTree.kt`) become a view built from that full tree, with the same JSON output, so `ui_tree` answers don't change.
  - Macros (feature 1) will use the same reader to find taps by accessibility id.
- **`TreeSource`** (`:core:device`): `suspend fun read(serial): ScreenTree`. The one implementation is `UiAutomatorSource`.
- **The tab registers like the others.** `SheetTab` (`feature/files/.../QuickActionsMemory.kt`) gains `Inspect`, and `:feature:mirror` hosts the tab, as it hosts Send. The title-bar chip and the HUD go through `:core:mirror-api`, so `:feature:mirror` only places them.

### Shared tab shell

- **The tab:** the segmented control on top (`AdaptiveSegmentedButtons`, labels → icons → menu as the sheet narrows). Under it, the selected tool's header card with its switch, then its body.
- **When a tool is off**, the body is the off card: icon, one-line description, the two cost cards and **Turn on**. When it is on, the body is the tool.
- **Switch state is per mirror window and not remembered.** Every window opens with all three off. Minimizing or closing the window turns them all off, and restoring the window leaves them off. Hidden windows (in the tray) count as minimized. *(My call.)*
- **Minimum Android:** 7.0 (API 24), the same as the bug report viewer. The parsers are tested on fixtures from API 31 and from the attached phones' versions, and they tolerate missing columns. *(My call.)*
- **The tab dot and title-bar chip** follow whatever is on, with `layoutSpring()` width changes as the chip text changes.
- **Narrow layouts:**
  - Layout's tree and properties sit side by side from 1000 dp of sheet width, stacked below that.
  - Performance's stat tiles wrap.
  - The accessibility filter chips wrap.
  - Layouts that change shape glide (`glideOnFlip`).

### Layout (feature 5)

- **Reads:** on when turned on, then on screen change, at most once a second (at least 1 s from one read's end to the next start), and not while frozen.
  - "Screen change" means the mirror's decoded frames differ: a cheap downscaled frame hash, checked twice a second.
  - A read already running is never started again.
  - **Freeze screen** stops reads and keeps the last tree.
  - **Freeze screen** is Layout's: it doesn't pause the Accessibility tool's "Check again when the screen changes". A rotation still clears a frozen tree, since its boxes would be in the wrong places.
- **Mirror overlay:** hovering the mirror draws the box of the deepest node under the pointer, with a tag ("Button #add_to_cart_0 · 96×40dp"), and clicking picks it.
  - The picked node keeps a pink box.
  - Boxes move with `layoutSpring()`. Under reduce motion they snap.
  - While Layout is on and the Inspect tab is showing, a mirror click (press and release without moving past the drag slop) picks instead of tapping the phone (decision 10). Scroll, drags and keys still go to the phone. **Tap it** in the properties card taps for real. Other tabs give normal input back.
  - Overlay boxes map device pixels to the mirror's video rect with the inverse of the mapping `InputMapper` uses for input (letterboxing, max-size scaling and skins included). On a rotation the tree is stale: boxes hide and a read starts.
  - The deepest node under the pointer wins. Between overlapping siblings, the later one wins, matching uiautomator's drawing order. Popups and dialogs come later in the dump, so they win over what's behind them. *(My call.)*
- **Tree list:** the whole tree, indented by depth: class, `#id`, “text”.
  - Hovering a row hovers the node on the mirror.
  - Clicking a row picks it, and picking on the mirror scrolls the list to its row.
- **Properties card:**
  - Class, ID, Text, Description (a red "missing" badge on clickable nodes without one), Bounds (px), Size (dp, from `wm density`), Clickable, Package.
  - **Copy selector** (decision 3) and **Tap it**.
- **Empty and errors:**
  - Before the first read: "Reading the screen…".
  - A failed dump (secure windows, some games, a dump timeout of 10 s): "Couldn't read this screen" with the phone's reason, and **Try again**.

### Accessibility (feature 7)

- **Check screen** runs one tree read, plus one frame from the mirror for contrast.
- **The three checks**, in this order:
  - **Labels (Error):** a clickable or focusable node, or an `ImageView` / `ImageButton`, with no text, no content-desc, and no labeled child. Similar nodes are grouped: "#fav_0 (and 2 more like it)".
  - **Touch targets (Warning):** a clickable node under 48 × 48 dp.
  - **Targets** use `wm density` (the override density when one is set). They ignore `TouchDelegate` and parent hit areas, so an item that is small but sits inside a big clickable parent is not flagged: a node only counts when no clickable ancestor covers 48 × 48 dp around it. *(My call.)*
- **Contrast (Warning):** for each node with text, sample its bounds in the mirror's last frame. Split the pixels into the two most common colors (text and background), then compute the WCAG contrast ratio. Text under 18 sp (bold under 14 sp), estimated from its bounds' height, needs 4.5:1; larger text needs 3:1. The issue names both hex colors, the ratio, and the darker color that would pass.
- **Each issue row:** number, title, severity badge, detail. Clicking it expands the fix and highlights the node on the mirror, and numbered pins sit on the mirror (`pop` in, staggered).
- **Filter chips:** All, Labels, Targets, Contrast, with counts.
- **Check again when the screen changes** (off by default) uses Layout's change signal.
- **Export:** **Copy as Markdown** and **Save…**. The Markdown has a heading with app, device and time, then one list item per issue with its fix.
- **Wording comes from the mockup.** "No label", "Small touch target", "Low contrast", and each fix line: "Add contentDescription = …", "Use Modifier.minimumInteractiveComponentSize()", "Darken to #… (4.6:1)".

### Performance (feature 6)

- **The app** is the one in front, followed as it changes, read from `dumpsys activity activities` (the resumed activity's package).
- **Reads** go through one open `adb shell`:
  - Every 500 ms, `dumpsys gfxinfo <pkg> framestats` for new frames since the last read, plus CPU from `/proc/<pid>/stat` deltas.
  - Every 5 s, memory from `dumpsys meminfo <pkg>` (TOTAL PSS).
  - This is a new parser. The bug report's `Graphics.kt` parses a different, summary format.
- **Panel:**
  - Four stat tiles (FPS, Janky frames, CPU, Memory).
  - A frame-time bar chart of the last 48 frames, with a 16.7 ms line. It uses the device's refresh rate, so 8.3 ms at 120 Hz. Janky bars are red.
  - **Record trace (10 s)**, which opens the Traces window's recording with the app preselected.
  - **Overlay on the mirror**: Compact, Graph or Off.
  - **Corner**: top right or top left.
- **HUD:**
  - Drawn by the desktop over the mirror's video, with a translucent dark card in Roboto Mono.
  - Compact shows fps, jank %, CPU and memory. Graph adds the frame bars.
  - Its width animates with `layoutSpring()` between Compact and Graph, and its corner moves with a spring.
  - It stays over the mirror whatever tab is open (decision 5), and is never in screenshots or recordings.
- **No app in front** (the launcher, or the phone is locked): "Nothing to measure: open an app on the phone."
- **No frame data** (games, Flutter or Unity drawing to a SurfaceView, which gfxinfo doesn't see): the FPS and jank tiles show "—" with "This app doesn't report frames to Android", while CPU and memory keep reading. *(My call.)*
- **CPU %** is the share of the whole phone (100% = every core busy), summed over all of the app's processes. Memory is total PSS of all its processes. *(My call.)*
- **Record trace** uses `TraceWindows` / `TraceSessions` in `:feature:traces`. If it can't start a 10 s recording for one app yet, PR3 adds that entry point there. *(My call.)*

### Agent tools

Each tool has its own switch in a new **Inspect** group on Settings › AI › Phone.

| Tool | Switch | Kind | Default | What it answers |
|---|---|---|---|---|
| `check_accessibility(serial?, package?)` | Check accessibility | Reads | On | The issue list as JSON (kind, severity, node id/text, bounds, detail, fix) |
| `performance_stats(serial?, seconds = 5)` | Read performance | Reads | On | For the app in front, over that window: fps, janky %, worst frame ms, CPU %, PSS MB |

- **Layout reads** stay on the existing `ui_tree` tool, which now uses the shared reader. No new layout tool.
- **Neither tool changes the phone, so there is no Ask level.** Reads switches are on/off, like the other Reads tools.
- **Both need a session**, like the other phone tools.
- **Contrast for agents:** `check_accessibility` takes the frame from the session's mirror when there is one, and otherwise reads one `screencap -p`. Contrast issues never go silently missing. *(My call.)*
- **"Checked by <agent>":** a small `InspectFindings` interface in `:core:mirror-api` (put, observe by serial). `:feature:inspect` implements it, `:feature:agent` writes to it, and it is bound in `AppModule`. *(My call.)*
- **Defaults:** Reads switches default on, like `ui_tree`. *(My call.)*
- **What the tab shows:** `check_accessibility` doesn't run in the user's Inspect tab, but its issues appear there under "Checked by <agent>" when that window's Accessibility tool is on.
- **`seconds`** is clamped to 1–30.
- **Docs:** server INSTRUCTIONS, the AI skill and the README.

### Testing

- **Parsers, from fixtures recorded on the API 31 emulator:** the full-tree parser, framestats, `/proc/<pid>/stat` CPU deltas, meminfo PSS and `dumpsys activity` resumed package.
- **Checks:** the label, target and contrast rules on hand-built trees and frames. Contrast is checked against known WCAG pairs.
- **Agent output:** the agent's `ui_tree` output is unchanged by the move (existing tests).
- **Scene tests at 360, 520, 700 and 1000 dp** for each segment, on and off. Inspect joins `NarrowWidthsTest`.
- **Motion tests:** hover box, HUD width, chip width ("strictly between, then settled", with motion passed in).
- **Gate:** a read never starts while off or minimized (fake `TreeSource` / fake shell).

## PR split (each into `feat/inspect`, merged on green CI; the user hand-checks before `feat/inspect` → `main`)

1. **Tree reader + tab + Layout:** `TreeSource` in `:core:device` (agent rewired, `ui_tree` unchanged), `:feature:inspect`, the tab shell with switches/dot/chip, and Layout.
2. **Accessibility:** checks, issue list, pins, Markdown export.
3. **Performance:** readers, panel, HUD, Record trace hand-off.
4. **Agent tools:** `check_accessibility`, `performance_stats`, switches, docs.

## Left to the builder

- Frame-change hash details and thresholds.
- Exact pin and tag placement near the screen edges.
- How Record trace preselects the app in the Traces window, using whatever its API allows.
- Icons for the segments and the Settings group.
