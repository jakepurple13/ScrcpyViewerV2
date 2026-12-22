# Macros (feature 1) design

## Why

Testers, developers and creators repeat the same taps many times a day: logging in, filling a form, getting an app
back to the screen they're testing. A macro turns those taps and typing into one button. It plays in the mirror
window, on many phones at once, or for an AI agent.

## Goals

- **Record** taps, swipes, long presses, keys and typed text in the mirror window, as steps.
- **Review** before saving: rename, delete steps, fix text, and add waits.
- **Play** a macro in the window, on many phones (Run on many), or through an agent tool.
- **Find elements, not pixels.** A tap is recorded with the element's resource id, content description and text. On
  replay, the step finds that element again, so a macro survives layout, screen-size and language changes.
- Every saved macro is also a **quick action**.
- **Import and export** macros as files, to share them with a team or move them between computers.

## Non-goals

- Conditions and loops ("if this shows, do that"). Macros are straight lists of steps.
- Recording on the phone without a mirror window.
- Editing coordinates by hand in a canvas. Steps are edited as a list.

## Anti-goals

- **A macro must never tap blindly.** If a step's element can't be found, the macro stops and says which step it was
  on. It never falls back to an old screen position.
- **Recording must not slow down using the phone.** Taps reach the phone as fast as they do today.

## Decisions (the user's)

1. **Element not found (option C):** wait up to 5 s for the element to appear, checking after each layout read. Then
   stop with an error that names the step ("Step 4: couldn't find “Add to cart”"). Coordinates are used only for
   steps recorded with no id, description or text, such as games and custom views.
2. **Playback path (option C):**
   - With a mirror session open (window or background), steps play through it, as the window's own input does.
   - Otherwise they play over `adb shell input`.
   - Before an adb run, the macro warns about steps adb can't do: text with emoji or characters outside ASCII. Those
     steps need the mirror open.
3. Macros get their **own mirror tab**, with a guided first screen (mockup screens: Record, Review, Library, Play).
4. Steps select by **accessibility ids**. The coordinates are kept only as the fallback in decision 1.
5. **Agent tools** sit behind Settings › AI switches, like every new feature this month.
6. **Import and export** macros (asked 2026-12-21).
7. **Taps made before the screen is read (option A):**
   - Taps are never delayed.
   - A tap made while the layout read is still of an older screen is saved by position.
   - Review marks it **Position only** with **Record this step again**.
   - Review shows what every step matched, for example "“Add to cart” · #add_btn".

## The design

### Steps

| Step | Recorded from | Stored |
|---|---|---|
| Tap | a click on the mirror | target (below), coordinates as a fraction of the screen |
| Long press | a press held over 500 ms | target, coordinates, duration |
| Swipe | a drag | start and end as screen fractions, duration (always by position) |
| Key | Back, Home, Recents, Enter, volume, and other keys sent from the window | keycode |
| Type | text typed into the mirror | the text |
| Wait | added in Review or while recording ("Add a wait") | "until text shows" (text, timeout up to 30 s) or "for N s" |

**Target.** The deepest clickable node under the tap in the last layout read, with:
- its resource id;
- its content description;
- its text;
- its class.

**Matching on replay.** A node matches when its resource id is equal, and its text or description is equal when
those were recorded. With no resource id, text or description alone matches. When several nodes match, it takes the
one nearest the recorded position.

### Recording

- **Record** starts in the Macros tab, or with ⌘⇧M / Ctrl+Shift+M in a mirror window.
- A red "Recording · N steps" chip shows in the title bar.
- The window keeps a fresh layout read while recording. It uses Inspect's `TreeSource` and screen-change watch, at
  most one read a second. Each tap is matched against the latest read. The read happens beside the input, never in
  front of it, so taps aren't delayed.
- **A read counts as fresh** when no frame changed between the moment the read started and the tap. A tap
  without a fresh read becomes a position step, marked **Position only** (decision 7). It plays by position, and
  Review warns about it.
- **Stop and review** opens Review. **Undo last step** and **Add a wait** are there while recording.

### Review and the library

- **Review** shows:
  - the name;
  - the step list, where each step can be deleted and Type text and waits can be edited;
  - **When playing**: **Wait for the screen** (the default, which waits for the screen to settle before each step)
    or **Keep my timing** (the pauses as recorded).
- **Save** adds the macro to the library and as a quick action.
- **The library** (the tab's home once there's a macro) lists macros with search. Each has **Play**,
  **Play on many…** and **Edit**.

### Playing

