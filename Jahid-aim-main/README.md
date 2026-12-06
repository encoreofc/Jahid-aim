# Jahid Aim

Root-only memory reader + overlay skeleton for Carrom Pool (`com.miniclip.carrom`).
No screen capture, no container, no VirtualApp fork — this assumes the game and
the app run on a rooted phone where `su` works, and reads the game's memory
directly with `process_vm_readv`.

## What is real vs. gated

Written, but never compiled or run by me (static read only; native reader passes a host `g++ -fsyntax-only` check, nothing else):
- Native reader (`native/reader/reader.cpp`): finds the configured module in
  `/proc/<pid>/maps`, resolves a pointer chain with bounds checks on every
  intermediate pointer, and reports JSON over stdout. Re-validates the module
  is still mapped every cycle, and reports `module_gone` / `stale` instead of
  silently reading garbage.
- `RootReaderBridge.kt`: stages the binary + config into the app's own files
  dir, finds the game's pid with `su -c pidof`, runs the reader under `su -c`,
  and turns its stdout into typed states.
- `OverlayService.kt`: a real `TYPE_APPLICATION_OVERLAY` foreground service
  that shows the current state (including "not configured" and "stale") and
  a dot once the reader reports a striker position.
- `Trajectory.kt`: pure, unit-testable wall-bounce/coin-contact math, not
  wired to live coin data yet (see below).

Deliberately gated, because I do not have a Carrom Pool dump:
- `app/src/main/assets/offsets.json`: every offset is `0`, every chain is
  `[]`, `status` is `"unknown"`. The native reader checks `status == "ready"`
  before touching any address and refuses otherwise — it will not read with
  zeroed offsets and claim a result.
- Coin positions: `coin_*` fields exist in the schema but nothing reads them
  yet, since there's nothing confirmed to read.
- World-to-screen mapping: the dot the overlay draws today uses the raw
  x/y the game stores internally, in whatever units and axis orientation
  that build's engine uses (un-stated — see "Known gaps" below). Until you
  confirm the coordinate system, treat the dot's position as a debug value,
  not a trustworthy on-screen marker.

## Build

CI (recommended): push to `main` or run the workflow manually from the
Actions tab. It compiles `reader.cpp` with the NDK for arm64, drops the
binary into `app/src/main/assets/reader_arm64`, then runs
`./gradlew assembleDebug`. Download `JahidAim-debug-apk` from the run's
artifacts.

Local build:
```bash
# 1. Compile the native reader (needs an installed Android NDK; adjust the path)
NDK=$ANDROID_SDK_ROOT/ndk/26.1.10909125
$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android28-clang++ \
  -std=c++20 -O2 -static-libstdc++ \
  -o app/src/main/assets/reader_arm64 native/reader/reader.cpp
chmod 755 app/src/main/assets/reader_arm64

# 2. Build the APK
gradle wrapper --gradle-version 8.9   # once, if gradlew isn't present yet
./gradlew assembleDebug
```
Not built or run here — this is source only; the above has not been executed
by me, since I have no Android SDK/NDK or device access.

## Checks to run before trusting any output

1. `adb install app/build/outputs/apk/debug/app-debug.apk`, open it, tap
   "Check root (su)" — confirm it reports `uid=0`.
2. Grant the overlay permission with the button.
3. Open Carrom Pool, start a local/practice match, then "Start overlay".
   With `offsets.json` unfilled you should see
   "offsets not configured for this build" — that confirms the gate works
   and nothing is silently reading zeros.

## Finding the real offsets (the actual missing piece)

This needs your phone, root, and one of IDA/Ghidra/Binary Ninja plus
ReClass.NET or GameGuardian. Shortest path:

1. **Confirm the module and get a version.** With the game open and a match
   running: `su -c 'cat /proc/$(pidof com.miniclip.carrom)/maps' | grep libcpp_code`
   — note the base address. `dumpsys package com.miniclip.carrom | grep version`
   for the exact version string; put both in `offsets.json`'s `build_name`/
   `build_version` once you proceed.
