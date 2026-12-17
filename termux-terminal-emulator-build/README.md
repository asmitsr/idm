# Termux terminal emulator (vendored)

The `vendor/terminal-emulator/` directory contains the terminal-emulator sources
from Termux [v0.118.1](https://github.com/termux/termux-app/tree/43317b78c920a48254f8846f5e14b5f873faa271/terminal-emulator)
(commit `43317b78c920a48254f8846f5e14b5f873faa271`), vendored into this repository
so the build needs no extra submodule. This Gradle wrapper compiles the Java
sources and uses the upstream `Android.mk` to build `libtermux.so`.
The link flags in `build.gradle.kts` set 16 KB ELF segment alignment for the packaged library.

Licensing: the `termux/termux-app` repository is GPLv3-only, with an exception for
the Terminal Emulator for Android code, which is Apache License 2.0 — see the
[upstream license and exceptions](https://github.com/termux/termux-app/blob/43317b78c920a48254f8846f5e14b5f873faa271/LICENSE.md),
the vendored copy in [vendor/LICENSE.md](vendor/LICENSE.md), and the
[Apache 2.0 license text](LICENSE-APACHE-2.0.txt).
