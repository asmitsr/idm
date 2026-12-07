# DeepSeek Harness (dsh) as an IDM agent

Goal: add DeepSeek Harness (`dsh`, npm `@deepseek-ai/dsh`) as a 6th chat agent next to AGY, Claude Code, OpenCode,
Codex and Local, written fresh on `standalone`. The old attempt (branch `deepseek`, commit `f5e59dea`, 16 Nov 2026) is
used as research only, not merged.

Read in this order:

| File | What |
|---|---|
| [01-study.md](01-study.md) | What was measured on the phone on 2026-12-02: runtime, events, tools, numbers |
| [02-runtime.md](02-runtime.md) | Installing and running dsh on Android (Termux Node + fixes), versions, disk, chroot, x86_64 |
| [03-bridge.md](03-bridge.md) | Go `pkg/dsh` in the bridge: process, JSON-RPC, events, chats on disk, companion plugin, config |
| [04-chat.md](04-chat.md) | How dsh events become today's chat: messages, tool cards, images, questions, plan, subagents, Stop |
| [05-app-wiring.md](05-app-wiring.md) | Every app place a new agent must be added, settings pages, shared features |
| [06-phases.md](06-phases.md) | Build order, phone test after each phase, risks |
| [07-app-handoff.md](07-app-handoff.md) | **Start here for the app phases:** the bridge API as built, event formats, decisions, phone setup |

## Decisions (agreed 2026-12-02)

1. **Pinned dsh version.** The bridge installs one version we tested. A new dsh version is adopted only after it was
   tested on the phone (the Android fixes touch dsh internals).
2. **Permissions on Android:** Android has no sandbox backend for dsh (no bubblewrap, no Landlock), so dsh itself
   almost never asks. Changed 2026-12-04: the app's own approval modes (Ask first / Auto-accept edits / Full access)
   gate tool calls in the companion plugin (04-chat.md § Approvals).
3. **Providers:** a built-in list (DeepSeek, OpenRouter, OpenAI, Anthropic, Google, …) plus **custom OpenAI-compatible
   providers** (base URL + key + models), so keys like Sail work.
4. **First release: normal arm64 and the Ubuntu chroot build.** x86_64 later (needs its own test).
5. **Disk:** dsh's packages are not stripped (fragile); the npm cache is deleted after install and only one dsh version
   is kept on the phone (~1.1 GB instead of ~2.5 GB).

## Status

- 2026-12-02: study done on the phone (01-study.md); plan written. No code yet.
- 2026-12-04: phase 1 code written: bridge `pkg/dsh` (`install.go`, `runtime.go`, `config.go` layout, `manager.go`,
  `handlers.go` with `/status` and `/cli/{job,install,update,remove}`, `dsh_test.go`) and `--dsh-bin` / `--no-dsh` in
  `main.go`. Pinned dsh 0.2.2-rc.5 with sharp-wasm32 0.35.5 (the sharp dsh-attachment-local pins). `go vet` +
  `go test` pass. **Phone-tested on `ai.antidev`:** install through `POST /api/dsh/cli/install` (6 min, 673 packages,
  1.1 GB, npm cache removed), all six device checks pass, `~/.local/bin/dsh --version` → 0.2.2-rc.5 in 0.4 s; a
  changed `flock.js` export list is refused and the file left as it was. Remove is unit-tested only. dsh stays
  installed on the phone for phase 2.
- 2026-12-04: phase 2 code written and phone-tested (bridge `manager.go`, `handlers.go`, `config.go`, `runtime.go`
  plugin v2 + patch, `sessions.go` resume helpers). On `ai.antidev` with Sail as a custom provider: warm start 7–16 s;
  multi-tool prompt (bash/read/grep/write/edit, exit codes via `job/settled`, model title); live `tool` items ~0.7 s
  before `tool/call`; question → `/requests/r1/reply` → answer; Stop on `sleep 40` kills the job (no later notice);
  `/models` 0.5 s, 413 models with context + efforts; `/model` effort switch survives `/restart` (bridge re-selects the
  chat's model after `session/resume`, which resets it to the default); idle stop. Not tested: approvals (rare on
  Android), `/kill-job` alone, MCP. Seen for phase 4: `user/message` kind `working-directory` (hidden), events
  `model/selection`, `agent/inbox/spliced`, `working-directory/change`. Gap: `deepseek-official` models are only
  listed when it is the default provider (dsh loads that adapter from `initialize` only).
