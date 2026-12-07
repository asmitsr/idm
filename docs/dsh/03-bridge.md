# 03 · Bridge: `agy_ide_bridge/pkg/dsh`

Rewritten from the old branch's design (`git show f5e59dea:agy_ide_bridge/pkg/dsh/…`), which was sound. What changes
is marked **new**.

## Files

| File | What |
|---|---|
| `manager.go` | the dsh process, JSON-RPC client, event buffer, pending questions/approvals, Stop |
| `install.go` | install/update/remove job (02-runtime.md); **new:** Termux `pkg` deps, pinned version, sharp wasm, fixes + checks |
| `runtime.go` | command line, env, generated files (preload, companion plugin, patch, reader, launcher); **new:** no glibc Node |
| `config.go` | config.json (keys 0600), provider catalog, **new:** custom OpenAI-compatible providers, MCP validation |
| `sessions.go` | chat list and transcripts read from `~/.dsh` without dsh running; **new:** paged transcript |
| `handlers.go` | HTTP + WebSocket routes |
| `dsh_test.go` | unit tests (patch text, config, routes, chat list from a fake `~/.dsh`) |

`glibc_android.go`, `glibc_other.go` and `glibclibs/` are **not** carried over.

## Process

- **One `dsh --profile sdk` for all chats**, started on first use (`Ensure`), 11–16 s; `initialize` with the
  configured provider/model/effort/maxTokens, `approvalRequests: true`, `capabilities.userQuestions: true`.
- Restarted when provider keys or the patch change (dsh reads them at start); a running turn is warned about first.
- `shutdown` RPC on stop (flushes sessions), then SIGTERM/SIGKILL of the process group (MCP servers, shells).
- stderr kept as the last 300 lines for the status page / Troubleshoot.
- **Saved chats are resumed before use:** any call naming a session this process does not own yet goes through
  `session/resume` first (else dsh answers "already exists"). Same as the old `ensureLoaded`. Subagent sessions
  cannot be resumed on their own (their root is resumed).

## Events to the app

- Every notification and server request goes into one **sequence-numbered buffer** (20 000 events / 48 MB);
  `GET /api/dsh/ws?since=N` replays from N, then streams. On reconnect the app asks from its last seq; if the buffer
  lost it, the app reloads the chat from disk.
- Dropped before buffering: `request/header`, `system/message`, `developer/message` (system prompt, tool schemas).
  **Kept (new):** `request/context` (it carries the context window for the meter; the old branch dropped it).
  `assistant/message.data.stream` and `assistant/attempt.data.stream` are removed (often larger than the message).
- **Live-only frames** (not buffered, not replayed): the companion plugin's stream batches, sent as
  `{"type":"bridge_live","data":{"method":"antigem/stream","params":{"items":[…]}}}`.
- State frames: `bridge_state {event: attached | starting | spawned | exited | installed, pending[], statuses{}, next_seq,
  buffer_start, error?}`.
- Pending `approval/request` / `user-question/ask` wait in the bridge until answered (`POST /requests/{key}/reply`),
  so a second device sees them; answered → `antigem/request-resolved {key}` to everyone. `user-question.cancelled`
  removes the pending one.

## Companion plugin v2 (`antigem-dsh-control.mjs`, loaded through the patch)

Unix socket `ANTIGEM_DSH_CONTROL`, newline JSON `{id, method, params}` → `{id, result | error}`. Uses dsh internals,
so every method is re-checked when the pinned version changes.

| Method | What | Status |
|---|---|---|
| `ping`, `live` | alive check, loaded session ids | as old |
| `cancel {sessionId}` | `agent.cancel({kind:"user"})` **and new: kill the session's running jobs** (`ctx.get("jobs").list(owner)` → `kill(jobId, owner, "stopped from IDM")`, the same call dsh uses when a chat is archived) | changed |
| `killJob {sessionId, jobId}` | stop one background shell (job cards get a stop button) | **new** |
| `setModel {sessionId, provider, model, reasoningEffort?}` | `agent.model.select` | as old |
| `currentModel {sessionId}` | | as old |
| `setEnv {vars}` | change keys without a restart where dsh allows it | as old |
| `models` | every provider's models with `input`; **new:** reasoning levels and context window from the model metadata | changed |
| `subscribe` | live stream: `start`, `text`, `reasoning`, `block`, `end`, **new: `tool {callId, name, argsSoFar}`** from `tool-call-delta` (throttled, args capped ~2 KB) | changed |

Later (optional, 04-chat.md § Approvals): `ask` hook for an app-side "Ask before running" mode.

## Profile patch (`antigem.patch.yml`, rewritten on every start)

- `session-title-llm` enabled (the SDK profile turns titles off). Option in settings to turn model titles off (one
  extra request per chat; matters on rate-limited keys).
- `llm-pi-ai` providers: every built-in provider with a key, the selected one, and **every custom provider**
  (`displayName`, `apiKeyEnv: ANTIGEM_DSH_KEY_<ID>`, `api`, `baseURL`, `compat`, `models[]`). The study's Sail entry
  is the template (01-study.md § Providers).
