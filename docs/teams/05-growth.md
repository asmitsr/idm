# 05 · Growth: memory, relationships, personality over time

Neither OpenMausBot nor the VS Code Crew has this. In OpenMausBot memory is only about the person, Soul is fixed, and
there is no record of how bots relate to each other. Here members **grow from real events**, visibly and reversibly.

**Phone design (changed 2026-12-05, user + Claude):** members learn **during the turns they take anyway**, right after
something happened, not in a separate nightly run. Feedback is recorded by code and handed to the member's next normal
turn with a nudge to save a lasting lesson; the member writes it with `team_note`. No extra turns, nothing runs in the
background, the user sees the effect at once. What was dropped and why: § Not on the phone (for now).

## What can change, and how

| File | Changes by | Caps | User control |
|---|---|---|---|
| `SOUL.md` | the user only | — | edit any time |
| `SELF.md` | the member: `team_note about="lesson"` (usually after feedback) | 40 lines / 3 KB; full → it must `forget` a line first | Growth tab: edit, history with Undo; "Ask me before changing Self"; Reset growth |
| `PEOPLE.md` | the member: `team_note about="<colleague>"` | 12 lines per person, 6 KB | edit, Undo |
| `MEMORY.md`, `notes/` | the member: `team_note about="me"` / a topic word | core 120 lines / 8 KB | edit, Undo |
| `TEAM.md` | a lead **suggests** (`team_note about="team"`), the user accepts | ≤ 1 open suggestion per team | quiet Needs-you item "Maya suggests a team rule" Accept / Edit / No; edit on the team page |
| `YOU.md` | `team_note about="you"`; Import from Agent Memory | 1 line per note | every line shows who added it; remove (Settings → Teams) |

Every write a member makes is journaled in `growth` (member, file, op, before, after, where it happened, when) and shown
in the member's **Growth** tab with **Undo**. `team_note action="forget"` removes a line (journaled too). Secrets are
redacted before anything is written (keys, tokens, passwords, card numbers).

## Feedback: recorded by code, read in the next turn

| Signal | Recorded when |
|---|---|
| 👍 / 👎 | the user reacts to a member's line in a group, team or side chat (long-press) |
| correction | "Tell Raj what was wrong" (long-press a line); a DM message to the member that starts like a correction ("no", "wrong", "that's not", "instead", "don't", "stop"); a chat reply to the member's line that starts like one |
| praise | member page ⋮ → Praise (the pet's Praise later, 07-pets.md) |
| review PASS / ISSUES | a reviewer answers on the member's task (both owner and reviewer are stored) |
| rule accepted / declined | the user answers a lead's team rule suggestion |

Nothing is posted and nobody is woken. The member's **next turn anywhere** (DM, chat seat, task) gets one hidden block,
each signal shown once:

```
Feedback since your last turn:
- The user reacted 👎 to your line in "Core": "We can skip the tests for now…"
- The user said your answer was wrong ("no, the API is /v2, not /v1") in your DM.
- Lin's review of #4 "Reset endpoint" found issues: "no rate limit on /reset".
If one of these is a lasting lesson (how you should work from now on), save it in one short line with team_note
about="lesson"; about a colleague or the user: about="<name>" / "you". Don't save one-off details.
```

A DM correction is handed over in the same turn it is typed in (the member reads the user's words there anyway; the block
adds the nudge). The member decides whether anything is worth keeping; the app never invents a lesson.

### What growth looks like (examples)
- Raj · Self: "I agree the reply shape with Lin before coding." (after two review issues about mismatched shapes)
- Raj · People · Tess: "Reviews auth code strictly; wants tests first."
- Maya (lead) · team rule suggestion: "Every API change gets a Tess review." → user accepts → in TEAM.md.

## How growth changes behaviour

No scores or hidden weights. The files are in the member's fixed prompt:
- People notes sit next to each colleague in the roster, so a lead routes tests to Tess and API questions to Raj.
- Self lines shape habits ("I agree the shape first"); the fixed prompt says "if Self and Soul disagree, follow Soul".
- Team notes become the team's shared habits.

A factual **stats line** per colleague is added by code (not by the model) in the roster and `team_info`: "worked
together 7× · last 3 Dec · your reviews of them: 5 pass, 1 issues". Cheap, true, and it keeps the free-text notes honest.

## The Growth tab and the "grew" dot

- Member page → **Growth**: "Learns from feedback" (on by default; off = no feedback block, `team_note` still works),
  "Ask me before changing Self" (a lesson then waits as a quiet Needs-you item), the current Self / People / Memory
  (editable), and the history of every change with where it came from and **Undo**.
- The member's face gets a small "grew" dot on the Teams page when it saved a lesson or a note about a person since the
  user last opened its Growth tab. No notification, no pet cue (06-notifications.md level 0).
- Member ⋮ → **Reset growth**: Self and People back to empty (Memory kept), journaled, Undo restores.

## Members' own memory vs the app's Agent Memory

The app's Agent Memory (`~/.antigem/memory`, sent on a normal chat's first message) is **not** sent to team sessions:
members have their own memory, and sending both would double the context. Settings → Teams → **Import from Agent
Memory** copies the user's global memories into `YOU.md` once (each line says where it came from, removable).

## Not on the phone (for now)

The first plan had a nightly **reflection** (each member that worked reads its day's log and signals, writes ≤ 3
evidence-backed changes to Self / People / Memory as strict JSON checked by code, and leads propose team rules), **coffee
breaks** (two members who worked together chat 2–4 lines about how it went), a weekly "This week: Raj and Tess learned 4
things" line, and forgetting by reflection (notes unused for 60 days folded or removed).

**Dropped from the phone plan on 2026-12-05** because of the phone's limits:
- Android stops background apps at night (Doze, makers' app killers): a nightly run only happens while IDM's
  foreground service survives, otherwise it slips to the next time the app opens.
- Each run is an extra agent turn per member per day (tokens, battery) for work the user never sees; coffee breaks
  spend tokens on flavour.
- Feedback is more useful at once: a correction at 10:00 should change the member at 10:00, not after a 22:00 run.

**Maybe later:** where Teams runs on an always-on machine (the VS Code extension's Crew moving to this design, or a
server bridge), a nightly reflection could come back on top of what is built here: the same signals, the same `growth`
journal with Undo, the same caps and checks. Memory lines with an end date (`until`) and the 60-day fold come with it.
