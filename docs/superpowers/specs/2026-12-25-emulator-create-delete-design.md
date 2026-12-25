# Create and delete emulators

Status: approved by the user on 2026-12-25. Mockup: https://claude.ai/artifact/MEPeDPWPZfETFMkmz7FH7b

Unused Android versions and AI agents were added and approved the same day. Mockup:
https://claude.ai/artifact/XZc47LTdCpK3b2brZfmvZt (option B)

"User" marks what the user decided on 2026-12-25. "Call" marks a choice made while writing this, open to correction.

## Why

The Emulators section on the Devices screen starts, stops and wipes emulators, but making or removing one needs
Android Studio. Many people who use Scrcpy Vwr don't have it. User: as much as possible is packaged in the app or
downloadable from it, including the Android SDK and its emulator.

## Goals

- Create a phone, tablet, watch or TV emulator from the Devices screen, on a computer with no Android SDK and no Java.
- Delete an emulator, and optionally the Android version only it used.
- What the app installs is a normal SDK that Android Studio also recognizes.
- Get back the space of Android versions that no emulator uses.
- Let an AI agent list, create, start, stop and delete emulators, within what the user allows.

Not in scope: editing an existing emulator, foldable postures, cars, desktops and XR, preview, beta and canary Android
versions, 16 KB page size images, and SDK updates for their own sake.

It has failed if it damages an SDK or emulator the user already had, or leaves a half-installed package that later
looks installed.

## Approaches

**Getting the parts**

- **Download from Google and write the emulator's files ourselves (picked).** No Java and no extra package. We own the
  file formats.
- **Run Google's `sdkmanager` and `avdmanager`.** Google keeps the formats right, but both need Java and the command-line
  tools package, and their progress is text to parse.
- **Bundle the emulator in the app.** Ruled out: section 3.4 of the Android SDK license forbids redistribution, and it
  would add 350 to 490 MB.

**Where the SDK goes**

- **The standard SDK folder (user).** Android Studio finds it and nothing is downloaded twice. It stays after Scrcpy Vwr
  is removed.
- **Scrcpy Vwr's own folder.** Easy to remove, but Android Studio would download everything again.

**Create's layout:** one dialog (user), over a three-step dialog and a form in the detail pane.

## What was tested

On an Apple silicon Mac, 2026-12-25, in a temporary folder: emulator 37.3.10 and platform-tools 37.0.3, downloaded from
Google as zips, booted a hand-written AVD in 20 seconds without Java.

- The emulator refuses an SDK root with no `platform-tools` folder. The working run also had an empty `platforms` folder.
- That run used an Android 14 image already installed. A second run used an Android 17 (API 37.2) image downloaded from Google:
  2.3 GB, 4.3 GB unpacked, checksum matched, booted in 13 seconds.
- The emulator raised that Android 17 AVD's memory from 2 GB to 4 GB by itself.
- Windows and Linux are **not tested**. Neither is turning on Windows Hypervisor Platform.

## Create

**New** sits in the Emulators header, before the fold chevron. With no emulators, a card also offers "New emulator".
With no SDK, the card says Scrcpy Vwr downloads what it needs from Google, and adds "I already have the Android SDK",
which opens today's folder picker. This replaces the "No Android SDK found" and "Android Emulator isn't installed"
states.

If there is an SDK without an emulator but AVDs exist, their rows still show and can be deleted. Start then opens a small
dialog with the emulator's download size and license, and starts the AVD once it is installed (call).

The dialog opens filled in. Its fields, in order:

1. **Phone, Tablet, Watch or TV.**
2. **Device**, from a list the app ships (name, screen size, resolution, density). Starting set as in the mockup.
3. **Android version:** the newest three plus the selected one, then "Older versions". Each says "On this computer" or its
   download size. The newest is selected (call).
   - One row per Android version, using its newest release: Android 17 (API 37.2), Android 16 (API 36.1), Android 15 (call).
   - An installed image of another release, such as 37.0 or `36-ext19`, gets its own row. Otherwise those are hidden.
   - Watch uses the `android-wear` and `android-wear-signed` images, TV uses `android-tv` (call).
4. **Play Store** (phone and tablet). On: Play image, no root. Off: Google APIs image, root works, which the Data tab can
   use. On by default. A version without the chosen kind of image isn't listed.
5. **Name:** follows the choices ("Pixel 9 Android 17", then "(2)") until the user types. Empty or already used names show
   an error under the field.
6. **More options**, folded: storage 6, 16 or 32 GB (6) and memory 2, 4 or 8 GB (2). From API 37
   the choices are 4 or 8 GB (4), since the emulator raises 2 GB itself (call).

