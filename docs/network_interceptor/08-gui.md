# 08 · GUI: the Network page (as built, 2026-11-28)

A native Compose page of the app, like Chat, IDE, Notes and Files (`AppViewMode.NETWORK`, in the floating switcher, the
page overview and Settings → Appearance → switcher items). The earlier idea of a web UI served by the engine was dropped:
native lists scroll faster, and the page uses the app's theme, `L` texts, overlay and notification.

The page and the agents (`network_mcp`) use the **same engine and the same state**: what an agent changes (capture
apps, rules, scripts, breakpoints, sessions) shows on the page at once through the live stream, and the other way round.

## Files

| Where | What |
|---|---|
| `data/netcap/NetcapApi.kt` | the engine's `/v1/ui/*` JSON API + the live stream (SSE), models (`NetRow`, `NetFlow`, `NetPaused`, …) |
| `data/netcap/NetStore.kt` | one store for the page and the bubble: rows of the current filter (window of 6,000, paging), state, paused list; live only while someone watches (`watch`/`unwatch`) |
| `data/netcap/NetApps.kt` | installed apps (picker) and cached app icons |
| `ui/netcap/NetworkScreen.kt` | the page: its own back stack (`NetDest`, slide transitions), top bar with the apps button ("2 apps"), tab chips, a round Start/Stop floating button (icon only, 100 dp above the bottom, main tabs only), engine download/start card |
| `ui/netcap/NetTraffic.kt` | list: filter box (filter language + help sheet; its pause icon freezes the list, it doesn't pause the capture), chips, by host / by app, sort, follow live, multi-select, long-press actions; content types as icons (`{}` JSON…) |
| `ui/netcap/NetDetail.kt` | one flow as swipeable tabs (overview with a timing waterfall, request, response, messages); the tab, each side's part (Body/Headers…) and body view (Pretty/Text…) are remembered for the next flow (`DetailUi`, in memory); top bar: Edit & send + ⋮ |
| `ui/netcap/NetBody.kt` | body viewer read in pages: pretty / text lines (JSON colors, search, wrap), lazy JSON tree, hex, image; open in the IDE, copy, save |
| `ui/netcap/NetComposer.kt` | edit and send (method, URL, headers, query, body in the Sora editor ≤ 8 MB, original bytes, or a file of any size; repeat); shared editor parts |
| `ui/netcap/NetPaused.kt` | breakpoint queue (countdown, +60 s, continue / drop), "pause the next request", editor (apply, answer it, as it is, drop) |
| `ui/netcap/NetRules.kt` | rules list (on/off, hits), editor for every rule type, test on stored flows, variables |
| `ui/netcap/NetScripts.kt` | scripts (on/off, errors, counts, logs, test, commands, new from a template, edit in the IDE) |
| `ui/netcap/NetTools.kt` | endpoint map, decoder, compare (diff), sessions, findings, DNS log, HAR / folder export |
| `ui/netcap/NetAppPicker.kt` | choose apps (icons, search, system apps, chosen first); while capturing, Apply restarts the capture |
| `ui/netcap/NetFloating.kt` | the capture bubble over other apps, minimize, last window used (below) |
| `ui/netcap/NetWindows.kt` | picture-in-picture params and content, `NetHandoff`, the missing-certificate dialog |
| `InterceptorActivity.kt`, `data/netcap/NetcapFeature.kt` | the separate Interceptor window; the on/off switch (below) |

## On/off switch (2026-11-29)

Settings → Network Interceptor starts with one switch, **off by default** (`data/netcap/NetcapFeature.kt`, pref
`feature_on`). Off: nothing downloads or starts (`NetcapManager.ensureStarted` refuses), and the feature shows nowhere
else. On: a Download card (the user presses it; no automatic download). `NetcapFeature.active` = on AND the engine was on
the phone once; only then: the page in the switcher / page overview / Appearance list (added to the switcher once,
`add_to_switcher`), the MCP presets in all 4 agent pages, a working `/network` (off: an MCP server with no tools,
`offMcpAnswer`), the bubble, the Interceptor icon. Turning it off stops the capture and the engine (`shutdown()`),
disables the icon and hides everything; engine, sessions, rules, scripts and the certificate stay.

## Back, the small window, the Interceptor window

- Page main screen: no back arrow. Back while capturing = minimize at once; not capturing = Back twice within 2 s.
  The top bar's picture-in-picture icon (while capturing) opens the small window right away, even when "Floating window
  when I leave" is off.
- `NetFloating.minimize`: "Display over other apps" allowed → the bubble (task to back); else Android picture-in-picture
  of `InterceptorActivity` (from the main app: it starts with `EXTRA_PIP` and the main task goes back; closing PiP then
  closes only that window, never MainActivity); else just to the background + a toast. Home in the main app without
  the permission shows only the notification (Android delays app starts for 5 s after Home).
- `InterceptorActivity` ("Interceptor", own task `.interceptor`, `supportsPictureInPicture`): the page alone; PiP is
  9:19 with Pause/Resume + Stop RemoteActions (`NetWindows.kt` `netPipParams`, `NetPipContent`); auto-enters on Home
  while capturing without the overlay permission (12+: setAutoEnterEnabled, 8–11: onUserLeaveHint). IDE / Ask AI /
  Settings go to the main app through `NetHandoff`. Home-screen icon = `.InterceptorAlias` (disabled in the manifest,
  `InterceptorLauncher`, switch in Settings).
- The bubble and the notification return to the window that showed the page last (`NetFloating.lastHost`,
  `Pending(host, dest)`).

## Floating bubble and notification

- While a capture runs and neither IDM window is on screen: a circle over other apps with the request count; ring
  green (capturing), amber (paused), red with a badge (breakpoints waiting). Drag, docks to the nearer side, long press
  hides it until the next capture. "Floating window when I leave" (⋮ menu, Settings) is only show / don't show (on by
  default); the menu line says which kind you get. Settings has the "Display over other apps" row (Allow / Change).
