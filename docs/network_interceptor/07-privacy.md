# 07 · Privacy

## A. Protecting what we capture

Captured traffic contains passwords, tokens, cookies and private messages.

1. **It stays on the phone**: app storage only. Never uploaded, never in crash reports or telemetry; the engine's log
   has no traffic content.
2. **Secrets are hidden from the AI by default**: `Authorization`, `Cookie`, `Set-Cookie`, `Proxy-Authorization`,
   API-key headers, and body fields named like password, secret, token or otp become `[hidden]` in MCP output and in
   the AI files.
   - A hidden value keeps a short fingerprint (`[hidden #a1f3]`), so the AI can still tell "same token in both
     requests".
   - The "Show secrets to AI" setting is off by default and shows a warning. `show_secrets` on a call only works when
     the setting is on.
   - The GUI shows everything, because it stays on the phone.
3. **The CA key**: one per install, encrypted with an Android Keystore key, decrypted only into engine memory, never
   sent over the API or MCP. Buttons: "Remove certificate", "Create new CA".
4. **The user stays in control**: "Allow agents to start capture" is off by default, so the first time an agent asks
   for an app, the app asks the user to confirm. The notification always shows what's being captured, with a Stop
   button.
5. **Banking and payment apps**: a warning when one is picked; they may detect it and lock the account.
6. **Cleanup**: a size cap per session, "Clear all", and an optional "delete when capture stops".

## B. Privacy report

What it looks for, per app and per host:

| Data | How |
|---|---|
| Device IDs | exact match with the real values from `NetcapDeviceFacts` (Android ID, advertising ID, model and build), also in base64, URL-encoded, md5, sha1 and sha256 form (apps often send hashes) |
| Installed apps list | a body holding many real package names (compared with the `QUERY_ALL_PACKAGES` list) |
| Location | latitude/longitude pairs, Wi-Fi network names |
| Email, phone number | patterns; masked in the report (`j***@gmail.com`) |
| Trackers | the host is on the tracker list (`data/trackers.json`, updatable; source and license chosen in Phase 6) |
| Weak transport | plain http, TLS 1.0/1.1, secrets in URLs |
| Timeline | what was sent in the first 10 s after launch, before the user did anything |

Output: a short summary for the AI, plus a full Markdown file in the session's `out/` folder with flow ids as proof.

```
com.some.app · 2 min · 184 flows · 11 hosts
HIGH  advertising ID → graph.facebook.com (22×), app-measurement.com (9×) · first at +1.2 s
HIGH  installed apps list (143 packages) → api.some.app /v2/device · f88
MED   Android ID (sha256) → api.some.app (4×)
LOW   plain http → img.some.app (images only)
full report: ~/.antigem/netcap/sessions/s5/out/privacy-com.some.app.md
```

### As built (first version, 2026-11-29)

`netcap/internal/privacy` (detectors, tracker table, report texts) and `internal/service/privacy.go` (reads a
session's flows). GUI `GET /v1/ui/privacy?session=&app=`, agents `net_privacy`.

- **Device facts** come from the app on the control channel: `{"type":"device_facts","ad_id","android_ids":{pkg: id},
  "model","brand","manufacturer","device","fingerprint","packages":[…]}` (any field may be missing). The engine keeps
  them in memory only (`Service.SetDeviceFacts`): never on disk, in logs, MCP output or reports; reports name the kind
  of data, not the value. Without facts the ID / device / installed-apps checks are skipped and the report says so.
- **What is read**: the request side of every flow (path and query raw and decoded, header values, the decoded text
  body up to 1 MB, the text messages an app sent on a WebSocket). The User-Agent is left out of the model/build check
  (every app's default one names them).
- **Device values**: the advertising ID (also upper/lower case and without dashes) and that app's own Android ID as
  is, URL-encoded, hex, base64, md5, sha1, sha256 (hex, and sha256 as base64); the build fingerprint the same way; the
  model as a whole word together with the brand or manufacturer = `device_info`.
- **Installed apps**: ≥ 10 of the phone's package names (not the app itself) in one request.
- **Location**: latitude/longitude pairs in one JSON object, query or form (`lat`, `latitude`, `*_lat` + `lng`, `lon`,
  `long`, `longitude`, …); precise = 3 or more decimals.
- **Email / phone**: patterns (also form-encoded), phone numbers as `+` + 8–15 digits or in fields named like phone,
  mobile, msisdn, tel; shown masked (`j***@gmail.com`, `+49*******12`).
- **Trackers**: `trackers.go`, ~210 domains written for IDM (company + category: ads, analytics, attribution,
  crash_reporting, engagement, social, ab_testing), matched by domain suffix; passthrough connections count too.
- **Weak transport**: plain http with a request body, Cookie / Authorization or Set-Cookie (local and private
  addresses left out), TLS 1.0/1.1, secrets in the query (token, access_token, api_key, apikey, key, password, secret,
  session, auth, `*_token`, `*_secret`, …, values of 6+ characters).
- **Early**: everything above that happened within 10 s of the app's first flow in the session (one `early` finding).
- **Third party** = not under the app's own domain, guessed from the package name (`com.spotify.music` → hosts whose
  site name is or contains `spotify`; private addresses count as own); with no app known, trackers only.
- **Severity**: high = ad ID / Android ID / installed apps / precise location / email / phone to a third party;
  medium = the same to the app's own servers, coarse location to a third party or precise to its own, model/build to
  a tracker; low = trackers contacted, model/build elsewhere, coarse location to the own servers, weak transport.
  `early` is medium when it includes a high finding, else low.
- **Output**: per app `{app, flows, hosts, duration_ms, findings: [{severity, kind, title, detail, hosts, count,
  first_ms, flows (≤ 20 ids)}], trackers: [{host, company, category, count}]}`; the Markdown report (table, one
  section per finding with flow ids, tracker hosts) goes to `<session>/out/privacy.md` or `privacy-<app>.md`.
- Not built yet: Wi-Fi names, a downloadable tracker list.

## C. Docs page

A page on the website: the data stays on the device, what goes to the AI, how hiding works, and that the tool is for
your own apps and your own traffic.
