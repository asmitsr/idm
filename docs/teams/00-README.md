# IDM Teams (Android app)

AI members you work with like colleagues. Each member is a person: a face (a pet), a role, a personality, an agent +
model + thinking level, a memory, notes about colleagues, and a life log. Members belong to teams, talk with the user 1:1,
in groups and team chats, talk to each other, hand each other tasks, and slowly grow from what happens. Members can run
on Claude Code, Codex, OpenCode, Antigravity or DeepSeek Harness, mixed freely.

Android app first. The VS Code extension keeps its Crew (antigem-vscode/docs/crew/) until this design has been used on
the phone; then it moves to this design.

## Read in this order

| File | What |
|---|---|
| [01-concepts.md](01-concepts.md) | The words, what a member is (identity layers), teams, org rules |
| [02-runtime.md](02-runtime.md) | The mailbox engine, sessions, life log, what a member gets per turn, agent adapters, health, background |
| [03-conversations.md](03-conversations.md) | DMs, groups, team chats, side chats, who answers, continuing with a member anywhere |
| [04-tasks.md](04-tasks.md) | The one way to hand out work: tasks, reports, review, routines |
| [05-growth.md](05-growth.md) | Memory, relationships and personality over time: feedback in the next turn, lessons, Undo |
| [06-notifications.md](06-notifications.md) | What reaches the user and how loudly: levels, rules, batching, quiet hours |
| [07-pets.md](07-pets.md) | Pets as member faces, the floating pet as the team's quiet messenger, the office strip |
| [08-ui.md](08-ui.md) | Every screen |
| [09-safety.md](09-safety.md) | Access levels, approvals, provenance, loop guards, budgets, privacy |
| [10-storage-and-tools.md](10-storage-and-tools.md) | Files, `teams.db`, the 7 `team_mcp` tools, code layout, bridge changes, export |
| [11-phases.md](11-phases.md) | Build order with "done when" phone checks, risks |

## The six ideas

1. **A member is a person, not a chat.** Identity lives in files (Soul, Self, People, Memory) and a life log. Each place
   a member talks is its own small agent session, and every turn starts with "since you were last here", so the member
   is the same person everywhere without one giant context.
2. **One mailbox engine.** Everything that makes a member act is a letter (user message, colleague message, task,
   report, answer, timer). One scheduler: one turn per member at a time, N members at once, one place for pause, limits,
   budgets and quiet hours.
3. **One kind of work: the Task.** Assign to a member or a team, one report when everything settles, review by a
   colleague, recurring tasks instead of a separate automation system. One live card per task in chats.
4. **The org chart routes work.** Team work goes to the lead; questions escalate along "reports to"; teams talk lead to
   lead; an optional Chief of staff leads the leads.
5. **Growth from real events.** The user's reactions and corrections and review results reach the member in its next
   turn, which saves lasting lessons to its Self and People notes, shown with Undo (no nightly run on the phone). Relationships between members are real notes in
   their prompts, so behaviour changes on its own.
6. **Honest availability.** Every member always shows what it is doing or why it can't work (agent off, signed out,
   model gone, out of quota) with a one-tap fix; nothing is lost while it waits; never a silent switch of agent.

And the noise rule: **the user hears about what needs them and what they asked for; everything else is there to look
at, silently** (06-notifications.md).

## Decisions (made 2026-12-05, recommended by Claude, user said "do what you recommend")

1. **Runs in the app** (Kotlin, next to Jarvis), reusing Jarvis' screenless agent chats; not in the Go bridge.
2. **Name: Teams.**
3. **Growth applies automatically with Undo**; "ask me first" per member is an option.
4. **Side chats (members among themselves) are visible to the user, muted.**
5. **2 members work at once** on the phone by default (1–4 setting; 1 on battery saver / heat).
6. **Jarvis' own "teams"** (named roles for task chats) were to be replaced in Phase 7 by real members. Built: Jarvis'
   tools for Teams (`jarvis_teams`, `jarvis_teams_send`, `jarvis_teams_answer`); Jarvis' own teams are **kept for now**
   (removing a working feature is the user's call).
7. **VS Code Crew stays as is** for now and moves to this design later.
8. Default access **Edit**; outward actions (push, send, publish, pay) **always ask**.
9. Notifications: **Smart** (levels), quiet hours follow Android Do Not Disturb, morning summary off by default.
10. Members' sessions use **their own memory**, not the app's Agent Memory (one-time import offered).
11. (2026-12-05, user) **No nightly reflection on the phone**: members learn from feedback in their next normal turn;
    nightly reflection and coffee breaks are left out because of Android's background limits, battery and token cost,
    maybe later on an always-on machine (05-growth.md § Not on the phone).
12. (2026-12-05, user) **Nothing runs unless the user set it**: routines only from the user (members only suggest),
    no automatic re-run of cut-off work after a restart (Continue / Drop), opt-in morning summary, no wake-ups of a
    closed IDM (04-tasks.md § Recurring, 02-runtime.md § Background).

## Built on

| From | What |
|---|---|
| IDM app | `JarvisTasks` screenless chats for all agents, agent health states, `effortLevelsFor`, `AttentionHub` + bridge attention feed, `AgentNotifier` patterns, `AntiGemService`, the local MCP server, pets (`PetPreview`, `PetSim`, `PetAttentionEffects`, glance panel), `HomeLinks`, i18n `L`, A11y helpers |
| VS Code Crew (antigem-vscode/docs/crew) | the verified per-agent setup table (ENGINES.md), bridge `CrewSpawn` + OpenCode crew handler (to port), brief / report formats, loop guards, outward-action rules, memory file format |
| OpenMausBot (studied 2026-12-05 at 9105c89f6, notes in antigem-vscode/docs/crew/OPENMAUSBOT_NOTES.md) | ideas: provenance labels, ACK-free reports, check before done, dependency-aware tasks (`needs`), engine unavailability as data with fix hints, quiet 👎 feedback, nightly "dream" reflection (about the user only there) |
| New here | person model with life log continuity, single mailbox engine, one Task entity, org-routed work, growth of Self and relationships, talk vs work models, noise levels with who-asked / being-there rules, pets as faces and messenger |

## Noticed while studying (not part of Teams, not changed)

- Jarvis task chats are not hidden: they show in the drawer as normal chats, `ChatCompletionMonitor` buzzes for them,
  and `JarvisTasks.isTask` only knows the newest 30, so older task chats become eligible for notifications again.
  The `HiddenChats` gate from Phase 0 would fix this if wanted.
- Notification id **7731** is used by both `UserConfirm` and `AgyVoiceCallService`, so one can replace the other.

## Status

- 2026-12-05: studied OpenMausBot (today's main), the VS Code Crew, and the Android app (chats, agents, Jarvis,
  notifications, pets). Plan written.
- 2026-12-05: Phases 0–7 built and phone-tested in the Android app (see PROGRESS.md for what changed from this plan,
  what was tested and what is left).
