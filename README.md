# IDM

**An AI coding workspace for Android — built to go further.**

IDM puts real AI coding agents, a full Linux terminal, a code editor and an agent-controlled browser into one Android app, so you can build software from your phone.

## Agents inside

- **Antigravity** (Google) — agentic coding with the official `agy` CLI
- **Claude Code** — Anthropic's coding agent
- **OpenCode** — open-source agent with bring-your-own-model support
- **Codex** — OpenAI's coding agent
- **Gemini CLI** — Google's coding agent (needs your own Gemini API key)
- **DeepSeek Harness**

## What makes this build different

This project is being actively developed to go beyond the original:

- **FreeModel preset** — run agents on free OpenAI-compatible models, so a finished quota never stops your work
- **Gemini CLI agent** — an extra official agent in the list (bring your own API key)
- **Lily** — a personal AI assistant built into the app (Settings → Lily)
- **Skills & Plugins Hub** — browse a curated catalog and add the skill or plugin you need in one tap; anything from GitHub can be added manually too
- **Bangla voice prompt** — dictate prompts in Bengali from the composer
- **One-tap APK builder** — build a debug APK of your open Android project from Settings
- **Bengali UI option** — English stays primary; Bengali is there for those who want it

## Privacy

IDM has no analytics or tracking and sends nothing about you or how you use it.

## Status

v1 scope in active development. Debug builds run on GitHub Actions for every change.

## Build

Requires JDK 21, Android NDK 27.1.12297006 (for the Termux terminal library) and Go (see `go.mod`). Debug APK:

```bash
git submodule update --init --depth 1 termux-am
./scripts/build_all_apks.sh debug
```

**Release signing:** release APKs are signed with the owner's own keystore, supplied through CI secrets — no key or password is stored in this repo. Setup: [docs/RELEASE-SIGNING.md](docs/RELEASE-SIGNING.md).

**Your own package name, app name or icon:** the package name must be exactly 10 characters, the length of
`com.termux`, or the Linux terminal and the agents break. What to change and why:
[docs/change-package-name-and-icon.md](docs/change-package-name-and-icon.md).

## Credits & license

Based on [AntiGem](https://github.com/antigem/antigem) by SantoshKurmi, used under the GPL-3.0 license. This project is also licensed under GPL-3.0 — see [LICENSE](LICENSE).
