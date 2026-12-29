# IDM Accounts Hub — Desktop (Windows / macOS / Linux)

একই সার্ভিসের একাধিক অ্যাকাউন্ট একসাথে, প্রতিটি সম্পূর্ণ আলাদা ব্রাউজার
প্রোফাইলে। / Several accounts of the same service at once, each in a fully
separate browser profile.

Providers: Muse, ChatGPT, Claude, Gemini, DeepSeek, Grok, Manus,
Perplexity, WhatsApp, Telegram. Add as many accounts per provider as you
like (e.g. "ChatGPT — Work", "ChatGPT — Personal"); each opens in its own
window and stays signed in independently.

## কেন Electron, Tauri নয়? / Why Electron, not Tauri? (deep analysis)

The whole product is one feature: **per-account profile isolation**. That
decides the stack.

| বিষয় / Criterion | Electron (chosen) | Tauri v2 |
|---|---|---|
| Per-account isolation | `session.fromPartition('persist:acct-<id>')` — a mature, documented API. Cookies, localStorage, IndexedDB and cache are physically separate per account, identical on Windows/macOS/Linux. | Uses the OS webview (WebView2 / WKWebView / WebKitGTK). There is no single cross-platform API that guarantees a separate **persistent** cookie/storage profile per account window; data-directory options are platform-specific and multi-webview support has been unstable. Isolation would behave differently — or silently not exist — per OS. |
| Provider compatibility | Same Chromium everywhere: WhatsApp Web, Telegram Web, Gemini etc. behave as in Chrome. | WKWebView (macOS) and WebKitGTK (Linux) lag Chromium; WhatsApp/Telegram/Gemini features can break there while working on Windows. |
| OAuth popups | `setWindowOpenHandler` can force sign-in popups into the **same** partition, so the login cookie lands in the right profile. | Popup/profile handling depends on the OS webview. |
| Size / RAM | Big: ~80–150 MB installer, more RAM per window. This is the real cost. | Small: a few MB, uses the OS webview. |
| Updates | Chromium is bundled — security fixes arrive by updating Electron; old builds keep an old Chromium. | Webview updates with the OS. |

**সিদ্ধান্ত / Decision:** isolation correctness beats installer size — a
multi-account hub whose accounts leak into each other on one OS is broken,
not small. Electron now; revisit Tauri if/when it ships a stable,
cross-platform per-webview persistent-profile API. (Alternatives considered:
separate Chrome profiles / `--user-data-dir` launchers — real isolation and
free, but no unified hub and a heavyweight profile per account; Firefox
containers — real isolation, but Firefox-only and not a desktop app.)

## কীভাবে আইসোলেশন কাজ করে / How isolation works

- Every account gets partition `persist:acct-<uuid>`; its window is created
  with that session (`src/main.js`, `openAccount`).
- Sign-in popups are forced into the same partition; non-https navigation
  and popups are refused. Permissions are denied by default except
  media / notifications / clipboard-write (needed by WhatsApp/Telegram).
- **Passwords are never seen or stored by this app.** You sign in on the
  provider's own page; only the provider's cookies live in the partition.
  `accounts.json` (in the OS app-data folder) holds only
  `{ id, label, providerId }`.
- Deleting an account wipes its partition (`clearStorageData`), including
  the saved login.

## চালানো / Run (development)

Needs Node.js 18+.

```bash
cd desktop
npm install
npm start
```

## Windows .exe বানানো / Build the Windows .exe

Build on Windows (cross-building from Linux needs Wine and is not
recommended):

```powershell
cd desktop
npm install
npm run dist:win
```

Output in `dist\`: an NSIS installer (`IDM Accounts Hub Setup … .exe`) and a
portable `.exe` that runs without installing.

- The build is **unsigned** (code-signing certificates cost money), so
  Windows SmartScreen will warn on first run: "More info → Run anyway".
  That is expected for an unsigned open-source build, not a virus verdict.
- Free release route (free-for-dev principle — this app needs no server,
  database or paid service at all): publish the source in a public GitHub
  repo and build the .exe with GitHub Actions' free Windows runners for
  public repositories, attaching the installer to a GitHub Release.

### GitHub Actions দিয়ে .exe / .exe via GitHub Actions (no Windows PC needed)

Workflow: `.github/workflows/build-windows.yml` at the **repo root**
(it builds this `desktop/` folder on `windows-latest`: Node 20,
`npm ci` if `package-lock.json` is committed else `npm install`,
`npm run check` + `npm test`, then electron-builder NSIS + portable,
unsigned).

- Push to `main` touching `desktop/**`, or run it manually
  (Actions → "Build Windows (Accounts Hub desktop)" → Run workflow):
  both .exe files appear as a downloadable **workflow artifact** (30 days).
- Tag a release and push the tag — the same build attaches both .exe
  files to a GitHub Release:

  ```bash
  git tag desktop-v0.1.0
  git push origin desktop-v0.1.0
  ```

  The `desktop-v` prefix keeps desktop releases separate from Android
  release tags. Bump `version` in `desktop/package.json` to match the tag.
- Commit `desktop/package-lock.json` (run `npm install` once locally) so
  CI uses reproducible `npm ci` instead of a fresh resolve every build
  (and the npm cache lines in the workflow can then be enabled).
- App icon: `build/icon.png` (512×512) + `build/icon.ico` are generated
  placeholders (teal square, four account dots) from
  `scripts/make-icons.py`. Replace those two files with final artwork —
  no config change needed.

macOS / Linux:

```bash
npm run dist:mac    # .dmg — unsigned, right-click → Open on first launch
npm run dist:linux  # AppImage + .deb
```

## সীমাবদ্ধতা (সৎভাবে) / Honest limits

- Some providers (notably Google sign-in used by Gemini/ChatGPT) may refuse
  or challenge sign-in inside embedded browsers. The app strips the
  `Electron` token from the user-agent, which helps, but **no scaffold can
  guarantee** every provider's sign-in flow; test each provider you rely on.
- Each open account window is a Chromium renderer: many accounts open at
  once means real RAM use. Close windows you are not using; logins persist.
- This is a local app: no sync between computers, no cloud backup. Moving
  to a new PC means signing in again there.
- Use accounts within each provider's terms of service.

## ডিজাইন / Design

UI tokens come from the local **UI UX Pro Max** skill
(`--design-system "productivity desktop tool account manager minimal"`,
density 7, motion 2): Flat Design, teal primary `#0D9488`, orange CTA
`#EA580C`, light/dark semantic tokens, 44px targets, visible focus ring,
`prefers-reduced-motion` respected, no gradients/shadows. Its suggested
font (Plus Jakarta Sans) is used only if already installed — no webfont is
downloaded, so the app works offline and makes no extra requests; Bengali
falls back to Hind Siliguri / Noto Sans Bengali / system fonts.

## লাইসেন্স / License

GPL-3.0-only. This scaffold is part of a GPL-3.0 project: you may use,
study, share and modify it; distributed modified versions must also be
GPL-3.0 with source available. Full text: https://www.gnu.org/licenses/gpl-3.0.html
