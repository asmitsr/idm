# 11 · Root capture ("Root (no VPN)")

Status (2026-11-29): **built and phone-tested** (engine tests pass; results under "Phone test"). Decided with the user: DNS option A (no DNS
redirect), IPv6 refused where the phone has no IPv6 NAT, uids below 10000 refused, the gaps in "Later" stay for later.

## Why

Android runs only one `VpnService` at a time. A user who already runs a VPN (WireGuard, Proton, a work VPN) can't
use the normal capture: starting ours turns theirs off. On a rooted phone the kernel can send the chosen apps' TCP
connections to the engine with `iptables` instead. That needs no tunnel and no `VpnService`, so:

- it works **next to the user's own VPN**: app → engine → (the user's VPN, when it covers IDM) → internet
- it is **faster**: the kernel does TCP on both sides; the engine gets finished streams (no gVisor packet work)

It is for VPN coexistence, speed and control. The scope stays as agreed: no pinning bypass, no TLS-fingerprint or
bot-detection evasion, no attack tools. **VPN mode stays the default** and needs no root; root mode is a choice in
Settings → Network Interceptor, offered only when `su` works.

## What the phone has (checked on the test phone, Android 16, kernel 5.10 GKI, OnePlus)

| Item | Result | What it means |
|---|---|---|
| `iptables` | 1.8.11 legacy, `-w` works | the normal tool, as root |
| IPv4 `nat` table, `OUTPUT` chain | exists, empty | REDIRECT of local apps' TCP works |
| IPv6 `nat` table | **missing** ("Table does not exist") | IPv6 TCP can't be redirected on this phone (GKI kernels have no IPv6 NAT) |
| matches | `owner`, `socket`, `conntrack`, `mark` … | per-app (uid) rules work |
| targets | `REDIRECT`, `REJECT`, `TPROXY` (v4 + v6), `MARK` | TPROXY is there for the later UDP / IPv6 step |
| `filter OUTPUT` | netd's and the vendor's chains (`oem_out`, `fw_OUTPUT`, `bw_OUTPUT`, `oplus_*`) | our jump goes first; netd may rewrite this chain when it restarts (see cleanup) |
| `netd` | runs as **root** | Android's own DNS lookups for apps leave from netd, not from the app (see DNS) |
| `setsid`, `nohup` | in /system/bin | the root watchdog can detach |
| ProtonVPN | installed | the coexistence test |

## How it works

```mermaid
flowchart LR
  APP["Chosen app (uid 10234)"] -->|"connect 1.2.3.4:443"| NAT["kernel: nat OUTPUT → antigem_netcap<br/>REDIRECT to 127.0.0.1:41234"]
  NAT --> L["engine: transparent listener<br/>for uid 10234"]
  L -->|"SO_ORIGINAL_DST = 1.2.3.4:443"| H["intercept.HandleTCP<br/>(same TLS/HTTP/WS/gRPC/flows)"]
  H -->|"engine dials 1.2.3.4:443<br/>(IDM's uid: never redirected)"| VPN["user's VPN (if any)"] --> NET["Internet"]
  WD["root watchdog (sh)"] -.->|"engine gone → remove all rules"| NAT
```

1. The user picks apps and presses Start (or an agent, or the tile: all go through `NetcapVpnService.startCapture`,
   which picks the mode).
2. The app looks up each app's uid and asks the engine (control channel) to open **one listener per uid** on
   `127.0.0.1:<random port>`.
3. The app runs one root script: remove any old rules, add the new ones, start the watchdog, check everything is in
   place. Only then the capture counts as started.
4. The engine accepts a redirected connection, reads where it was going (`SO_ORIGINAL_DST`), and calls the same
   `Engine.HandleTCP` the VPN and proxy ingresses use. Flows, rules, scripts, breakpoints, MCP and the GUI don't change.
5. Stop: the app tells the engine to close the listeners and runs the cleanup script. If anything dies on the way, the
   watchdog cleans up (next section).

### Which app made a connection

