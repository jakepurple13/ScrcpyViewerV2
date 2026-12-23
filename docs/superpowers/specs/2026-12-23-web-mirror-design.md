# Scrcpy Vwr in the browser: design

Status: approved by Jacob on 2026-12-23.
Mockup (interactive, private to Jacob): https://claude.ai/artifact/FTA6bD48trWX7HwPmFQm73, layout "Combined".
Spike: `spike/web` (Compose, thrown away after this is built; its `bridge.mjs` is the starting point for adb and video).

Lines marked **(call)** are choices made while writing, not things Jacob asked for.

## Why

A quick, good-looking way to use an Android phone from a browser tab. It is not a smaller copy of the app: people
should download the app for anything more. It serves three groups:

- people who need something done right now, perhaps at a borrowed computer;
- people trying it before they install the app;
- people who don't know what Scrcpy Vwr is and want an idea of it.

## Goals

- From opening the page to controlling a phone in a few clicks, with nothing installed.
- Something to try without a phone.
- Looks as good as the app, with every state change animated.
- Leads to the app without nagging.

**Not in this version:** typing with an input method (Chinese, Japanese, Korean; pasting works), phone sound, recording, logs, files, several phones, Wi-Fi, quick actions, macros, and shared
mode (using the page beside the desktop app).

**It would be a failure if** it had pop-ups, time limits or fake locks, if it felt slow to open, or if people took it
for the whole product.

## Where it lives

- A new page, `site/try.html`, on the GitHub Pages site **(call: the name)**.
- It sits beside the clickable demo. `site/index.html` gets a "Try it in your browser" button next to "View demo".
- The two pages link to each other: the sample phone here offers the full demo, and the demo offers this page.

## Approaches considered

1. **Plain HTML and JavaScript (picked).** Opens fast (about 0.5 MB, an estimate), the mockup is most of the look, and the
   spike's adb and video code is already JavaScript. Input messages are written again, about 100 lines.
2. **Compose for web, its own build.** 3.9 MB compressed before the page shows anything (measured), and with this few
   features it shares about one file with the app.
3. **Compose for web in the main build.** Shares the most, and is right if the web version should grow towards the app.
   Costs a web target in the app's modules and CI.

Jacob picked 1 on 2026-12-23: the page should open at once and has few features.

## Screens

### Start

- Heading "Your phone, in this tab.", one plain sentence on what it does, and a tilted phone picture.
- **Connect phone** (main button) and **Try a sample phone**.
- "Needs USB debugging. How to turn it on" opens a short sheet of steps.
- In a browser without WebUSB or WebCodecs (Safari, Firefox, phones), the sample phone becomes the main button, and a
  line says to use Chrome or Edge on a computer, or to get the app.

### Connecting

- The browser shows its own phone list. Cancelling it returns to Start with no error.
- Then: "Tap Allow on the phone", then "Starting the mirror". Each step can be cancelled.
- Errors are in plain words with the next step, and a way to try again:
  - another program holds the phone: quit Scrcpy Vwr and Android Studio, and run `adb kill-server`;
  - the person refused, or never answered, the phone's prompt;
  - Windows has no usable USB driver for this phone: say so, and offer the app **(call)**;
  - the cable came out, or the server didn't start.

### Mirroring

- **Tools shown (default from 760 px):** phone on the left; on the right a grid of Back, Home, Recents, Screenshot,
  Rotate and Install, and a card below it.
- **Just the phone:** a button at the top moves the phone to the middle and turns the tools into a floating bar.
  "Show tools" goes back. The choice is remembered in that browser **(call)**.
- **Under 760 px:** always the floating bar; under 480 px it shows icons only.
- The phone's name is at the top left, with a Disconnect button beside it **(call: the mockup lacks one)**.
- The video keeps its shape, turns with the phone, and is never cropped.

### The card

It opens with how to use the phone ("Click and drag on the phone, or type on your keyboard. Right click is Back."),
then changes with what the person does, and goes back after about 7 seconds. It always holds "Get the app". Where there
is no card, the same words are a short message above the bar.

