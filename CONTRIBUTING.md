# Contributing

## Ground rules (what keeps this project credible)

1. **No guessed offsets, ever.** A cheat goes into `native/cheatmenu.c` (or a
   runtime file for `AC4_CHEATS_FILE`) only with verification evidence:
   the program's origin (public Atmosphere listing, or your own pointer scan),
   the exact title/build id it was verified against, and ideally a device log
   showing `applied > 0, failed = 0`.
2. **Honest status labels.** Every menu row and doc table stays in one of three
   buckets: *implemented*, *pending device probe*, *unsupported*. Never move
   something to "implemented" without device confirmation — say which device,
   which build, and what the probe log showed.
3. **Never commit build inputs or secrets**: no APKs, no keystores, no
   passwords, no driver binaries. `AC4KS_PASS` comes from the environment;
   the `.gitignore` is there for a reason.
4. **Keep the patch surgical.** `patches/patch_smali.py` must keep its
   exact-anchor assertions — if a future port version drifts, the build should
   fail loudly, not produce a silently broken APK. Update anchors consciously,
   and re-run `tools/verify_apk.py` for every change.
5. ROMFS data, the guest image and host libraries remain byte-identical —
   `tools/verify_apk.py` enforces this and must pass in CI-like fashion for
   every merged PR.

## Adding a newly verified cheat without a rebuild

Ship it as an Atmosphere-format text file and set `AC4_CHEATS_FILE` to its
path (the engine loads it at init). If you want it built in instead, add the
program table + id/name in `native/cheatmenu.c` and mirror the id order in
`java/org/nxnative/android/Cheats.java#idOf`.

## Reporting issues

Include: device model, Android version, the game menu **Status** output, the
`ac4_diag.log` share, and relevant `logcat` lines. Do **not** attach game
files, the APK, or driver binaries.
