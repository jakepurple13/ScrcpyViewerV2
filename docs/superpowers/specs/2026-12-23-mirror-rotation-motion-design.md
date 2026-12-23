# Mirror window rotation: turn together

Status: approved by the user on 2026-12-23. Mockup: https://claude.ai/artifact/83AMwEr5e7j4WzCGLYTiJx (option A).

## Why

Turning the phone in the mirror window looks rough. A turn animation exists (`StageMotion.kt`), but the window takes
no part in it, and three jumps land close together:

1. The turned picture is fitted into the window's old shape, so it drops to under half its size at once.
2. The aspect ratio lock waits `ASPECT_SETTLE_MS` (150 ms), then sets the window's new size in one step, mid-turn.
3. The window grows from its top-left corner, so the picture's middle moves.

This comes from reading the code. It has not been checked against a recording of the running app.

## Goal

One movement: the window reshapes around its middle while the picture turns inside it and the old screen fades into
the new one.

Not in scope: free rotation by hand, a setting for the animation, and guessing which way the phone was turned (the
frame sizes can't tell, so the direction stays assumed as in `turnStartDegrees`).

It has failed if a rotation makes the video stutter, sends taps to the wrong place, or moves a window the user arranged.

## Approaches

- **A. Turn together (picked by the user).** One window. The picture shrinks by up to about 30% mid-turn so its corners stay
  inside.
- **B. Soft dissolve.** Blur, reshape, sharpen. Simplest, but nothing visibly turns.
- **C. Free turn.** The picture turns at full size above the window. Needs a second see-through window, which some
  Linux desktops can't show.

## Behavior

- **Start:** when the first frame of the new shape is decoded, as today. It covers every rotation, whether it came
  from the Rotate button, the phone itself, an agent or a followed window.
- **Turn:** 450 ms on one curve (0.2, 0, 0, 1) for the window, the angle and the picture's size.
- **Window:** keeps its middle and its longer stage side, as `aspectLockedStage` does now, then moves only as far as
  needed to stay in the screen's work area. The rotation skips the 150 ms wait; a user's resize keeps it.
- **Picture:** the old frame turns away and fades while the new one turns in, both in the same rectangle, never larger
  than the stage lets its turned corners be.
- **React on press (approved):** pressing Rotate spins its icon and leans the picture 3°
  until the phone answers. If no new shape comes, it settles back. Only for the button in this window.
- **Window keeps its size** when it is maximized, fullscreen or arranged, and with Fit or the aspect lock off. Only the
  picture turns.
- **Zoomed in:** the picture turns about the stage's middle, as today, and the window keeps its size.
- **A second rotation mid-turn** starts from the angle and bounds on screen, never from a jump.
- **Taps** map to the new frame as soon as it is shown, as today. The animation only changes drawing.
- **Reduce motion:** the window snaps and the new frame fades in over 150 ms, with no turn or lean. Today's turn
  does not check reduce motion.
- **An open quick actions sheet** keeps its width; only the stage part reshapes.

## Parts touched (all in `:feature:mirror`, unless the check below says otherwise)

- `StageMotion.kt`: angle, size and fade from one progress; the lean; reduce motion.
- `MirrorStage.kt`: draws the old frame under the new one. Decoded frames are released when a newer one arrives, so the
  old one is copied once, when the new size is announced, and freed after the turn.
- `MirrorWindow.kt`: a rotation goes to the animated reshape instead of the settle-and-snap path. While it runs, its
  bounds changes count as the app's (`appResizing`), and the aspect lock is off.
- `MirrorSideToolbar.kt`: the icon's spin.

## Check first (throwaway, on the emulator)

1. **Does Android's own rotation animation show in the video? Yes.** Measured on an Android 14 emulator with animations at
   1x and scrcpy-server 5.2: the first frame of the new size still shows the old screen, turned a quarter, and Android
   turns and fades it to the new screen over about 300 ms. So today the picture turns twice at once. With animations off, or in an
   app that rotates seamlessly, the first frame is already the new screen. **Decision:** the old frame's copy covers the live video
   for the first 300 ms of the turn, then fades out over the last 150 ms.
2. **Do the window and picture stay in step on macOS? Yes, with the picture following the stage's real size.** Measured with a
   test window (8 resizes): `animateMacFrame` gave about 50 sizes over 450 ms with no gap over 11 ms once warm, while
   setting the bounds every frame froze for about 1 s each time. The very first native run started about 3 s late;
   watch for that in the real app. **Decision:** `animateMacFrame` on macOS, bounds per frame elsewhere, and the
   picture's progress comes from the stage's size in both.

## Tests

- Pure functions: bounds around the middle, kept on screen; the picture staying inside the stage at every step in both
  directions; an interrupted turn starting where it was.
- Scene tests: halfway is strictly between old and new, then settled; reduce motion never turns; the lean goes back
  when no new shape comes; the old frame's copy is freed. `motion` is passed explicitly.
- Hand check by the user before `main`: macOS and Windows, floating, maximized and arranged, sheet open.
