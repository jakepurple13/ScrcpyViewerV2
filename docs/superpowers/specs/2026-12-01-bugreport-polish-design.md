# Bug report viewer polish

Date: 2026-12-01. Mockup: https://claude.ai/artifact/MFXp1QxFG2ALK7x4ZKvquz (sections A to D). The user picked from it:
A1, shared wrap, B2, crashes grouped By time by default, no folding of repeats, all of D1 to D8.

Every change follows the repo `CLAUDE.md`: it works from the 360 × 400 report window up to full screen, every
state change animates (`layoutSpring()` for size and place, short tweens for fades and colors), reduce motion
snaps or fades, and window drags never lag.

## 1. Crash type colors (shared)

One color set per crash type, used everywhere a type shows (Overview, Crashes, sidebar):

| Type   | Accent (light / dark) | Container (light / dark) | On container (light / dark) | Icon |
|--------|-----------------------|--------------------------|-----------------------------|------|
| Crash  | `error`               | `errorContainer`         | `onErrorContainer`          | `Icons.Outlined.Bolt` |
| ANR    | `#8A5100` / `#FFB870` (`warnColor()`) | `#FFDDB8` / `#5A3B00` | `#2C1600` / `#FFDDB8` | `Icons.Outlined.HourglassTop` |
| Native | `#7B3FA3` / `#DDB4FF` | `#F2DAFF` / `#4E2A6B`   | `#2C0A45` / `#F2DAFF`      | `Icons.Outlined.Memory` |

Dark is picked the way `warnColor()` picks it: surface luminance under 0.5.

## 2. Overview (A1)

- The facts become four cards in a `ReflowGrid`: two columns, one column when the content is under 460 dp.
  - **Device**: big value = model; rows Uptime, SDK.
  - **Software**: big value = software ("Android 14 · One UI 6.1"); rows Build (monospace), Security patch with an
    age chip.
  - **Battery**: big value = level ("82%"), a level bar, row Temperature.
  - **This report**: big value = when the report was taken ("Nov 30, 14:20"); row File (zip file name), row
    Size (zip size, `formatBytes`).
  - A missing value shows `NotInReport` in `onSurfaceVariant`, as today. A card whose every value is missing stays,
    showing `NotInReport` as its big value.
- Card: `surfaceContainerLow`, 1 dp `outlineVariant` border, 16 dp corners, 14 dp padding; header row = 32 dp
  tonal icon square (`secondaryContainer`, 10 dp corners) + title.
- Security patch age chip: months between the patch date and the report date. Under 6 months: green chip
  "N months old" (`#2F6B2B` on `#C8F0BF` light, `#9DD893` on `#1F4D1B` dark). 6 or more: amber chip (ANR
  container colors). Under 1 month: "This month". No chip when either date is unknown.
- "What we found" cards are tinted with their type's container colors (memory card: `secondaryContainer`) and
  carry the type icon. A zero count keeps the plain `surfaceContainer` look.
- Clicking a crash-type card opens Crashes filtered to that type. The memory card opens Memory.
- Motion: the grid's column change glides (`glideOnFlip`, as today); count crossfade as today.

## 3. Logcat wrap (B1) and error marks (B2)

- **Shared wrap setting.** `Settings.logcatWrap: Boolean = false`. The live Logcat tab and every report's Logcat
  read and write it; toggling in one updates the other at once. `LogcatController.wrap` goes away.
- The report's status bar gets the live tab's Wrap button (`Icons.AutoMirrored.Filled.WrapText`, tooltip
  "Soft wrap") before the counts. Under 420 dp it folds into a ⋮ menu with a "Wrap lines" check item, as in the
  live tab. Rows pass `wrap` to `LogcatLineRow`. Row heights change on the layout spring; during a window drag they
  re-wrap in the same frame.
- **Error marks.** A 12 dp strip at the list's right edge, left of the scrollbar. One tick per shown line that is
  Error, Assert, or a crash (red, `LogcatColors` error); one per Warn line (amber). Ticks sit at
  `index / shown.size` of the strip height. Many lines can map to one pixel row: ticks are bucketed to 1 dp rows,
  red wins over amber. Clicking a tick scrolls to the first line in that bucket (animated scroll; instant under
  reduce motion). Ticks follow the filter. The strip has no toggle. Ticks fade in (150 ms) when a filter settles.

## 4. Crashes & ANRs

- Each card: a 4 dp type-accent stripe on the start edge, a badge with the type icon and word (CRASH, ANR, NATIVE)
  in the type's container colors, package, time, chevron. Line 2: the exception's simple name in the type accent,
  then ": message", one line, ellipsis.
- **Filter chips** above the list: All, Crash, ANR, Native, each with its count; the type chips have a dot in the
  type accent. A chip with count 0 is hidden. Under 520 dp the type chips drop their word (dot + count).
- **Grouping** segmented button at the row's end: "By time" (default) and "By app" (`AdaptiveSegmentedButtons`).
  - By time: day headers ("Mon, Nov 30"), newest first.
  - By app: an app header (letter tile, package, colored count chips such as "3 crash", "1 ANR"), then that app's
    cards, newest first, indented 13 dp behind a 2 dp `outlineVariant` connecting line. Apps ordered by their newest
    event.
  - The filter and grouping live in the window's view model, so the Overview cards can set the filter. They are
    not saved between windows.
