# Web Mirror Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add `try.html` to the website: mirror and control an Android phone from Chrome or Edge, or try a drawn sample phone, with nothing installed.

**Architecture:** Plain ES modules in `site/try/src`, bundled by esbuild when `site/build.sh` runs. The page talks to a `Phone` object and doesn't know which kind it has: `SamplePhone` (drawn) or `UsbPhone` (Tango over WebUSB, scrcpy, WebCodecs), whose code loads only on Connect.

**Tech Stack:** HTML, CSS, JavaScript, esbuild 0.28.2, `@yume-chan/adb` 2.6.4, `@yume-chan/adb-daemon-webusb` 2.3.2, `@yume-chan/stream-extra` 2.6.1, `node --test`, Playwright with installed Chrome.

**Spec:** `docs/superpowers/specs/2026-12-23-web-mirror-design.md`. Look and motion: `docs/superpowers/specs/2026-12-23-web-mirror-mockup.html`, layout "Combined". Working adb and video code to port: `spike/web/src/wasmJsMain/resources/bridge.mjs` (uncommitted, in this worktree).

## Global Constraints

- Branch `feat/web-mirror`. Merging to `main` puts the page live: open the PR, but Jacob merges after a hand check with a real phone on macOS and Windows.
- No pop-ups, time limits, fake locks or tracking. The phone's data never leaves the computer.
- Pin exact package versions (above) and commit `package-lock.json`. Never commit bundles or `scrcpy-server`.
- Works from 360 px to full screen with no sideways scroll. Floating bar under 760 px; icons only under 480 px.
- Every state change animates; under `prefers-reduced-motion` it fades or snaps.
- Colors: the `:root` tokens of `site/index.html` (teal `#006A6A` light, `#4CDADA` dark), light or dark from the system.
- Copy is plain and in sentence case. The app is "Scrcpy Vwr".
- Never test on attached phones. Use an emulator: `emulator -avd heads_up_api34 -no-window -no-audio -no-snapshot-save -port 5580` (adbd is then on port 5581).

## Review Focus

1. The cable comes out while mirroring: Start returns with "The phone was disconnected", and Connect works again. (Task 6)
2. Connect pressed twice, or Cancel pressed during any step: never two sessions, and USB is released. (Task 6)
3. A drag released outside the phone, or the tab losing focus mid-drag: the phone gets the finger-up. (Task 3)
4. The phone turns while the pointer is down: later positions use the new frame size. (Task 3)
5. A file that isn't an APK, or one dropped outside the phone or on Start: the browser never opens it, and the page says what it accepts. (Task 5)

## Files

| File | Responsibility |
|---|---|
| `site/try/package.json`, `package-lock.json`, `build.mjs` | Pinned packages; bundles into a given folder |
| `site/try/try.html`, `try.css` | Markup and look |
| `site/try/src/main.js` | Entry: wires the page, picks the phone |
| `site/try/src/view.js` | Layout state, panel and bar, card, messages, sheets |
| `site/try/src/input.js` | Pointer, keyboard and paste to control bytes |
| `site/try/src/control.js`, `device-messages.js`, `byte-reader.js` | scrcpy bytes, no DOM |
| `site/try/src/sample-phone.js` | The drawn phone |
| `site/try/src/usb-phone.js`, `link.js`, `video.js` | Real phone: session, USB link and errors, decoding |
| `site/try/test/*.test.mjs` | Unit tests (`node --test`) |
| `site/test/try.cjs`, `site/test/ws-adb.mjs` | Page checks by hand, in the style of `demo.cjs`; emulator bridge |

**The `Phone` interface** (both phones; every task uses these names):

```js
// phone.name: string        phone.element: HTMLElement shown on the stage
// phone.size(): {w, h}      the current frame
// phone.send(bytes: Uint8Array): void
// phone.screenshot(): Promise<Blob>            image/png
// phone.install(file: File, onProgress: (fraction: number) => void): Promise<void>   rejects with Error(reason)
// phone.close(): void       safe to call twice
// phone.on: {size(), ended(message: string), copied(text: string)}   set by the page
```

---

### Task 1: Build pipeline and an empty page

**Files:** Create `site/try/{package.json,package-lock.json,build.mjs,try.html,try.css,src/main.js}`. Modify `site/build.sh`, `.github/workflows/pages.yml`, `.gitignore`.

**Interfaces — Produces:** `node build.mjs <outDir> [--test]`, writing `<outDir>/try.js`, split chunks and `try.css`. Build constants: `SERVER_VERSION` (string) and `TEST_BUILD` (boolean; true only with `--test`). `_site/try.html`, `_site/try/scrcpy-server`.