- 2026-12-04: phase 3 code written and phone-tested (`sessions.go`: list, paged transcript, attachment, rename /
  archive / delete; routes in `handlers.go`). **Change from the plan:** logs are read in Go with
  `github.com/klauspost/compress/zstd` (new go.mod dependency) instead of a Node reader script: no Node start per
  request, and the list works even when Node is broken. Phone: list with dsh stopped 30 ms; whole 4-turn chat 29 KB
  (112 KB on disk) in 0.12 s; `tail` / `before_seq` pages chain to `has_more: false`; `after_seq` correct; live events
  carry the log's `seq` (history + live merge by seq); sent image → `GET /attachment` gives the same webp (sha256
  matches); bad paths 404; delete also removes subagent chats. Not tried on a 100+ turn chat (paging logic is
  unit-tested). Hidden in transcripts: `runtime-context`, `skill-catalog`, `time-context` user messages.
- 2026-12-04: custom providers brought up to Codex/OpenCode level (`providers.go`, `config.go`): 4 API types
  (OpenAI chat completions, OpenAI Responses, Anthropic Messages, Gemini), extra headers, compat switches per API,
  defaults for unlisted models, timeouts, cache retention, own effort values, keyless local servers (placeholder key);
  `POST /providers/fetch-models` (each API's list + login, Ollama's /api/show and models.dev through OpenCode, as
  Codex) and `POST /providers/test` (one short message); 24 built-in providers. Phone: Sail fetch (9 models with
  context/images/efforts), test ok / 401; real Anthropic and Gemini endpoints accept the request shape (fail on the fake
  key only); dsh starts with every new route field; MCP: the app's `network_mcp` (HTTP + header) → model called
  `mcp__network__net_status`. DeepSeek's models appear as soon as a DeepSeek key is set (no gap). Not tested: keyless
  local server, real Anthropic/Gemini chats, the Gemini base URL form pi-ai expects.
- 2026-12-04: Anthropic tested with a real key (Sonnet 5.5; key deleted afterwards, phone searched: no copy left).
  Fetch (13 Claude models, filled from models.dev), test "ok" 1.4 s; dsh chats with tools on the custom Anthropic
  provider and on the built-in `anthropic` one (prompt cache works, switching between them mid-chat works). Fixed: the
  Anthropic SDK adds `/v1/messages` itself, so an Anthropic base URL typed with `/v1` is stripped (both forms work;
  Gemini keeps `/v1beta`, as pi-ai's catalog has it). Newer Claude models on a custom Anthropic provider need
  `compat.forceAdaptiveThinking: true` (else 400 "thinking.type.enabled is not supported"); the built-in provider
  knows this per model. For the app: offer that switch for Anthropic-type providers, and recommend the built-in
  provider for Anthropic's own API.
- 2026-12-04: **plugins and browser access (bridge done, phone-tested; GUI in the Kotlin phases).**
  - dsh runs on the bridge's own profile `$DSH_HOME/profiles/antigem` (`profile.go`): bundles dsh-base, dsh-web-app
    (only with browser access), dsh-sdk-app, then the user's plugins; chats are shared (outside profiles).
  - Plugins through dsh's own plugin manager (companion plugin `plugins.*`, routes in `plugins.go`): list (24 bundles,
    117 rows on the phone), switch a shipped bundle (session search: active after restart), install from npm with live
    progress (`@deepseek-ai/dsh-subagent-codex`: 15 s, pnpm copies instead of hard links), remove (a loaded bundle:
    off → restart → remove, in one call). No hot reload in the SDK app: changes apply on dsh's next idle start (profile
    in the start fingerprint). dsh's other app bundles (acp, headless, sdk-minimal) are refused. Needs `pnpm` on PATH.
  - Browser access (`web` setting, off by default; fixed port picked once): one process serves the SDK and the web UI
    (no second writer of a chat); patch sets host/port, no browser opening, no URL on stdout. `GET /api/dsh/web?session=`
    returns dsh's own login link (token per start → signed HttpOnly cookie for 30 days; without it: 401) plus
    `#antigem-session=<id>`; the bridge-written `antigem-dsh-web` browser module opens that chat (works with the UI's
    saved-selection restore). Tested in desktop Chrome (mobile view) through adb forward (phone was locked): link opens
    the chat, the UI shows IDM's chats complete, a message sent in the browser reaches the app's event stream live.
    Not done: bridge on a PC/server (the browser would need the bridge to proxy the UI), a real phone browser test.
