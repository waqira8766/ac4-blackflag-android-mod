# Architecture — how the port works and where this mod hooks in

Findings below were established by static analysis only (JADX, Apktool, Ghidra 11.3.2 with
DWARF symbol recovery, Capstone, pyelftools). Nothing was executed on a device from this
project.

## The runtime

The port is a Switch→Android "DroidPlay"-style wrapper:

```
GameStart (activity)
  ├── extracts assets/game/* → <extFiles>/games/<TID>/
  ├── user picks their own RomFS.img (SAF) → DM_ROMFS=fd:<fd>:<off>:<len>
  ├── Os.setenv(DM_* …)                    ← the host is env-configured
  └── GameActivity (NativeActivity)
        └── libmain_hook.so  → libhook_impl.so (linker namespace escape)
              └── libdmhost_<titleid>.so  (the "dm" host)
                    ├── boots code/main.patched.bin  (the Switch NSO, in-process)
                    ├── code/sdk.patched.bin        (the Switch SDK NSO)
                    └── renders via Vulkan (adrenotools driver override)
```

* `assets/game/spv.zip` is **not** ROMFS content: it is 88,628 pre-baked SPIR-V shader
  modules (`.spv` + `.res.json`) produced by the porter. The real ROMFS is user-supplied.
* Patch metadata: `main.cuts.tsv` (in-place instruction swaps, **big-endian hex**),
  `main.gates.tsv` (svc → host gates), `main.sites.tsv` (x18/TLS access rewrites),
  `main.fixups.tsv` (image layout + feature markers such as `# RENDER_SCALE 1`).
* The guest module image `main.patched.bin` preserves the original NSO layout
  (.text at 0, rodata at `0x2A38000`, data at `0x44C4000`, appended patch area at
  `0x5AC0000`). Its build id matches the published Atmosphere cheats set
  (`85F5D5AB6187F602`), so **module-relative offsets in Atmosphere programs apply
  unchanged**. The host maps this file at runtime; the cheat engine finds the base by
  scanning `/proc/self/maps` for `main.patched.bin`.

## Host configuration (verified by decompiling `dm_fps_state_apply` and friends)

| Env var | Semantics (host-validated) |
|---|---|
| `DM_FPS_TARGET` | 0 / 30 / 60 only for this title; 0 = the game's own 30-fps step |
| `DM_PRESENT_HZ` | present tick; **0 = uncapped** (host logs a profiling warning) |
| `DM_PRESENT_INTERVAL` | `display` = one frame per tick |
| `DM_VSYNC_HZ` | synthesized vsync thread rate |
| `DM_OPMODE` | 0 = handheld (720p base), 1 = docked (1080p base) |
| `DM_RENDER_SCALE` | 0.5 … max; scales the 3D render height before AnvilNext derives the width |
| `DM_VK_PRESENT_TIMING` | auto-ON iff the driver reports VK_GOOGLE_display_timing |
| `DM_VK_ADPF` / `DM_VK_THERMAL` | Snapdragon performance hints / thermal cap (defaults preserved) |
| `DM_VK_DRIVER` | `system` or a driver file path (see below) |

`dm_fps_state_apply` patches a state block injected into the guest at `main+0x5AB0000`:
`[0]` fps target (float), `[0x10]` render scale, `[0x40]` dynamic-resolution flag,
`[0x64]` screen aspect.

## Driver loading chain (why the shim exists)

```
vk_driver_load → open_custom(driver_path)
  → dlopen("libadrenotools.so")
  → adrenotools_open_libvulkan(…, driver_path, …)     # namespace + hook setup
  → returns a handle
  → dlsym(handle, "vkGetInstanceProcAddr")            ← must exist in the driver file
```

The bundled adrenotools is a simplified variant: it has **no zip-package parsing and no
HMI/HAL support** (verified by decompiling `adrenotools_open_libvulkan` — zero references to
`HMI`). A Mesa Turnip HAL driver exports only `HMI`, so the chain fails and the host falls
back to the system driver.

`libturniphal.so` (this mod) stands in as the driver file and forwards the three loader
entry points into the HAL device. Verified statically against the shipped HAL driver:

