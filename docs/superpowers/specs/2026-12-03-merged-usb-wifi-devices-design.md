# Merged USB + Wi-Fi devices: design

Date: 2026-12-03. Mockup: https://claude.ai/artifact/B9heHyDAuXDp4JBDJDkM4g

## Problem

A phone plugged in by USB and also connected over Wi-Fi shows as two rows on the Devices screen, named the same.
People can't tell which is which, and Mirror on the wrong row gives a laggier mirror over Wi-Fi.

## Decisions (from the user, on the mockup)

1. One row per phone. The row shows which links it has, as style **B1**: a small USB icon badge and a Wi-Fi badge
   that carries the IP address (`[USB icon] [Wi-Fi icon 192.168.1.42]`).
2. Mirror becomes a **split button** while the phone is on both links. The main part mirrors over USB. The arrow
   opens a menu: "USB cable" (the default) and "Wi-Fi" with `ip:port`. Picking Wi-Fi mirrors over Wi-Fi once; it is
   **not remembered**. The next press uses USB again.
3. **USB first everywhere on the Devices screen**: the main Mirror part, double-click on the row and the right-click
   menu's first item all use the first ready link, USB before Wi-Fi.
4. The **right-click menu** on a phone with both links lists both: "Mirror over USB" (marked double-click), then
   "Mirror over Wi-Fi" with `ip:port` under it, then "Disconnect Wi-Fi".
5. **Cable pulled while mirroring over USB:** the mirror closes, as today. The row stays (now Wi-Fi only) and keeps
   its selection, so one Mirror press reopens it over Wi-Fi.
6. The **details pane** shows the IP too: under the name, next to Android and SDK, a USB fact (USB icon + serial)
   and a Wi-Fi fact (Wi-Fi icon + `ip:port`, primary-container colors). Each appears only while its link is there.

## Which connections are one phone

Two adb entries are one phone when one is USB (`!isTcp`), the other is Wi-Fi (`isTcp`), and their `optionsKey()`
values match. This is the check `isOnWifi` already uses, and it means both links already share their saved options.

- A Wi-Fi entry's `optionsKey()` is its `ro.serialno` once `DeviceInfo` has loaded. Until then the two entries show
  as two rows; when the info arrives they merge.
- Emulators never merge.
- When adb lists more than one Wi-Fi entry for the same phone (an `ip:port` and an mDNS `adb-…._adb-tls-connect._tcp`
  serial), the first one in adb's order joins the USB entry. The others keep rows of their own.
- An mDNS Wi-Fi serial has no IP (`wifiHost` returns null). Its badge and fact show the Wi-Fi icon with "Wi-Fi"
  instead of an address.

## The primary link

Each phone row has a **primary** link: USB when it is ready (`DeviceState.Device`), else Wi-Fi when it is ready, else
USB if present, else Wi-Fi. The primary serial is the one the row selects, the one double-click mirrors, and the one
the main Mirror part mirrors. The row's status dot and its hint line come from the primary link.

## Selection

The Devices selection stays a serial (`DeviceSelection`), but now:

- Selecting any serial of a phone selects the phone. The selection resolves to the phone's primary serial.
- When the selected serial disappears (cable pulled), the selection moves to the phone's other link, matched by
  `optionsKey()`, instead of falling back to the first ready device.
- When the cable comes back, the selection resolves to USB again.

## Devices list rows

- One row per phone, keyed by the phone's key (the USB entry's `optionsKey()`, else the Wi-Fi entry's), so pulling
  or plugging the cable never makes a row leave or arrive.
- The chip after the name:
  - USB only: today's "USB" chip, unchanged.
  - Wi-Fi only: today's "Wi-Fi · 192.168.1.42" chip, unchanged.
  - Both: the B1 badges. The USB part narrows to its icon, and the Wi-Fi badge (icon + IP) grows in beside it.
  - "Connecting over Wi-Fi…" while switching, unchanged.
- The device summary ("2 ready") counts phones, not adb entries.

## Details pane (simple view)

- Header connection fact: "Connected · USB + Wi-Fi" on both links, else "Connected · USB" or "Connected · Wi-Fi" as
  today.
- The single serial fact becomes the link facts from decision 6.
- Mirror is the split button on both links, else a plain Mirror button as today. The main part's label stays
  "Mirror". The arrow's menu has a heading "Mirror <name> over", the two items, and a check on USB.
- The Wi-Fi button reads "Disconnect Wi-Fi" (enabled) on both links and disconnects the Wi-Fi entry. Its hint reads
  "Unplug the cable and this device stays connected over Wi-Fi." USB only and Wi-Fi only stay as today.

## Advanced view footer

The footer's Mirror item becomes the same split button on both links. It keeps priority 0 and never folds; its arrow
stays with it. Its menu is placed outside the `PriorityBar`, like the preset menu. The footer's Wi-Fi item reads
"Disconnect Wi-Fi" on both links.

## Motion

- Merge (Wi-Fi info arrives): the Wi-Fi row folds up into the USB row (fade + shrink toward the top on
  `layoutSpring()`, no sideways slide). The badges grow in on `layoutSpring()`.
- Links coming and going: each badge part and each link fact grows or shrinks horizontally on `layoutSpring()`, with a
  short fade. The connection fact's text crossfades.
- Split button: the arrow segment grows out of Mirror on `layoutSpring()` and the main part's corner shape follows.
  The menu uses Material's dropdown motion.
- Reduce motion (`LocalReduceMotion.current`): all of these snap or fade.
- Window drags never animate these; only link changes do.

## Not in this change

- The tray popup and the MCP `list_devices` tool still list each adb entry on its own.
- Mirror windows stay one per serial. Mirroring the same phone over the other link opens a second window, as two
  rows allow today. A mirror window's title already names its serial (`Pixel 8 · 192.168.1.42:5555`), so nothing
  changes there.
- No auto-reconnect over Wi-Fi when the cable is pulled.

## Testing

- Unit: grouping, primary choice, selection following the phone, row entry keys and the merge exit.
- Scene: row chip texts, right-click menu items, double-click target, split button and its menu, Wi-Fi button,
  details facts.
- Narrow: Devices at 360, 520, 700 and 1000 dp with a phone on both links: Mirror shown and inside the window, no
  text under 40 px. Pass `motion` / `LocalReduceMotion` explicitly.
- Screenshots: wide renders with single-link devices match before and after.