- Repeats are not folded: each crash stays its own card.
- **Trace blocks.** The expanded card splits the trace into blocks:
  - Crash: block 1 = "Exception" (header: the exception class + message), then one "Caused by" block per
    `Caused by:` line, each with the frames that follow it.
  - ANR: one block labeled with the thread line (`"main" prio=5 tid=1 Blocked`) when the trace has one, else
    "Main thread"; its frames.
  - Native: one block labeled "Signal" with the `signal …` line as header; the backtrace frames.
  - Block: `surfaceContainerLowest`, 1 dp `outlineVariant` border, 8 dp corners. Header in monospace: label tag
    (type container colors; "Caused by" in `surfaceContainerHighest`), the exception in the type accent, the
    message on its own line.
  - Frames: own frames (`isOwnLine`, and for native, frames whose path contains `/<package>/`) get a 10% primary
    background with a 3 dp primary start bar and the method in primary. `- waiting to lock …` / `- locked …` lines
    are in the warn color. Every other frame is `onSurfaceVariant`. A run of 3 or more non-own frames folds into a
    "N framework frames" row with a chevron; it opens with height on the layout spring. A search match inside a
    folded run opens that run.
- Copy, Show in Logcat and Open keep their places and text.
- Motion: filter changes animate items out (shrink + fade) and the rest glide (`animateItem`); switching grouping
  glides cards to their new slots, headers fade in; cards and folds expand with height; the chevron turns (200 ms).

## 5. Other sections

- **D1 Sidebar badges.** Crashes: count in error container colors (as today, colors change). Memory: the number of
  apps closed for memory, neutral (`surfaceContainerHighest`), once Memory has parsed. Heat: an 8 dp amber dot
  when the thermal status is not "none", once Heat has parsed. The window starts parsing Memory and Heat after the
  report opens. While a search runs, search counts replace all badges, as today.
- **D2 Memory RAM bar.** Above "Largest processes": a stacked bar Used / Cached / Free with a legend
  ("Used 1.5 GB"). From meminfo: `Used RAM: X (…)`, `Free RAM: Y (A cached pss + B cached kernel + C free)`.
  Cached = A + B, Free = C. No bar when any part is missing. Segments grow from 0 on first show (layout spring).
- **D3 Heat bars.** Each sensor row gets a bar from 0 °C to its throttling point at 85% of the track, with a tick
  at the throttling point. The bar is green under (throttle − 5 °C), amber from there to the throttle point, red
  past it. Sensors without a throttle point: bar against 60 °C, no tick, green/amber at 45 °C. Bars grow on first
  show.
- **D4 Properties grouped by prefix.** Rows group by their first two dot segments (`ro.build`, `persist.sys`);
  a group with fewer than 3 properties joins "Other". Group header: chevron, `prefix.*`, count. Groups start
  collapsed except `ro.build` and `ro.product`; while a search is active every group with a match opens. Inside a
  group the prefix is dimmed. Hovering a row shows a copy button for the value. Groups open and close with height
  on the layout spring.
- **D5 Apps filter chips.** All, You installed, System, Debuggable with counts; Debuggable hidden when 0. Unknown
  `system` counts in neither You installed nor System. Each row gets a 28 dp letter tile (first letter of the last
  package segment). Filtering animates rows out and in (`animateItem`).
- **D6 Battery summary tiles.** Four tiles above the chart, 2 × 2 under 520 dp, 4 across otherwise:
  On battery (taken time − `unpluggedAtMillis`), Average drain (level drop on battery ÷ hours on battery, "4.1 %/h";
  hidden under 15 minutes on battery), Hottest (max `temp=` in the history, tenths of °C), Screen on (sum of
  `+screen` … `-screen` stretches since unplugged). A tile with no value shows "—".
- **D7 Network timeline.** Recent events become a timeline: time, a 10 dp dot on a 2 dp line, text. Dot color:
  green when the event text contains CONNECTED, VALIDATED or AVAILABLE (and not DISCONNECTED); red when it contains
  DISCONNECTED, LOST, LOSING or UNVALIDATED; otherwise the info blue (`#2F6F9F` / `#9CCBFF`).
- **D8 Kernel log.** Lines with priority 0 to 3 get the error color as text color, priority 4 the warn color
  (replacing today's row tints). The kernel log gets a Wrap button in its title row that uses the shared
  `logcatWrap` setting; without wrap, lines stay on one line and the list scrolls sideways.

## 6. Tests

- Pure functions get unit tests: patch age, trace blocks and frame folding, error mark buckets, RAM parse,
  battery summary, network event kind, property grouping, kernel priority colors.
- Scene tests at 360, 520, 700, 1000 dp for Overview, Crashes, report Logcat status bar, and each changed section,
  with `LocalReduceMotion` passed explicitly. `NarrowWidthsTest` keeps passing.
- Wide screenshot renders change only where this spec changes them.