The footer always stays in view. It holds the download size or "Nothing to download", the license checkbox when needed,
Cancel and Create. Create is disabled with a reason when the disk is too full.

**After Create** the dialog closes and the row appears at once. It moves through downloading (size, percent, cancel),
unpacking, creating, then Stopped. A snackbar says it is ready and offers Start. One progress bar covers every download
the emulator needs.

- Leaving the Devices screen doesn't stop a download. Quitting does; the partial file is deleted at the next start (call).
- One download runs at a time. A second new emulator waits as "Waiting"; one needing the same Android version shares its
  download (call).
- A failed download shows why, with Retry, and Delete in the ⋮ menu. Retry starts the file again; there is no resume
  (call).
- A new emulator's row lives in memory until it is created: after a quit, unfinished and failed ones are gone (call).
- Offline, the dialog still lists installed versions and says the rest couldn't be loaded, with Retry.

## Delete

"Delete emulator…" goes last in the ⋮ menu, under Wipe data, with the same rule as `canWipe`: not running, being wiped
or still exiting. While running it reads "Stop it first". Wipe data's icon changes so that only Delete has the bin.

The dialog follows `WipeDialog` (focus on Cancel, Esc and scrim cancel). It says apps, accounts and files are deleted and
that this can't be undone. If no other AVD uses its Android version, a checkbox, off by default, offers to delete that
too, with its size. A line shows the space freed.

- It deletes the AVD's folder and `.ini`, and its saved `EmulatorPrefs`. Links inside are removed, never followed, as
  `deleteTree` does.
- "Used by another" counts every AVD in the AVD home, including Gradle managed devices in
  its `gradle-managed` subfolder. `readAvds` doesn't look there and hides unreadable AVDs, so this needs its own scan. If any AVD can't be read, the
  checkbox isn't offered (call).
- Only a folder under `<sdk>/system-images` with the shape `<api>/<tag>/<abi>` can be deleted as an Android version. An
  AVD's folder outside the AVD home is deleted only when it holds a `config.ini`.
- It takes the same locks as wipe, so an emulator started elsewhere can't be deleted while in use.

## Unused Android versions

A notice under the emulator rows (user), shown only while a version is unused: "Android 14 isn't used by any emulator. It
takes 3.1 GB." or "2 Android versions aren't used by any emulator. They take 6.8 GB.", with **Review**. It folds away with
the section. It has no way to hide it for good (call).

Review opens "Android versions": every installed version that runs on this computer, newest first, with "Play Store" or
"Google APIs", its size, and "Used by <names>" or "Not used". An unused one has a bin, which asks in the row with Keep and
Delete. The footer has the total size, Close, and "Delete 2 unused, 6.8 GB".

- Unused means what the delete dialog's checkbox means: every AVD in the AVD home was read, Gradle managed devices
  included, and none uses it. If one can't be read there is no notice.
- A version that a new emulator is waiting for or downloading is in use. The notice waits until the sizes are measured (call).
- Each delete checks again just before it starts. One that is in use by then is kept, and the snackbar says so.

## AI agents

Agents get these tools, in a new Emulators group on Settings › AI › Phone. Levels are the user's.

| Tool | Switch | Starts as |
|---|---|---|
| `list_emulators`, `list_android_versions` | See emulators | On |
| `start_emulator`, `stop_emulator` | Start and stop emulators | Allow |
| `create_emulator` | Create emulators | Ask |
| `delete_emulator` | Delete emulators | Off |

**The question.** Today's questions show in a phone's mirror window. These show as a dialog in the main window, since a
stopped emulator has none. Esc and a click outside refuse this once; Don't allow refuses for a minute; no answer in 60
seconds refuses.

- **Create** asks for each emulator, and names it and what it downloads, with the size.
- **Start or stop** asks once; Allow holds until the agent disconnects.
- **Delete** asks every time, also on Allow. Its button says Delete.
- With another app in front, or the main window hidden, a system notification asks as well. Clicking it opens the question.
  Delete has no Allow button there, only the dialog can allow it (call).

**Limits.**

- An agent never accepts a Google license. When one is missing, `create_emulator` is refused and says that the user has to
  create an emulator in Scrcpy Vwr once.
- It never installs the SDK, installs or updates the emulator, wipes data, or deletes an Android version.
- It goes through the same checks as the dialogs: name, disk space, a running emulator, files outside the AVD home.
- `create_emulator` answers at once. The agent follows the download with `list_emulators`, then calls `start_emulator`. The
  download carries on if the agent disconnects, and the user can cancel it (call).
