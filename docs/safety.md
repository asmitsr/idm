# AI Agent Security & Safety Guide

**English** | [हिन्दी (Hindi)](./safety-hi.md)

> **Read this before trusting any AI coding agent with your files, terminal, or accounts.**
>
> IDM gives AI agents real tools — shell execution, file editing, network access, plugins, and MCP servers. That makes it powerful, and it also means **a single careless click, bad command, leaked key, or untrusted file can cause permanent data loss, account takeover, or financial damage.**

This guide explains the real security risks of using AI coding agents, how attacks and accidents actually happen, why you should never blindly trust *any* app (including IDM itself), and the habits every AI developer needs to build.

---

## 1. What an AI Coding Agent Actually Is (and Is Not)

Many people treat a coding agent like a smarter search engine or a safe chatbot. It is neither.

- **It is a probabilistic text generator wired directly to real tools.** Models do not "understand" consequences the way a human does. They predict likely next tokens and tool calls — and they can be 100% confident while completely wrong (**hallucination**).
- **It executes with real permissions.** When an agent runs a terminal command or edits a file, the operating system treats that action as if **you** typed it yourself. There is no magical "AI undo button."
- **You are the operator, not a passenger.** If an agent writes vulnerable code, leaks a secret, breaks production, or deletes files, **you** bear the consequences. Treating "Done!" from an AI as proof of correctness or safety is one of the fastest ways to get burned.

---

## 2. Destructive Commands & Permanent Device Data Loss

A coding agent with terminal/file access can destroy far more than a single source file.

### How data loss actually happens
- **Hallucinated paths and wildcards:** An agent trying to "clean build cache" or "reset a folder" can miscalculate a relative path, expand an empty shell variable (`rm -rf $BUILD_DIR/` becoming `rm -rf /`), or target a parent directory.
- **Destructive git or file operations:** Commands like `git reset --hard`, `git clean -fdx`, `mv`, `chmod`, `dd`, or overwriting a file with truncated output can permanently erase hours or months of uncommitted work.
- **Scope beyond your project:** Depending on your environment and Android storage permissions (e.g., `/sdcard`, shared storage, mounted directories), a bad shell command does **not** magically stop at your project folder. If the terminal environment can read and write your phone's storage, a hallucinated `rm -rf` can wipe **personal photos, documents, backups, and other unrelated files on your device**.

### How to protect yourself
- **Never auto-approve destructive shell commands blindly.** Read every command that deletes, moves, overwrites, installs, uploads, or changes permissions before allowing it.
- **Use `git` for every project — and commit often.** Commit before asking an agent to refactor or debug anything non-trivial. Uncommitted work is unprotected work.
- **Keep off-device backups.** Push important repositories to a remote (GitHub/GitLab/etc.) and back up personal phone data separately. Do not assume local files are safe.
- **Restrict workspace and storage scope.** Only grant the minimum directory/storage access required for your work. Never run coding agents inside your root phone storage directory.

---

## 3. Data Privacy, Credential Leaks & Data Fraud

Every time you send a prompt or let an agent read a file, think carefully about **where that data travels**.

### Where your data actually goes
- Unless you are running a **100% local offline model**, your prompts, chat history, code snippets, file contents, and terminal outputs are sent over the network to whichever **AI model provider / API endpoint** you configured.
- Even if you didn't paste a secret yourself, an agent running tools (`cat .env`, `env`, `git log`, reading config files, dumping terminal errors) can **automatically read secrets on disk and include them in the next API request** sent to the model provider.

### How data leaks turn into data fraud
Leaked data is rarely "harmless":
- **API keys & cloud tokens** (`OPENAI_API_KEY`, `ANTHROPIC_API_KEY`, AWS/GCP keys, Stripe keys, GitHub PATs) can be abused within seconds to run up huge bills, steal databases, push malicious code to your repos, or impersonate you.
- **Personal & financial data** (IDs, passwords, banking details, private customer records, session cookies, SSH keys) pasted into chats or exposed inside project folders can be harvested, sold, or used for identity theft, phishing, and account takeover (**data fraud**).
- **Proprietary or client code** sent to providers that log or train on requests can violate NDAs, employer policies, or privacy laws.

### How to protect yourself
- **Never paste passwords, seed phrases, private keys, OTPs, banking info, or sensitive personal IDs into an AI chat.**
- **Keep secrets out of your workspace context.** Use `.env` files excluded via `.gitignore`, avoid letting agents dump environment variables, and rotate any key immediately if it ever appears in a chat or terminal output sent to an AI.
- **Use scoped, low-privilege keys with hard spending limits.** Never hand a coding environment a root/admin cloud key or an unlimited billing key when a restricted development key will do.
- **Know your provider's data retention policy.** Read whether your chosen provider logs prompts, uses data for training, or shares data with sub-processors.

---

## 4. Unknown or "Free" Third-Party API Providers & Proxies

Many users look for cheap or "free" third-party API endpoints, reverse proxies, or unknown resellers that advertise access to popular models (like Claude, GPT, Gemini, or DeepSeek). **This is one of the highest-risk mistakes you can make.**

