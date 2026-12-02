# Import / Export Data Manager (v1.4.0)

The v1.4.0 port menu adds a fourth Black Flag row, **Import / Export** (id `14`), which opens
the Data Vault: a self-contained, no-AndroidX manager for mod settings, saves, backups and
support logs.

## Why it exists

The mod has no network permission for its own data and must keep `AndroidManifest.xml`
byte-identical to the original port (no new permissions, no new activities, no FileProvider).
Android 10–16 scoped storage therefore rules out legacy `/sdcard` writes. The Data Vault uses
only APIs that need **no runtime storage permission**:

* **Export** — `MediaStore.Downloads` with
  `RELATIVE_PATH = "Download/AC4Mod/"`, `IS_PENDING = 1`, then `IS_PENDING = 0` after the
  bytes are written. This is the documented Android 10+ way to contribute to public Downloads.
* **Import / custom file** — `ACTION_OPEN_DOCUMENT` via the Storage Access Framework.
* **Backups** — app-internal `filesDir/backups/`; nothing outside the app sandbox.
* **Fallback export** — `ACTION_CREATE_DOCUMENT` if an OEM MediaStore rejects the insert.

No `WRITE_EXTERNAL_STORAGE`, `READ_MEDIA_*`, `MANAGE_EXTERNAL_STORAGE`, legacy path or
`requestLegacyExternalStorage` is used or requested. `tools/verify_data_manager.py` asserts
this statically.

## Menu

```
Pause menu
  …
  Frame rate
  Performance profile
  Import / Export        <-- id 14, value = backup count / last backup
```

The premium panel is drawn in code by `DataVaultUI.java` (dark steel/gold, cards, scroll,
safe-area-aware dialog window). It does not touch `resources.arsc` or the manifest.

## What a bundle contains

A ZIP with a `manifest.json` and a `settings.json`; entries are SHA-256 checked on import.

| Logical path | Source | Notes |
|---|---|---|
| `settings.json` | `game`, `nxnative`, `launcher_<TID>` prefs | allowlisted keys only |
| `files/black-flag-touch.json` | app files | validated touch layout |
| `saves/<TID>/**` | app files | committed save only; `.work` transactions excluded |
| `saves/<TID>_device/**` | app files | device save when present |
| `external/env.txt` | external files root | only `DM_*` keys accepted |
| `external/games/<TID>/launcher.txt` | external game dir | only `DM_*` keys accepted |
| `external/games/<TID>/vk_start.txt` | external game dir | diagnostic record |
| `logs/ac4_diag.log`, `logs/host-log.txt`, `logs/last_session.log` … | logs | capped at 8 MiB each |

Never included: ROMFS (`RomFS.img`), `games/<TID>/code`, `spv.zip`, shaders, the Turnip driver
binary, `cache/`, `turnip-driver.so`, or any APK/ROMFS game data.

## Backups and rollback

* **Create backup** writes a timestamped directory under `files/backups/` with
  `settings.json`, `payload/…` and `manifest.json` (type `manual`).
* **Every import first creates a `pre-import` backup**; the `.last-import` marker identifies the
  rollback point (a failed import never creates that marker).
* **Restore** first creates a `pre-rollback` snapshot, then applies the chosen backup. A failed
  restore automatically tries to put the pre-rollback snapshot back.
* **Rollback last import** restores the marked `pre-import` backup, removes a custom file created
  by that import, and clears both markers. It stages old saves only when that import actually
  contained saves; settings-only imports never rewind save progress.
* The last 10 backups are retained; the current rollback target, the newest `pre-import` and the
  newest `pre-rollback` are always kept.
* Settings restore is authoritative (allowlisted keys absent from the snapshot are removed), and
  config files that did not exist at snapshot time are removed.
* Backup restore is intentionally a **merge into allowlisted paths**, not a raw overwrite of
  arbitrary app data.

## Save safety (staged install)

The Data Vault is opened from inside a running game, so importing save files directly would race
the engine's transactional save (`saves/<TID>.work` → `saves/<TID>`). Instead:

1. Import/restore writes save files to `files/saves-import/<TID>/…` and writes a `.pending`
   marker.
2. `Ac4Mods.applyEnv` calls `DataManager.applyPendingSaves()` at the **next game start**, before
   the engine mounts its saves.
3. Existing live saves are renamed to `files/saves/.<TID>.before-import-<timestamp>`, then the
   staged directory is renamed into place. A failed rename restores the old directory.
4. Only the two newest `.before-import-*` directories are kept.

The UI says **“staged and installed at the next game start”**; there is no claim that a live
session switches saves immediately.

## Custom files

“Custom file import” accepts any file via SAF:

| Input | Action |
|---|---|
| AC4 bundle ZIP (has `manifest.json`) | normal import preview + backup |
| JSON settings (`prefs` / `game` / `launcher` / flat keys) | preview + allowlisted apply |
| SharedPreferences XML (`<map>`) | preview + allowlisted apply |
| `black-flag-touch.json` (`items` + `version` 1/2) | validate + apply |
| anything else (ZIP without manifest, `.so`, `.bin`, `.txt`) | copied to `files/imports/<timestamp>-<safe>/payload.bin` plus `manifest.json`; original name kept in metadata; **never executed/extracted** |

## Public Downloads browser

“Public Downloads” queries only `Download/AC4Mod/` (`RELATIVE_PATH = ? AND IS_PENDING = 0`) with
a `RELATIVE_PATH LIKE 'Download/AC4Mod/%'` fallback (also filtered by `IS_PENDING=0`). Rows offer Open, Share and Delete. Because the app
owns its MediaStore inserts, no `READ_MEDIA_*` permission is needed. After uninstall/reinstall,
MediaStore ownership is lost; old exports remain visible through SAF only.

## Android 16 / 16 KB notes

* Target SDK remains 34 and `AndroidManifest.xml` is byte-identical, so Android 16 edge-to-edge
  and predictive-back enforcement do not apply.
* All native libraries already have `PT_LOAD p_align = 0x4000` and `DT_SONAME` (v1.3.0 fix).
* MediaStore/SAF behavior used here is unchanged on Android 16.
* Pending MediaStore rows left by a killed export are deleted on the next export/list.

## Static verification

```bash
cd repo
APK=/path/to/AC4-BlackFlag-mod-signed.apk \
REF_APK=/path/to/original.apk \
SMALI_DIR=/path/to/smali/org/nxnative/android \
python3 tools/verify_data_manager.py
```

The verifier checks the ZIP, manifest identity/permissions, DataManager/DEX markers, absence of
legacy storage APIs, menu/onActivityResult smali, 16 KB ELF alignment + SONAME, and entry CRC
parity against the original APK. See the final build report for the exact PASS output.

## On-device checks still required

No Android runtime is available in the build environment. The following must be verified on the
Redmi Pad Pro (Android 16) or another device:

1. Menu → **Import / Export** opens and renders; back/close works.
2. Export appears in `Download/AC4Mod/` and in the Public Downloads list; share/open work.
3. Import a bundle from Downloads; preview appears; after “Back up & import”, `files/backups/`
   contains a `pre-import-*` directory; rollback restores it.
4. Save import: confirm files appear under `files/saves-import/`, then at next game start the
   save loads and `.before-import-*` exists.
5. Custom JSON/XML/touch imports apply after restart; unknown binaries land in
   `files/imports/` and are not executed.
6. Airplane mode / no file manager / denied picker cases show the error dialogs, not a crash.
