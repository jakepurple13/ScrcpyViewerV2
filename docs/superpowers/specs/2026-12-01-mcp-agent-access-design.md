# AI agent access to network captures (MCP server) — design

Date: 2026-12-01. Status: approved by the user 2026-12-01.
Builds on: Network tab phase 1 (#108) and full tunnel (#110). Mockup: https://claude.ai/artifact/Bt256f7JFyzZwgWB1jy7s5

## 1. Intent

When debugging an app or checking requests end to end, the user wants an AI agent on the same computer (Claude Code,
Gemini CLI, Codex, Grok CLI) to look at the phone's network traffic itself. For example: "why did checkout fail?",
"did login send the right token?", "start watching the shop app, I'll tap Buy, then tell me what the API returned".
The agent reads what the Network tab captures and, if the user allows it, starts and stops captures and picks apps.

## 2. Goals, non-goals, anti-goals

**Goals**
- A local MCP server inside the running Scrcpy Vwr app, off by default, switched on in Settings › AI.
- Agents can read everything the Network tab shows: devices, capture state, requests of every kind (HTTP, WS, MQTT,
  DNS, TCP, UDP, Encrypted), headers, bodies, timing, apps seen; search and filter; wait for a matching request.
- Agents can control captures (start, stop, pick apps, Picked/All mode, clear, save HAR), per the user's permissions.
- One-click setup per AI tool, reusing the AI skill installer; the AI skill gains a section on debugging network traffic.
- The user always sees what agents do: an activity list in Settings and a banner in the mirror window.

**Non-goals**
- Installing, updating or uninstalling the companion app, or anything that needs the phone's own confirmation. Human-only.
- Agents reaching the server from another computer.
- Agents changing what the user's own windows show (their filters, search, selection).
- Mirroring or device control beyond network capture (other tools could come later, YAGNI now).
- Opening mirror windows. Capture lives in a device's mirror window; when none is open, tools say so.

**Anti-goals**
- Anything on another machine, or a web page in the user's browser, talking to the server.
- Secrets (Authorization, cookies, MQTT passwords) reaching an agent while "Hide secrets" is on.
- An agent starting or widening a capture without the user's permission setting allowing it.
- A misbehaving agent slowing the app's UI or the capture pipeline.

## 3. Decisions the user made

- Approach A: the MCP server runs inside the app over Streamable HTTP on `127.0.0.1`, with an access key. Built with the
  official Kotlin MCP SDK (`io.modelcontextprotocol:kotlin-sdk-server`) on Ktor.
- Settings in the mockup, all approved:
  - master switch "Let AI agents use network captures" (off by default) with a status line;
  - Connect a tool (installer for Claude Code, Gemini CLI, Codex, Grok CLI; Copy settings);
  - What agents can do: Read captures (always while on); Start, stop and pick apps **Off / Ask me / Allow**, default
    **Ask me**; Watch every app (All apps) switch, agents may be allowed it; Clear and save captures switch;
  - Privacy: Hide secrets (on) with an editable list of header and query names; largest body an agent reads
    16 / 64 / 256 KB (default 64 KB);
  - Connection: Port (number, default 47321, editable) with "Use a free port if this one is taken" (default on) —
    replaces the mockup's Fixed/Any free segmented control; Access key with Copy and New key;
  - Recent agent activity list with Disconnect all.
- Mirror window: an "Ask me" prompt and an agent banner with "Take back".
- Agent-watched apps are a **separate list** joined to what's captured; the user's windows, filters and picked apps
  never change. The Network tab shows them as a chip row ("Claude Code is watching: shop ×"). `stop_capture` or
  "Take back" removes only the agent's apps; capture stops only if nothing else is watched.
- Under **Allow** with "Watch every app" on, an agent switches to All apps **without** the "Watch every app?" click
  (hands-off automated runs). Under **Ask me**, the whole-phone confirm still shows.
- An agent's `clear_capture` deletes **only the requests of the apps that agent watches** (in All mode: the apps in its
  own filter, or all rows it started capturing if it gave none); the user's rows are never deleted by an agent.

