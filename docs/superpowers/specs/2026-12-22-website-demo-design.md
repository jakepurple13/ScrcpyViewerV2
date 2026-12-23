# Website demo: a clickable copy of Scrcpy Vwr

Status: draft, waiting for the user's approval.

## Intent

People visiting the website should be able to see what Scrcpy Vwr is like without a phone and without installing it.
The site today has only a small animated hero that can't be clicked.

The audience is the site's audience: people who want their phone on their computer, people who record it, developers
and testers. The first minute must make sense to someone who has never heard of adb.

## Decided by the user

- Depth: every main screen and every mirror side sheet tab opens and looks real. The main path works: mirroring, a
  phone that can be tapped, quick actions, Network, Logcat and theme switching. Extra windows are left out at first.
- It is its own page, reached from a **View demo** button on the main page.
- It is a hand-built HTML copy (approach A below).
- The user sees everything before anything merges to `main`.

## Goals

- A visitor can go from **View demo** to tapping on a mirrored phone in two clicks.
- Someone who knows the app recognizes every screen: same labels, icons, colors, layout and motion.
- Things connect. Tapping in the phone adds log lines and network requests, as it does in the real app.
- It works in a desktop browser and on a phone's browser, in light and dark.

## Non-goals

- The extra windows: bug report, trace, repro, markup editor, GIF export, skin editor, logcat, database and network
  pop-outs, onboarding, the tray menu and widgets.
- Real devices, WebUSB, or any network call for demo data.
- Keeping the demo in step with the app automatically. UI changes in the app are copied by hand.

## Anti-goals

The demo has failed, even if it works, if:

- a click does nothing and gives no reason;
- it looks like the app but shows features the app doesn't have;
- a visitor could think it is connected to a real phone;
- state changes snap instead of moving. Motion matters to the user in every UI.

## Constraints

- One self-contained file, `site/demo.html`: plain HTML, CSS and JavaScript, no framework and no build step beyond
  `site/build.sh`. Icons are inline SVG. Fonts are the same Google Fonts link the main page uses, with a fallback.
- `site/build.sh` copies `demo.html` to the output and fills the same placeholders. Its check for unfilled
  placeholders covers both pages.
- All data is invented. App names and packages are fictional (`com.example.*`), addresses use documentation or private
  ranges, and hosts are under `example.com`.
- Nothing is stored or sent, and a reload starts fresh. The page follows the visitor's system theme at first, as the
  main page does.
- `prefers-reduced-motion` turns movement into short fades.

## Approaches considered

- **A. Hand-built HTML copy. Picked.** Small, animated, works on phones, and the data is under our control. It is a
  copy, so app UI changes must be repeated by hand.
- **B. Real screenshots with clickable areas.** Pixel-accurate and re-renderable, but it feels like a slideshow: no
  typing, live logs or motion.
- **C. The real app compiled for the browser.** The actual UI, but every module targets only the desktop JVM and the
  screens share modules with adb, FFmpeg and window code. Too much refactoring for a demo, and a bigger download.

The user picked A so people can feel what the app is like, including its motion.

## What the visitor sees

### Main page

A **View demo** button sits in the hero beside **Download**. **How it works** stays, as a text link if the row gets
crowded. It opens `demo.html` in the same tab.

### Demo page

A slim bar on top holds the app icon and name, a "Demo with made-up data" label, a light/dark button, **Download**
(to `index.html#download`) and a link back to the site. Below it is a desktop backdrop with the app on it.

```
+--------------------------------------------------------------------+
| (icon) Scrcpy Vwr   Demo with made-up data      theme  Download  X |
+--------------------------------------------------------------------+
|  +- Scrcpy Vwr ----------------------+   +- Pixel 9 Pro ---------+ |
|  | Devices | Pixel 9 Pro    USB      |   | +---------+ | Actions | |
|  | Presets | Galaxy A15     Wi-Fi    |   | |  9:41   | | Apps    | |
|  | Actions | Emulators               |   | | [] [] []| | Files   | |
|  | Many    |                         |   | | [] [] []| | Network | |
|  | ...     |        ( > Mirror )     |   | +---------+ | ...     | |
|  +-----------------------------------+   +-----------------------+ |
+--------------------------------------------------------------------+
```

- **Wide browsers:** the main window and mirror windows float on the backdrop. They can be dragged by the title bar,
  come to the front when clicked, and mirror windows close. The main window can't be closed.
- **Narrow browsers (under 900 px):** one window fills the page at a time, and a switcher at the bottom moves between
  the main window and open mirrors. Inside, the app's own narrow layouts apply: list first, then the detail slides
  over it, as `AdaptiveListDetail` does.
- **First visit:** a small hint points at **Mirror** until it is pressed. There is no tour.

### Main window

Rail order and icons as in the app: Devices, Presets, Actions, Many, Agents, Reports, Traces, Repros, Settings. The
selection pill slides between them and screens change with the app's vertical shared-axis motion.

