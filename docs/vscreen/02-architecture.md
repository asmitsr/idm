# Architecture

## Pieces

| Piece | Process | New file (proposed) | Job |
|---|---|---|---|
| `VScreenService` | **shell or root** (helper) | `data/vscreen/VScreenService.kt` | Owns the virtual display; launches activities on it; injects input; moves tasks; sets IME policy. Self-contained like `DeviceShellService`: no Application, no Context, no app singletons. Plain `Binder` with hand-written transactions (the app has `aidl = false`). |
| `VScreenHidden` | helper | `data/vscreen/VScreenHidden.kt` | Reflection wrappers for the hidden APIs in 01, one per Android version range. |
| `VScreenMain` | helper | `data/vscreen/VScreenMain.kt` | `main()` entry for ADB and root mode (`app_process`); hands the binder to the app. |
| `VScreenBinderProvider` | app | `data/vscreen/VScreenBinderProvider.kt` | Receives the helper's binder in ADB/root mode. |
| `VScreen` | app | `data/vscreen/VScreen.kt` | App-side owner: state `StateFlow`, start/stop, binder client, `ImageReader`, latest frame, idle timer, notification. |
| Preview UI | app | `ui/vscreen/VScreenScreen.kt` | Live view, touch passthrough, move in/out (04-preview-ui.md). |