- Tapped: a panel, moved by dragging its top and resized by its corner (screen-pixel drags through
  `pointerInteropFilter`; size and place in prefs `panel_x/y/w/h`): **—** back to the dot, labeled Pause/Resume, Stop,
  Clear, Open, Hide; paused ones on top (Drop / Edit / Continue), then the latest requests.
- The capture notification has Pause/Resume and Stop; tapping it opens the Network page (also on a cold start, through
  `requestViewMode("NETWORK")`).
- App picker: no Done button; every tap is saved, and leaving it while capturing restarts the capture once with the
  new apps (`NetcapVpnService.restartWith`).

## Certificate section (Settings, `ui/settings/NetcapCertSection.kt`)

Status from `NetcapCert.trust` (SYSTEM / ROOT_THIS_BOOT / USER via `AndroidCAStore` "user:" aliases / NONE / NO_CERT),
then each way with what it does, works for, needs, undo: root (Install / Remove with a live log, Cancel, "Show the
commands", 30 s root-prompt and 120 s total limits, `NetcapCertTask` keeps running when the page is left; optional
"install again by itself after a reboot" = pref `cert_auto`, done in `startCapture`), by hand as a user certificate
(save to Downloads via MediaStore, Android 7–10 `KeyChain.createInstallIntent`, 11+ steps + open Security settings,
open Trusted credentials to remove), a `network_security_config` snippet for developers, share / copy the PEM.
Starting a capture with no certificate anywhere shows `CertMissingDialog` (Install / Start anyway / Don't ask again,
pref `cert_no_ask`).

## Body viewer, editing, export (2026-11-29)

