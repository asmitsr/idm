# Your own build of IDM: package name, app name and icon

This guide is for people who build IDM under their **own package name** (application ID), app name and icon.
Most people who tried it got an app that starts but whose terminal, `pkg`/`apt` and agents are broken. This happens
because of how IDM runs Termux packages. Read section 1 first. Everything else is a checklist.

Only the main app is covered. IDM's Termux:API and Termux:X11 companion apps (`<package>.api`, `<package>.x11`) are
separate projects. If you want them for your package name, you have to work them out yourself.

---

## Contents

1. [The one rule: the package name must be exactly 10 characters](#1-the-one-rule-the-package-name-must-be-exactly-10-characters)
2. [Change the package name](#2-change-the-package-name)
3. [Change the app name](#3-change-the-app-name)
4. [Change the icon](#4-change-the-icon)
5. [Signing key](#5-signing-key)
6. [Running next to the real AntiGem on one phone](#6-running-next-to-the-real-antigem-on-one-phone)
7. [Other things that still point at AntiGem](#7-other-things-that-still-point-at-antigem)
8. [After installing: the Linux environment](#8-after-installing-the-linux-environment)
9. [Check that it works](#9-check-that-it-works)
10. [Troubleshooting](#10-troubleshooting)

---

## 1. The one rule: the package name must be exactly 10 characters

IDM does not compile its own Linux packages. It downloads the official **Termux** bootstrap and installs
the official **Termux** `.deb` packages (`pkg install …`). Termux builds all of them for one fixed folder:

```
/data/data/com.termux/files/usr
```

That path is compiled into the binaries, libraries, scripts and symlinks. Android gives each app its own folder:
`/data/data/<your package>/files`. So IDM rewrites every `com.termux` in those files to its own package name. It
does this **byte for byte**, without moving anything inside a binary. That is only possible when the new name has the
**same length as `com.termux`: 10 characters**. The code is in
`app/src/main/java/ai/antigem/data/local/TermuxRelocation.kt`:

```kotlin
fun targetPackage(context: Context): String? =
    context.packageName.takeIf { it != TERMUX_PACKAGE && it.length == TERMUX_PACKAGE.length }
```

If your package name has another length, `targetPackage` returns `null` and **nothing is rewritten**. The build does
not fail and the app opens normally. But every Termux file still looks for `/data/data/com.termux/...`, which does not
exist in your app. Then bash, apt, `pkg install`, the IDE bridge and the agents all fail. This is the usual
"I changed the package name and Termux broke" problem.

| Package name | Length | Works? |
|---|---|---|
| `com.termux` | 10 | the length to match |
| `ai.antigem` | 10 | yes (IDM release) |
| `ai.antidev` | 10 | yes (IDM debug) |
| `io.mycoder` | 10 | yes |
| `dev.agentx` | 10 | yes |
| `com.mycode` | 10 | yes |
| `my.gemapp1` | 10 | yes |
| `com.example.myapp` | 17 | **no**: Termux breaks |
| `my.app` | 6 | **no**: Termux breaks |

Other rules for the name:

- It follows the normal Android rules: at least two parts separated by dots, each part starts with a letter, and only
  letters, digits and `_`. Use lowercase.
- It cannot be `com.termux` itself.
- The **debug** build's package name must also be 10 characters (see 2.2).

> A longer name is only possible if you rebuild **every** Termux package and the bootstrap for your own prefix (with
> termux-packages' `TERMUX_APP_PACKAGE`) and host your own apt repository. That is a very large project and this guide
> does not cover it.

---

## 2. Change the package name

Below, `io.mycoder` stands for your 10-character package name. Use your own name everywhere you see it.

### 2.1 `applicationId`: change it. `namespace`: keep it.

`app/build.gradle.kts`, in the `android { … }` block:

```kotlin
android {
    namespace = "ai.antigem"          // KEEP this
    ...
    defaultConfig {
        applicationId = "io.mycoder"  // CHANGE this (was "ai.antigem")
```

- **`applicationId`** is the package name Android sees: the app's identity on the phone, its data folder
  (`/data/data/io.mycoder`) and the Play Store ID. Termux files are rewritten for this name.
- **`namespace`** is only the Kotlin/Java package of the generated `R` and `BuildConfig` classes. Leave it as
  `ai.antigem`. If you change it, you must move and edit every source file in `app/src/main/java/ai/antigem/` and
  you gain nothing. The code already reads the real package name at run time (`context.packageName`,
  `BuildConfig.APPLICATION_ID`). The manifest already uses `${applicationId}` for the shared user, permissions,
  content-provider authorities and task affinities, so those follow your new name automatically.

### 2.2 The debug build's package name

Debug builds get their own name so they can be installed next to the release app. In `app/build.gradle.kts`, in
`androidComponents { onVariants { … } }`:

```kotlin
if (variant.buildType == "debug" && !isX86) variant.applicationId.set("ai.antidev")
```

Change `"ai.antidev"` to a second 10-character name of your own (for example `io.mycodev`). If you want debug and
release to be the same app, delete the line. Do **not** leave it as `ai.antidev`: your debug build would then be the
same app as IDM's debug build.

### 2.3 The `am` command (termux-am)

The Linux `am` command is built from the `termux-am` submodule. It tells Android which app is sending its intents,
and Android refuses the intent when that name is not the app that runs it. When the name is wrong, `termux-open`,
`xdg-open`, `termux-wake-lock`, `termux-wake-unlock`, `termux-setup-storage` and `termux-reload-settings` stop working.

`termux-am-build/build.gradle.kts`:

```kotlin
buildConfigField("String", "TERMUX_PACKAGE_NAME", "\"io.mycoder\"")   // was "\"ai.antigem\""
```

This one value is used for both debug and release builds of `am`. Set it to the package name of the build you
install. If you install debug and release builds with different names, choose the value per build type yourself.

### 2.4 The Termux shim components (`<package>.app.TermuxService` and others)

Termux's own scripts call the app by a **component name**, which also gets rewritten. On the phone, `termux-wake-lock`
becomes:

```sh
am startservice -a "io.mycoder.service_wake_lock" "io.mycoder/io.mycoder.app.TermuxService"
```

So a class named **`io.mycoder.app.TermuxService`** must exist. IDM has these small wrapper classes in
`app/src/main/java/ai/antigem/app/`:

| File | Classes | Used by |
|---|---|---|
| `TermuxService.kt` | `TermuxService` | `termux-wake-lock`, `termux-wake-unlock`, `termux-reset` |
| `TermuxOpenReceiver.kt` | `TermuxOpenReceiver` | `termux-open`, `xdg-open` |
| `TermuxSystemReceiver.kt` | `TermuxSystemReceiver` | `termux-setup-storage`, `termux-reload-settings` |
| `TermuxOpenActivity.kt` | `TermuxOpenActivity`, `TermuxUrlOpenActivity` | opening files and links |

What to change:

1. Move the folder `app/src/main/java/ai/antigem/app/` to `app/src/main/java/io/mycoder/app/` and change the first line
   of each of the 4 files from `package ai.antigem.app` to `package io.mycoder.app`. Their imports are already fully
   written out (`ai.antigem.data.…`), so nothing else in them changes.
2. `app/src/main/AndroidManifest.xml`: change the class names of these components:
   - `android:name="ai.antigem.app.TermuxOpenActivity"` → `"io.mycoder.app.TermuxOpenActivity"`
   - `android:name="ai.antigem.app.TermuxSystemReceiver"` → `"io.mycoder.app.TermuxSystemReceiver"`
   - `android:name="ai.antigem.app.TermuxOpenReceiver"` → `"io.mycoder.app.TermuxOpenReceiver"`
   - `android:name="ai.antigem.app.TermuxService"` → `"io.mycoder.app.TermuxService"`
3. In the same manifest, change the intent-filter **actions** that start with `ai.antigem.app.` to use the placeholder,
   so they always match the installed package name (debug or release):
   ```xml
   <action android:name="${applicationId}.app.TermuxUrlOpenActivity" />
   <action android:name="${applicationId}.app.TermuxOpenActivity" />
   <action android:name="${applicationId}.app.request_storage_permissions" />
   <action android:name="${applicationId}.app.reload_style" />
   <action android:name="${applicationId}.app.TermuxOpenReceiver" />
   ```
   `termux-setup-storage` sends `io.mycoder.app.reload_style` to your package **without** a class name, so only this
   action filter can catch it.
4. `app/src/main/java/ai/antigem/data/service/AntiGemService.kt`: it uses `ai.antigem.app.TermuxService::class.java`
   in 4 places. Change them to `io.mycoder.app.TermuxService::class.java`.

You do not need to change the `ai.antigem.…` action names in the Kotlin code (`ai.antigem.service_wake_lock` and
others). The app only sends those to itself. `AntiGemService` and `TermuxSystemReceiver` also accept the same actions
with any package prefix.

> If you skip 2.3 and 2.4, the terminal, `pkg`/`apt` and the agents still work. Only the helper commands listed above
> fail.

### 2.5 What you do **not** need to change

- The Kotlin package `ai.antigem` and the `app/src/main/java/ai/antigem/` folder structure.
- `com/termux/view/…` (the terminal view's source code).
- `TermuxRelocation.kt` itself. It reads the package name at run time.
- The many `"ai.antigem.…"` strings in the code (intent actions, extras, notification groups, class names such as
  `ai.antigem.MainActivity`). They are names inside the app, not the package name, and they still work.

---

## 3. Change the app name

| What | File | Key |
|---|---|---|
| Name under the launcher icon (release) | `app/src/main/res/values/strings.xml` | `app_name` (`IDM`) |
| Name of a beta release | `app/src/beta/res/values/strings.xml` | `app_name` (`IDM Beta`) |
| Name of debug builds | `app/src/debug/res/values/strings.xml` | `app_name` (`IDM`) |
| Terminal launcher entry | `app/src/main/res/values/strings.xml` | `anti_term_name` (`IDM Term`) |
| Network Interceptor launcher entry | `app/src/main/res/values/strings.xml` | `interceptor_name` |
| Classic terminal launcher entry | `app/src/main/res/values/strings.xml` | `termux_name` (`Termux`) |

The texts inside the app ("IDM" in settings, dialogs and onboarding) come from
`app/src/main/assets/i18n/en.json` (keys are read through `L.…`). Changing them is optional. If you edit them,
change only the values and keep the keys. The build generates the `L` class from this file.

---

## 4. Change the icon

The launcher icon is an **adaptive icon** (a foreground layer on a background layer), plus PNGs for old Android
versions:

| File | What it is |
|---|---|
| `app/src/main/res/drawable/ic_launcher_foreground.xml` | the icon's foreground (vector) |
| `app/src/main/res/drawable/ic_launcher_background.xml` | the icon's background (vector) |
| `app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml`, `ic_launcher_round.xml` | put the two layers together (Android 8+) |
| `app/src/main/res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher.png`, `ic_launcher_round.png` | PNG icons (Android 7) |

**The easy way:** in Android Studio, right-click `app/src/main/res` → **New → Image Asset**, choose
**Launcher Icons (Adaptive and Legacy)**, keep the name **`ic_launcher`**, pick your image and finish. It overwrites
exactly the files above. Because the name stays the same, the manifest needs no change.

The same `ic_launcher` is also used for the in-app app icon, the home-screen widgets and the Terminal and Interceptor
launcher entries, so they change with it.

Optional, for a complete rebrand:

| File | What it is |
|---|---|
| `app/src/main/res/drawable/ic_notif_antigem.xml` | the small notification icon (a white, single-color shape) |
| `app/src/main/res/drawable/splash_prism_animated.xml` | the animated logo of the start screen |
| `app/src/main/res/drawable/splash_wordmark.xml` | the "IDM" wordmark under it (Android 12+) |
| `app/src/main/res/drawable/splash_background.xml`, `res/values/splash_colors.xml` | the start screen's background |
| `app/src/main/res/drawable/ic_termux_foreground.xml`, `ic_termux_background.xml` | the icon of the "Termux" classic terminal entry |

---

## 5. Signing key

The release build signs with `app/release.jks` (`signingConfigs { create("release") { … } }` in
`app/build.gradle.kts`). That file is **not** in the repository (it is in `.gitignore`), so make your own:

```sh
keytool -genkeypair -v -keystore app/release.jks -alias mykey -keyalg RSA -keysize 4096 -validity 10000
```

Then set `storePassword`, `keyAlias` and `keyPassword` in `signingConfigs` to your values. Do not commit your keystore
or its passwords. Debug builds use Android Studio's debug key and need nothing.

IDM has no analytics or tracking at all, so your build sends nothing about its users. You do not have to change
anything for that.

---

## 6. Running next to the real AntiGem on one phone

Your app has its own package name, so it installs as a separate app. Two things are still shared:

- **Local ports.** The bridge, the hub and the browser MCP listen on fixed ports, set per build type in
  `app/build.gradle.kts` (`buildTypes { debug { … } release { … } }`):

  | Build | `BRIDGE_PORT` | `HUB_PORT` | `BROWSER_MCP_PORT` |
  |---|---|---|---|
  | IDM release (`ai.antigem`) | 1236 | 1237 | 8767 |
  | IDM debug (`ai.antidev`) | 1238 | 1239 | 8768 |
  | the old `com.termux` build | 1234 | 1235 | 8765 |

  IDM uses the same ports as AntiGem, so if your build uses them too and either app is installed and running, they block each other. Pick unused
  numbers, for example 1250/1251/8770 for release and 1252/1253/8771 for debug. The Ubuntu chroot uses the bridge and
  hub ports + 100 (`CHROOT_PORT_OFFSET` in `AuthPreferences.kt`), so those must be free too.
- **The Ubuntu chroot folder (rooted phones only).** Both apps use `/data/local/antigem` (`BASE_DIR` in
  `app/src/main/java/ai/antigem/data/local/chroot/ChrootManager.kt`). If both apps use the chroot, change it.

---

## 7. Other things that still point at AntiGem

None of these break your build. Change them when you publish your own app:

| What | Where | Why |
|---|---|---|
| In-app updater | `DEFAULT_VERSION_URL` in `app/src/main/java/ai/antigem/data/updater/AppUpdateManager.kt`, and the APK URL in the same file | It reads AntiGem's `version.json` and offers **AntiGem's** APKs. Those have another package name and install as a second app. Point it to your own `version.json` and releases, or turn off update checks. |
| "Report a crash" link | `ISSUES_URL` in `app/src/main/java/ai/antigem/crash/CrashActivity.kt` | Crash reports would go to AntiGem's issue tracker. |
| About and GitHub links | `SettingsDialog.kt`, `AppUpdateDialog.kt`, `ChrootBuildScreen.kt` (search for `github.com/antigem`) | They open AntiGem's pages. |
| Bundled helper scripts | `app/src/main/assets/bin/` (`backup_*`, `restore_*`, `git_clone`) | Their first line is `#!/data/data/ai.antigem/files/usr/bin/bash`. The app runs them through bash, so they work. You only need to change this line if users run these scripts directly in the terminal. |

---

## 8. After installing: the Linux environment

Install your app, open it and set up the local Linux environment as usual. During setup it shows
"Adapting Termux files for io.mycoder…". That step is the rewrite from section 1. If you don't see it, your package
name is not 10 characters.

- **Minimal** (the official Termux bootstrap) is built for `com.termux`. It is rewritten completely for your package
  name, and so is every package you install later with `pkg`/`apt`/`dpkg`. Nothing else is needed.
- **Full environment** (the ready-made rootfs from the upstream AntiGem GitHub release) was made by the AntiGem app, so its files
  say `ai.antigem` instead of `com.termux`. The **paths** in it (`/data/data/ai.antigem/…`) are rewritten for your
  package name, so the shell, apt and the agents work. But a few `termux-tools` scripts also contain `ai.antigem` as the
  **app name**, and those are not rewritten. As a result, `termux-open`, `xdg-open`, `termux-wake-lock`,
  `termux-wake-unlock`, `termux-setup-storage`, `termux-reload-settings`, `termux-reset` and `termux-info` still try
  to reach `ai.antigem`. To fix it once, run this in your app's terminal:

  ```sh
  pkg reinstall termux-tools
  ```

  This downloads a fresh `termux-tools`. Your app rewrites it completely for your package name before it is
  installed.

If you change the package name of an app that is already installed, Android treats it as a new app with an empty data
folder. Set up the Linux environment again in the new app.

---

## 9. Check that it works

Build a debug APK and install it:

```sh
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/antiGem-debug.apk
```

Then, in the app's terminal, after the Linux environment is set up:

```sh
echo $PREFIX            # /data/data/io.mycoder/files/usr  (your package, not com.termux)
pkg install -y tree     # apt works and installs a package
tree --version
termux-wake-lock        # a wake lock appears in the app's notification (needs 2.3 + 2.4)
termux-open https://example.com       # opens the browser (needs 2.3 + 2.4)
```

From the PC, `adb shell pm list packages | grep mycoder` should list your package.

---

## 10. Troubleshooting

| What you see | Cause | Fix |
|---|---|---|
| The setup never shows "Adapting Termux files for …". The terminal shows `No such file or directory` for `/data/data/com.termux/…`, or `pkg`/`apt` fail and name `com.termux` | The package name is not 10 characters, so nothing was rewritten (section 1) | Use a 10-character `applicationId` (and debug name), reinstall, set up the Linux environment again |
| Debug build works but release doesn't (or the other way round) | Only one of the two names is 10 characters | Check both `applicationId` and the debug `variant.applicationId.set(…)` line (2.2) |
| `termux-open`, `termux-wake-lock` or `termux-setup-storage` do nothing, and `am` or logcat shows a `SecurityException` naming `ai.antigem` | `am` still sends as `ai.antigem` | Section 2.3 |
| Same commands fail and logcat says the component or class is not found (`…/io.mycoder.app.TermuxService`) | The shim classes still have the `ai.antigem.app` names | Section 2.4 |
| Same commands try to reach `ai.antigem` (logcat) after a **Full environment** install | The hosted rootfs's scripts still name AntiGem | `pkg reinstall termux-tools` (section 8) |
| The bridge or agents don't start while the real AntiGem is also running | Both apps use the same local ports | Section 6 |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` or `INSTALL_FAILED_SHARED_USER_INCOMPATIBLE` | A build with the same package name but another signing key is already installed | Uninstall the old one first (this deletes its data) |