The prompt's idea (the control channel's `owner(proto, src, dst)`) **does not work** in root mode:
`ConnectivityManager.getConnectionOwnerUid()` is only allowed for the *active VPN app*, and `/proc/net/tcp*` and
netlink `sock_diag` are closed to apps since Android 10 (the engine runs as the app). Reading `/proc/net` through `su`
would mean a root shell per connection.

So the rules give each captured uid **its own port**: `--uid-owner 10234 -j REDIRECT --to-ports 41234`. The port the
connection arrived on is the owner: exact, free, no lookup. A uid that several packages share (`sharedUserId`) is one
port and shows the first chosen package, the same as VPN mode (`addAllowedApplication` works by uid too).

## The rules

All rules live in our own chain `antigem_netcap` (in `nat` and `filter`, IPv4 and IPv6), reached by one jump at the top
of `OUTPUT`. `SELF` = IDM's uid, `U1…` = the chosen apps' uids, `P1…` = their ports.

```sh
# IPv4 nat: the chosen apps' TCP goes to the engine
iptables -w -t nat -N antigem_netcap
iptables -w -t nat -A antigem_netcap -o lo -j RETURN
iptables -w -t nat -A antigem_netcap -d 127.0.0.0/8 -j RETURN
iptables -w -t nat -A antigem_netcap -m owner --uid-owner $SELF -j RETURN      # the engine itself: never a loop
iptables -w -t nat -A antigem_netcap -p tcp -m owner --uid-owner $U1 -j REDIRECT --to-ports $P1
iptables -w -t nat -I OUTPUT 1 -j antigem_netcap

# IPv4 filter: QUIC refused at once (apps fall back to TCP + TLS, which the engine decrypts)
iptables -w -N antigem_netcap
iptables -w -A antigem_netcap -p udp --dport 443 -m owner --uid-owner $U1 -j REJECT --reject-with icmp-port-unreachable
iptables -w -I OUTPUT 1 -j antigem_netcap

# IPv6 without a nat table (this phone): the chosen apps' IPv6 TCP gets a reset, so they use IPv4 (captured)
ip6tables -w -N antigem_netcap
ip6tables -w -A antigem_netcap -o lo -j RETURN
ip6tables -w -A antigem_netcap -p tcp -m owner --uid-owner $U1 -j REJECT --reject-with tcp-reset
ip6tables -w -A antigem_netcap -p udp --dport 443 -m owner --uid-owner $U1 -j REJECT --reject-with icmp6-port-unreachable
ip6tables -w -I OUTPUT 1 -j antigem_netcap
# IPv6 with a nat table (some phones): REDIRECT like IPv4 instead of the reset; the engine also listens on [::1]:P
```

- QUIC: a `REJECT` in `OUTPUT` drops the app's own packet, so its `sendto` fails at once with `EPERM` (VPN mode gives
  "port unreachable" instead). Both are immediate; Chrome sent one QUIC packet and used TCP for the rest (phone test).
- The IPv6 reset is what VPN mode does for an IPv6 server it can't reach. Without it apps on dual-stack Wi-Fi would
  send much of their traffic over IPv6 past the capture.
- Only TCP is redirected in this step. Other UDP of the chosen apps goes out directly and isn't listed.
- uids below 10000 (root, system, phone…) are refused in root mode: redirecting `system_server`'s traffic is too risky.
  VPN mode still takes them.

## Cleanup (the main risk)

If the engine dies while the rules stay, the chosen apps' new connections go to a closed port: they lose the network
until the rules are gone. Every way out must remove them. Layers:

