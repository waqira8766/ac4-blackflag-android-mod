# Device testing checklist

This project was built **statically verified only** — no gameplay or performance claims have
been tested on hardware by the author of this mod. Verify the following on your device and
keep the logs; they decide what goes into the next revision.

## 0. Before installing (saves!)

The mod APK is signed with a different key than the original port, so Android requires an
uninstall first. Your save lives in the app's internal storage:

1. In the original app: open the game menu → **Export or import the save…** → export.
2. Also make a manual copy of `Android/data/<package>/files/` if you can.
3. Uninstall the original, install `AC4-BlackFlag-mod-signed.apk`.
4. First launch: re-pick your RomFS (the storage permission does not survive reinstall),
   then import the save back.

## 1. Cheat engine

1. Start the game world (cheats arm only after the guest module is mapped; the arming
   thread retries for up to 6 minutes and logs its status).
2. Menu → **Cheats → Status**: confirm each implemented row shows `applied: n, failed: 0`
   after a minute of gameplay with the toggle on.
3. The full status report is appended to `ac4_diag.log` (share menu: "Share log").

Interpreting results:

* `failed > 0, applied = 0` while on → the chain does not resolve in your session
  (e.g. the value only exists in certain game states). Note which state you were in.
* A verified cheat working = one more row moves from "pending confirmation" to confirmed.

## 2. Rendering / frame rate

1. Menu → **Performance profile** → *Sustained 40 · 540p*: fully restart, check the overlay
   reads `40 fps · 540p` and holds 40 in dense scenes.
2. Try 30/60 and note stability; uncapped mode is for profiling only (host warning applies).
3. Compare 720p vs 540p battery/thermals on your device — the host thermal cap and ADPF are
   left at their defaults, so sustained clocks are the SoC's decision.

## 3. Turnip HAL driver (if you bundled one)

1. Menu → **Performance profile** → *Sustained 40* → install prompt → Install → fully
   restart the game.
2. `adb logcat -s ac4turnip` must show `Turnip HAL driver loaded from …` and the host log
   must show the driver line (`driver: … through libadrenotools`), **not** a fallback.
3. If the shim cannot resolve the HAL, the host falls back to the system driver and the
   log says why — file an issue with the logcat excerpt.

## 4. Known-safe failure modes

* Cheat library fails to load → the Cheats dialog shows the exact `UnsatisfiedLinkError`.
* A chain pointing at a not-yet-created object → counted as a failure, retried; no crash.
* Driver crash → the port's own per-driver fallback returns to the system driver once.

## 5. Reporting

Open an issue with: device model, Android version, the game menu's **Status** output,
`ac4_diag.log` (Share log), and the relevant `logcat` section. Do not attach any game files.
