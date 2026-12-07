# 02 · Runtime: installing and running dsh

## Where things live

| Path | What | Owner |
|---|---|---|
| `~/.local/share/dsh/versions/<version>/` | `pnpm add @deepseek-ai/dsh@<version>` folder (`node_modules/…/dsh/lib/bin.js`, a link into `node_modules/.pnpm`) | bridge installer |
| `~/.local/share/dsh/current` → `versions/<version>` | the version in use; switched only after a complete install | bridge installer |
| `~/.local/share/dsh/antigem/` | files the bridge writes on every start: preload, companion plugin, profile patch, log reader, control socket `ctl.sock` | bridge |
| `~/.local/share/dsh/config.json` (0600) | provider, model, effort, max tokens, API keys, custom providers, MCP servers | bridge (from the app) |
| `~/.local/share/dsh/meta.json` | chat titles and archive flags set in the app | bridge |
| `~/.dsh/` (`$DSH_HOME`) | dsh's own data: sessions, attachments, storages, skills | dsh |
| `~/.local/bin/dsh` | launcher for the terminal (same Node flags and preload as the app) | bridge installer |

Same layout as the old branch, except: no `node-<version>/` and no `lib/` (no glibc Node any more).

## Requirements (normal Termux environment)

- Termux packages **`nodejs`** (has 26.13.1; dsh 0.2.2 needs ≥ 24.9, 0.2.3 needs ≥ 24.22.3 or ≥ 26.13.1),
  **`ripgrep`** and **`pnpm`** (12.22 tested). Installed with `pkg install -y nodejs ripgrep pnpm` the way Codex is installed
  (`agy_ide_bridge/pkg/codex/install.go` `installTermuxPackage`). Mirror 404s happen (see the Termux stale-mirror
  note); show the install log so the user sees what failed.
- Free space: ~1.5 GB during install (0.67 GB packages + 0.62 GB pnpm store, deleted at the end), more while
  updating (old and new version side by side for a moment). Off Android, `pnpm` has to be on PATH.

## Install / update (bridge job, the app polls it)

1. Check `node --version` meets the pinned dsh version's minimum; else `pkg install nodejs`.
2. `pnpm add @deepseek-ai/dsh@<PINNED> @img/sharp-wasm32@<sharp version of that dsh> --ignore-scripts
   --ignore-workspace` into `versions/.<version>.partial`, with the store and metadata cache inside our folder and the
   layout settings on the command line (isolated, hidden hoisting, peers installed; on Android
   `package-import-method=copy`: no hard links in app data). The sharp version is read from the installed sharp's
   `package.json` (two-step install if needed). ~30 s on the phone's wifi.
   **Why pnpm, not npm (changed 2026-12-05):** npm hoists one version of a library; 68 dsh 0.2.2 plugins pin zod
   4.6.6 exactly while the MCP SDK took 4.6.7, so npm nested 67 copies of 4.6.6 (548 MB) and dsh loaded 6,025 files
   (57 MB) at every start. pnpm keeps each version once: 1,566 files (17 MB), install 0.67 GB instead of 1.1 GB,
   start about twice as fast. An npm install (status `reinstall_needed`) is reinstalled by "Check / repair"; the app
   asks for it in a dsh chat (`ui/dsh/DshReinstallDialog.kt`: only its buttons close it, "Later" until the app restarts).
3. Apply the Android fixes (below) and verify each one (a missing file = refuse the version, keep the old one).
4. `node --expose-internals --require <preload> bin.js --version` must work.
5. Rename to `versions/<version>`, switch `current`, delete the previous version and pnpm's store and cache.
6. Write `~/.local/bin/dsh`. Restart a running dsh on next use.

Remove: stop dsh, delete `~/.local/share/dsh` except `config.json`/`meta.json` (ask), keep `~/.dsh` (chats).

## Version pinning

- The bridge has one constant `pinnedDshVersion` (and the matching sharp version). "Update" installs exactly that.
- A newer dsh is adopted by: install it in the study folder on the phone, run the phone checklist (06-phases.md),
  update the constant and 01-study.md. The app may show "dsh X is available, IDM supports Y".