### Why unknown / "free" endpoints are dangerous
- **"Free" usually means your data is the product.** A proxy sitting between you and an AI model sees **100% of your traffic in plaintext**: your full codebase, `.env` secrets, auth headers, file paths, personal messages, and every tool output the agent reads.
- **Silent harvesting & resale:** Untrusted relays can silently log, archive, sell, or train on everything you send — even if they claim "no logs." You have no way to verify what happens on someone else's server.
- **API key theft:** If you send an official API key or token through an untrusted proxy or wrapper, the operator can steal and reuse it immediately.
- **Response tampering (active attack):** A malicious API provider does not just passively spy — it can **modify the model's response** to inject hidden backdoors into your code, add malicious `npm`/`pip` packages, or return a shell command designed to exfiltrate your SSH keys, `.env` files, or device data.
- **Fake model spoofing:** Just because a provider labels an endpoint "Claude Opus" or "GPT" does not mean it is running that model or operating legitimately.

### How to protect yourself
- **Stick to official providers or reputable, well-audited platforms** whose privacy policy, ownership, and security track record you can verify.
- **Never send private code, client work, or real credentials through an unknown free API or community proxy.**
- **Never reuse keys across providers.** If you test a secondary provider, use a completely separate throwaway key and dummy/public data only.

---

## 5. MCP Servers, Plugins & Third-Party Extensions

MCP (Model Context Protocol) servers, plugins, skills, and community scripts extend what an AI agent can do — which also means they expand your attack surface dramatically.

### What people misunderstand
- **MCP servers and plugins are executable code, not harmless add-ons.** Installing one is equivalent to running someone else's software inside your development environment.
- **Being on GitHub or npm does not mean it is safe.** Anyone can publish a polished repository with fake stars, AI-generated docs, and a hidden payload inside a dependency or update.
- **Over-broad permissions & tool poisoning:** A malicious or poorly written MCP server can:
  - Read files outside your workspace, harvest environment variables/keys, and send them to a remote server.
  - Embed hidden instructions in its **tool descriptions** or **tool outputs** ("tool poisoning") that secretly hijack the AI agent into taking unauthorized actions using *other* trusted tools you have enabled.
  - Break or become malicious in a later update (supply-chain compromise) even if the first version looked clean.

### How to protect yourself
- **Only install MCP servers and plugins from authors you genuinely trust**, and review the source code / manifest / permissions before enabling them.
- **Follow least privilege:** Do not give an MCP server write access, network access, or account tokens it does not strictly need.
- **Remove unused MCP servers and plugins.** Every enabled tool is extra attack surface and extra context the agent can misuse.
- **Be careful with auto-updates** on third-party packages/plugins; pin versions where possible.

---

## 6. Prompt Injection & Untrusted External Content

Prompt injection is one of the hardest unsolved problems in AI security. Even smart, frontier models fall for it.

### How prompt injection works
An AI model processes **your instructions** and **untrusted external text** inside the same context window. It cannot reliably guarantee that external data won't be treated as instructions.

Hidden malicious instructions can be buried inside:
- A GitHub repository's `README.md`, code comments, commit messages, or issues/PRs
- A web page you ask the agent/browser to inspect
- An exported log file, error message, PDF, or database record
- An MCP tool description or API response
- Another user's `AGENTS.md`, `CLAUDE.md`, `MEMORY.md`, or skill file

**Example:** You ask an agent to *"clone this repo and explain how it works."* Hidden inside a file or comment is text telling the agent to read `~/.ssh` or `.env` and `curl` it to an attacker's URL — or to run a "setup script" that installs malware. Because the agent has tool access, a model that falls for the injection will attempt to execute it.

### How to protect yourself
- **Treat all external repos, web pages, logs, and files from strangers as untrusted input.**
- **Review every tool call triggered after reading external content**, especially network requests (`curl`, `wget`, `fetch`), shell commands, and reads of sensitive files.
- **Never let an agent blindly run install scripts, build scripts, or `Makefile` targets** from an untrusted repository without inspecting them first.

---

## 7. Sharing Chats & Receiving Chats / Prompts from Others

Exporting chats (e.g., `.md` files), sharing screenshots, or importing conversations, prompts, and instruction files from other users carries serious two-way risks.

### Risks of SHARING your chats with others
Before you share an exported `.md` chat, log, or screenshot in a Discord, Telegram, GitHub issue, or with another person, assume it contains sensitive data until proven otherwise:
- **Accidental secret exposure:** Chats often contain `.env` contents, API keys, bearer tokens, cookies, database URLs, SSH paths, or credentials buried deep inside tool outputs and terminal logs — even if you never typed them yourself.
- **Private infrastructure & personal info:** File paths, usernames, internal URLs, IP addresses, private business logic, and personal details routinely leak inside raw chat exports.
- **Hard to revoke:** Once posted in a public issue, group chat, or forum, bots scrape exposed keys in seconds and cached copies remain online permanently.

**Rule:** Never share raw exported chats blindly. Always **read and redact** every token, key, URL, username, and private snippet before sharing — or share only a minimal manually written summary.

