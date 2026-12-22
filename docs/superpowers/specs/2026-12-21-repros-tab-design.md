# Repros tab: design (short)

Mockup the user approved: https://claude.ai/artifact/Xki1fGRWHMin2DZe23y3oA (2026-12-21).

## Why

Repros are saved as `.vwrrepro` files in Downloads › Scrcpy Vwr. Once the save card closes, the only ways back to one
are Finder, ⋮ › Open repro…, or a drop. The user wants a place in the app that lists them, like Reports and Traces do.

## What

- A **Repros** destination on the navigation rail, after Traces, with the same icon as the mirror window's Repro button.
- A task screen (`AdaptiveListDetail`): the list beside the detail from 840 dp, and below that the detail slides over
  the list (Back arrow, Esc, ⌘[).
- **List:** every `.vwrrepro` in Downloads › Scrcpy Vwr, newest first, grouped by day (Today, Yesterday, then the
  date). A row shows a picture (the repro's screenshot; a plain tile without one), the phone, the time and length,
  the note (two lines), a Crash chip when the log has a crash, and up to three part chips plus "+n". Search filters
  by note and phone. An Open… button opens the picker. The list is read again each time the screen shows.
- **Detail:** the title (phone · day, time), length, folder and file name; the screenshot with a play button that
  opens the repro window; the note; a timeline strip with the step, error and crash marks; the parts with counts or
  "left out"; and Open, Open as macro, Show in folder, Share, Delete (to the Trash, with Undo).
- **Drop (user's choice: Copy in):** a `.vwrrepro` dropped on the main window, or opened through ⋮ › Open repro…, from
  outside Downloads › Scrcpy Vwr is copied there first (a name already taken gets a number), then listed and opened.
  A file already in that folder is not copied. Rows are the picture style (user's choice).

## Non-goals

- No watching the folder while the screen shows; it refreshes on show and after a drop, a delete or a save.
- No editing a repro's note from the list.

## Builder's calls

- Crash detection reads `logcat.txt` from the zip for `FATAL EXCEPTION` or `ANR in`; summaries are cached by path and
  modified time.
- The thumbnail is `screenshot.png` decoded at 96 px tall; when there is none, the first video frame is not decoded
  (too slow for a list).