- Android: `sandbox-policy {mode: danger-full-access}`, `approval {policy: ask}`, `permission.presets {full:
  {sandbox: danger-full-access, approval: ask}}`. Chroot: same at first (bubblewrap/Landlock availability to test).
- `insert`: the companion plugin, and one `@deepseek-ai/dsh-mcp-client` entry per enabled MCP server
  (`{serverName, transport: stdio|streamable-http, command/args/env | url/headers}`).

## Config (`config.json`, kept by the bridge)

```json
{
  "provider": "deepseek-official", "model": "…", "reasoning_effort": "medium", "max_tokens": 32768,
  "permission": "full",
  "keys": {"DEEPSEEK_API_KEY": "…", "OPENROUTER_API_KEY": "…", "ANTIGEM_DSH_KEY_SAIL": "…"},
  "custom_providers": [
    {"id": "sail", "name": "Sail", "base_url": "https://api.sailresearch.com/v1", "api": "openai-completions",
     "compat": {"supportsStore": false, "supportsReasoningEffort": true},
     "models": [{"id": "deepseek-ai/DeepSeek-V4.1-Flash-1017", "name": "DeepSeek V4.1 Flash", "context": 1048576,
                 "max_tokens": 384000, "images": true, "efforts": ["none","low","medium","high","max"]}]}
  ],
  "mcp": [{"name": "rea", "transport": "stdio", "command": "…", "args": [], "env": {}, "disabled": false}],
  "model_titles": true
}
```

- Keys are never sent back to the app (`keys_set` names only), file mode 0600.
- Custom provider ids: `[a-z][a-z0-9-]{0,31}` (dsh refuses other route ids for sign-in records).
- "Fetch models" for a custom provider: the bridge calls `GET {base_url}/models` with the key and returns candidates
  (dsh does the same for unknown routes); the user picks which to add.

## Chats on disk

- `GET /sessions`: every folder under `~/.dsh/sessions/*/*` with a log, newest first; title, model, token totals,
  context pressure, todos, plan/goal state from the projection cache; origin/parent from the log's first line (read
  with the reader script, cached per id); our own titles/archive flags from `meta.json` + dsh's archived list;
  `running`/`loaded` from the live process. Subagent chats carry `parent_session`.
- `GET /transcript?session=ID[&tail=N|&after_seq=S]` (**new: paging**): streams the reader's JSON lines as one array.
  `tail` = only the last N user turns (for long chats), `after_seq` = only events after S (resume after reconnect).
  The reader script reads the zstd log once; the bridge cuts by turn boundaries.
- Image files: `GET /attachment?sha256=…` (**new**) serves `~/.dsh/attachments/v1/objects/<2>/<sha>` (webp) so history
  can show sent images; path checked to stay inside the attachments folder. (Or reuse the generic raw-file route if it
  can reach `~/.dsh`.)
- Rename/archive/delete as the old branch (`meta.json`; delete removes the folder and its projection cache; a running
  chat is cancelled first).

## HTTP routes (`/api/dsh/…`, same auth as the other agents)

| Route | What |
|---|---|
| `GET /status` | installed version, pinned version, node version, deps ok, running/starting, error, recent log, presets |
| `POST /start`, `/restart`, `/stop` | process control |
| `POST /rpc {method, params, timeout_ms?}` | one SDK call (resume first when needed); `initialize`/`shutdown` are bridge-only |
| `GET /requests`, `POST /requests/{key}/reply` | pending questions/approvals |
| `GET /ws?since=N` | event stream |
| `GET /cli/job`, `POST /cli/{install,update,remove}` | installer |
| `GET/POST /config`, `POST /providers/fetch-models` | settings |
| `GET /models` | companion `models` (needs dsh running) |
| `POST /cancel {session_id}` | Stop (turn + jobs) |
| `POST /kill-job {session_id, job_id}` | stop one background shell |
| `POST /model {session_id, provider, model, reasoning_effort?}` | switch one chat's model |
| `GET /sessions`, `GET /transcript`, `GET /attachment` | chats on disk |
| `POST /sessions/{id}/rename|archive|delete` | chat actions |

`--no-dsh` answers every route with 503 `{disabled:true}` (as the other agents); `--dsh-bin` for a desktop `dsh`.

## Other bridge places

- `main.go`: flags `--dsh-bin`, `--no-dsh`; mux `/api/dsh/`; `StopAll` on exit (old diff is the template).
- `pkg/plugins/agentskills.go`: skills folder for `dsh` = `$DSH_HOME/skills` (dsh also reads `~/.agents/skills`).
- `pkg/memory/history.go` (~:380): dsh chats for agent memory.
- `pkg/handlers/debug_report.go` (~:325, :798): dsh status + log in the Troubleshoot report.
- Error sentinel `errNotInstalled` like `pkg/codex` and `pkg/opencode`, so the app shows "Install" instead of an error.
