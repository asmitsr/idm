# 06 · Notifications and noise

A company of members produces dozens of hidden agent turns an hour: replies, side chats, tasks starting and finishing,
routines. If each one buzzed, the user would turn Teams off within a day. This file decides **what
reaches the user, how loudly, and when**. The rule of thumb: **the user hears about what needs them and what they asked
for; everything else is there to look at, silently.**

## How the app notifies today (studied 2026-12-05)

- `AgentNotifier` (`data/attention/AgentNotifier.kt`) reads `AttentionHub.chats` (bridge `/ws` "attention" feed + AGY
  summaries) and posts per chat, tagged `needs:<chatId>` / `done:<chatId>` (id 7802) on channels `agent_needs_you`
  (HIGH) and `agent_finished` (DEFAULT). Chat on screen → nothing; app in front → `AttentionBanner` (one slot); app in
  background → notification. Actions: Approve / Deny / question options / Reply (RemoteInput) / Open. No grouping.
- The only filter is `AgentNotifier.eligible()`: it skips Jarvis chats, Jarvis tasks, Jarvis managers, and any chat
  that is not in `vm.allConversations`. The same filter feeds the banner, the "Working: …" line in `AntiGemService`'s
  notification, and the pet (`petEvents`, `waitingChats`, `glanceChats`).
- `ChatCompletionMonitor` buzzes (pref `vibrate_on_complete`) and feeds `HomeSnapshot` (widget "done" ticks),
  `MemorySync` and Jarvis announcements when any chat goes busy → idle; it only skips Jarvis chats.
- The bridge's attention feed has **no owner or hidden flag**: approvals and turn endings of hidden team sessions
  (Claude, Codex, OpenCode, dsh) arrive in `AttentionHub` automatically; AGY through the summaries stream.
- Settings (`chat_alerts`): `notifications_on`, `notify_needs_you`, `notify_finished`, `in_app_banner`,
  `vibrate_on_complete`, in Settings → Agents. No quiet hours, no per-chat mute.

## Step 1: team sessions are invisible to the generic system

Every native chat Teams creates is in `TeamSessions.ids` (02-runtime.md § Sessions). One shared check
`HiddenChats.isHidden(id)` (Jarvis chat ids + Jarvis tasks + team sessions) is used by:

| Place | Effect for team sessions |
|---|---|
| `ChatViewModel.conversations` (drawer, home widgets via `HomeSnapshot`) | not listed (unless Settings → Teams → "Show team chats in the chat list"); **DMs the user opened are listed** with the member's face (03-conversations.md § DMs) |
| `AgentNotifier.eligible()` | no generic notification, banner, working-line entry or pet cue |
| `ChatCompletionMonitor.onFinished` | no buzz, no widget tick, no `MemorySync`, no Jarvis "done" announcement |
| `PackSignals` (pet working tiers) | not counted; Teams feeds the pet itself (07-pets.md) |

Team sessions still report into `AttentionHub` (the core reads their approvals and states from it). Then **the Team
core's own Attention policy** decides what the user sees, with the member's face and the reason. Nothing reaches the
user twice.

(Today's Jarvis task chats leak into the drawer, buzz on finish, and become eligible again after the newest 30. That is
a separate bug, listed in 00-README.md. `HiddenChats` would fix it if the user wants.)

## Step 2: every team event gets a level

| Level | What the user gets | Used for |
|---|---|---|
| **0 · Log** | a line in the Activity feed, nothing else | everything members do among themselves |
| **1 · Badge** | unread dot on the chat or member + a pet cue when the app is open; no system notification | things for the user that can wait |
| **2 · Message** | a quiet notification (no heads-up), grouped per team, if the user isn't looking | replies and results the user asked for |
| **3 · Needs you** | heads-up notification with sound, actions, one reminder | work is blocked on the user |

### Who-asked rule
A result goes only to whoever asked. The user asked Maya; Maya split it into 3 tasks; the user hears **once**, when
Maya reports. The 3 member tasks, the review and the side chats stay at level 0.