| After | It says |
|---|---|
| Screenshot | Screenshot saved. Need a video? The free app records. |
| Install | *name* is installed. The app can also clear its data and read its log. |
| Starting the sample phone | This is a sample phone. Click around; connect your own when you're ready. |

### Get the app

"Get the app" is always at the top right. It opens a sheet with what the app adds and a download button for this
computer's system, using the links `site/build.sh` already fills in.

### Sample phone

A drawn phone with a home screen and about eight simple apps that open and close. Every tool works on it: Screenshot
saves a picture of the drawn screen, and Install shows a made-up app **(call)**. It stays simple and links to the full demo.

## Features on a real phone

| Feature | How |
|---|---|
| Click, drag, scroll | scrcpy touch and scroll messages, one pointer; a wheel notch is 100 px |
| Right click | Back |
| Typing | Basic Latin text as text; accented letters, emoji and other scripts go through the phone's clipboard as a paste **(call)**; Enter, arrows, Backspace and the like as keys; Ctrl or Cmd + letter as Ctrl shortcuts |
| Paste (Ctrl or Cmd + V) | The computer's text goes to the phone's clipboard and is pasted |
| Copy from the phone | Text copied on the phone shows a "Copied on the phone" message with a **Copy here** button. Nothing reaches the computer's clipboard until it is pressed. |
| Screenshot | The current video frame, saved as a PNG download |
| Rotate | scrcpy's rotate message |
| Install | Pick an `.apk` or drop it on the page; copied with progress, then `pm install`; the phone's own error is shown if it fails |
| Look | Teal Material colors of the site, light or dark from the system |

## How it is built

- **adb:** Tango (`@yume-chan/adb` and friends, MIT) over WebUSB. The browser's adb key lives only
  as long as the tab, so the phone asks on every visit and a borrowed computer keeps no access.
- **Video:** scrcpy H.264, decoded with WebCodecs, drawn on a canvas. No audio is requested.
- **Server file:** `scrcpy-server` is hosted with the page (GitHub's release files can't be read by another site's page).
  `site/build.sh` downloads the version from `gradle.properties` and checks the checksum that `composeApp` pins. It is
  fetched only when someone connects a phone.
- **Files:** the page is HTML and CSS plus small JavaScript modules: connection, video, input, sample phone, screen
  state. They are bundled when the site is built; the bundle is not committed. `pages.yml` installs the pinned packages first.
- **Loading:** Start and the sample phone need only the page itself. The adb code loads after the page is shown.
- **Closing:** Disconnect or closing the tab ends the server on the phone and frees USB for other programs.
- **Privacy:** the phone's screen and data never leave the computer, and the page says so. No tracking is added.
- **Licenses:** Tango (MIT) and scrcpy (Apache 2.0) are credited on the page.

## Quality

- Works from 360 px to full screen, with no sideways scroll. Checked at 360, 520, 700, 760 and 1200.
- Every state change moves; under reduced motion it fades or snaps.
- Keyboard and screen reader use: real buttons, visible focus, messages announced. While the phone has the keyboard,
  Tab goes to the phone; the page shows how to leave it (Ctrl + Shift + X, to be tried on macOS and Windows) **(call)**.
- Input messages are unit tested against bytes produced by the app's `ControlMessage.kt`.
- A script like `site/test/demo.cjs` drives the page with the sample phone, and with an emulator through the spike's
  WebSocket bridge. The bridge is a test tool: the public page has no way to turn it on.
- Merging to `main` puts the page live, so the work stays on its own branch until Jacob has checked it by hand with a
  real phone on macOS and Windows.

## Proven so far

The spike mirrored and controlled an emulator (checked by script), and Jacob confirmed on 2026-12-23 that it works with
a real phone over WebUSB on his Mac. WebUSB on Windows is not yet tried.

## Left to the builder

File layout inside `site/`, the bundler, exact timings and easings (start from the mockup), the sample apps' content, and
wording within the tone of the mockup.
