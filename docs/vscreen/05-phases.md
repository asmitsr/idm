# Phases

Each phase ends with a short test on the phone (`ai.antidev`, Android 16), main flow once, then a report. No release
builds; compile check is `:app:compileDebugKotlin`, and only when the user allows it.

## Phase 0: spike, no app code

Goal: prove the shell-level pieces on the user's Android 16 phone before writing code.

From the Mac, with the phone on adb:
1. `scrcpy --new-display=810x1800/315 --start-app=<some app>`: the app runs on a new display; note the display id
   (`adb shell dumpsys display | grep -i virtual`).
2. `adb shell am start --display <id> -n <pkg>/<activity>`: launch onto it from shell.
3. `adb shell input -d <id> tap x y`, `input -d <id> keyevent BACK`: input reaches it.
4. Moving a task: `adb shell am stack list` (or `cmd activity tasks`), then try `am display move-stack <taskId> 0` and
   back; also try relaunching an app that already runs on the main screen with `--display <id>`. Write down which works.
5. Lock the phone for 1 minute while an app plays a video or animation on the virtual screen: does it keep running?
6. Open a banking/secure app on it: black frame, as expected?

Result: a short "Phase 0 results" section in 00-README.md; adjust 02 § Launching and moving apps.

Not testable in Phase 0 (needs our accessibility service): whether `getWindowsOnAllDisplays` sees display N. That's
the first thing Phase 1 checks.

## Phase 1: helper + display + launch + screenshot (Shizuku mode)

- `VScreenService` (create, destroy, launch, ping), `VScreenHidden` (display creation, flags per version).
- `ShizukuShell`: bind the second user service.
- `VScreen`: state, `ImageReader`, latest frame, start/stop.
- A temporary debug button in Android Automation settings: start, launch Settings on N, save a screenshot.
- Phone test: the screen starts; Settings opens on N without appearing on the phone's screen; the screenshot shows it;
  a log line lists the windows `getWindowsOnAllDisplays()` reports for N (**the key check**); stop removes it.

## Phase 2: MCP tools

- `screen` argument, `android_virtual_screen` tool, routing per 03-mcp-tools.md.
- Helper input injection (touch, swipe, keys), `TASKS`, `MOVE`.
- Accessibility service per-display state.
- Idle stop, ongoing notification, settings card (without preview).
- Phone test (one flow): the AI is asked "open Settings and turn on dark mode" while the user stays in the chat. It
  works on N, the chat stays usable, and the notification shows and stops.

## Phase 3: ADB and root modes, robustness

- `VScreenMain` + `VScreenBinderProvider`, starting the helper through `DeviceAccess` for ADB and root.
- Death handling both ways, rotation/resize, locked phone messages.
- Phone test: the same flow in ADB mode; kill IDM → the display is gone (`dumpsys display`); stop Shizuku →
  clear error, restart works.

## Phase 4: preview UI

- Preview screen, touch passthrough, Back / Apps / To my screen / Bring here / Stop, text box.
- "Watch" link in tool cards, Watch button in the notification.
- Phone test: watch the AI work live, tap inside the preview, move the app to the main screen and back.

## Phase 5: Android 11–13 and OEM hardening

- Android Studio emulators for API 30, 31 and 33 (Google APIs images) on the Mac: run the Phase 2 flow on each.
- Decide per version: does `TRUSTED` get granted, does accessibility see N, keyboard/focus behaviour. Put the real
  results in 01's version table; switch off or limit what doesn't work (for example screenshot-only on a version where
  the UI tree is missing).
- One OEM phone (Samsung or Xiaomi) if available.

## Risks

| Risk | Impact | Mitigation |
|---|---|---|
| Accessibility doesn't see the virtual display on some version | No UI tree there, AI works from screenshots only | Checked in Phase 1 (16) and Phase 5 (11–13); screenshot + injection still work |
| Hidden API renamed in a future Android | Feature breaks on that version | Reflection with per-version lookup, soft failure, "not supported on this Android yet" |
| App refuses the secondary display | Task appears on the user's screen | Detect via `TASKS` after launch, tell the AI and the user |
| Keyboard/focus jumps to the main screen (11–13) | Annoys the user while typing | IME `HIDE` on 12+; typing through `ACTION_SET_TEXT`; documented in settings |
| Secure apps black | AI can't see them | UI tree still works; the screenshot note explains |
| Helper left running | Battery/RAM | `linkToDeath` both ways, idle stop, notification with Stop |

## Open questions for the user

1. The six decisions in 00-README.md (who turns it on, size, idle stop, closing apps on stop, Private Space,
   notification).
2. Should the AI be able to call `android_virtual_screen start` itself when the toggle is off? Proposal: no.
3. First version in Shizuku mode only, ADB/root following in Phase 3, or all three before any release?