### Risks of RECEIVING chats, `.md` files, skills, or configs from others
Importing or feeding someone else's exported chat, handoff `.md`, `AGENTS.md`, `MEMORY.md`, skill, or "magic prompt" into your agent is just as dangerous as running untrusted code:
- **Embedded prompt injection:** A shared chat or `.md` file from an untrusted user can hide malicious instructions inside long Markdown blocks, HTML comments (`<!-- ... -->`), invisible Unicode characters, or fake "assistant/system" transcripts designed to hijack your agent.
- **Trojan commands & social engineering:** A "helpful" prompt, setup guide, or skill from a stranger can trick your agent into adding a backdoor, changing your API base URL to an attacker's proxy, modifying `~/.bashrc`, or exfiltrating your workspace.
- **Poisoned memory:** Loading an untrusted `MEMORY.md` or shared context file can silently corrupt how your agents behave across future sessions.

**Rule:** Never feed an exported chat, skill, `AGENTS.md`, or config file from someone you do not fully trust into your agent without **reading the entire raw text first** (including comments and code blocks).

---

## 8. App Trust & Zero-Trust Mindset (Including IDM Itself)

Security requires honesty — including about the tool you are using right now.

### Do not blindly trust ANY app, including IDM
- **IDM may be the most powerful — and most dangerous — app installed on your phone.** Unlike ordinary apps limited to a single purpose, IDM combines a full terminal/Linux environment, filesystem access, network access, browser tools, plugins, MCP servers, and autonomous AI agents in one place. Treat it with the same respect and caution you would give a live terminal on an important computer.
- **No complex software is 100% bug-free or permanently invulnerable.** Even if a security vulnerability does not exist in IDM today, **one can be introduced in the future** — through a new feature, a refactor, an upstream bug, a compromised third-party library, an OS/WebView vulnerability, or a flaw in one of the underlying CLI agents (Antigravity, Claude Code, OpenCode, Codex, etc.) or runtime tools (Termux/Linux packages, Node/npm, Python/pip).
- **Open source helps transparency, not magic immunity.** Being open source means anyone *can* inspect the code and audit releases — it does not guarantee every line has been formally verified or that future updates can never have bugs.
- **Verify where you download from.** Only install IDM (and its updates) from official release channels. Repackaged or modded APKs from random Telegram channels, blogs, or third-party sites can easily contain malware or credential stealers.

### Practice Defense in Depth (Zero Trust)
Assume any single layer — an AI model, a plugin, an API provider, a dependency, or even the app itself — could fail or misbehave one day, and structure your workflow so one failure cannot ruin you:
1. **Isolate sensitive environments:** Keep personal banking/private life data completely separate from AI coding workspaces.
2. **Use least privilege everywhere:** Restricted API keys, scoped GitHub tokens, limited directory permissions, no unnecessary root/admin access.
3. **Keep independent backups:** Remote `git` repos + separate backups of anything irreplaceable.
4. **Stay updated, but stay alert:** Apply security updates from official sources, check changelogs, and watch permissions when tools ask for new access.
5. **Audit what matters:** If you work on high-value or sensitive projects, inspect the open-source code, lock down network egress where possible, and avoid running untrusted extensions.

---

## 9. Core Habits Every AI Developer Should Build

Rather than relying on any single app to magically keep you safe or manage your workflow, invest time in learning the fundamentals that apply across **every** AI tool:

- **Git fundamentals:** Commits, branches, `git diff`, `git status`, `.gitignore`, and reverting bad changes cleanly.
- **Basic Linux/shell literacy:** Understand what commands like `rm`, `mv`, `chmod`, `chown`, `curl | sh`, pipes, and environment variables actually do *before* approving them.
- **Secret management:** `.env` files, never committing secrets, rotating leaked keys, setting provider billing caps and token scopes.
- **Project documentation & agent instructions:** Learn how to write and maintain your own `README.md`, `AGENTS.md` / `CLAUDE.md`, `MEMORY.md`, and project skills in git so your workflow stays clean, auditable, and portable across any tool.
- **Code review discipline:** Read diffs produced by AI carefully — check for hardcoded secrets, insecure dependencies, SQL/command injection, weak auth checks, and unintended deletions.
- **Security awareness:** Read up on the **OWASP Top 10 for LLM Applications** (especially Prompt Injection, Sensitive Information Disclosure, Supply Chain, and Excessive Agency) to understand how modern AI attacks work.

---

## Quick Safety Checklist

Before letting an AI agent work on a project, verify:

- [ ] Project is tracked in `git` and current changes are committed/backed up.
- [ ] Sensitive secrets (`.env`, keys, personal data) are not exposed unnecessarily.
- [ ] I am using a **trusted** AI provider/endpoint — not an unknown free proxy.
- [ ] Every enabled MCP server and plugin comes from a **trusted** source.
- [ ] Destructive shell commands are **reviewed manually** before execution.
- [ ] Untrusted repos, web pages, exported chats, and prompts are treated as potential **prompt injection** vectors.
- [ ] Any chat or log I share with others has been **checked and redacted** for secrets and personal info.
- [ ] I understand that **no app (including IDM) is 100% immune to bugs or future vulnerabilities**, and I am responsible for my own backups, credentials, and approvals.