- 2026-12-04: attention feed (notifications, banner, floating pet) for dsh chats in the bridge (`attention.go`):
  steps, waiting approvals / questions (with options) / plan reviews, done / error / stopped with the last answer,
  answers from outside the chat. Phone-tested (question answered through `/api/attention/answer`). App side in
  07-app-handoff.md.
- 2026-12-04: **phases 4 and 5 (app) written; `:app:compileDebugKotlin` passes; main flow phone-tested on
  `ai.antidev`** (debug build installed, dsh turned on as an agent, Sail / DeepSeek V4.1 Flash, folder `~/dsh-p2test`):
  new dsh chat from the agent picker; a ls / read / grep / python3 / edit / todo prompt → 9 right cards (exit codes,
  edit diff), answer, token footer, "Context 1%" and "To-dos 5/5" chips; dsh started when typing began, not at chat
  open; `sleep 40` + Stop → turn ended, bridge `running_jobs` 0, no `sleep` process left; app killed and reopened →
  chat list from the bridge, history identical; question tool → docked card, "Tea" answered, reply continued;
  `/settings` → DeepSeek Harness pages (Install & server, Providers with the Sail editor, compat Default / On / Off
  showing Sail's saved values); Browser chip → "turn on" offer (not turned on). Found and fixed after the test (compiled,
  not re-tested on the phone): dsh's fallback chat title was the app's hidden context block (now sent after the typed
  text as a second text block); a listed chat with an unusable title showed as "New Chat" (now "DeepSeek Harness
  chat"); a stopped command's card said "Failed" (now stopped). Not tried: image, plan review, subagent, `/compact`,
  model switch mid-chat, MCP, plugins install, browser access on, approvals.
  - `data/agent/dsh/`: `DshBridgeClient` (every `/api/dsh/…` route, typed config / providers / MCP / sessions /
    transcript), `DshSettings` (config, keys, custom providers, MCP, browser access, plugin progress), `DshPreferences`
    (new-chat model "provider/model" + effort; the bridge's default route is not touched by chat picks, it would
    restart dsh), `DshTranscript` (log + live events by seq → messages and tool cards per 04-chat.md; unchanged
    replies reused by fingerprint, tool arguments parsed once), `DshChatBackend` (chat list from `/sessions`, newest
    40 turns from `/transcript?tail`, `loadOlderHistory()` for older pages, catch-up with `after_seq`, send with
    folder + model set first, app-side queue with "Send now" = steer, Stop = `/cancel`, questions incl. plan review,
    approvals, `/compact` `/plan` `/goal` `/permission` as dsh commands, `/model` `/settings` `/mcp` `/new` as app
    commands). dsh starts when a dsh chat is opened or typed in, not when the app starts.
  - `AgentKind.DSH` in every compiler place and in 05-app-wiring.md's list: ChatViewModel (6-way `byAgent`, all
    if/else chains incl. approve / reject / choices / terminate / queue / edit / retry), ChatScreen (capture-free
    helpers in `ui/dsh/DshChatUi.kt`; the main content lambda stays at 254 of 255 slots), `--no-dsh` bridge flag,
    AttentionHub (`dsh` agent, questions with options and plan reviews answerable outside the chat: banner, pet,
    notification show Approve / Keep planning), home action "DeepSeek Harness chat", accounts sheet, status dot,
    Troubleshoot section, prompt navigator, sidebar colours. Subagent chats are listed under their parent (like
    Codex) and open from their card.
  - `ui/dsh/`: controls strip (plan, reasoning, context meter → compact, to-dos, Browser chip → open in the app's
    browser / your browser / copy link, offering to turn browser access on or to restart), model sheet (by provider,
    search, image / reasoning marks), settings: Install & server (install with the 6 min / 1.1 GB warning, update,
    remove, start / restart / stop, Node / ripgrep, idle stop, logs), Providers (built-in keys, custom provider
    editor with fetch / test, per-model efforts, Default / On / Off compat switches, the Anthropic "Adaptive
    thinking" switch, default route), MCP (presets like Codex's, REA), Plugins (dsh's plugin manager, live install
    log), Browser access, Permissions (full access explained).
  - Jarvis: dsh chats can be read, stopped, re-modelled and written to while on screen; Jarvis tasks and its own
    chat on dsh are refused for now (phase 6). Not done (phase 6): backups, EGM, skills install, Jarvis skill,
    "load older turns" on scroll (the backend has it; the chat UI has no such hook for any agent).
  - i18n: 477 new keys appended to en.json (untranslated); a few small fragments stay English (Node "not found").
