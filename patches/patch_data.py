#!/usr/bin/env python3
"""Import/Export Data Manager UI integration for an ALREADY v1.3.0-patched tree.

Adds a fourth Black Flag menu row (row index 10 -> item id 14) that opens the
Data Manager, plus the GameActivity onActivityResult dispatch for request
codes 41 (bundle import), 42 (custom file) and 43 (SAF export fallback).

Every anchor is matched exactly once and the whole edit is validated in memory
before anything is written. Running it twice is safe: DataManager markers make
the script print "already applied" and exit 0.

Usage:
    AC4_SMALI_DIR=/path/to/smali/org/nxnative/android python3 patch_data.py
"""
import difflib
import os
import sys

BASE = os.environ.get("AC4_SMALI_DIR", "work3/smali/org/nxnative/android")
GP = os.path.join(BASE, "Gamepad.smali")
GA = os.path.join(BASE, "GameActivity.smali")


def load(path):
    if not os.path.isfile(path):
        print("MISSING FILE: %s" % path)
        sys.exit(1)
    with open(path, "r", encoding="utf-8") as f:
        return f.read()


def patch_text(path, text, tag, old, new):
    """Return text with old -> new, asserting the anchor occurs exactly once."""
    n = text.count(old)
    if n != 1:
        print("ANCHOR FAIL [%s] in %s: found %d (expected exactly 1) of:"
              % (tag, path, n))
        print(old)
        sys.exit(1)
    print("anchor ok [%s]: 1 exact match" % tag)
    return text.replace(old, new, 1)


def emit_diff(path, before, after):
    diff = difflib.unified_diff(
        before.splitlines(),
        after.splitlines(),
        fromfile=path + " (before)",
        tofile=path + " (after)",
        lineterm="",
        n=3,
    )
    for line in diff:
        print(line)


# ---------------------------------------------------------------------------
# Load both files and detect an existing/partial Data Manager patch.
# ---------------------------------------------------------------------------
gp_before = load(GP)
ga_before = load(GA)

marker_activity = "Lorg/nxnative/android/DataManager;->onActivityResult" in ga_before
marker_menu_id = ":cond_ac4_dm_id" in gp_before
marker_menu_n = ("    if-eqz v0, :cond_1\n"
                 "\n"
                 "    const/16 v0, 0xb\n"
                 "\n"
                 "    goto :goto_0\n") in gp_before
marker_menu_v0 = (":cond_ac4_dm_act\n"
                  "    const/4 v0, 0x3\n") in gp_before
markers = [marker_activity, marker_menu_id, marker_menu_n, marker_menu_v0]

if all(markers):
    print("already applied: DataManager markers found in GameActivity.smali "
          "and Gamepad.smali")
    sys.exit(0)
if any(markers):
    print("ERROR: partial/stale DataManager patch state "
          "(activity=%s menuId=%s menuN=%s menuV0=%s); refusing to continue. "
          "Decode original.apk fresh, then re-run both patch scripts."
          % (marker_activity, marker_menu_id, marker_menu_n, marker_menu_v0))
    sys.exit(1)

# ---------------------------------------------------------------------------
# Gamepad.smali
# ---------------------------------------------------------------------------
gp = gp_before

# 1. menuN: Black Flag rows 10 -> 11 (stock 8 + Frame rate + Profile + Data)
gp = patch_text(GP, gp, "menuN 0xa -> 0xb",
"""    if-eqz v0, :cond_1

    const/16 v0, 0xa

    goto :goto_0

    :cond_1
    const/4 v0, 0x5
""",
"""    if-eqz v0, :cond_1

    const/16 v0, 0xb

    goto :goto_0

    :cond_1
    const/4 v0, 0x5
""")

# 2. menuId: row 10 -> id 14, preserving row 8 -> 11 and row 9 -> 13
gp = patch_text(GP, gp, "menuId row 10 -> id 14",
"""    :cond_ac4_2
    const/16 v0, 0x9

    if-ne p1, v0, :cond_8

    const/16 v0, 0xd

    return v0

    .line 431
""",
"""    :cond_ac4_2
    const/16 v0, 0x9

    if-ne p1, v0, :cond_ac4_dm_id

    const/16 v0, 0xd

    return v0

    :cond_ac4_dm_id
    const/16 v0, 0xa

    if-ne p1, v0, :cond_8

    const/16 v0, 0xe

    return v0

    .line 431
""")

