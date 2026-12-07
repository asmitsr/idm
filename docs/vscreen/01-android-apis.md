# Android APIs for a virtual screen

Everything marked **(verify)** comes from reading AOSP and scrcpy and must be confirmed on a device in Phase 0/5 before
we rely on it. Hidden flag values and method names can change between releases; the helper checks `SDK_INT` and fails
softly (the feature reports "not supported on this phone") instead of crashing.

## Support per Android version

| Android | API | Status in IDM | Why |
|---|---|---|---|
| 10 and older | ≤ 29 | **Hidden** | No accessibility APIs for other displays (`getWindowsOnAllDisplays`, gesture/screenshot display id are API 30) |
| 11 | 30 | Supported, limited | Accessibility multi-display APIs exist. `TRUSTED` flag exists, but may not be granted to the shell user **(verify)**. IME on a virtual display can only fall back to the main screen, so a keyboard may pop up on the user's screen when the AI focuses a field. Focus is shared: AI input can take focus from the user. |
| 12 / 12L | 31–32 | Supported, limited | Adds IME policy `HIDE` (no keyboard on any screen for the virtual display) and `OWN_DISPLAY_GROUP` (own power state). Focus still shared. |
| 13 | 33 | Good | Adds `ALWAYS_UNLOCKED` (works while the phone is locked) and `TOUCH_FEEDBACK_DISABLED`. scrcpy sets `TRUSTED` from shell from here on, so that's known to work. |
| 14 | 34 | **Best** | Adds `OWN_FOCUS`: the virtual display has its own focused window, so the AI and the user no longer fight over focus or keys. |
| 15 / 16 | 35 / 36 | Best | Same as 14, plus more multi-display work (connected displays, desktop windowing). Android 15 may add `STEAL_TOP_FOCUS_DISABLED` **(verify)**. |

The settings page shows: "Android 11–13: works, but the keyboard or focus may sometimes jump to your screen. Best on
Android 14+."

## Public APIs (developer.android.com)