## 4. Approaches considered

- **A. Server inside the app, Streamable HTTP on loopback (chosen).** Live access to captures, waits, control; the
  three main tools connect to a URL with headers. Needs the app running, which a capture needs anyway.
- **B. Separate stdio helper that tools launch, bridging to the app.** Second program to ship and version; only needed
  for a tool without HTTP support. Kept as a later fallback.
- **C. File exports (HAR) plus the skill.** No control, no waiting, stale data. Dropped.

## 5. How it works

### 5.1 Server
- Ktor server (CIO engine) bound to `127.0.0.1` only, started when the switch is on and stopped when it's off or the
  app quits.
- Port (user decision 2026-12-01): a number field, default **47321**, editable (1024–65535, validated; applying a
  change restarts the server). A switch **"Use a free port if this one is taken"** (default **on**):
  - on: when the port is taken, listen on a free port and say so in the status line ("47321 was taken; listening on
    52011"); tool entries show "Update";
  - off: don't start; the status line says "Port 47321 is in use by another app. Pick another port." with the field.
- MCP endpoint `/mcp` (Streamable HTTP, SDK's Ktor integration).
- Every request must carry `Authorization: Bearer <key>`; wrong or missing key → 401, logged in the activity list as
  "Refused (wrong key)" without the key. The key is random (≥ 32 bytes, base64url, prefix `sv_`), stored with the
  app's settings; "New key" replaces it and drops live sessions.
- Reject any request with an `Origin` header that isn't absent/`null` (blocks browser pages: DNS-rebinding and CSRF
  guard), and any `Host` other than `127.0.0.1:<port>` or `localhost:<port>`.
- Tool calls run off the UI thread; reads take snapshots of the stores; per-call result size is bounded (see 5.4).
- Server info: name `scrcpy-vwr`, version = app version, `instructions` text that summarizes the tools and the
  permission model.

### 5.2 Tools (names are the contract; arguments/JSON shapes left to the builder)
Read (always allowed while on):
- `list_devices` — serial, name, model, Android version, mirror window open, capture state (idle/starting/watching/
  stopped/error with message), mode, watched apps, companion status, tunnel available.
- `capture_status(serial)` — state, mode, apps, counts per kind, Private DNS note, notices (e.g. "Update the companion").
- `apps_seen(serial)` — package, label, count, system.
- `list_requests(serial, filters…)` — newest first, paged with a cursor; filters: apps, kinds, text search (URL/host/
  topic/name), method, status range, errors only, since (time or cursor). Rows: id, time, app, kind, method/verb,
  host, path/topic/name, status, duration, sizes.
- `get_request(serial, id, parts?)` — full detail by kind: HTTP headers + bodies (decoded text, JSON pretty, binary as
  base64 or hex note), timing; WS/MQTT messages (paged); DNS question/answers; raw TCP/UDP bytes as hex + text;
  Unknown app reason. Bodies cut at the body limit with "N more bytes not shown".
- `wait_for_request(serial, filters…, timeout_s ≤ 120)` — returns the first request after the call that matches,
  or times out with a clear result (not an error).
- `export_curl(serial, id)` / `export_mosquitto_pub(serial, id)` — same text as the Copy menu (secrets masked per setting).
Control (per "Start, stop and pick apps" = Allow, or Ask me after the user allows):
- `start_capture(serial, apps?, mode?)` — needs an open mirror window and an installed companion; otherwise a plain
  error telling the agent what the user must do (open the mirror, press Install). Apps go into the agent's own watch
  list (per tool, per device) which the controller joins with the windows' apps; the user's views are untouched and
  no view's filter is reset. Mode All also needs the "Watch every app" switch; under Ask me the whole-phone confirm
  shows, under Allow it doesn't.
- `stop_capture(serial)` — removes this tool's watch list; capture stops only when nothing else is watched (no window
  app, no other tool). If the user started the capture, an agent's stop doesn't end it.
- `set_apps(serial, apps)` — replaces this tool's watch list. `set_mode(serial, mode)` — as `start_capture`.
- Mode is shared by the device: an agent's All mode applies to the whole capture; when the agent stops or is taken
  back, the mode returns to what the user had.
