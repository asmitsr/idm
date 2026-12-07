# 11 · Build order, tests, risks

Every phase leaves something the user can use every day. Each phase: JVM unit tests with a fake engine
(`app/src/test`), `:app:compileDebugKotlin`, bridge `go vet` + `go test` when the bridge changes, then a phone test on the
debug app (`ai.antidev`, see the phone testing notes). No release builds. No commits unless the user asks.

| # | Phase | Delivers | Done when (phone) |
|---|---|---|---|
| 0 | **Foundations** | `EngineRunner` moved out of `JarvisTasks` (Jarvis unchanged); `TeamSetup` accepted by all 5 backends; bridge `TeamSpawn` (Claude) + `/api/opencode/team`; `HiddenChats` gate (drawer, notifier, completion monitor, pet signals); `teams.db` + files + migrations; `team_mcp` route with identity, tools `team_info` + `note`; `MemberHealth` | A hidden session on each of the 5 agents answers "who are you?" in its persona and calls `team_info`; none of them shows in the drawer, buzzes, notifies or moves the pet; Jarvis tasks still work |
| 1 | **Members & DMs** | Teams page (People tab), member page (Chats, Profile), New member, DMs in `ChatScreen` + member strip, DM topics, life log + "since you were last here", talk/work models, fresh-chat rules per agent (Settings → Teams → Fresh chats, per member override, Start fresh now), health states with Fix, Members in New chat, "Continue with a member…", still pet faces, Needs-you sheet (approvals / questions of off-screen DMs), `teams_messages` + `teams_needs_you` channels for DMs | Raj (Claude) and Lin (Codex) chat in DMs; a fact told to Raj in one topic is used in another topic and after an app restart; signing out of Claude turns Raj grey with "Sign in"; a removed model shows "Pick another"; a DM reply while the phone is locked gives one quiet notification with Reply; with Claude's idle time set to 1 min and size 0, the next DM message starts a fresh session that still knows the chat |
| 2 | **Teams & chats** | Teams, team chats, groups, `TeamChatScreen`, who-answers rules, chains, `@all`, queue, holds, Stop, side chats + `message`, Chats + Activity tabs, unread rules, notification batching / grouping / limits, office strip | 4 members on 4 agents in one team chat: `@all` runs in order with PASS; a lead's `@Tess` pulls Tess in; Raj asks Lin in a side chat from his DM and continues with her answer; 20 member lines produce ≤ 2 notifications |
| 3 | **Tasks** | `task` tool, task cards that update in place, Tasks tab + team Board, task page with Open work, reports with evidence, review, splitting with `needs`, reassign / cancel / retry, "Give as task…", `@Team` requests, all loop guards | "Build password reset" to a lead fans out to 3 members (one waiting on two), Tess reviews, the lead gets one report and posts once; the user gets one notification; the guards test (ping-pong, depth, budget per root) stops what it must |
| 4 | **Needs you, safety, quiet** | Approval broker with levels, outward rules (Claude ask rules, OpenCode ask rules), Allow always, company-wide raise, budgets + usage, Pause member / team / all, quiet hours + summary, per chat / member / task notification controls, pet messenger (`TeamPetSignals`, glance panel, menu entry), the one-time Antigravity / dsh global tools question | At Edit, everyday work runs without asking and `git push` always asks; a daily budget stops member-started work but DMs still answer; in quiet hours nothing posts and one summary arrives at the end; the pet shows a bubble for a finished user task and nothing for side chats |
| 5 | **Growth** (phone design, 05-growth.md) | Signals, reactions (👍 / 👎, "Tell … what was wrong", Praise), DM correction detection, feedback block in the next turn, `team_note` lessons / forget / team rule suggestions, journal with Undo, Growth tab, "grew" dot, People stats line, Import from Agent Memory, Reset growth. **Not on the phone:** nightly reflection, coffee breaks, weekly line (05-growth.md § Not on the phone) | A 👎 and a failed review reach the member in its next turn; it saves a one-line lesson that shows in its Growth tab and Undo removes it; a lead's rule suggestion appears as a quiet Needs-you item and lands in TEAM.md on Accept |
| 6 | **Routines & background** (user-set only) | Routines page (user-made), `team_later` = suggestion the user accepts, minute clock + alarm while IDM runs (never starts a closed IDM), missed runs skipped (catch-up opt-in), held work after a restart (Continue / Drop, nothing re-runs by itself), battery / thermal concurrency, morning summary (opt-in) | A user-made routine runs while IDM is in the background (service running), posts once, `NOTHING NEW` posts nothing; a run missed while IDM was closed is skipped; killing the app mid-turn → after restart nothing runs, the work shows as waiting, Continue finishes it |
| 7 | **Templates, sharing, Jarvis** | Templates + review screen, export / import (`antigem-team: 1`), Jarvis tools for Teams ("ask Backend to…", read Needs you aloud) replacing Jarvis' own team roles, website docs pages, TalkBack + i18n pass | A template creates a working team with the agents and models the user picked (defaults: what they already use); an export imported recreates the team without memory, routines paused; Jarvis hands a request to a team (jarvis_teams_send) and reads Needs you |

## Why this order
- Phase 0 removes the two things that would make everything noisy or fragile: hidden chats leaking into the app, and
  per-agent setup.
- Phase 1 is already useful alone: persistent people you talk to, who remember across chats and tell you when they can't
  work.
- Tasks (3) come after chats (2) because reports and cards live in chats.
- Safety and quiet (4) come before growth and routines because those run unattended.

## Risks and answers

| Risk | Answer |
|---|---|
| Cost: every member turn is a full agent run | talk vs work models, final-text-only between members, coalescing, who-asked rule, PASS, budgets, helper turns on cheap models, usage shown per member |
| Phone RAM / heat with several agent processes | ≤ 2 members working at once by default, 1 on battery saver / heat; the bridge reaps idle processes; one backend instance per active session only |
| Soft agents (Antigravity, dsh) can't be limited per chat | the core answers their approvals; the UI says so; Talk-only until the user allows the global tools |
| Bridge on a PC / VPS can't reach the phone's `team_mcp` | v1 requires the phone's own bridge (clear message); later tunnel `/team` over the bridge WebSocket |
| Android kills the app | letters and sessions in SQLite; agents keep running in the bridge; re-attach on start |
| Personality drift or bloat | evidence-cited, capped, journaled changes; Soul wins; Undo; Reset growth |
| Members flooding each other | per-root budgets, hop limits, side-chat caps, rate limits, mutual-wait refusal |
| Notification fatigue | 06-notifications.md: levels, who-asked, being-there, batching, limits, quiet hours |
| Scope creep (OpenMausBot's 15k-line god file) | one mailbox engine, one Task entity, 7 tools, files ≤ 600 lines, each phase shippable |