- **Play in the window.** The tab shows each step's progress, with a "Playing 3/6" chip in the title bar. Esc or
  **Stop** ends it.
- **A failed step** stops the macro. The tab shows which step failed and why.
- **Play on many.** It runs in Run on many's Quick action mode, one result per phone. The Many screen's Quick action
  grid gets a **Macros** category chip beside Recent and favorites (the user picked this over a separate Macros mode). Phones play over adb unless that
  phone has a session open.

### Import and export

- **Same format as quick actions.** Macros use the format quick actions already have (`ActionCodec`, the Actions
  screen's Import and Export), so one file can hold macros, quick actions or both.
- **The library** has **Import…** and **Export…**:
  - Export saves the macros picked, or one macro from its ⋮ menu, to a `.json` file.
  - Import opens the existing import dialog, which shows each macro's steps before anything is added, with the same
    keep, replace or skip choice when a name is already taken.
- **Typed text.** A file holds the text typed in Type steps, and a login macro can hold a password. Export lists how
  many Type steps the file holds and offers **Leave typed text out**. A step left out imports as "Type (text left
  out)", and the macro asks for that text when it plays.
- **Imported macros** play like recorded ones. Their steps find elements by id or text, so they work on other phones
  and screen sizes.

### Storage

- A macro is a new kind of `CustomAction`, `"steps"` (`StepsAction`), in the actions store.
- It is shared with quick actions, Run on many, the AI skill's inbox and import/export.
- `:feature:actions` holds the model and the player.
- A new `:feature:macros` module holds the tab.

### Agent tools

Both sit in a new **Macros** group on Settings › AI › Phone.

| Tool | Switch | Kind | Default |
|---|---|---|---|
| `list_macros` | See macros | Reads | On |
| `play_macro(name or id, serial?)` | Play macros | Changes | Allow |

- `play_macro` returns each step's result, and the failed step's reason if one failed.
- Under Ask, the prompt reads "Let <tool> play macros on <device>?".

## My calls (to check)

- Positions are stored as screen fractions, so a position step plays on a different screen size.
- **Wait for the screen** means no frame changes for 300 ms (the mirror's frames, or with no mirror, two layout reads
  that are the same), with up to 5 s per step.
- An element counts as missing after 5 s. A Wait step's own timeout goes up to 30 s.
- Agents can list and play macros, but can't record them. (An agent can already make quick actions through the
  inbox.)
- The tab's name is **Macros**. It is the 10th tab, before Shell.
- Recording stops if the window is minimized or the session ends. The steps so far go to Review.
- Export offers to leave typed text out, and a macro asks for that text when it plays, so passwords needn't be in
  shared files.

## Builder's questions, settled (my calls)

- **Finding elements.** It always uses a layout read over adb, even when a session is open. Only the input goes
  through the session.
- **Wait for the screen with no mirror.** Over adb it doesn't take extra reads. The read that finds the step's
  element is the wait, so there are no two-read checks.
- **One phone per recording.** A recording belongs to its window's phone. Each mirror window is one phone.
- **Started outside the tab.** From the quick actions panel, a macro plays with the title-bar chip, and the Macros tab
  shows its progress and any failure. In Run on many, each phone's row shows its result and its failed step. For an
  agent, `play_macro` returns each step's result.
- **Text left out at export.** A Type step with its text left out asks once per play. Play on many asks once for all
  phones. `play_macro` takes an optional `text` map (step number to text), and without it fails, naming the step.
  The step stores `text = null`; it doesn't reuse `Variable`.
- **Older app versions.** `ActionCodec` skips kinds it doesn't know, with a count ("1 macro needs a newer Scrcpy
  Vwr"), instead of failing the whole file. This app version adds that skip.

## Approaches considered

- **Macro as a new `CustomAction` kind (picked).** It reuses the store, quick actions, Run on many and the inbox.
- **A separate macro store.** This was cleaner to start with, but it duplicates the store, sync and Run on many
  hookup.
- **Record raw input events only.** This is simpler, but it breaks on any layout change, against decision 4.

## Left to the builder

- Exact copy beyond what's above.
- The Recording chip's look, matching the Inspect chip.

## PR split (on `feat/macros`, each merged on green; the user hand-checks before main)

1. **Model and player:** `StepsAction`, matching, both playback paths and their tests.
2. **Recording and the tab:** the Macros tab (first screen, recording, review, library, play), the chip and the
   shortcut.
3. **Many, import and export, and agents:** Play on many, Import and Export (with typed text left out), `list_macros`
   and `play_macro`, switches, docs.