* `HMI` = `hw_module_t` at `0x80DB30`: tag `"HWMT"`, id `"vulkan"`, methods at `+0x18`
* `methods->open(module, id, &dev)` **ignores the device id** and allocates a 0x90-byte device
* device slots: `+0x70` close stub, `+0x78` `vkEnumerateInstanceExtensionProperties`,
  `+0x80` `vkCreateInstance`, `+0x88` `vkGetInstanceProcAddr`

The real driver file is loaded through a memfd copy (app storage is noexec), and its path is
passed via `AC4_TURNIP_HAL`. The host's per-driver crash-fallback state and the stock driver
option remain untouched.

## Java layer (where the smali patches hook)

* `GameStart.applyBlackFlagDisplay` → `Ac4Mods.applyDisplay` (all 7 render qualities)
* `GameStart.start` → `Ac4Mods.applyEnv` (frame-rate/pacing env, staged save apply, `Ac4Cheats.arm`)
* `Gamepad.menuN/menuId/menuLabel/menuValue/menuAct` → three new rows (11/13/14):
  Frame rate, Performance profile, Import / Export
* `Gamepad.fpsTick` → `Ac4Mods.fpsLabel` (`"40 fps · 540p"`)
* `Gamepad.chooseRenderQuality` → `Ac4Mods.chooseRenderQuality`
* `GameStart.renderQuality` → `Ac4Mods.renderQuality` (extended set)
* `GameActivity.onActivityResult` → `DataManager.onActivityResult` for request codes
  41 (bundle), 42 (custom file) and 43 (SAF export fallback); code 3 (Turnip picker)
  stays intact.

The licensing/anti-tamper module (`io.avm.r7`), save format, and touch controls are
untouched. `patches/patch_smali3.py` contains the v1.3.0 patches; `patches/patch_data.py`
contains six more asserted anchors for the v1.4.0 Data Manager row and activity result
dispatch. Both fail loudly if a future port version drifts.

## Data Manager storage model (v1.4.0)

```
GameActivity (NativeActivity)
  └── Gamepad pause menu row id 14
        └── DataVaultUI (code-only premium dialog)
              ├── DataManager.exportToDownloads
              │     └── MediaStore.Downloads (Download/AC4Mod, IS_PENDING)
              ├── DataManager.startBundlePicker / startCustomPicker
              │     └── ACTION_OPEN_DOCUMENT (SAF)
              └── backups
                    files/backups/<stamp>-<type>/
                      manifest.json + settings.json + payload/…
```

* Settings are serialized as typed JSON (`game`, `nxnative`, `launcher_<TID>`); only
  allowlisted keys are accepted. `settings.json` always carries the effective
  `render_quality`/`frame_rate` defaults so an untouched install produces an importable
  bundle.
* Bundle entries are restricted to `settings.json`, `files/black-flag-touch.json`,
  `saves/<TID>`/`<TID>_device`, `external/env.txt`, `external/games/<TID>/launcher.txt`,
  `…/vk_start.txt` and capped `logs/`. ROMFS, game code, shaders and the driver binary are
  never read or written.
* `env.txt` / `launcher.txt` imports are line-validated to `DM_*` keys only.
* Save entries are never written into a live save. They go to `files/saves-import/` with a
  `.pending` marker; `Ac4Mods.applyEnv` calls `DataManager.applyPendingSaves()` at the next
  launch, renames the old `saves/<TID>` to `.before-import-<stamp>`, then renames the staged
  directory into place. This avoids racing the engine's `saves/<TID>.work → <TID>` commit.
* Backups and rollback use the same allowlist/mapping; a failed restore attempts to apply
  the automatically created `pre-rollback` snapshot.

### Toolchain note

`javac -parameters` is mandatory for the new classes with this build-tools 34 / D8 8.2.2
toolchain: D8 crashes on `MethodParameters` entries with empty names, which javac emits for
some anonymous inner-class constructors. The same D8 build also cannot dex anonymous
generic `Comparator` bridge methods, so `DataManager` uses a small insertion sort.

See [DATA-MANAGER.md](DATA-MANAGER.md) for the bundle schema, security checks and device
test plan.
