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

## 4. Import / Export Data Manager (v1.4.0)

1. Start the game, open the pause menu. There must be **11 rows** in the Black Flag menu:
   the stock rows, Frame rate, Performance profile and **Import / Export**.
2. Open **Import / Export**. The dark Data Vault panel must render without touching the
   game; Close/back must return safely.
3. **Export to Downloads**: the progress dialog disappears; the file must appear in
   `Download/AC4Mod/` and in the Data Vault's **Public Downloads** list. Open and Share must
   launch a system handler (or fall back to a chooser). No storage permission prompt should
   appear on Android 13–16.
4. **Import bundle**: pick the exported ZIP. A preview must show the entry count, settings
   and save warning. After **Back up & import**, `adb shell ls
   /data/user/0/org.nxnative.game.t010044700deb0000/files/backups/` must show a
   `pre-import-*` directory. **Rollback last import** must restore it.
5. **Save staging**: import a bundle containing saves. Verify files under
   `files/saves-import/` and `.pending`. Fully restart the game; the save must load and
   `files/saves/.010044700DEB0000.before-import-*` must exist. Do not judge save import
   before a restart.
6. **Custom import**: pick a settings JSON, a `game.xml`, a touch layout, and an arbitrary
   binary. Settings must apply after restart; the binary must land under
   `files/imports/<stamp>/` and must not execute.
7. **Android 16**: repeat export/import/list. MediaStore/SAF must work with no
   `WRITE_EXTERNAL_STORAGE` or `MANAGE_EXTERNAL_STORAGE` grant. If an OEM rejects the
   MediaStore insert, the export dialog must offer the system “Choose location” fallback.

## 5. Known-safe failure modes

* Cheat library fails to load → the Cheats dialog shows the exact `UnsatisfiedLinkError`.
* A chain pointing at a not-yet-created object → counted as a failure, retried; no crash.
* Driver crash → the port's own per-driver fallback returns to the system driver once.

## 6. Reporting

Open an issue with: device model, Android version, the game menu's **Status** output,
`ac4_diag.log` (Share log), and the relevant `logcat` section. Do not attach any game files.
