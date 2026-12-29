# Android build notes (Zarcont Launcher Android, based on Rayan-XOO's Horizon fork)

These notes cover how the `arm64-v8a` APK is produced and two Android-only build details
that are not visible from a plain `cargo ndk build`.

## 1. Standard library built from source with pooled thread-local storage

On Android bionic, `thread_local!` in Rust falls back to `pthread_key_create` (one process-wide key
per static, `PTHREAD_KEYS_MAX` = 128 keys shared with ART, system libraries and GPU drivers).
This game links more than 128 `thread_local!` statics: with the stock prebuilt `std`, loading or
creating a world aborts with

    fatal runtime error: out of TLS keys, aborting

The APK therefore builds `std` from source (`-Z build-std=std,panic_unwind`) with a patched
`std/src/sys/thread_local/` for Android that stores every `thread_local!` of a thread in one pooled
list reached through two pthread keys (source of the patch, the test crate and the build scripts
live outside the repository in `work/std-tls-android/`, `work/tlstest/` and
`work/build-android-release.ps1`).

A rebuild of `std` needs a toolchain copy with the patched `rust-src` (linked as the
`horizon-android` rustup toolchain) and `RUSTC_BOOTSTRAP=1`. Changing `std` rebuilds every crate
(~30 minutes on the build PC).

## 2. `__aarch64_*` outline atomics for API < 30

A `std` compiled from source emits LLVM's outline atomics on aarch64, which bionic only exports
from API 30. The NDK ships them in
`toolchains/llvm/prebuilt/<host>/lib/clang/<ver>/lib/linux/libclang_rt.builtins-aarch64-android.a`.
`crates/horizon-android/build.rs` adds that archive to the link when the environment variable
`HORIZON_ANDROID_BUILTINS` names it; plain builds with the prebuilt `std` are unaffected.

## 3. One-shot test arguments (`launch-args.txt`)

`android_main.rs` reads `launch-args.txt` from the game folder once (and deletes it) and passes
the allowlisted flags to the game: `--benchmark <scenario>`, `--profile`, `--benchmark-set k=v`,
`--quickPlaySingleplayer <world>`, `--world <name>`, `--seed <n>`, `--render-distance <n>`,
`--frames <n>`, `--world-frames <n>`, `--creative`. Example, from a PC with adb:

    adb shell "echo '--benchmark travel --profile' > /sdcard/Android/data/dev.horizonlab.horizon/files/launch-args.txt"

then start the launcher and press Play; the report lands in `files/benchmarks/` and the capture
in `files/reports/` (readable with `horizon-perf`).