| API | Since | Used for |
|---|---|---|
| [`DisplayManager.createVirtualDisplay`](https://developer.android.com/reference/android/hardware/display/DisplayManager#createVirtualDisplay(java.lang.String,%20int,%20int,%20int,%20android.view.Surface,%20int)) | 19 | Creating the display (called in the helper, with hidden flags) |
| [`VirtualDisplay`](https://developer.android.com/reference/android/hardware/display/VirtualDisplay) `resize`, `setSurface`, `release` | 20 | Size presets, rotation, swapping surfaces, stopping |
| [`ImageReader`](https://developer.android.com/reference/android/media/ImageReader) | 19 | Receiving frames in the app: screenshots and preview |
| [`Bitmap.wrapHardwareBuffer`](https://developer.android.com/reference/android/graphics/Bitmap#wrapHardwareBuffer(android.hardware.HardwareBuffer,%20android.graphics.ColorSpace)) | 29 | Turning a frame into a bitmap without a CPU copy (preview) |
| [`DisplayManager.DisplayListener`](https://developer.android.com/reference/android/hardware/display/DisplayManager.DisplayListener) | 17 | Noticing rotation/size changes and removal of display N |
| [`ActivityOptions.setLaunchDisplayId`](https://developer.android.com/reference/android/app/ActivityOptions#setLaunchDisplayId(int)) | 26 | Starting an activity on display N (from the helper, which owns the display) |
| [`AccessibilityService.getWindowsOnAllDisplays`](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService#getWindowsOnAllDisplays()) | 30 | UI tree of display N |
| [`AccessibilityWindowInfo.getDisplayId`](https://developer.android.com/reference/android/view/accessibility/AccessibilityWindowInfo#getDisplayId()) | 30 | Knowing which display a window is on |
| [`AccessibilityEvent.getDisplayId`](https://developer.android.com/reference/android/view/accessibility/AccessibilityEvent#getDisplayId()) | 30 | Per-display "app in front" and idle tracking |
| [`GestureDescription.Builder.setDisplayId`](https://developer.android.com/reference/android/accessibilityservice/GestureDescription.Builder#setDisplayId(int)) | 30 | Fallback touch path on display N |
| [`AccessibilityService.takeScreenshot(displayId, …)`](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService#takeScreenshot(int,%20java.util.concurrent.Executor,%20android.accessibilityservice.AccessibilityService.TakeScreenshotCallback)) | 30 | Fallback screenshot of display N (rate limited to ~1/s) |
| [`AccessibilityNodeInfo.performAction`](https://developer.android.com/reference/android/view/accessibility/AccessibilityNodeInfo#performAction(int)) | 16 | Click, scroll, set text: works on any display, no change needed |

Background reading:
- AOSP multi-display overview: https://source.android.com/docs/core/display/multi_display
- Multi-display for app developers: https://developer.android.com/guide/topics/large-screens/multi-window-support

## Hidden APIs (used only inside the shell helper)

Source of truth: AOSP on cs.android.com. Check each one against the release branch of every Android version we support.

| Hidden API | Since | Used for |
|---|---|---|
| `DisplayManager.VIRTUAL_DISPLAY_FLAG_*` (below) | varies | Flags not in the public SDK |
| `InputManager.injectInputEvent(event, mode)` + `MotionEvent.setDisplayId` / `KeyEvent.setDisplayId` | 29 | Touch, swipe and key input on display N (main input path) |
| `IWindowManager.setDisplayImePolicy(displayId, policy)` | 31 | `DISPLAY_IME_POLICY_HIDE` = 2: no keyboard for display N |
| `IWindowManager.setShouldShowIme(displayId, show)` | 29–30 | Android 11 fallback (only `false` → falls back to main display) |
| `IActivityTaskManager.moveRootTaskToDisplay(taskId, displayId)` | 31 (was `moveStackToDisplay` on 30) **(verify)** | Moving an app between screens |
| `IActivityTaskManager.getTasks` / `TaskInfo.displayId` | 30 | Listing which apps are on which screen |

Flag values, from `frameworks/base/core/java/android/hardware/display/DisplayManager.java` **(verify per version)**:

| Flag | Value | Since | We set it? |
|---|---|---|---|
| `PUBLIC` | 1 << 0 | 19 | yes: other apps can be launched on it |
| `PRESENTATION` | 1 << 1 | 19 | yes (scrcpy does) |
| `SECURE` | 1 << 2 | 19 | **no**: needs `CAPTURE_SECURE_VIDEO_OUTPUT`, which shell doesn't have |
| `OWN_CONTENT_ONLY` | 1 << 3 | 19 | yes: never mirrors the main screen |
| `SUPPORTS_TOUCH` | 1 << 6 | hidden | yes |
| `ROTATES_WITH_CONTENT` | 1 << 7 | hidden | yes: landscape apps rotate the display, handled in 02 § Rotation |
| `DESTROY_CONTENT_ON_REMOVAL` | 1 << 8 | hidden | yes: decision 4 in README |
| `SHOULD_SHOW_SYSTEM_DECORATIONS` | 1 << 9 | hidden | **no**: we don't want a launcher, status bar or keyboard there |
| `TRUSTED` | 1 << 10 | 30 | yes on 13+; try on 11–12 and fall back without it **(verify)** |
| `OWN_DISPLAY_GROUP` | 1 << 11 | 31 | yes on 12+ (own power state, keeps running when the main screen sleeps **(verify)**) |
| `ALWAYS_UNLOCKED` | 1 << 12 | 33 | yes on 13+ |
| `TOUCH_FEEDBACK_DISABLED` | 1 << 13 | 33 | yes on 13+ (no vibration when the AI taps) |
| `OWN_FOCUS` | 1 << 14 | 34 | yes on 14+ |
| `DEVICE_DISPLAY_GROUP` | 1 << 15 | 34 | **no**: we keep our own group **(verify, scrcpy sets it)** |

## Permissions the helper needs (shell user, uid 2000)

| What | Permission | Shell has it |
|---|---|---|
| Public display that other apps can be launched on | `CAPTURE_VIDEO_OUTPUT` | yes |
| Trusted display | `ADD_TRUSTED_DISPLAY` | yes on 13+ (scrcpy); **verify 11–12** |
| Injecting input on any display | `INJECT_EVENTS` | yes |
| Moving tasks between displays | `MANAGE_ACTIVITY_TASKS` (`MANAGE_ACTIVITY_STACKS` on 11) | yes |
| IME policy | `INTERNAL_SYSTEM_WINDOW` **(verify)** | to verify |

Root (uid 0) has all of them.

## Things no API can solve

- **Secure windows** (`FLAG_SECURE`: banking, some payment and DRM screens) show **black** in frames and screenshots,
  because shell can't create a `SECURE` display. The accessibility UI tree still works there, so the AI can still read
  and click.
- **One app, one place.** An app's task is on one display. If the AI opens an app on the virtual screen, it leaves the
  user's screen (and the other way round).
- **Apps that refuse secondary displays** or move themselves back to the main one (some single-instance or
  non-resizable activities, some games, some camera apps). The developer option "Force activities to be resizable"
  helps; we don't change it automatically.
- **Audio** from apps on the virtual screen plays through the normal speaker.
- **OEM skins** (One UI, HyperOS, ColorOS…) sometimes change multi-display behaviour; Phase 5 tests at least one.

## Reference implementations

- scrcpy virtual display doc: https://github.com/Genymobile/scrcpy/blob/master/doc/virtual_display.md
- scrcpy server source (display creation, flags per version, input injection, starting apps on a display):
  https://github.com/Genymobile/scrcpy/tree/master/server/src/main/java/com/genymobile/scrcpy
- Shizuku user service API: https://github.com/RikkaApps/Shizuku-API
- AOSP `DisplayManager.java`: https://cs.android.com/android/platform/superproject/+/main:frameworks/base/core/java/android/hardware/display/DisplayManager.java