- The fixes check what they replace (exported names, file paths). If a check fails the install stops with "this dsh
  version is not supported yet" instead of installing something broken.

## The Android fixes

| Fix | How | Check |
|---|---|---|
| Node internals | start with `node --expose-internals`; overwrite `node_modules/node-addon-require-builtin/lib/index.js` with a JS version (`requireBuiltin(id)` = `createRequire(__filename)(id)`, `isAllowedInternalId`, `getBindingInfo`) | the original exports these 3 names |
| File lock | overwrite `node_modules/@deepseek-ai/node-addon-system/lib/flock.js` with a no-op `export async function tryLockExclusive(fd)` | the original exports `tryLockExclusive` |
| Hard links, folder sync | preload `antigem/preload.cjs` passed with `--require`: `fs.link*` → `copyFile(COPYFILE_EXCL)` on EACCES/EPERM; read-only open of an unreadable directory → no-op handle; then `syncBuiltinESMExports()` | none needed (wraps Node itself, works for any dsh version) |
| ripgrep | create `node_modules/@vscode/ripgrep-<platform>-<arch>/package.json` + `bin/rg` → `$PREFIX/bin/rg` (`process.platform` is `android` on Termux) | `@vscode/ripgrep` resolves `rgPath` |
| Images | `@img/sharp-wasm32` installed next to dsh | `require("sharp")` makes a 4×4 PNG |

Only the first two replace dsh files, and both replace whole tiny files with a stable API (no string patching like the
old branch's `link()` patch).

`process.platform` is `android` under Termux Node. Anything in dsh that checks `linux`/`darwin` falls back (flock was
one); watch stderr for "not supported on android" after each version change.

## Starting dsh

```
node --expose-internals --require ~/.local/share/dsh/antigem/preload.cjs \
     ~/.local/share/dsh/current/node_modules/@deepseek-ai/dsh/lib/bin.js \
     --profile sdk --patch ~/.local/share/dsh/antigem/antigem.patch.yml
```

Env: `ANTIGEM_DSH_CONTROL=<ctl.sock>`, provider keys (`DEEPSEEK_API_KEY`, `OPENROUTER_API_KEY`, custom ones),
`DSH_HOME` only if the user moved it, `TMPDIR=$PREFIX/tmp`. Working directory: the workspace (or home). Start took
11–16 s on the phone with the npm install, about half with pnpm; `initialize` waits for the plugin tree (browser
access adds ~1.4 s, each MCP server ~0.15 s).

## Ubuntu chroot build

Inside the chroot dsh is a normal Linux glibc install: the official prebuilds exist (`node-addon-require-builtin`,
`node-addon-system`, `sharp`, `@vscode/ripgrep` for linux-arm64), so **no fixes except maybe hard links**. Needs:

- Node ≥ 24.22.3 inside Ubuntu (24.04's apt Node is too old): the official tarball from nodejs.org with its
  SHASUMS256 check (the old branch's `ensureNode` code can be reused) or NodeSource.
- npm install scripts allowed for `@vscode/ripgrep` (or the fake-package trick with Ubuntu's `rg`).
- Test whether `link()` works on `/data/local/antigem` as the app uid inside the chroot; keep the preload either way.
- Agents never run under proot (only the real chroot).

## x86_64 build (later)

Termux has `nodejs` for x86_64; the same fixes with `x64` names (`@vscode/ripgrep-android-x64`). Untested: the x86_64
seccomp filter blocks some syscalls glibc programs use, but Termux Node is bionic, so it should not need the sigsys
shim. Test on the emulator when x86_64 is in scope.

## Generated files (rewritten on every start)

- `preload.cjs` (fixes 3/4), `antigem-dsh-control.mjs` (companion plugin v2, 03-bridge.md), `antigem-read.cjs`
  (session log reader, from the old branch: zstd JSON lines without system prompts, tool schemas and raw streams;
  works on Termux Node, `zlib.createZstdDecompress`), `antigem.patch.yml` (profile patch, 03-bridge.md).