Changed files: `AndroidAutomation.kt`, `AutomationAccessibilityService.kt`, `ShizukuShell.kt` (second user service),
`DeviceAccess.kt` (start helper in ADB/root mode), `AndroidAutomationScreen.kt` (settings), `AndroidManifest.xml`
(provider, preview route), `proguard-rules.pro` (keep helper classes, they're started by name), `strings.xml`.

## Starting the helper, per access mode

All three modes end with the app holding the same `IBinder` to a `VScreenService`.

1. **Shizuku**: `Shizuku.bindUserService` with `UserServiceArgs(ComponentName(pkg, VScreenService::class.java.name))`,
   `processNameSuffix("vscreen")`, `daemon(false)`. Same code path as `ShizukuShell` uses for `DeviceShellService`.
   Shizuku hands the binder to `onServiceConnected`.
2. **ADB** (wireless adb to itself, `AdbConnectManager`) and **root** (`su`): run
   `CLASSPATH=<applicationInfo.sourceDir> app_process /system/bin ai.antigem.data.vscreen.VScreenMain <token>` detached
   (`setsid`/`nohup`, so it outlives the shell command). `VScreenMain` creates the service and sends its binder to the
   app through `VScreenBinderProvider.call("binder", token, Bundle(binder))`, using the hidden
   `IActivityManager.getContentProviderExternal` from the shell side. Shizuku itself delivers its binder this way.

The provider is exported (shell must reach it) but accepts the call only when `Binder.getCallingUid()` is 0 or 2000
**and** the token matches the one the app just generated. One-time token, kept in memory only.

## Security

- `VScreenService.onTransact` serves only the IDM uid (`getCallingUid()` check). Any other caller gets an error.
- The helper never runs arbitrary shell commands; it has fixed transactions only (create, destroy, launch, inject,
  move, list tasks, set surface, resize, ping).
- IDM itself (all of `ai.antigem*`) is never launched on or moved to the virtual screen.
- The ongoing notification makes the hidden screen visible to the user (README decision 6).

## Creating the display

Transaction `CREATE(width, height, densityDpi, surface)`. The app sends the `Surface` of its `ImageReader`
(`Surface` is `Parcelable`). The helper builds the flags per `SDK_INT` (table in 01) and calls `createVirtualDisplay`
through a `DisplayManager` made with a minimal fake context (the scrcpy approach), name `"AntiGem virtual screen"`.

On 11–12, `TRUSTED` is tried first; if Android refuses it (`SecurityException`), the helper retries without it and
reports `trusted=false`. Then Phase 0/5 decides what still works there (01 § verify).

After creating the display:
- IME policy: `HIDE` on 12+; on 11 nothing can stop the fallback to the main screen (documented limitation).
- Reply: `displayId`, `trusted`, the flags actually used.

Sizes (decision 2): from the phone's real metrics `W×H @ dpi`, preset factor `f` ∈ {0.5, 0.75, 1.0} →
`round(W·f) × round(H·f) @ round(dpi·f)`. The same dp layout as the phone, fewer pixels.

## Frames: screenshots and preview

- One `ImageReader` (`RGBA_8888`, `maxImages = 3`, usage `GPU_SAMPLED_IMAGE`) per running display, created by
  `VScreen`.
- A listener on a small background `HandlerThread` keeps only the newest `Image` (closes the older one). It's a buffer
  hand-off with no pixel copy. The virtual display only renders when its content changes, so an idle screen costs
  nothing.
- `android_screenshot` on the virtual screen copies the newest image to a bitmap and encodes the JPEG, the same as
  today. There's no 1-per-second limit (accessibility screenshots have one).
- The preview draws the newest frame with `Bitmap.wrapHardwareBuffer` onto a `SurfaceView` via `lockHardwareCanvas`,
  capped at 30 fps, **only while the preview is visible**.
- Later optimisation, only if needed: while the preview is open, `VirtualDisplay.setSurface(previewSurface)` for
  zero-copy, with screenshots from accessibility `takeScreenshot(displayId)` meanwhile.

## Input

Main path: **helper injection**, because it works on every supported version, on trusted or untrusted displays, and
also carries the user's touches from the preview:
- tap / long press / swipe: `MotionEvent` DOWN, MOVE…, UP with `setDisplayId(N)`, injected with
  `INJECT_INPUT_EVENT_MODE_WAIT_FOR_FINISH`. Source: touchscreen.
- keys (BACK, ENTER, DEL, …): `KeyEvent` with `setDisplayId(N)`.

Accessibility stays in charge of **reading** (UI tree) and **node actions** (`ACTION_CLICK`, scroll, `ACTION_SET_TEXT`),
which work on any display. `GestureDescription.setDisplayId(N)` is the fallback when the helper isn't reachable.

## Launching and moving apps

- Launch: transaction `LAUNCH(Intent)`. The helper (the display owner) starts it with
  `ActivityOptions.setLaunchDisplayId(N)` and `FLAG_ACTIVITY_NEW_TASK`. The owner is always allowed to launch on its
  own display; starting from the accessibility service in the app may be refused for a display owned by another uid
  **(verify)**, so we don't rely on it.
- If the app's task already exists on the main screen, launching on N moves it, or starts a second instance for apps
  that allow multiple. Phase 0 checks which happens on Android 16.
- Move: transaction `MOVE(taskId, toDisplayId)` → `moveRootTaskToDisplay` (`moveStackToDisplay` on 11). Fallback:
  relaunch the task's root activity with `setLaunchDisplayId(target)`. Which one works is decided in Phase 0.
- List: transaction `TASKS()` → package, taskId, displayId of each visible task. Used by status and the preview.

## Lifecycle

```mermaid
stateDiagram-v2
  [*] --> Off
  Off --> Starting: first tool call with screen=virtual<br/>or android_virtual_screen start<br/>or user opens preview
  Starting --> Running: helper bound + display created
  Starting --> Off: no shell access / refused (clear error to the AI)
  Running --> Off: stop (tool, notification, preview button)
  Running --> Off: idle 10 min, preview closed
  Running --> Off: helper died (Shizuku stopped, adb dropped)
  Running --> Off: IDM process died (helper notices via linkToDeath and destroys the display)
```

- Nothing exists while Off: no helper process, no `ImageReader`, no listener, no notification. The settings toggle
  only stores a preference.
- The helper does `linkToDeath` on a token binder from the app. If IDM dies, the helper releases the display and
  exits, so no orphan screen keeps apps running.
- The app does `linkToDeath` on the helper. If the helper dies, state → Off and the next tool call says why (and may
  start it again).

## Rotation and size changes

With `ROTATES_WITH_CONTENT`, a landscape-only app rotates the display (width ↔ height). `VScreen` listens with
`DisplayListener` for display N. On a size change it makes a new `ImageReader`, sends it with `SET_SURFACE`, and the
helper calls `resize` to match. Screenshots and the preview follow the new size; the tools report the current size.

## Screen off and locked phone

- 13+: `ALWAYS_UNLOCKED` + `OWN_DISPLAY_GROUP` should keep the virtual screen awake and unlocked while the phone is
  locked **(verify on 16 in Phase 2)**.
- 11–12: tasks may pause when the phone locks. Tools report "the phone is locked; the virtual screen paused" instead
  of failing silently.

## Performance budget (old phones, long sessions)

| State | Cost |
|---|---|
| Feature off, or on but not used | ~0: one boolean preference |
| Running, idle | helper process (~20–40 MB, its own process, not IDM's heap); `ImageReader` buffers: Balanced on a 1080×2400 phone = 810×1800×4 B ≈ 5.8 MB × up to 3; no CPU while nothing changes |
| Running, AI working | composition of the virtual display by SurfaceFlinger (GPU), like any second screen; the target app itself |
| Preview open | + one hardware-bitmap draw per frame, ≤ 30 fps |

Idle stop (decision 3) returns everything to the "off" row.