- [ ] **Step 1:** `package.json` (private, `"type": "module"`, scripts `build` and `test: node --test test/`), pinned packages, `npm install`. Ignore `site/try/node_modules/`.
- [ ] **Step 2:** `build.mjs`: esbuild, entry `src/main.js` named `try`, `format: esm`, `splitting: true`, minified, `define` for the constants. `SERVER_VERSION` comes from the environment and the build fails without it.
- [ ] **Step 3:** `site/build.sh`: read `scrcpyServerVersion` from this checkout's `gradle.properties` and `scrcpyServerSha256` from `composeApp/build.gradle.kts` (not from the release tag: the page's code and server must match). Download the server to `$out/try/scrcpy-server`, and exit 1 on a checksum mismatch. Run `npm ci` and the build. Add `try/try.html` to the placeholder loop, written to `$out/try.html`.
- [ ] **Step 4:** `pages.yml`: `actions/setup-node@v4` with Node 24, `npm test` in `site/try` before the build, and `gradle.properties` and `composeApp/build.gradle.kts` in both `paths` lists.
- [ ] **Step 5:** Verify: `bash site/build.sh`, then `shasum -a 256 _site/try/scrcpy-server` prints `24c077cb675b72adfa759e9d46a561585201a999fba172e196de85c71aae7e56`. With one character of the pinned sum changed, the build exits 1; change it back.
- [ ] **Step 6:** Commit `Web mirror: build the page with the site`.

### Task 2: scrcpy bytes

**Files:** Create `src/{control,device-messages,byte-reader}.js`, `test/{control,device-messages,byte-reader}.test.mjs`, `test/control-bytes.json`, `core/device/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/scrcpy/WebMirrorBytesTest.kt`. Modify `core/device/build.gradle.kts`.

**Interfaces — Produces:**

```js
// control.js, each returns Uint8Array
keycode(action, code, repeat = 0, meta = 0); text(string); touch(action, {x, y, w, h})
scroll({x, y, w, h}, horizontal, vertical); backOrScreenOn(action); setClipboard(string, paste); rotate()
export const DOWN = 0, UP = 1, MOVE = 2, KEY = {HOME: 3, BACK: 4, APP_SWITCH: 187, /* … */}
// device-messages.js
class DeviceMessageParser { push(chunk) }   // returns [{type: "clipboard", text}], other types skipped
// byte-reader.js
class ByteReader { constructor(stream); read(length) }   // Promise<Uint8Array | null>, null when the stream ends first
```

Touch uses pointer id -1, pressure 1 (0 on UP), action button 1 (0 on MOVE), buttons 1 (0 on UP). `scroll` divides by 16 and clamps, as `ControlMessage.InjectScroll` does.

- [ ] **Step 1:** `WebMirrorBytesTest`: one test builds the same messages with the app's `ControlMessage` and asserts their hex equals each entry of `site/try/test/control-bytes.json` (`{"name": "hex"}`). Entries: key down with shift, text `Hi é`, touch down, move and up at 540,1200 of 1080x2400, scroll 0,-1, Back down, clipboard with paste, rotate. Declare the JSON as an input of `:core:device`'s `jvmTest`, so Gradle's cache can't hide a change. Generate the JSON from the failing test's output.
- [ ] **Step 2:** Run `./gradlew :core:device:jvmTest --tests '*WebMirrorBytesTest'`. Expected: PASS.
- [ ] **Step 3:** `control.test.mjs` checks every entry against `control.js`. `device-messages.test.mjs`: a clipboard message split at every byte gives one result; an ack (type 1, 8 bytes) and a UHID output (type 2) before it are skipped. `byte-reader.test.mjs`: a read across three chunks; two reads from one chunk; null at an early end.
- [ ] **Step 4:** `npm test` fails; write the modules; `npm test` passes.
- [ ] **Step 5:** Commit `Web mirror: scrcpy messages, checked against the app's`.

### Task 3: Input

**Files:** Create `src/input.js`, `test/input.test.mjs`.

**Interfaces — Consumes:** `control.js`. **Produces:**

```js
export class PointerInput { constructor(frame /* () => {w, h} */); handle({type, x, y, viewW, viewH, button, deltaX, deltaY}); release() }
export function keyMessages(event);   // {bytes: Uint8Array[], handled: boolean}
export function typedMessages(string);   // Uint8Array[]
export function attachInput(stage, textarea, phone, {onLeave});   // returns detach()
```

Keyboard focus goes to a visually hidden `textarea` over the stage. Special keys and shortcuts are taken on `keydown`; text is read from `input` and `compositionend`, then the field is cleared, so dead keys give one finished letter. `paste` sends `setClipboard(text, true)`.