Clear and save (per "Clear and save captures"):
- `clear_capture(serial)` — deletes only rows of apps in this tool's watch list (All mode without a list: rows captured
  since this tool switched to All). Never touches other rows.
- `save_har(serial, filters?)` — writes a HAR to the Downloads folder like Save all as HAR; returns the path.

### 5.3 Permissions
- Off: control tools return "The user turned off agent control in Scrcpy Vwr Settings › AI".
- Ask me: the first control call from a tool for a device shows a dialog in that device's mirror window ("Let <tool>
  control capture?" naming the action and app). Allow grants that tool control of that window until the window
  closes; Don't allow refuses this call and further calls from that tool for 60 s (no prompt spam). The call waits up
  to 60 s for the answer, then returns "No answer from the user".
- Allow: no prompt.
- The tool name comes from the MCP `initialize` client info (e.g. "claude-code"), shown with a friendly label. It is
  fixed at the session's first `initialize`; a later one never renames the session.
- At most 8 distinct tool names per server run. A name counts while it has a live session, a watch list with apps, an
  Ask me grant or All apps in a mirror window; a 9th is refused at `initialize` with "Too many different AI tools are
  connected. Disconnect one in Scrcpy Vwr Settings › AI."
- A session runs at most 4 calls (2 of them `wait_for_request`) at once. More wait in turn for a free slot up to
  10 s (a client that goes away stops waiting), then get "Too many calls at once; try again when one of your calls
  finishes."
- "Take back" on the banner revokes that window's grant and removes the tool's watch list (as `stop_capture`).
- Network tab: a chip row "<tool> is watching: <app> ×" (× removes that app from the tool's list); adaptive and
  animated per CLAUDE.md. In All apps mode started by an agent, the "Whole phone" chip names the tool.

### 5.4 Privacy and size
- Hide secrets (default on): header values for Authorization, Proxy-Authorization, Cookie, Set-Cookie plus the user's
  list; query parameter values for token, access_token, api_key, key, password plus the user's list; JSON body fields
  with those names are not masked (my call: too many false hits; documented). MQTT passwords are always `•••`.
  Masking applies to every tool output, including exports.
- Body limit 16/64/256 KB per body; result size per call capped (~1 MB) with paging.

### 5.5 Settings, installer, skill
- New settings in `AppSettings` and the AI category of `SettingsRegistry`; adaptive per CLAUDE.md (360–1000 dp).
- The installer adds an MCP server entry to each tool's user config (URL + Authorization header), shows Added /
  Update (port or key changed) / Not added, and can remove it. Copy settings copies a JSON snippet. Exact per-tool
  config formats are researched by the builder (Claude Code user config, Gemini CLI `settings.json`, Codex
  `config.toml`, Grok CLI). Edits keep a leading UTF-8 BOM and the file's line endings; updating our JSON entry
  replaces only its values, so the user's comments inside it stay.
- The bundled AI skill gets a "Debug network requests" section (tool list, typical flows, the permission model,
  never ask to install the companion). Skill version bumps so installed copies show "Update".

### 5.6 Activity and visibility
- Activity list (in memory, last 200, cleared on quit): time, tool, tool call name, short summary (never secrets or
  bodies), and refusals. Settings shows the latest; "Disconnect all" ends sessions.
- Mirror window banner while a tool controls or reads that device's capture in the last 30 s: "<tool> started
  watching … · N agents reading · Take back".
- Status line: Off / Listening on 127.0.0.1:<port> · N tools connected / error (port in use, …).

## 6. Risks
- MCP SDK maturity (0.x): pin a version, wrap it behind our own small server class so it can be swapped.
- Tools' HTTP config formats change; installer keeps per-tool code small and tested with fixtures.
- Long waits and big results: bounded, off the UI thread.

## 7. Left to the builder
- JSON shapes of tool arguments and results, cursor format, paging sizes.
- Exact copy for dialogs and errors beyond what's above.
- Per-tool config file formats and merge rules (never clobber the user's other entries).