| # | Layer | Covers |
|---|---|---|
| 1 | **Normal stop**: the app closes the engine's listeners, then a root script removes the jumps and chains | Stop button, notification, tile, agent, picker restart, feature switched off |
| 2 | **Watchdog** (root `sh`, detached with `setsid`, moved out of the app's cgroup, `oom_score_adj -1000`): checks every second that the engine process is still the same one (PID **and** its start time from `/proc/<pid>/stat`, so a reused PID doesn't count) and that the marker `/dev/antigem_netcap/on` exists; else removes everything and exits. It also cleans up on TERM / HUP / INT. Every 5 s it puts our `OUTPUT` jumps back if netd rewrote the chain. | engine crash, `kill -9`, app killed, force-stop, app update/reinstall, low memory |
| 3 | **No watchdog, no rules**: the start script checks the watchdog runs before it reports "started"; any failed step removes everything it added and fails the start | half-done starts |
| 4 | **Start always cleans first**: old jumps (also duplicates), chains and an old watchdog (its PID checked against its command line before `kill`) go before new ones are added | leftovers from anything |
| 5 | **Next app start**: the app remembers "root rules may be on" with the boot time; after an unclean end (layers 1–2 didn't clear it) the next start of IDM runs the cleanup once, quietly | a watchdog that was killed too |
| 6 | **Reboot**: iptables rules don't survive it; the state folder is in `/dev` (tmpfs), so no stale PID files | everything |
| 7 | **"Clear root rules"** button (Settings → Network Interceptor, capture card; shown in Root mode, or when layer 5 couldn't clear them, with a red warning; hidden while a capture runs): runs the stop script whatever the app remembers | layer 5 failed (root denied), IDM's data cleared or the app reinstalled while rules were left |

Why the watchdog leaves the app's cgroup: with KernelSU the `su` process is a child of the app; force-stop kills the
app's whole process group, which would kill a watchdog still in it. With Magisk the root shell already comes from
`magiskd`; moving it is harmless.

The window after a crash is about one second (new connections fail during it; open ones were already gone with the
engine).

State on the phone (root only, `0700`): `/dev/antigem_netcap/{on, wd.pid, wd.sh, wd.log}`.

## DNS (different from the plan)

The plan was to redirect the apps' DNS (udp/tcp 53) so lookups still show. On Android that mostly can't work per app:
apps don't send DNS themselves; they ask Android's resolver, and **netd sends the query as root** (checked: netd runs as
root). iptables' owner match sees uid 0 for every app's lookups, so a rule can't tell which app asked.

| Option | What it gives | Cost |
|---|---|---|
| **A. No DNS redirect (recommended)** | names come from TLS (SNI) and HTTP (`Host`), which every HTTPS/HTTP flow already has; raw TCP without a name shows the IP | lookups aren't listed in root mode |
| B. Redirect every DNS query on the phone (netd's) | an IP → name map for all connections | the whole phone's DNS depends on the engine; we'd record other apps' lookups (against "only the chosen apps"); can't say which app asked |
| C. Redirect only UDP 53 the chosen apps send themselves (apps with their own resolver) | their lookups listed | REDIRECTed UDP has no `SO_ORIGINAL_DST`, so the engine can only forward them to the phone's DNS servers, not the server the app chose; rare apps only |

TCP 53 from the chosen apps is caught by the TCP rule anyway (shown as raw TCP, as in VPN mode). Full UDP with the
original destination (TPROXY) is the later step, and would make C correct.

## Engine changes (Go)

| File | Change |
|---|---|
| `internal/ingress/transparent/transparent.go` (new) | `Start(ctx, Config)`: one listener per uid group on `127.0.0.1:0` (and `[::1]` on the same port when it can); accept → original destination → `Meta{App, UID, Client, Ingress: "root"}` → `Engine.HandleTCP(conn, Target{Addr, Host, Port})`. Refuses a connection whose original destination is a loopback address or the listener itself (another app connecting to the port directly, not redirected). Host = the engine's IP → name map when known, else the IP (TLS SNI / HTTP Host fill it in later, as now). Reports a listener that dies. |
| `internal/ingress/transparent/origdst_linux.go` (new) + a stub for other systems | `getsockopt(SOL_IP, SO_ORIGINAL_DST)` for IPv4, `getsockopt(SOL_IPV6, IP6T_SO_ORIGINAL_DST)` for IPv6 (no root needed). The PC builds (macOS, Windows) get a stub. |
| `internal/ingress/transparent/transparent_test.go` (new) | a direct (not redirected) connection is closed without dialing anything; with a test hook for the original destination, a connection runs through `HandleTCP` to a local server and shows up as a flow with App, UID and ingress "root" |
| `internal/control/control.go` | new messages `transparent` (start: stops the tunnel if one runs; replies with the ports) and `transparent_stop`; `tun` stops a running transparent capture; sends `transparent_failed` when a listener dies; closes it when the channel ends |
| `internal/service/service.go`, `status.go` | `CaptureState.Mode` (`"vpn"` / `"root"`, JSON `mode`); `net_status` says "mode: root (iptables, no VPN)"; network conditions say that packet loss needs VPN mode |
| `internal/intercept/engine.go` | comment only: `Meta.Ingress` can be `"root"` |

Messages (JSON lines, as the others):

```json
→ {"type":"transparent","id":7,"groups":[{"uid":10234,"apps":["com.example.app"]}],"v6":false}
← {"type":"reply","id":7,"ports":[{"uid":10234,"port":41234,"v6":false}]}
→ {"type":"transparent_stop"}
← {"type":"transparent_failed","error":"…"}
```

The app always sends `"v6": true`: the engine then also listens on `[::1]` at the same port where it can (`"v6"` in
each port says so). The root script checks whether the phone has an IPv6 nat table (`ip6tables -t nat -S OUTPUT`) and
REDIRECTs IPv6 only then (and only for ports with `"v6": true`); else it refuses the apps' IPv6 TCP.

## Android changes (Kotlin)

| File | Change |
|---|---|
| `data/netcap/NetcapRootCapture.kt` (new) | mode pref (`capture_mode` = `vpn` / `root` in `netcap_prefs`), "is root there", uid lookup and grouping (refuse < 10000 and IDM), `start` / `stop` / `stopAsync` / `cleanupIfStale` (one mutex: root scripts never overlap), the scripts (start, stop, watchdog; script file `cache/netcap-capture.sh`) and their previews for the page. Stop order: the rules go first, then the engine closes its ports (they pass traffic unrecorded meanwhile), so apps never hit a closed port on a normal stop |
| `data/netcap/NetcapCert.kt` | `runRoot`, `exec`, `rootFailure` and the `GRANTED` marker become `internal` (no change in what they do) so root capture uses the same su runner: global mount namespace, live log, root-prompt timeout, cancel |
| `data/netcap/NetcapManager.kt` | keeps the engine's PID from its `hello` (`enginePid`); `startTransparent(groups)`, `rootStarted`, `rootStopped` (sends `transparent_stop`); `transparent_failed` stops the capture |
| `data/netcap/NetcapVpnService.kt` | `startCapture` picks the mode: root skips the VPN consent and `establish()`; `begin()` calls `NetcapRootCapture.start` instead of the tunnel; `shutdown()` runs the root cleanup (off the main thread); the notification says "no VPN" in root mode. The service stays the one foreground service for both modes (keeps the app alive, notification, Pause/Stop, bubble, stats) |
| `data/netcap/NetcapFeature.kt` | `init` (MainActivity start) calls `NetcapRootCapture.cleanupIfStale` (layer 5) |
| `ui/settings/NetcapSettingsScreen.kt` | in the capture card: "Capture method: VPN · Root (no VPN)" (root shown only when su is there; choosing it asks for root once; locked while a capture runs), a short hint per mode, "Show commands" with the exact script, the VPN note follows the mode |
| `assets/i18n/en.json` | the new texts under `netcap.*` |

No change: NetworkScreen, tile, bubble, picker and the MCP all start through `NetcapVpnService.startCapture`, so they
use the chosen mode. Agents can't switch the mode (it is the user's setting, like the certificate); `net_status` shows it.

## Root mode vs VPN mode

| | VPN (default) | Root (no VPN) |
|---|---|---|
| needs | nothing | root |
| next to the user's VPN | no (one VPN only) | yes |
| TCP | gVisor in the engine | kernel; faster, less CPU |
| QUIC | refused | refused |
| IPv6 | captured | redirected where the phone has IPv6 NAT; else refused so apps use IPv4 |
| DNS lookups listed | yes | no (option A); names still from SNI / Host |
| other UDP | relayed and listed | goes out directly, not listed (TPROXY later) |
| unreachable server | the app's connect fails at once (it can try the next address) | the app connects, then the engine closes it when its own dial fails |
| network conditions | offline, latency, bandwidth, loss | offline, latency, bandwidth (no packets, so no loss) |
| hosts list | applies (DNS answers + IP → name map) | doesn't change the apps' connections yet (no DNS seen); a later step can apply it by SNI / Host |
| if IDM dies | Android removes the VPN | the watchdog removes the rules (≈1 s) |

## Tests

- Engine: `cd netcap && GOTOOLCHAIN=local go vet ./... && go test ./...` with the new unit tests.
- Phone (debug build): mode Root, `netcap/testapp` `all` against the test server; expected differences: the IPv6 test
  (refused on this phone), UDP and DNS not listed. Load test (4,000 requests at 200/s) for CPU against VPN mode.
- Next to a VPN: ProtonVPN on (the user logs in), root capture on, the test app's traffic shows and goes through Proton.
- Cleanup: after Stop no `antigem_netcap` in `iptables -S` / `-t nat -S` / `ip6tables -S`; `kill -9` the engine → rules
  gone within ~2 s and the test app works again; `am force-stop ai.antidev` → same; start twice → one jump only; kill
  the watchdog with `-9`, then `am force-stop` + start IDM → layer 5 cleans up.

## Phone test (2026-11-29, OnePlus, Android 16, Magisk)

- `netcap/testapp` `all` in root mode: **31/32**. The one failure is `quic`: it expects VPN mode's
  `PortUnreachableException` and gets `EPERM` from `sendto` (5 ms), see above. `ipv6` passes (refused in 2 ms, fast
  failure is OK); `udp` passes (goes out directly, not listed); 20 MB download, 5 MB upload, h2, h2c, gRPC, WebSocket,
  SSE, raw TCP, the CA-refusing client (passthrough) all pass. Flows carry the right app (per-uid port).
- VPN mode after the change: 32/32 (no regression).
- Load, 4,000 requests at 200/s, 0 failed in both modes: engine CPU **13.6 s in 23 s (root)** vs **17.3 s in 21 s
  (VPN)**, about 21% less; p50 14 vs 13 ms. TLS and HTTP are most of the cost, not the TCP stack.
- Chrome captured in root mode: one QUIC packet refused (rule counter 1), 21 TCP connections redirected, pages load
  (Chrome showed "not decrypted": it needs the user store, as the cert matrix says).
- Cleanup: Stop → 0 rules, 0 jumps, watchdog gone. `kill -9` the engine → rules gone in 400 ms (the app's own stop
  was faster than the watchdog). `am force-stop ai.antidev` → the watchdog (out of the app's cgroup, survived the
  force-stop) removed everything ~1 s later ("the engine is gone"). Two starts in a row → one jump per table, one
  watchdog, two apps on two ports. A jump deleted by hand → put back within 5 s. Watchdog `kill -9` + force-stop →
  rules stay → the next IDM start removed them (layer 5). No tunnel exists during a root capture.
- "Clear root rules" (layer 7): a leftover chain + jump added by hand → pressed the button (adb tap) → 0 rules,
  "Cleared: no root capture rules are left." The red "didn't end cleanly" warning shows only when layer 5 fails, not
  tested.
- Not tested: next to ProtonVPN (the user skipped it), the settings page by hand (see the checklist in NEXT.md).

## Later

- A restart with other apps while a root capture runs (the picker) replaces the engine's ports before the script
  replaces the rules: about a second where new connections of the old apps fail. Fine for now.

- UDP through TPROXY (IPv4 + IPv6): full UDP and DNS with the original destination; needs a fwmark `ip rule` and a
  route to `lo`, which touches Android's policy routing, so it gets its own design.
- IPv6 on phones without IPv6 NAT through the same TPROXY path.
- Hosts list by SNI / Host in root mode.
