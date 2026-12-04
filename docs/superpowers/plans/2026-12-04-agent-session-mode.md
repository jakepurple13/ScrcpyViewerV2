# Agent session mode: plan

Spec: `docs/superpowers/specs/2026-12-04-agent-session-mode-design.md`. Branch `agent-session-mode` from main.

1. **Model.** `enum class SessionMode { Ask, Window, Background }` in `agent/AgentSwitches.kt` next to `ChangeMode`;
   `AgentSettings.sessionMode = SessionMode.Ask`; include it in `toString`. Test: persistence round trip and an old
   file without the field reads Ask.
2. **Tool.** `start_session`: read `settings().sessionMode`; Window/Background override `window`; `window` no longer
   required; Ask keeps the BadArgs refusal. Reply adds "(your Settings › AI picks …)" when the setting decided.
   Update the tool description and `AgentServer.INSTRUCTIONS`. Add `sessionMode` to `DeviceDto` and fill it in
   `AgentCaptures.listDevices`. Tests in `SessionToolsTest` and the list_devices test.
3. **Settings UI.** `SettingsViewModel.setAgentSessionMode`, `SettingsActions.onAgentSessionMode`, wired in
   `SettingsScreen`. New row + animated hint in `ChangeModeCard` (`AgentTabs.kt`). Narrow tests in
   `AgentSettingsNarrowTest` at 360/520/700/1000 dp; compare wide screenshots before/after (only the new row differs).
4. **Verify.** Full `jvmTest`, then launch with `-PdevLabel="Agent session mode setting"` for the user's hand check.
