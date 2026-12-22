# Live layout: spike results (PR1, Task 2)

Run on 2026-12-22 on the emulator (`emulator-5554`, Android 12, API 31, debug-signed companion).

## 1. Turning the service on over adb

`settings put secure enabled_accessibility_services <list>:com.programmersbox.scrcpyviewer.capture/.layout.LayoutService`
then `settings put secure accessibility_enabled 1` bound the service within 2 s (`dumpsys accessibility` lists it
under Bound services). No dialog appeared on screen. The service stayed enabled across `adb install -r` of a new
companion build.

Not covered: Android 13+ "restricted settings" for sideloaded apps (the emulator is API 31). The design's Blocked path
covers a phone that refuses.

## 2. Read times

| Screen | Live (20 reads) | `uiautomator dump` |
|---|---|---|
| An app with a running animation (falling snow) | median 17 ms, min 5, max 474 (the first) | failed every time after 11 s: `ERROR: could not get idle state.` |
| Settings, still | median 4–5 ms | about 1 s |

## 3. Which windows, and which nodes

`uiautomator dump` (the framework's `DumpCommand`) writes only the active window, and:

- clips bounds to `Display.getSize` (1080×2072 here: the navigation bar is left out), writing `[0,0][0,0]` for a node
  with nothing inside;
- skips children that aren't visible to the user (a list's off-screen rows) but keeps counting, so `index` has gaps.

The service now does the same (`rootInActiveWindow`, `isVisibleToUser`, `Display.getSize`). Compared side by side:

| Screen | uiautomator nodes | live nodes | Windows |
|---|---|---|---|
| Home (launcher) | 25 | 25 | same |
| Settings | 65 | 60 | same |
| Apps list, scrolled | 78 | 73 | same |
| Settings search, keyboard open | 27 | 25 | same; neither includes the keyboard window |

The few nodes only uiautomator writes sit at the screen's edges: the status and navigation bar background views and
a row under the navigation bar, which the service is told aren't visible to the user. Accepted as the small
difference the design allows.

## 4. Turning off over adb

Removing our entry from `enabled_accessibility_services` unbound the service within 2 s and closed its socket.

## 5. uiautomator while the service is on

`uiautomator dump` kept working (every comparison above ran with the service on).