- Lines are coloured off the main thread when each page of 200 loads; text selection is a toolbar toggle ("Select
  text", off by default: a selection area over a long lazy list made every frame slow). Measured on a 6.7 MB JSON in a
  debug build before the change: 50th percentile 53 ms, 90th 250 ms per frame (re-measure after).
- Video / audio bodies (`video/*`, `audio/*`, not HLS/DASH playlists, not cut): "Play" mode, the system VideoView from
  the decoded body file; first frame + controls at once; a body the phone can't play says so.
- Unfinished flows: "waiting 12 s" + spinner for a request without an answer, a green "open · 1 m 12 s" for a connection
  still in use (TCP / UDP / TLS passthrough / WebSocket / a streaming answer). UDP ends after 60 s of silence.
- The traffic list follows new rows while at the top by watching its own first visible index (rows that came while the
  page wasn't laid out used to stay hidden above until ↑ was tapped).
- Composer and breakpoint editor: the text editor takes bodies up to 1 MB (`EDITOR_MAX`); bigger ones are sent as they
  are, edited as a copy in the IDE (≤ 5 MB) or replaced by a file; Format / Minify run off the main thread.
- Row ⋮ / detail ⋮: Copy as cURL / Python (`/v1/ui/code`), Save to Downloads (request, response, bodies, HAR, .sh /
  .py with the body file next to it) into Download/IDM/Network via MediaStore, Save to APIs.
- Detail overview of a flow changed at a breakpoint: what changed + "Save as rule" (`/v1/ui/edits`, `/edits/rule`).
- Tools: Privacy report (device facts sent on open, root option for per-app Android IDs), Network conditions (subtitle
  shows "⚠ 3G" while on), Hosts.
- Breakpoint notification (channel `netcap_breakpoints`, heads-up only for new items, only while no IDM window is
  visible): Continue / Drop / Open (opens the paused item in the window used last).
- Quick Settings tile `NetcapTileService` (enabled only while the feature is active).
- Certificate, for browsers: Chromium browsers (Chrome, Brave, Edge…) ignore certificates added to the system store and
  trust only their own list + Android's user certificates. "Install for browsers" (root) writes the CA into
  /data/misc/user/0/cacerts-added (system:system, 644, misc_user_data_file); it survives reboots; no "network may be
  monitored" notice appeared on the OnePlus. Phone-tested 2026-11-29 with Brave: system store only = refused even for
  httpbin.org / example.com; with the user store = decrypted (one Brave update host still refuses: pinned). Firefox
  needs its own "third-party CA" setting. Full matrix (Brave / Chrome / Soul = WebView): system only ✗ ✗ ✗; user only
  ✓ ✓ ✓; both ✓ ✓(✗ once) ✗ — a system copy makes WebView (and at times Chrome) refuse, so for WebView browsers / apps
  keep only the user copy.
- Certificate: status checks for real (an install this boot that this newer process doesn't see = not installed); a
  successful root install also runs `net_capture reset_untrusted`; root module (Magisk/KernelSU/APatch zip built in the
  app, service.sh runs the same install after boot with `/system/bin/ps` because the root manager's BusyBox ps has no
  -P) also installs for the current boot. Phone-tested 2026-11-29: install log, module staging in
  /data/adb/modules_update, the boot script run by hand under Magisk BusyBox (78 namespaces), decryption after it.

## Engine API for the GUI (`netcap/internal/httpapi/ui.go`, `internal/service/ui*.go`)

All JSON, token as for the other routes. Errors `{"error": "…"}`.

| Route | Does |
|---|---|
| `GET /v1/ui/live?session=&q=` | SSE: `state` first, then `batch` ≤ every 150 ms: changed rows (running flows too), `removed`, `paused` (when changed), `state` (when changed), `gap` (reload) |
| `GET /v1/ui/state`, `/rows`, `/groups`, `/sessions` (+ POST) | lists (rows: compact, cursor paging; `total` −1 on later pages for non-SQL filters) |
| `GET /v1/ui/flow`, `/body?view=lines|hex|search|tree|file|raw`, `/messages`, `/message`, `/curl`, `/raw` | one flow; bodies read in pages from a decoded, line-indexed cache (64 MB LRU, big pretty forms in temp files); display lines ≤ 2,000 characters (`cont` marks continuations); `view=file` writes to `<session>/out/ui/` (not `out/bodies`, the AI's redacted copies) |
| `POST /v1/ui/mark`, `/delete`, `/send` | pin / color / note; delete or clear; send a full request (from a flow, overrides, body text / base64 / file of any size, repeat ≤ 1,000 × ≤ 16 at once; no AI rate limit) |
| `GET/POST /v1/ui/rules`, `/rules/enable|remove|test`, `/vars` | rules as JSON |
| `GET /v1/ui/paused`, `/paused/body`, `POST /paused/resolve|extend`, `/breaknext` | breakpoints: full header and body replacement (any size), answer, drop, more time, one-shot breakpoint |
| `GET /v1/ui/scripts`, `/scripts/logs`, `POST /scripts/enable|remove|new` | scripts |
| `POST /v1/ui/capture/pause` | pause/resume recording (start/stop stay with the app: it owns the VPN) |
| `GET /v1/ui/code?id=&lang=curl|python&inline_max=` | the request exactly as sent (secrets shown) as curl or Python `requests`: `{lang, code, body_file}`; a body that is not short UTF-8 text goes to `<session>/out/ui/f<id>-request-body.bin`; curl gets `-H 'User-Agent:'` / `'Accept:'` (and with a body `'Content-Type:'`, over 1 KB `'Expect:'`) when the app sent none, so curl adds nothing of its own; HEAD is `-I` (`/curl` now gives the same curl) |
| `POST /v1/ui/save {id, what}` | `request` / `response` (raw HTTP message, body as on the wire), `request_body` / `response_body` (decoded, extension and MIME from the type), `har` (one flow) → `{path, name, mime}` in `<session>/out/ui/save/` |
| `GET/POST /v1/ui/hosts` | the hosts list (DNS override, 05): `{"hosts":[{host, ip, on}]}`, POST replaces it |
| `GET/POST /v1/ui/conditions` | network conditions (05): `{preset, latency_ms, down_kbps, up_kbps, loss_pct, presets:[{id, …}]}`; the state has `"conditions"` |
| `GET /v1/ui/edits?id=`, `POST /v1/ui/edits/rule {id, phase}` | what breakpoints changed on a flow (status, method, URL, headers added/removed/changed, body diff and JSON changes); one edit as an unsaved rule (05) |
| `GET /v1/ui/privacy?app=` | the privacy report (07) by app, also written as Markdown (`report_path`) |

Control channel to the app (besides `stats`, which now has `"paused": N`): `{"type":"paused","count":N,"items":[{id,
phase, method, url, app, expires_ms}]}` (`expires_ms` = unix ms when it continues by itself; newest first, ≤ 5) whenever the paused items change (200 ms debounce); the
app sends `{"type":"device_facts",…}` for the privacy report (07).

Tests: `netcap/internal/e2e/ui_test.go`, `features_test.go`.

## Tested on the phone (2026-11-28)

List with an old session and live traffic of the test app (600+ requests), detail (pretty JSON, tree, headers, query,
cookies), app picker, start/pause/stop, notification Pause/Resume, composer send + compare, the bubble and its panel over
the test app, a breakpoint opened from the bubble, edited (Format) and applied: the server got the changed body with the
right Content-Length. Rules (an agent's r1–r8) and scripts listed and editable.

## Not built yet

- Privacy report screen (Phase 6), findings as a proper list (now the MCP text), HAR import, saved filters, a Quick
  Settings tile, tablet two-pane layout.
- Bodies over 5 MB can't be opened in the IDE (its limit); the composer and breakpoints take them as a file instead.