### Being-there rule (applied after the level)
| Where the user is | Level 1 | Level 2 | Level 3 |
|---|---|---|---|
| Looking at that chat or task | nothing (it's on screen) | nothing | the panel in the chat (approval / question), no notification |
| In the app, elsewhere in Teams | dot | dot + pet bubble | `AttentionBanner` with the member's face and actions |
| In the app, outside Teams | pet cue | pet bubble + dot on the Teams switcher item | `AttentionBanner` |
| App in background / screen off | nothing | notification (grouped, quiet) | notification (heads-up, sound) |

### The event table

| Event | Level |
|---|---|
| A member answers the user's DM message | **2** |
| A member answers the user's message in a group or team chat, and the user named it or it is the host/lead answering | **2** (one per chat per burst, see batching) |
| Other members' lines in a group or team chat (chains, `@all` answers after the first) | **1** |
| A member's unprompted DM to the user (lead, reports to the user, routine says "tell me") | **2** |
| Any side chat line (members among themselves) | **0** |
| A task the user created or asked for: done | **2** |
| … failed (after the automatic retry) | **3** |
| … needs the user's answer (`task ask` reaching the user) | **3** |
| A task some member created: started / done / failed / reviewed | **0** (failures go to its requester; the user only hears if the root fails, see above) |
| Approval needed in a team session | **3** (approvals in the DM on screen use the chat panel) |
| A member can't work and **the user's own work** is waiting on it | **3** (once per member per cause) |
| A member can't work, nothing of the user's waiting | **1** (grey ring + Needs you item, no notification) |
| Member back after can't work | **0** |
| Quota almost used / daily budget reached (team work paused) | **3** once a day per agent |
| Loop guard stopped a task tree the user started | **3** |
| Loop guard stopped a tree that started from a member or routine | **1** |
| Routine result posted | **1** (or **2** if the routine is marked "notify me") |
| Routine result `NOTHING NEW` | nothing |
| Routine failed 3 runs in a row | **1** |
| A member saved a lesson or a note about a person | **0** + "grew" dot |
| Lead suggests a team rule | **1** (quiet Needs you item) |
| A Self change waiting for approval ("ask me first" members) | **1** |
| Daily morning summary (if on) | **2**, low channel |

## Step 3: batching, grouping, limits

- **One notification per chat**, updated in place (tag `team:<chatId>`), never stacked: "Maya: The reset flow is done…"
  then, if Raj also answers within the window, "Maya, Raj · 2 new messages" (MessagingStyle with member faces).
- **Grouped per team**: notifications of one team share a group (`teams:<teamId>`); Android shows them under one summary
  ("Backend · 3 chats").
- **2-minute window:** level-2 events of the same chat within 2 min after the first are folded into its notification,
  alerting only once (`setOnlyAlertOnce`).
- **Limits:** at most 1 level-2 notification per chat per 5 min (more are folded in silently), at most 8 Teams
  notifications posted per hour in total; beyond that a single "Teams · 6 more updates" summary that opens the
  Activity feed. Level 3 is never dropped but is folded per member ("Raj needs you · 3 requests").
- **Reminder:** an open level-3 item reminds **once** after 30 min if it still blocks work (quiet re-post), never more.
- **Opening** a chat, task or the Needs-you list clears its notifications (like `AgentNotifier.onScreen` today).

## Step 4: channels and actions

Android channels (users can tune each one in system settings):

| Channel id | Importance | Used for |
|---|---|---|
| `teams_needs_you` | HIGH | level 3 |
| `teams_messages` | DEFAULT | level 2 replies and results |
| `teams_updates` | LOW | routine "notify me", morning summary, "N more updates" summary |

The ongoing status uses **no new notification**: `AntiGemService`'s existing line gets "Teams: 2 working · 1 needs you"
(updated at most every 5 s, only while something works or waits).

Actions:
- Level 3 approval: **Approve** (requires unlock, like today), **Deny**, **Open**. Risky or outward actions: Open only
  (09-safety.md).
- Level 3 question: up to 3 options + **Open**; free text by **Reply**.
- Level 2 message: **Reply** (RemoteInput → a user line in that chat → routed like any message), **Open**.
- Level 3 can't work: **Fix** (opens the member's fix: sign in, pick model…).
- DM notifications use MessagingStyle with the member as `Person` (face rendered to a bitmap) and a dynamic conversation
  shortcut, so Android 11+ shows them in its Conversations section and the user can set per-member priority there.

Taps open exactly the chat, task or Needs-you item, through signed `HomeLinks` (new targets `Target.TeamChat`,
`Target.TeamTask`, `Target.TeamNeeds`).

## Step 5: the user's controls (simple first)

**Settings → Teams → Notifications:**

| Setting | Options | Default |
|---|---|---|
| Notify me | **Smart** (the table above) / Needs you only / Off | Smart |
| Quiet hours | Follow Do Not Disturb · plus my own hours (from–to) | follow DND, own hours off |
| During quiet hours | Hold everything until the end (then one summary) / Still tell me when work is blocked | hold everything |
| Morning summary | off / at a time: one quiet notification (channel `teams_updates`) within 2 h after it, once a day, only when something happened ("3 tasks done · 1 needs you · 5 unread messages"); only while IDM runs | off |
| Read Needs you aloud with Jarvis | when hands-free is on | off |

**Per chat** (chat ⋮ → Notifications): Default / Mute 1 h / 8 h / Until I unmute / Every message (levels 1 → 2).
**Per member** (profile → Notifications): Default / Needs you only / Off (Needs you still shows in the app list).
**Per task:** Watch (the user hears when a member-created task finishes).

In **quiet hours**: nothing is posted except level 3 when "still tell me" is on; routines don't start unless marked "also
at night". At the end of quiet hours one summary notification replaces everything held.

## Step 6: in-app noise

- **Unread dots count only what is for the user**: lines addressed to the user, the host/lead answering the user,
  results of the user's tasks. Other members' lines never make a chat unread; they are visible when opened.
- The Teams page shows **no counts except Needs you**. Teams and members show dots, not numbers.
- Working members show a calm ring, not a spinner per chat.
- The Activity feed is the "everything" view (filters: team, member, kind); opening it marks nothing as needing attention.
- TalkBack: team chat screens announce new lines addressed to the user and Needs-you items (polite live region), using
  the existing announcer patterns (`ChatTalkBackAnnouncer`), only while TalkBack is on.

## Worked example

The user, at 10:00, in #Product: "we need password reset" and locks the phone.
- 10:00–10:40: Maya splits 3 tasks, Raj and Lin talk in a side chat, Tess reviews, one approval for Raj's `npm install`.
  → The user gets **one** heads-up at 10:12 "Raj needs approval · npm install (for #12 POST /reset)" [Approve] [Deny].
  Everything else: level 0.
- 10:41: Maya posts the summary in #Product → **one** quiet notification "Maya · Password reset is done: …" [Reply].
- The pet, when the user opens the app: a small celebrate cue and the Teams switcher item has a dot.

Five agents, four sessions, ~30 turns: two notifications.