- `start_emulator` opens neither the emulator's window nor a mirror window, whatever the row's menu says.
  `start_session` then follows the user's session mode, as for a phone (call).

## Downloads

**Source:** `https://dl.google.com/android/repository/`. `repository2-3.xml` lists `emulator` and `platform-tools`;
`sys-img/<tag>/sys-img2-4.xml` lists images. Only the stable channel (`channel-0`) and the computer's own architecture
are used. That channel also holds betas (`android-38.0-beta2`), so preview, beta and canary names are filtered out too. These lists are read when the dialog opens and kept for the session.

**What is fetched:** the image, plus `emulator` and `platform-tools` when missing. If the image needs a newer emulator than
the installed one (its `min-revision`), the emulator is updated too, and the footer says so. That update waits until no
emulator from that SDK is running (call).

**Installing a package:**

1. Check free space for the zip plus its unpacked size, with a margin.
2. Download over HTTPS to a temporary folder inside the SDK, so the last step is a move on the same disk.
3. Check size and SHA-1, the only checksum Google publishes.
4. Unpack, refusing any path outside the target, and keep executable bits, which Java's zip reader drops.
5. Write `package.xml`, so Android Studio lists the package. Without it Studio treats the package as missing.
6. Move it into place. An existing package is moved aside first and put back if this fails.

Cancel or failure at any step leaves the SDK as it was.

**Folder:** the SDK the app already finds (`findSdk`: the chosen folder, `ANDROID_HOME`, `ANDROID_SDK_ROOT`, the default), else
the platform default (user). `findSdk` accepts any existing folder, so the installer also checks it: it installs only into a
folder that is missing, empty, or already looks like an SDK. For anything else, or if it isn't writable, the error names the folder and
offers to choose another.

**Licenses:** each package names one. On Apple silicon, Android images use `android-sdk-arm-dbt-license` while the emulator
uses `android-sdk-license`, so more than one may be needed. The checkbox links to the text of each license not yet accepted,
as given in Google's list. Accepting writes its hash to `<sdk>/licenses/<id>`, where Android Studio looks, adding to what
is there. The hash is the SHA-1 of the text after Google's whitespace cleanup: drop spaces and tabs that follow
whitespace, turn single line breaks into spaces, collapse spaces, trim. This gave the hashes already on the test Mac for
all four licenses compared from the image and tool lists.

## Computers that can't run it

- **Windows or Linux on ARM:** Google has no stable emulator. New is disabled and says so.
- **Windows with Windows Hypervisor Platform off:** Start fails with "Windows Hypervisor Platform is off." and "Fix…". The
  dialog explains, then Windows asks for permission and needs a restart. The app never restarts the computer.
- **Linux without KVM access:** the row says "This computer can't use KVM." with the command to fix it, which the user runs
  (call).
- `emulator -accel-check` decides both, run before the first start.

## Parts touched

- `:feature:devices`: the package list reader, the installer, the license store, AVD create and delete, the device list, and the
  dialogs and row states. The download logic follows `TraceProcessorTool`; whether to share code is the builder's choice.
- The installer is app-wide, not owned by the screen's view model.
- Creating, starting and deleting move from the screen's view model to an app-wide class that the agent tools share.
- `:feature:agent` for the tools and the question, `:core:common` for the switches, and the AI skill.
- `androidVersion()` stops at API 36 and must know 37. API levels can now be "37.2", which `Avd.api` (an `Int`) loses.
- README, licenses text if needed, and `site/demo.html`.

## Look and motion

Follow the repo's rules in `CLAUDE.md`. At 360 dp the dialog scrolls between its title and footer. New rows grow in, deleted rows
shrink away, the count ticks, the version list and footer change with a fade and a height spring. With reduce motion,
changes snap or fade.

## Testing

- Package lists, license hashes, `package.xml`, `config.ini`, names and delete rules: unit tests on saved copies of Google's
  files. No test reaches the network or the real SDK (`EmulatorEnvironment` gives temporary folders).
- Installer: cancel and failure at each step leave the folder unchanged; bad checksum; paths that escape; full disk.
- Dialog and rows at 360, 520, 700 and 1000 dp, and an entry in `NarrowWidthsTest`.
- By hand before merging to main: no SDK to a running emulator on macOS and Windows, then Android Studio opening that SDK.

## Order of work

1. Create from installed Android versions, and delete.
2. Downloading Android versions, with licenses.
3. Installing the SDK and emulator from nothing, and the Windows and Linux checks.
4. Unused Android versions, and the agent tools.

A release waits for all four (user).

## Left to the builder

Class names and split, the exact device list, how the zip is read, the disk space margin, and exact wording beyond what the
mockup shows.