# 3. menuLabel: id 14 -> localized "Import / Export"
gp = patch_text(GP, gp, "menuLabel id 14",
"""    :cond_ac4L2
    .line 465
""",
"""    :cond_ac4L2
    const/16 v0, 0xe

    if-ne p1, v0, :cond_ac4_dm_label

    const-string p1, "Import / Export"

    const-string v0, "\\u0418\\u043c\\u043f\\u043e\\u0440\\u0442 / \\u042d\\u043a\\u0441\\u043f\\u043e\\u0440\\u0442"

    invoke-virtual {p0, p1, v0}, Lorg/nxnative/android/Gamepad;->tr(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;

    move-result-object p1

    return-object p1

    :cond_ac4_dm_label
    .line 465
""")

# 4. menuValue: id 14 -> Ac4Mods.dataManagerValue(Context)
gp = patch_text(GP, gp, "menuValue id 14",
"""    :cond_ac4V2
    .line 474
""",
"""    :cond_ac4V2
    const/16 v0, 0xe

    if-ne p1, v0, :cond_ac4_dm_val

    invoke-virtual {p0}, Lorg/nxnative/android/Gamepad;->getContext()Landroid/content/Context;

    move-result-object v0

    invoke-static {v0}, Lorg/nxnative/android/Ac4Mods;->dataManagerValue(Landroid/content/Context;)Ljava/lang/String;

    move-result-object p1

    return-object p1

    :cond_ac4_dm_val
    .line 474
""")

# 5. menuAct: id 14 -> Ac4Mods.openDataManager(Gamepad)
#
# The stock method loads v0=3 once for performHapticFeedback and reuses that
# register for the "Exit" row (:cond_7: if-ne p1, v0). The v1.3.0 frame-rate /
# profile checks and this new data-manager check overwrite v0, so restore v0=3
# before falling through to the stock dispatcher. Without this line the stock
# Exit action (id 3) is silently disabled.
gp = patch_text(GP, gp, "menuAct id 14",
"""    :cond_ac4A2
    .line 546
""",
"""    :cond_ac4A2
    const/16 v0, 0xe

    if-ne p1, v0, :cond_ac4_dm_act

    invoke-static {p0}, Lorg/nxnative/android/Ac4Mods;->openDataManager(Lorg/nxnative/android/Gamepad;)V

    goto :goto_0

    :cond_ac4_dm_act
    const/4 v0, 0x3

    .line 546
""")

# ---------------------------------------------------------------------------
# GameActivity.smali
# ---------------------------------------------------------------------------

# 6. onActivityResult: DataManager dispatch before the request code 3 check
ga = ga_before
ga = patch_text(GA, ga, "onActivityResult DataManager dispatch",
"""    .line 23
    invoke-super {p0, p1, p2, p3}, Landroid/app/NativeActivity;->onActivityResult(IILandroid/content/Intent;)V

    .line 24
""",
"""    .line 23
    invoke-super {p0, p1, p2, p3}, Landroid/app/NativeActivity;->onActivityResult(IILandroid/content/Intent;)V

    invoke-static {p0, p1, p2, p3}, Lorg/nxnative/android/DataManager;->onActivityResult(Landroid/app/Activity;IILandroid/content/Intent;)Z

    move-result v0

    if-eqz v0, :cond_ac4_dm_result

    return-void

    :cond_ac4_dm_result
    .line 24
""")

# ---------------------------------------------------------------------------
# All anchors matched: write and print diffs.
# ---------------------------------------------------------------------------
with open(GP, "w", encoding="utf-8") as f:
    f.write(gp)
with open(GA, "w", encoding="utf-8") as f:
    f.write(ga)

print("")
print("--- diff: %s ---" % GP)
emit_diff(GP, gp_before, gp)
print("--- diff: %s ---" % GA)
emit_diff(GA, ga_before, ga)
print("")
print("APPLIED: Data Manager UI integration (menu rows 0 -> 10, ids 11/13/14)")
