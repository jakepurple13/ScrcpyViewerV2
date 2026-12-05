# Agent session mode: Ask, Mirror window or Background

Approved mockup: https://claude.ai/artifact/XAVtHRX7gvbEy2SEyqdKkP (2026-12-04).

## Problem

Before an agent drives a phone with no session, `start_session` makes it ask the user in its chat, "background or a
window?". Users who always answer the same way want to skip the question.

## Decisions

1. A new setting, `AgentSettings.sessionMode: SessionMode` with values `Ask` (default), `Window` and `Background`.
   Ask keeps today's behavior, so nothing changes after the update.
2. **The setting overrides the agent.** Under Window or Background, `start_session` ignores its `window` argument and
   starts the session the setting's way. `window` stays in the schema but is no longer required; under Ask a missing
   `window` is still refused with the current BadArgs message.
3. The reply names the mode used and why, for example "Running in the background on Pixel 8 (your Settings › AI
   picks Background)."
4. `list_devices` reports the setting on each phone as `sessionMode` (`ask`, `window` or `background`), next to
   `capabilities`. The tool list cannot change at runtime (`listChanged = false`), so the `start_session` description
   and the server instructions say: read `sessionMode` from list_devices; ask the user only when it is `ask`; otherwise
   call start_session without asking.
5. Under change mode "Ask me", a background start still waits on the permission notification. Under "Allow" there is
   no prompt. Window starts behave as today.
6. Show window and Take back in Agents are unchanged.

## UI

Settings › AI › Overview, in the change-mode card, between "When an agent wants to change something" and the
notify switch:

- Title: "Where an agent runs a phone".
- Description: "When an agent needs to tap, type or record on a phone that has no mirror window open."
- Control: `AdaptiveSegmentedButtons` inside `AdaptiveRow` (`textMin = 160.dp`), options "Ask in chat", "Mirror
  window", "Background", each with an icon so the Icons size has something to show.
- Below the row, one line describing the selected choice; its text cross-fades and its height glides with
  `layoutSpring()` (snap under reduce motion):
  - Ask in chat: "The agent asks you in its chat, “background or a window?”, before it starts."
  - Mirror window: "The agent opens the phone's mirror window and works there."
  - Background: "The agent runs the phone with no window. It shows in Agents, where Show window opens one."

## Tests

- `SessionToolsTest`: under Window, `window: false` opens a window; under Background, `window: true` runs in the
  background (with the notification under Ask me); under Ask a missing `window` is refused; Window/Background accept a
  missing `window`.
- `AgentSettingsPersistenceTest`: `sessionMode` round-trips; an old file without it reads Ask.
- `list_devices` includes `sessionMode`.
- `AgentSettingsNarrowTest`: the new row at 360, 520, 700 and 1000 dp; its control is inside the window and no text
  is squeezed under 40 px.