| Screen | Shown | Works |
|---|---|---|
| Devices | Two connected phones, one unauthorized phone, emulators; simple pane, Advanced options, Info tab | Select, switch Simple view / Advanced options / Info, tick and search options with the generated command updating, pick a preset, start an emulator through its boot stages, **Mirror** |
| Presets | List and detail with three presets | Select, set as default, duplicate, delete with Undo |
| Actions | List of custom actions and the editor | Select, edit fields, test run with canned output |
| Many | Phone picker, Shell / Install / Push / Quick action | Pick phones, run one of a few shell commands, results arrive phone by phone and group |
| Agents | One agent controlling a phone, its last actions | End session, Take back |
| Reports | Recent reports | List only; opening one shows the notice below |
| Traces | Recorded traces and a detail pane | Select, search |
| Repros | Saved repros with picture rows and a detail pane | Select, search |
| Settings | Every section in the sidebar | Appearance fully works (below); other switches flip, which counts as working; other controls with no behavior show the notice |

Settings › Appearance changes the whole demo at once: System/Light/Dark, the palettes, Pure black, Neon, and the
Material, Glass, Soft and Retro 95 styles. The Custom style (skin files) shows the notice.

### Mirror window

- Title bar, device screen, navigation buttons and side toolbar as in the app. It grows out of the **Mirror** button.
- The fake phone has a lock-free home screen and four small apps: a notes app, a shop, a photo gallery and Settings.
  Back, Home, Recents, Volume, Rotate and Power work. Typing works in the notes app.
- **Screenshot** flashes and shows the floating thumbnail. **Record** shows the running time, then a saved message.
  Neither writes a file.
- The bolt button opens the side sheet. The window grows to make room, so the phone keeps its size.
- One mirror window per phone, up to three.

| Sheet tab | Works |
|---|---|
| Actions | Dark mode changes the fake phone; Wi-Fi, airplane mode, show taps and auto-rotate change its status bar or behavior; custom actions show a toast |
| Apps | Search, filter, Launch (opens it on the phone), Force stop |
| Files | Browse folders, sort, rename, new folder, delete; **Pull** runs a transfer in the tray |
| Data | Pick the notes app, browse its tables, filter; notes typed on the phone appear after **Pull again** |
| Network | **Start watching** the shop: requests arrive as the phone is used; filter chips, search, the detail tabs; **Conditions** adds delay to new requests |
| Logcat | Live lines, faster when the phone is used; pause, clear, and the `level:`, `tag:` and `package:` filters plus plain text |
| Send | Link, Notification, Broadcast, Activity; sending a notification shows it on the phone |
| Macros | Two saved macros that play on the phone; recording taps and saving them |
| Shell | A few commands with canned output (`getprop`, `ls`, `pm list packages`, `dumpsys battery`); others say the demo doesn't know them |
| Inspect | Layout tree linked to outlines on the phone, a prepared accessibility check, a moving performance graph |

### What isn't in the demo

Any control that is left out shows one shared snackbar: "Not in the demo. Download the app to try it.", with a
**Download** button. It is worded the same everywhere, so nothing is a dead click.

## How it hangs together

- **One phone model per device** holds its open app, dark mode, radios, notes and files. The phone screen, the sheet
  tabs and the logs all read from it. This is what makes the parts agree.
- **One event stream per phone.** A tap or an app launch emits an event. Logcat, Network, Macros and Inspect listen.
- **Theme** is CSS custom properties: the app's color roles plus shape, border and shadow tokens for each style. Teal
  uses the app's exact colors. Other palettes are generated from the same seeds as `ThemeValues.kt`.
- Timers stop when the tab is hidden, and lists are capped, so the page can stay open without slowing down.

## Accuracy

Labels, icons and layout come from the Compose sources. The result is compared by eye with the app's own renders
(`./gradlew :composeApp:jvmTest -Pscreenshots`, and the same flag in the mirror, network and runmany modules).

## Checks before review

- Every rail screen and sheet tab opened at 360, 520, 700, 1000 and 1440 px wide, in light and dark, with no console
  errors, no sideways page scroll and no cut-off text.
- Every control is clicked: each one either works or shows the notice.
- Keyboard: every control can be reached and has a visible focus ring. Icon buttons have names.
- With reduced motion on, nothing travels.
- `site/build.sh` builds both pages.

## Review and merge

1. Build on this branch.
2. Publish a private preview page of the demo and give the user the link, plus the command to open the built site
   locally, where the **View demo** button can be tried.
3. The user checks it. Changes go round again here.
4. Only after the user says it is good: open the pull request to `main` and merge it. Merging deploys the site.

## Left to the builder

- The invented data, the look of the fake phone's apps, and exact timings.
- How the code inside `demo.html` is organized.
- Dropping a detail inside a screen when it adds little. It then shows the notice, and the review message lists it.
