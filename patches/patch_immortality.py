#!/usr/bin/env python3
"""v1.5.0 — live "Immortality" toggle in the stock (modded) pause menu.

Adds one Black Flag menu row after the v1.4.0 Data Manager row:
    row index 11 -> item id 15 -> Ac4Mods.chooseImmortality(Gamepad)

Why: v1.3.0/v1.4.0 forced Unlimited Health / Unlimited Breath / Jackdaw
invincibility with no way to switch them off. Missions that require Edward to
take damage (the Roberts ambush, where his soldiers must shoot him) could not
trigger their scripted sequences -> softlock. The row flips the native engine
live (100 ms worker tick, no restart); OFF writes the original health values
back once and leaves damage/health/missions stock.

Every anchor is matched exactly once and validated before writing. Re-running
on an already patched tree prints "already applied" and exits 0.

Usage:
    AC4_SMALI_DIR=/path/to/smali/org/nxnative/android python3 patch_immortality.py
"""
import os
import sys

BASE = os.environ.get("AC4_SMALI_DIR", "work/smali/org/nxnative/android")
GP = os.path.join(BASE, "Gamepad.smali")
MARK = "cond_ac4_im_"  # label marker written by this patch (idempotency check)


def load(path):
    if not os.path.isfile(path):
        print("MISSING FILE: %s" % path)
        sys.exit(1)
    with open(path, "r", encoding="utf-8") as f:
        return f.read()


def patch_text(path, text, tag, old, new):
    n = text.count(old)
    if n != 1:
        print("ANCHOR FAIL [%s] in %s: found %d (expected exactly 1) of:\n%s"
              % (tag, path, n, old))
        sys.exit(1)
    print("anchor ok [%s]: 1 exact match" % tag)
    return text.replace(old, new, 1)


gp = load(GP)
if MARK in gp:
    print("already applied (v1.5.0 immortality row present)")
    sys.exit(0)

# 1. menuN: Black Flag rows 11 -> 12 (stock 8 + Frame rate + Profile + Data + Immortality)
#    Located inside the method only: "if-eqz v0, :cond_1" also appears in menuLabel.
n_start = gp.index(".method menuN()I")
n_end = gp.index("\n.end method", n_start)
body = gp[n_start:n_end]
body2 = patch_text(GP, body, "menuN 0xb -> 0xc",
"""    if-eqz v0, :cond_1

    const/16 v0, 0xb

    goto :goto_0

    :cond_1
    const/4 v0, 0x5
""",
"""    if-eqz v0, :cond_1

    const/16 v0, 0xc

    goto :goto_0

    :cond_1
    const/4 v0, 0x5
""")
gp = gp[:n_start] + body2 + gp[n_end:]

# 2. menuId: row 11 -> id 15
gp = patch_text(GP, gp, "menuId row 11 -> id 15",
"""    :cond_ac4_dm_id
    const/16 v0, 0xa

    if-ne p1, v0, :cond_8

    const/16 v0, 0xe

    return v0
""",
"""    :cond_ac4_dm_id
    const/16 v0, 0xa

    if-ne p1, v0, :cond_ac4_im_id

    const/16 v0, 0xe

    return v0

    :cond_ac4_im_id
    const/16 v0, 0xb

    if-ne p1, v0, :cond_8

    const/16 v0, 0xf

    return v0
""")

# 3. menuLabel: id 15 -> localized "Immortality"
gp = patch_text(GP, gp, "menuLabel id 15",
"""    :cond_ac4_dm_label
    .line 465
""",
"""    :cond_ac4_dm_label
    const/16 v0, 0xf

    if-ne p1, v0, :cond_ac4_im_label

    const-string p1, "Immortality"

    const-string v0, "\\u0411\\u0435\\u0441\\u0441\\u043c\\u0435\\u0440\\u0442\\u0438\\u0435"

    invoke-virtual {p0, p1, v0}, Lorg/nxnative/android/Gamepad;->tr(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;

    move-result-object p1

    return-object p1

    :cond_ac4_im_label
    .line 465
""")

# 4. menuValue: id 15 -> Ac4Cheats.valueLabel(Context) ("ON" / "OFF")
gp = patch_text(GP, gp, "menuValue id 15",
"""    :cond_ac4_dm_val
    .line 474
""",
"""    :cond_ac4_dm_val
    const/16 v0, 0xf

    if-ne p1, v0, :cond_ac4_im_val

    invoke-virtual {p0}, Lorg/nxnative/android/Gamepad;->getContext()Landroid/content/Context;

    move-result-object v0

    invoke-static {v0}, Lorg/nxnative/android/Ac4Cheats;->valueLabel(Landroid/content/Context;)Ljava/lang/String;

    move-result-object p1

    return-object p1

    :cond_ac4_im_val
    .line 474
""")

# 5. menuAct: id 15 -> Ac4Mods.chooseImmortality(Gamepad); restore v0=3 for Exit
gp = patch_text(GP, gp, "menuAct id 15",
"""    :cond_ac4_dm_act
    .line 546
""",
"""    :cond_ac4_dm_act
    const/16 v0, 0xf

    if-ne p1, v0, :cond_ac4_im_act

    invoke-static {p0}, Lorg/nxnative/android/Ac4Mods;->chooseImmortality(Lorg/nxnative/android/Gamepad;)V

    goto :goto_0

    :cond_ac4_im_act
    .line 546
""")

with open(GP, "w", encoding="utf-8") as f:
    f.write(gp)
print("ALL v1.5.0 IMMORTALITY PATCHES APPLIED")