- [ ] **Step 1:** Tests, with exact bytes from `control.js`:
  - a click at the middle of a 270x600 view of a 1080x2400 frame is a touch at 540,1200; a point past the edge clamps to 1079,2399
  - right button gives Back down and up, and no touch
  - `release()` during a drag gives UP at the last position, once; with nothing pressed it gives nothing
  - the frame changing from 1080x2400 to 2400x1080 mid-drag: the next move carries the new size
  - wheel deltaY 100 is vertical -1
  - Enter 66, Backspace 67, Tab 61, Escape 111, arrows 19 to 22, both down and up; Cmd+C and Ctrl+C both give key 31 with Ctrl meta `0x3000`
  - Ctrl or Cmd with R, T, W, N, L or Q is not handled, so the browser keeps its own shortcuts; V is not handled, so `paste` fires
  - Ctrl+Shift+X calls `onLeave` and sends nothing
  - `typedMessages("Hi")` is one text message; `typedMessages("é")` and `("👍")` are a clipboard paste
- [ ] **Step 2:** `npm test` fails; implement; passes. `attachInput` captures the pointer on press, calls `release()` on `pointercancel`, `lostpointercapture` and window `blur`, and blocks the context menu on the stage only.
- [ ] **Step 3:** Commit `Web mirror: mouse, keyboard and paste`.

### Task 4: Page, layouts and the sample phone

**Files:** Create `src/{view,sample-phone}.js`, `site/test/try.cjs`. Modify `try.html`, `try.css`, `src/main.js`.

**Interfaces — Consumes:** `Phone`, `attachInput`. **Produces:**

```js
export function createView();   // {start(), connecting(text, onCancel), mirroring(phone), say(title, detail), error(text), sheet(node), closeSheet()}
export class SamplePhone {}     // implements Phone; name "Sample phone", 1080x2340
```

With `TEST_BUILD`, the page sets `window.tryPage = {view, connectWith(phone)}`. `try.cjs` copies the runner of `site/test/demo.cjs`, serves a `--test` build over `http://localhost`, and runs `[name filter]` the same way.

- [ ] **Step 1:** Write the checks in `try.cjs`:
  - Start shows "Your phone, in this tab.", then "Connect phone" as the main button and "Try a sample phone"
  - without `navigator.usb` or `VideoDecoder`, "Try a sample phone" is the main button and the page names Chrome and Edge
  - the sample opens with the tools panel at 1200 px; "Just the phone" moves it to the middle and shows the bar; "Show tools" returns; the choice survives a reload
  - at 360, 520 and 700 the bar shows, the panel button doesn't, `scrollWidth` equals the viewport, and the phone and bar are inside the window; at 760 and 1200 the panel shows
  - on the sample: clicking an app opens it, Back, Home and right click close it, Recents lists it, Rotate turns the phone and clicks still land
  - the layout switch passes through a position strictly between start and end; with reduced motion it doesn't
  - only the page, its CSS and the main script load before Connect (no USB chunk, no `scrcpy-server`)
- [ ] **Step 2:** Run them; they fail. Build it from the mockup. The sample phone draws on a canvas and reads the same control bytes as a real phone (`touch`, `keycode`, `backOrScreenOn`, `rotate`, `text`), so input is tested end to end. Its eight apps: Photos, Maps, Chat, Music, Mail, Clock, Files, Settings; Chat takes typed text.
- [ ] **Step 3:** `node site/test/try.cjs` prints `all passed`. Look at screenshots at 360, 760 and 1200, light and dark.
- [ ] **Step 4:** Commit `Web mirror: the page and the sample phone`.

### Task 5: Tools, card and the app sheet

**Files:** Modify `src/{main,view,sample-phone}.js`, `try.html`, `try.css`, `site/test/try.cjs`.

**Interfaces — Consumes:** `Phone.screenshot`, `Phone.install`, `view.say`.

- [ ] **Step 1:** Checks:
  - Screenshot downloads `Sample phone <date> <time>.png`, 1080x2340, and says "Screenshot saved" / "Need a video? The free app records."
  - Install with `game.apk` shows progress, then "game.apk is installed" / "The app can also clear its data and read its log."
  - a rejected install shows the reason; the tool works again after
  - `notes.txt`, picked or dropped, says "Only .apk files can be installed" and doesn't install
  - a file dropped on Start or beside the phone doesn't navigate; on Start it says "Connect a phone first"
  - the card returns to "Use it like a touchscreen" after 7 s; with the bar, the same words show as a message, announced through `role="status"`
  - "Get the app" opens a sheet listing what the app adds, with this computer's installer link; Escape closes it and focus returns to the button
