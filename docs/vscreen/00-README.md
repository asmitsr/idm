# Virtual screen (vscreen) for Android Automation

Goal: let `android_automation_mcp` run apps on a **second, invisible screen** (an Android virtual display) so the AI
can open and drive apps while the user keeps using their own screen: stays in the chat, or uses any other app. The
user can watch the virtual screen live inside IDM, touch it, and move an app from the virtual screen to the main
screen or back.

Minimum: **Android 11 (API 30)**. Below that the toggle is hidden. Best on **Android 14+** (own focus).

Read in this order:

| File | What |
|---|---|
| [01-android-apis.md](01-android-apis.md) | What Android offers per version: public APIs, hidden flags, permissions, links to docs and AOSP source |
| [02-architecture.md](02-architecture.md) | Shell helper process, how the display is created, frames, input, lifecycle, security, performance |
| [03-mcp-tools.md](03-mcp-tools.md) | Every `android_*` tool: what changes when it targets the virtual screen; the new `android_virtual_screen` tool |
| [04-preview-ui.md](04-preview-ui.md) | Settings, the live preview screen, moving apps in/out, the notification |
| [05-phases.md](05-phases.md) | Build order, the phone/emulator test after each phase, risks, open questions |

## In one picture

```mermaid
flowchart LR
  AI[AI agent] -->|android_* tools, screen=virtual| AA[AndroidAutomation.kt]
  AA -->|UI tree, element clicks, set text| A11y[AutomationAccessibilityService<br/>windows on display N]
  AA -->|binder| H[VScreenService<br/>shell / root process<br/>Shizuku user service or app_process]
  H -->|createVirtualDisplay PUBLIC+TRUSTED+…| VD[(Virtual display N)]
  H -->|start activity on N, inject touch/keys on N, move task| VD
  VD -->|frames| IR[ImageReader in IDM<br/>screenshots + live preview]
  IR --> UI[Preview screen<br/>watch, touch, move app]
```

## Why a helper process

A normal app can only create a *private* virtual display; no other app can be launched onto it. Creating a public,
trusted display, launching any app on it, injecting input to it and moving tasks between displays need **shell or root
rights**. IDM already has those through the access mode picked in Settings → ADB Connect (ADB, Shizuku or root,
`DeviceAccess`). Shizuku mode already runs a helper of ours (`DeviceShellService`) as the shell user; the virtual screen
helper follows the same pattern. scrcpy's `--new-display` uses the same technique from a shell process and proves it
works.

## Where the code lives

The Android automation MCP is served by the app (`AndroidLocalBridgeServer` at `/android`) and is Kotlin, because
accessibility, displays and input are Android APIs the Go bridge can't reach. The virtual screen stays there too.
It's an exception to the "logic in the bridge" rule, for the same reason `android_automation_mcp` is.

## Decisions to make before coding (proposals, not agreed yet)

1. **Who turns it on.** Proposal: the user enables "Virtual screen" in Settings → Android Automation. Only then does
   the AI get the `android_virtual_screen` tool and the `screen` argument. When it's on, tools default to the virtual
   screen. The AI can still look at the main screen with `screen: "main"` when the user asks about their own screen.
2. **Default size.** Proposal: "Balanced": ¾ of the phone's pixels at ¾ density, so apps lay out exactly like on the
   phone (same dp) at about half the pixel cost. Options: Light (½), Balanced (¾), Sharp (1×).
3. **Idle stop.** Proposal: the display is destroyed after 10 minutes with no tool call and the preview closed.
4. **What happens to apps when it stops.** Proposal: they're closed with the display (`DESTROY_CONTENT_ON_REMOVAL`), not
   moved to the user's screen, so nothing pops up in front of the user. The app's process stays cached like after
   swiping it away from recents.
5. **Private Space guard.** Proposal: unchanged. While the Private Space page is open, every screen tool is refused,
   also for the virtual screen.
6. **Visibility.** Proposal: an ongoing notification while the virtual screen exists ("AI is using a virtual screen")
   with Watch and Stop buttons, so a hidden screen is never secret.

## Status

- 2026-12-04: plan written.
- 2026-12-04: built (Phases 1–4; Phase 5 = Android 11–13 emulators not done) and tested on the phone (OnePlus, Android 16,
  `ai.antidev`) in **Root** mode. Decisions 1–6 taken as proposed.

### Phase 0 results (Android 16, scrcpy + adb)

`am start --display N`, `input -d N tap/keyevent` and `am display move-stack <task> <display>` (both ways) all work;
the display has its own focus; removing the display closes its apps (DESTROY_CONTENT_ON_REMOVAL).

### Found while building (differences from the plan)

- **The display's own power group sleeps.** With `OWN_DISPLAY_GROUP` the display sleeps after the phone's screen
  timeout when nothing touches it (power state OFF, black frames, apps stop drawing). The helper holds a per-display
  `SCREEN_BRIGHT` wake lock (`PowerManager.newWakeLock(flags, tag, displayId)`, hidden, 12+) while the display exists.
  The phone's own screen still turns off normally. The idle stop limits the cost.
- **Top focus.** Without more flags, using the virtual screen makes it Android's "top focused display": the active
  window (and `rootInActiveWindow`) moves there, so `screen: "main"` read the virtual screen. On 15+ the helper sets
  `VIRTUAL_DISPLAY_FLAG_STEAL_TOP_FOCUS_DISABLED` (1 << 16, value read from the phone's framework.jar). Main-screen
  tools also read display 0's own windows while the virtual screen runs (`AndroidAutomation.mainRoot`).
- **Helper threads.** The fake ActivityThread and the display must be made on a Looper thread: the helper does them
  on its main thread (`VScreenService.onMain`, `VScreenHidden.warmUp`).
- **Accessibility sees display N** (`getWindowsOnAllDisplays`), but a new window shows up a moment after the start:
  launches wait for the app's window.
- The preview is its own activity (`ui/vscreen/VScreenActivity`), not a nav route.

### Phone test (Root mode)

Passed: start (trusted, keyboard hidden), launch on N while the user's screen stays put, UI tree, screenshot, element
and coordinate taps, typing into the focused field (no keyboard on the phone), Back, Enter, scroll, swipe, wait_for,
`home` refused, `screen: "main"`, move_app both ways, status, notification, preview (live picture, touch passthrough,
Back, Apps sheet launch, To my screen, Stop with confirm), display stays on past the screen timeout, IDM killed →
helper removes the display and exits, Stop → display, helper, apps and notification gone.

Not tested yet: Shizuku mode (the phone had a leftover Shizuku server the Shizuku app didn't know about, so
IDM couldn't get permission), ADB mode (adb not set up in the debug app), idle stop, rotation with a landscape app,
the Watch link on chat tool cards, Android 11–13.