2. **Dump the module** off the running process (don't trust the on-disk
   split APK copy if it's encrypted/compressed differently) — a root file
   copy or a memory dump via GameGuardian's module export works.
3. **Find the striker object with a value scan**, not a disassembler, first:
   open a match, note the striker's approximate on-screen position, and in
   GameGuardian do a float scan for its world-space X near a value you can
   predict (center of the board is often `0.0` for one axis if the engine
   centers the origin there — confirm, don't assume). Move the striker
   slightly and do a "changed value" scan to narrow candidates.
4. **Once you have one confirmed address, find what points to it** — in
   GameGuardian, use "find what accesses this address" while nudging the
   striker, or in Ghidra, search the module's data section for a static
   pointer to that address's containing allocation, then trace backward
   until you find something anchored to the module's load base (a true
   static offset, not a heap address that moves every run).
5. **Record each link of that chain** — module+offset, then each
   `base + offset -> pointer` step — into `striker_base` / `striker_chain`
   in `offsets.json`, with the final element as the byte offset from that
   resolved object to the X field (Y usually immediately follows as the next
   4 bytes, confirm rather than assume). Set `status` to `"ready"` only once
   you've verified a read actually tracks the striker moving.
6. **Coins**: same approach, but you're looking for a list/array rather
   than a single object — in ReClass.NET or Ghidra, look for a loop that
   iterates a count and a stride near the striker's own class, since engines
   usually keep all "piece" objects in one typed container.

## Known gaps

- Coordinate system of `libgame-CARROM*.so (observed: libgame-CARROM-GooglePlay-Gold-Release-Module-1498.so, 51554 KB)` (up axis, origin, units) — unstated,
  confirm empirically in step 3 above rather than assuming it matches the
  `engine_playbooks` defaults for a different engine.
- No world-to-screen transform exists yet; the overlay dot is raw game-space
  until you add one, which needs a confirmed camera/projection source or a
  simple two-point screen calibration you do by hand.
- Coin reading, trick-shot bounce rendering (wiring `Trajectory.kt` to live
  coin data), and any autoplay/input path are not started.

## No root yet: locating libgame-CARROM*.so (observed: libgame-CARROM-GooglePlay-Gold-Release-Module-1498.so, 51554 KB)

"Inspect game install" writes `Downloads/JahidAim/inspect.txt`: version, install
paths, every `.so` inside every installed APK/split, and the native lib dir.
If `libgame-CARROM*.so (observed: libgame-CARROM-GooglePlay-Gold-Release-Module-1498.so, 51554 KB)` is in none of them, it is not shipped in the installed
APKs (for example downloaded by the game into its private storage at runtime),
and without root it cannot be reached from this app.

## Root recon (when root works on the phone)

Start Carrom Pool, open a match, then tap "Root recon". It runs `assets/recon.sh`
under `su`: game pid, version, the `libcpp_code` lines of `/proc/<pid>/maps`
(shows how and where the engine is mapped), any `libcpp_code*` file found on
disk (copied to `Downloads/JahidAim/`), and the game's private files listing.
Output is also saved as `Downloads/JahidAim/recon.txt`.

## Copying the installed game APKs (no root, no PC)

The "Copy game APKs + arm64 libs" button calls `ApkExtractor`. It copies the
installed game's base and split APKs into the app's files dir
(`files/carrom_apks/`), then extracts `lib/arm64-v8a/*.so` into
`files/carrom_libs/`. It needs the game installed on the same device. Feature
modules that were never downloaded will not appear. Not built or run here.


## Carrom Pool 19.7.0 static findings and live scanner (added)

- `docs/carrom-19.7.0-static-findings.md`: StrikerLogic vtable candidates, the position candidate at `this+0x10` (double), and open items. These are candidates, not `offsets.json` values.
- `tools/`: read-only Python scripts for the static analysis (run in Termux).
- `native/instscan/`: a root-only live scanner. `find` locates object candidates by vtable pointer, and `watch` prints their fields. Not built or run by me.

`offsets.json` is still unchanged (`status: "unknown"`). Candidates must be confirmed at runtime before they are written there.


## Match recording (starts with the overlay, runs until stopped)

Start the overlay (or tap "Start match recording") at any time. The recorder waits for the game, finds StrikerLogic candidates by vtable pointer, and logs every change of their fields for the whole match, re-finding candidates every 20 seconds. The log is copied to `Downloads/JahidAim/match_<time>.log` after every cycle and when stopped. Stop it with "Stop overlay".

Needs root, and the scanner built by CI (`app/src/main/assets/instscan_arm64`). The vtable RVA is a static candidate; the log shows whether candidates match.