- 2026-12-04 (later): **the remaining pieces built, the untried cases tested on `ai.antidev`.** Compiles; the last debug
  build is installed on the phone and the bundled bridge runs (Settings showed "Update the IDE bridge" → Restart server).
  - Built: Jarvis on dsh (tasks with their own backend, Jarvis's own chat on dsh, dsh in every Jarvis tool's agent list,
    models / efforts / stop / read, dsh approvals in Jarvis's permission list, Jarvis settings offer dsh with its MCP
    setup step, Jarvis skill at `~/.dsh/skills`); skills (bridge `agentskills.go`: agent `dsh` = `$DSH_HOME/skills`,
    turned-off skills moved to `~/.antigem/disabled-skills/dsh` like AGY; Settings → DeepSeek Harness → Skills page;
    skills in dsh's "/" menu; a "/skill" message goes alone, dsh runs it as its own command); chat backups
    (`.dsh`, `.local/share/dsh/config.json` + `meta.json`, plugin `node_modules` left out; both scripts + ChatBackups);
    EGM names dsh's `subagent` tool; "Show earlier messages" chip at the top of a long dsh chat (40 turns load first);
    pet maker offers dsh; memory history names dsh; debug report lists dsh processes; all new texts in en.json.
  - Fixed after phone findings: `"logs": null` from a fresh bridge made dsh show "unavailable" (client now reads nulls
    as defaults); dsh's fallback chat title was the hidden context block (typed text now sent first); a listed chat
    with an unusable title showed as "New Chat"; a stopped command's card said "Failed"; a picture attached "From
    Files" showed only after dsh logged the message (now at once, and kept when the message is confirmed); a bare
    `@deepseek-ai/…` plugin name installed npm's newest version (fails "made for another version": now pinned to the
    installed dsh); `/permission` removed (not a command on Android: dsh mounts its presets only with a sandbox);
    `/goal` no longer runs on a tap; plan reviews moved from the question card to the approval panel (plan as
    markdown, Approve / Keep planning + note); model picker shows "OpenRouter" (not "openrouter").
  - Phone-tested OK: picture (model described it; picture shown in the chat, kept after reopening), title from the
    typed text, `/plan <task>` → plan review → Approve → file written, subagent (card, "finished" notice, "Open
    subagent chat"), `/compact` (summary card), model switch to an OpenRouter free model and back (dividers),
    reasoning High reaching dsh, MCP preset `network_mcp` (card "MCP: network_mcp · net_status", answer), skills
    (`/say-hello` in the menu and run; Skills page lists it; off / on moves the folder), plugin install from the
    official list (live pnpm log) and remove, browser access on → dsh's page in the app's browser on this chat → off
    again, dsh-only backup on the phone (360 KB, no `node_modules`).
  - **To test next (installed build has all fixes above):**
    1. Picture "From Files" shows in the bubble right when sent (the last screenshot showed it at once: confirm it
       stays when dsh's copy arrives, no flicker).
    2. Plan review in the approval panel: `/plan <task>` → panel with the plan rendered → "Keep planning" with a note
       (model revises) → Approve.
    3. Plugins: type `@deepseek-ai/dsh-subagent-codex` (bare name) → Install works (pinned to 0.2.2-rc.5) → Remove.
    4. Model picker chips say "OpenRouter"; `/` menu has no `/permission`; tapping `/goal` only inserts it.
    5. Jarvis on dsh: Jarvis is turned off on the phone (needs the user's OK to turn on): a task with agent `dsh`
       (`jarvis_task_start`), Jarvis's own chat on dsh, Jarvis MCP step for dsh in Settings → Jarvis.
    6. "Show earlier messages": needs a dsh chat with more than 40 turns (none on the phone yet).
    7. Restore of a dsh backup (`restore_chats --agents dsh`), and Settings → Chat backups listing dsh.
    8. Approvals: can't be produced on Android (no sandbox: dsh's bash and tools never escalate); the panel path
       is shared with plan reviews, so (2) covers its UI.
  - Test leftovers on the phone: `~/dsh-p2test/picture.png`, `hello.txt`, skill `~/.dsh/skills/say-hello`, MCP server
    `network_mcp` in dsh's settings, new dsh test chats. Nothing committed.
- 2026-12-04 (evening): **fixes after the user's phone test, all phone-tested on `ai.antidev`** (bridge pushed by hand
  and in the debug APK):
  - `/compact`, `/plan`, `/goal`, skills, subagents (and bash/file tools) were missing in app chats while **browser
    access is on**: dsh's web bundle moves them into agent presets, which only its web UI mounts. The companion plugin
    now mounts the chat's preset (or dsh's default) on `agent/created` for chats the SDK opens. With the web bundle on,
    approval and question requests were also held for browser pages; the plugin re-sends them without the chat's scope
    for app chats, so they reach the app.
  - **Approval modes** (replaces "full access only"): Ask first (default) / Auto-accept edits / Full access, per chat,
    the last pick is the default for new chats; Settings → DeepSeek Harness → Permissions sets the default. Bridge
    `approvals.go` (`antigem/approvals.json`, `GET/POST /api/dsh/approvals`), the plugin's `tools/pre-execute` gate
    answers "ask" and dsh's own approval request reaches the app. "Always allow <tool> in this chat" (allow list per
    chat). Reads/searches/todos/questions never ask. dsh pins subagents to policy "never": a subagent's gated call is
    denied with a clear reason and the main agent asks instead.
  - Chat UI: Code/Plan picker chip (was a toggle), Approvals chip, the context chip opens the same Context window dialog
    as the other agents (breakdown + Compact now with confirmation), live "Summarizing context…" card and Stop while
    compacting (Stop cancels dsh's compaction; shown as one "Compaction stopped." line), "Starting DeepSeek Harness…"
    line under the prompt while dsh starts (stays until the model answers, at most 10 s after the start), answered
    `ask_user_question` keeps its Q/A card, "Keep planning" no longer counts as a failed step, a reply's duration counts
    from the turn start (the first step's thinking was missing), Browser dialog shows its progress in the button.
  - Plugins page: the bridge keeps the last plugin list (`antigem/plugins-list.json`, per dsh version + profile) and
    answers it at once with `cached: true` while dsh starts in the background; the page reads the live list when dsh runs.
  - Shared (all agents): summary cards of agents that keep their own summary (Claude, Codex, OpenCode, dsh, On-device)
    are read-only (Edit/Delete only changed the app's Antigravity list, so they did nothing there); a streaming summary
    message shows the summarizing card; adding a skill from GitHub failed to parse `"replaced": null` (app + bridge
    fixed); agent order everywhere: … Codex, DeepSeek Harness, On-device (enum order).
  - Not tested by me: picture "From Files" flicker, Jarvis on dsh (Jarvis off), "Show earlier messages" (no 40+ turn
    chat), backup restore, real phone browser.
- 2026-12-04: x86_64 build and Ubuntu chroot runtime: DeepSeek Harness is greyed out in the agents picker (Settings →
  Agents and the first-run screen, `AgentSelector`); tapping it explains it comes in a future version (added only if
  users ask on GitHub). One already on can still be turned off. The bridge's own x86_64 install refusal stays.
- Later: install speed (6 min is too long). Ideas to measure on the phone: a pinned lockfile + `npm ci` (skips
  resolving ~670 packages), pnpm with `node-linker=hoisted`, or the bridge downloading the pinned tarballs in
  parallel and unpacking them itself.
- Study copy on the phone: `ai.antidev` `~/dsh-study` (dsh 0.2.2-rc.5, ~1.4 GB, test keys). Delete when not needed.

## Next

Bridge and app phases 4–6 are written, compile and are mostly phone-tested. Next: the "To test next" list in the
2026-12-04 (later) status entry above, then phase 7 (chroot) and 8 (x86_64).
