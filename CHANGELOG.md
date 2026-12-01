# Changelog

## [1.2.0] — 2026-12-01
### Fixed
- Cheat engine arming: the status string contained "ready" even while the guest module
  was unmapped, so persisted cheats were restored but the apply thread never started
  until the menu was opened manually. The engine now reports "armed" only when the
  worker is running; the Java side retries until then.
- Configurable cheat values (Reales amount, speed multiplier) were defined but had no UI
  and were never persisted. New "Values / status" dialog with presets + custom input,
  persisted and applied live. Cheat ids are now read from the engine (nativeId) instead
  of hardcoded list positions.

### Changed
- The in-game port menu is redrawn with a premium interface (MenuUI): gradient panel with
  gold accents, header, row highlight, separators, ringed close button. Touch geometry is
  unchanged (same menuBox/menuRow helpers), so hit-testing is pixel-aligned.
- Three new GPU rows for Adreno 710 (all host-verified, opt-out only, stock defaults
  preserved): ADPF perf hints (DM_VK_ADPF), Thermal guard (DM_VK_THERMAL), ADPF boost in
  thermal (DM_VK_ADPF_THERMAL). Performance profiles now include Balanced 60 · 540p.

## [1.0.0] — 2026-11-30
First public release of the mod kit for the Android port of **Assassin's Creed IV: Black Flag**
(DroidPlay port, title `010044700DEB0000`, main build `85F5D5AB6187F602`).

## What's in this release

### In-game menu (added to the port's pause/gamepad menu)
- **Cheats** — individual toggles, Enable/Disable-All, persistent preferences, live
  applied/failed counters, and a Status dialog that explicitly separates
  *implemented / pending device probe / unsupported*.
- **Frame rate** — 60 fps (ported 60-fps patch), 30 fps, the game's own step,
  40 fps (experimental pacing), uncapped (host profiling mode).
- **Performance profile** — Sustained 40 · 540p (Adreno 710), Performance 60 · 720p,
  Battery 30 · 480p, Sharpness 60 · 1080p.
- **Render quality** — 360p / 480p / 540p / 600p / 720p / 900p / 1080p.
- **Overlay** — FPS counter with actual render resolution (e.g. `40 fps · 540p`).

### Cheat status (honest labelling)
- **Implemented** (verified Atmosphere programs for this exact build; on-device
  confirmation pending): unlimited health, max health bar, underwater breath, Jackdaw
  invincibility, unlimited Reales (value-configurable), speed up.
- **Pending device probe**: bullets, darts, smoke bombs, consumables, ship resources,
  crew, ship ammo, instant reload — **no offsets are shipped for these** (nothing guessed);
  verified codes can be added at runtime via `AC4_CHEATS_FILE`.
- **Unsupported**: no fall damage, one-hit kills, invisibility, wanted-level control,
  unlock-all — require runtime code hooks or save edits; not implemented.

### Turnip HAL support
`libturniphal.so` — a ~9 KB shim that lets Mesa Turnip **HAL-format** drivers (exporting
only `HMI`, e.g. Adreno 710/720/722 builds) load through the port's adrenotools path,
which otherwise expects classic drivers. All HAL device offsets were verified statically
against the driver binary. The driver itself is unmodified; stock-driver choice, crash
fallback, thermal cap and ADPF are fully preserved.

### Safety properties (statically verified, reproducible)
- Only `classes.dex` (plus the signer's manifest) changes vs the input APK.
- `assets/game/spv.zip`, `assets/game/code/main.patched.bin`, the patch TSVs, all host
  libraries, `AndroidManifest.xml` and `resources.arsc` stay **byte-identical** —
  enforced by `tools/verify_apk.py` at the end of every build.
- Saves, controls, licensing checks and mission logic untouched; with all toggles off the
  game behaves exactly as the original.

## How to build it yourself

See the README (and `docs/RU.md` на русском). Short version:

```bash
# your own copy of the port APK as original.apk; optional Turnip HAL zip in turnip/
bash tools/setup.sh                 # fetch public toolchain
python3 patches/patch_smali.py      # (build.sh also runs this from a fresh decode)
AC4KS_PASS="your-passphrase" bash tools/build.sh
```

Output: `AC4-BlackFlag-mod-signed.apk`, v2+v3 signed with your locally generated key.

## Why no APK is attached to this release

The port APK (and any GPU driver) contains third-party copyrighted material and is far
beyond GitHub's release size limits. This repository deliberately distributes **only its own
code**: apply it to your own copy, and read `docs/DEVICE-TESTING.md` first (especially the
save-export step — the re-sign forces an uninstall).

**Offline single-player use only.** No game, port, or driver binaries are distributed here.
Credits for the original Atmosphere cheat programs: Patjenova, Retroboy and the Atmosphere
cheat-VM authors; the port and the game remain the property of their respective owners.

