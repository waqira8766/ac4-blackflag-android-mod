# AC4 Black Flag — Android Port Mod (performance profiles & data manager)

Always-on offline cheats, selectable render resolutions, frame-rate options, Turnip HAL driver
support and a premium Import / Export Data Manager for the Android port of **Assassin's Creed IV: Black Flag**
(DroidPlay/NXNative port, title `010044700DEB0000`, main build `85F5D5AB6187F602`).

This repository contains **only the mod's own code and patch tooling**. It ships no game
files, no ported APK and no GPU driver binaries — you apply it to **your own copy** of the
port APK, exactly as documented below.

---

## Features

### In-game menu (added to the port's existing pause/gamepad menu)

| Row | What it does |
|---|---|
| **Frame rate** | 60 fps (ported 60-fps patch) · 30 fps · the game's own step · **40 fps (experimental)** · Uncapped (host profiling mode) |
| **Performance profile** | Sustained 40 · 540p (Adreno 710) · Balanced 60 · 540p · Performance 60 · 720p · Battery 30 · 480p · Sharpness 60 · 1080p |
| **Import / Export** | Premium Data Vault: bundles to public `Download/AC4Mod/`, SAF imports, custom files, local backups, rollback and staged save restore (see [docs/DATA-MANAGER.md](docs/DATA-MANAGER.md)) |
| Render quality | **360p / 480p / 540p / 600p** / 720p / 900p / 1080p (via `DM_OPMODE` + `DM_RENDER_SCALE`) |
| Overlay | FPS counter now also shows the actual render resolution, e.g. `40 fps · 540p` |

> v1.3.0 removed the interactive cheat menu after a Redmi Pad Pro crash. The verified cheats now
> run permanently and automatically (health, breath, ship health, Reales), with no UI surface.
> Ubisoft Club rewards are enabled through the port's own supported launch mask. v1.4.0 adds the
> Data Manager and leaves the manifest, package name and save format untouched. To update an
> installed v1.3.0 build, sign with the **same keystore** used for that release.

### Permanent cheats (v1.3.0, no UI)

| Status | Items |
|---|---|
| **Always-on, implemented** — verified Atmosphere-format programs for this exact build; on-device confirmation pending | Unlimited health · underwater breath · Jackdaw invincibility · unlimited Reales |
| **Pending device probe** — no offsets shipped (nothing is guessed); verified codes can be added at runtime via `AC4_CHEATS_FILE` | Bullets, darts, smoke bombs, consumables · wood/metal/cloth/sugar/rum · crew, cannonballs, mortars, heavy shot · instant reload |
| **Unsupported** — would require runtime code hooks or save-data edits; not implemented | No fall damage · one-hit kills · invisibility · wanted-level disable · unlock-all |

Additional verified Atmosphere programs are loaded at runtime from a plain text file (the
standard Atmosphere cheat format) pointed to by the `AC4_CHEATS_FILE` environment variable —
no rebuild needed.

### Turnip HAL driver support

Some Mesa Turnip builds for Adreno 710/720/722 are packaged as Android **Vulkan HAL modules**
(they export only `HMI`, not `vkGetInstanceProcAddr`). The port's adrenotools path expects the
classic format, so those drivers silently fail. This mod adds `libturniphal.so`, a ~9 KB shim
that:

* exports `vkGetInstanceProcAddr` / `vkCreateInstance` / `vkEnumerateInstanceExtensionProperties`,
* loads the real HAL driver through a memfd copy (app storage is noexec),
* resolves `HMI → methods(+0x18) → open("vk") → device +0x88` (all offsets statically verified
  against the driver binary — see `docs/ARCHITECTURE.md`),
* leaves the driver itself **unmodified**, and leaves the port's stock-driver choice, crash
  fallback and thermal protections fully intact.

Present-timing frame pacing auto-enables only when the driver reports
`VK_GOOGLE_display_timing` — nothing is forced past the host's own capability detection.

### Deliberately **not** implemented (and why)

Commonly requested, but not safe to ship without device-verified evidence:

| Requested | Why not |
|---|---|
| All upgrades cost 0 | Upgrade cost is enforced by guest code (instruction level), not by a memory value. The engine only writes data; patching code needs a runtime code hook, which this project deliberately avoids. |
| Story at N% completion | Sequence/progression flags live in save data. Forging them desynchronises mission triggers, cutscenes and checkpoints. |
| Unlock all weapons/outfits/equipment (non-Uplay) | Progression-gated save-data edits carry the same corruption risk. |