- [ ] **Step 2:** Fail, implement, pass. Copy for the sheet and card is in the mockup and the spec's table.
- [ ] **Step 3:** Commit `Web mirror: screenshot, install and the way to the app`.

### Task 6: A real phone

**Files:** Create `src/{link,video,usb-phone}.js`, `test/link.test.mjs`, `site/test/ws-adb.mjs` (from `spike/web/dev/ws-adb.mjs`). Modify `src/main.js`, `src/view.js`, `site/test/try.cjs`, `site/build.sh`.

**Interfaces — Consumes:** Tasks 2 to 5. **Produces:**

```js
// link.js
export class LinkError extends Error { code }   // "cancelled" | "busy" | "driver" | "refused" | "gone" | "server"
export async function openLink(signal);          // {serial, connection}; WebUSB
export function linkMessage(code);               // the words the page shows
// usb-phone.js
export async function connectUsbPhone({onStep, signal});   // Promise<Phone>, rejects with LinkError
```

Port from `bridge.mjs`: `openUsb`, `Mirror.open`/`start`, `readVideo`. Changes:

- The adb key is an in-memory credential store: one RSA key per page load, never written to storage.
- `refused` after 60 s with no answer on the phone.
- `driver`: `SecurityError` from opening the device on Windows; `busy`: `NetworkError` or Tango's `DeviceBusyError`.
- The control socket's incoming bytes go through `DeviceMessageParser` to `on.copied`.
- `install`: copy to `/data/local/tmp/scrcpy-vwr-web-<random>.apk` with progress, `pm install -r`, always delete it, reject with the text of `Failure [...]`.
- `close()` closes the sockets, the server process and the USB link, and is called on `pagehide`.
- With `TEST_BUILD` only, `openLink` uses `?ws=` as the spike does.

- [ ] **Step 1:** `link.test.mjs`: each browser error maps to its code; every code but `cancelled` has a message, and `busy` says to quit Scrcpy Vwr and Android Studio and run `adb kill-server`.
- [ ] **Step 2:** `try.cjs`, with a fake phone through `tryPage.connectWith`:
  - `on.ended("The phone was disconnected")` returns to Start with that text, and Connect works again
  - `on.copied("code 1234")` shows "Copied on the phone" and "Copy here"; the clipboard is unchanged until it is pressed, then holds `code 1234`
  - two quick presses of Connect start one connection; Cancel during each step calls `close()` and shows Start with no error
  - cancelling the browser's phone list shows Start with no error
  - Disconnect returns to Start; Tab goes to the phone, and Ctrl+Shift+X moves focus to the first tool; the page says so
- [ ] **Step 3:** `site/build.sh`: fail if the public bundle contains `new WebSocket`.
- [ ] **Step 4:** Emulator checks in `try.cjs`, run only with `ADBD_PORT=5581`: the video shows at 1080x2400; a click opens a Settings row (`dumpsys window`); text `Hi é` arrives in a contact field; rotation changes the video's shape and clicks still land; an APK from the SDK or this repo installs, and a broken one shows the phone's reason; text copied on the phone offers "Copy here"; after Disconnect no process started by the page is left.
- [ ] **Step 5:** `npm test`, `node site/test/try.cjs` and `ADBD_PORT=5581 node site/test/try.cjs emulator` all pass.
- [ ] **Step 6:** Commit `Web mirror: connect a real phone over USB`.

### Task 7: Links, credits and the pull request

**Files:** Modify `site/index.html`, `site/demo.html`, `try.html`, `README.md`, `site/test/try.cjs`.

- [ ] **Step 1:** `index.html`: "Try it in your browser" after "View demo", as an outline button; check the hero at 360. `demo.html`: a link to `try.html` in its page header. `try.html`: the sample's card links to the full demo.
- [ ] **Step 2:** `try.html` footer: "Your phone's screen stays on this computer.", credits for Tango (MIT) and scrcpy (Apache 2.0) with links to their licenses.
- [ ] **Step 3:** README "Website": what `try.html` is, that `site/build.sh` now needs Node, how to run the checks, and that a scrcpy version bump reaches the page by itself.
- [ ] **Step 4:** A check that the three pages link to each other. Then everything: `npm test`, `try.cjs`, `demo.cjs`, `./gradlew :core:device:jvmTest --tests '*WebMirrorBytesTest'`.
- [ ] **Step 5:** Commit `Website: link the browser version`. Push and open a PR to `main` that lists the hand checks: a real phone on macOS and Windows, a phone needing a driver on Windows, unplugging mid-mirror, and Ctrl+Shift+X on both. Don't merge.
- [ ] **Step 6:** Ask Jacob whether to delete `spike/web`; it was never committed.