The one unlock that is a supported, engine-negotiated path — the Uplay reward mask — is enabled
permanently through the port's own launch parameter. Everything else above risks save corruption
on first use, so it stays off the build.

### What is deliberately untouched

ROMFS data, the patched game image (`main.patched.bin`), the host runtime libraries, the
manifest, resources, the save system, touch controls, the licensing check and all mission logic
are **byte-identical** to the original APK. Permanent cheats are fault-safe `/proc/self/mem`
writes guarded by pointer/range checks; the Data Manager only touches allowlisted user data.

---

## Build

Requirements: JDK 17+, Android SDK build-tools 34 (`d8`, `apksigner`, `zipalign`) and platform
`android.jar` (34), Android NDK r27c (or newer), apktool 2.9.3, Python 3.

```bash
# 1. Put YOUR copy of the port APK here as original.apk (never redistributed by this repo)
#    and, optionally, a Turnip HAL driver zip at turnip/Turnip-710-720-722-v4.7.zip.

# 2. One-time deps (edit to your environment):
#    tools/setup.sh   — or install apktool / build-tools / android.jar / NDK yourself

# 3. Build and sign. tools/build.sh decodes original.apk into a fresh work/ tree and
#    applies patch_smali3.py + patch_data.py with asserted anchors. To update an
#    installed build, point AC4KS_FILE at the SAME keystore used for that release.
export AC4KS_PASS="choose-your-own-passphrase"
export AC4KS_FILE="path/to/your-existing.keystore"   # optional; default ./ac4-mod.keystore
bash tools/build.sh
```

Output: `AC4-BlackFlag-mod-signed.apk` — only `classes.dex` plus three added files differ from
the input APK (see *Verification* below). The Data Manager adds Java classes only; it adds no
permissions, resources, activities or native libraries.

### Recommended driver pairing (Snapdragon 7s Gen 2 / Adreno 710)

The *Sustained 40 · 540p* profile pairs well with a current Mesa Turnip build. After installing
the bundled driver (if you packaged one), fully restart the game. The stock ("system") driver
remains selectable at any time from the port's own **Vulkan driver** menu row, and the host's
per-driver crash fallback keeps working.

---

## Verification method (all static; no device needed to reproduce)

```bash
# entry-by-entry comparison with the original APK
python3 tools/verify_apk.py original.apk AC4-BlackFlag-mod-signed.apk
APK=AC4-BlackFlag-mod-signed.apk REF_APK=original.apk \
  SMALI_DIR=work/smali/org/nxnative/android python3 tools/verify_data_manager.py

# re-disassemble the result and confirm the hooks
java -jar apktool.jar d --no-res --no-assets AC4-BlackFlag-mod-signed.apk -o verify
grep -n "DataManager\|dataManagerValue" verify/smali/org/nxnative/android/*.smali
```

Expected diff vs the original: `classes.dex` changed; `META-INF/MANIFEST.MF` regenerated by the
signer; old signature files removed; **added**: `lib/arm64-v8a/libac4cheats.so`,
`lib/arm64-v8a/libturniphal.so`, `assets/game/turnip/…zip`, new signature files. Everything
else — including `assets/game/spv.zip` and `assets/game/code/main.patched.bin` — must hash
identically.

See `docs/ARCHITECTURE.md` for the full reverse-engineering write-up (host environment
variables, the FPS/render state block at `main+0x5AB0000`, the driver loading chain, and the
HAL device layout) and `docs/CHEAT-PROGRAMS.md` for the verified cheat programs and the
verification evidence.

## Documentation

* [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — how the port works and where the mod hooks in
* [docs/DATA-MANAGER.md](docs/DATA-MANAGER.md) — bundle format, Downloads/SAF policy, backups, save staging
* [docs/CHEAT-PROGRAMS.md](docs/CHEAT-PROGRAMS.md) — verified programs, formats and anchors
* [docs/DEVICE-TESTING.md](docs/DEVICE-TESTING.md) — device test checklist and log reading
* [docs/RU.md](docs/RU.md) — краткая инструкция на русском

## Responsible use

* **Offline single-player only.** Never use with online services, leaderboards or multiplayer.
* Use only with your own, legally obtained copy of the game.
* This project hosts no copyrighted game data and no third-party driver binaries.
* The mod is a personal-use trainer; the game remains the property of its publisher,
  and the port of its author. Credits for the original Atmosphere cheat programs go to their
  original authors (Patjenova, Retroboy and others — see docs).

## License

MIT for this repository's own code (`native/`, `java/`, `patches/`, `tools/`). It does not
cover the game, the port, or any third-party driver.
