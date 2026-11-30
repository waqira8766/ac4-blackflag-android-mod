#!/usr/bin/env python3
"""Surgical smali patcher for the AC4 mod. Every edit asserts its anchor
exactly once; the script fails loudly otherwise.

Usage: python3 patches/patch_smali.py [work_dir]
       (default work_dir = ./work, an apktool --no-res --no-assets decode)
"""
import os
import sys

BASE = os.environ.get(
    "AC4_SMALI_DIR",
    os.path.join(sys.argv[1] if len(sys.argv) > 1 else "work",
                 "smali", "org", "nxnative", "android")) + "/"
GP = BASE + "Gamepad.smali"
GS = BASE + "GameStart.smali"


def patch(path, old, new, count=1):
    with open(path, "r", encoding="utf-8") as f:
        s = f.read()
    n = s.count(old)
    if n != count:
        print("ANCHOR FAIL in %s: found %d of:\n%s" % (path, n, old[:200]))
        sys.exit(1)
    s = s.replace(old, new, count)
    with open(path, "w", encoding="utf-8") as f:
        f.write(s)
    print("ok:", old.split("\n")[0][:60], "->")


# ---------- Gamepad.smali ----------

# 1. menuN: Black Flag row count 8 -> 11
patch(GP,
"""    if-eqz v0, :cond_1

    const/16 v0, 0x8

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

# 2. menuId: add 8->11, 9->12, 10->13 in the Black Flag branch
patch(GP,
"""    :cond_5
    const/4 v0, 0x7

    if-ne p1, v0, :cond_8

    return v2
""",
"""    :cond_5
    const/4 v0, 0x7

    if-ne p1, v0, :cond_ac4_1

    return v2

    :cond_ac4_1
    const/16 v0, 0x8

    if-ne p1, v0, :cond_ac4_2

    const/16 v0, 0xb

    return v0

    :cond_ac4_2
    const/16 v0, 0x9

    if-ne p1, v0, :cond_ac4_3

    const/16 v0, 0xc

    return v0

    :cond_ac4_3
    const/16 v0, 0xa

    if-ne p1, v0, :cond_ac4_4

    const/16 v0, 0xd

    return v0

    :cond_ac4_4
    const/16 v0, 0xb

    if-ne p1, v0, :cond_8

    const/16 v0, 0xe

    return v0
""")

# 3. menuLabel: new rows 11/12/13
patch(GP,
""".method menuLabel(I)Ljava/lang/String;
    .locals 1

    .line 464
    invoke-virtual {p0, p1}, Lorg/nxnative/android/Gamepad;->menuId(I)I

    move-result p1

    .line 465
    const/4 v0, 0x5
""",
""".method menuLabel(I)Ljava/lang/String;
    .locals 1

    .line 464
    invoke-virtual {p0, p1}, Lorg/nxnative/android/Gamepad;->menuId(I)I

    move-result p1

    const/16 v0, 0xb

    if-ne p1, v0, :cond_ac4L1

    const-string p1, "Frame rate"

    const-string v0, "\\u0427\\u0430\\u0441\\u0442\\u043e\\u0442\\u0430 \\u043a\\u0430\\u0434\\u0440\\u043e\\u0432"

    invoke-virtual {p0, p1, v0}, Lorg/nxnative/android/Gamepad;->tr(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;

    move-result-object p1

    return-object p1

    :cond_ac4L1
    const/16 v0, 0xc

    if-ne p1, v0, :cond_ac4L2

    const-string p1, "Cheats"

    const-string v0, "\\u0427\\u0438\\u0442\\u044b"

    invoke-virtual {p0, p1, v0}, Lorg/nxnative/android/Gamepad;->tr(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;

    move-result-object p1

    return-object p1

    :cond_ac4L2
    const/16 v0, 0xd

    if-ne p1, v0, :cond_ac4L3

    const-string p1, "Performance profile"

    const-string v0, "\\u041f\\u0440\\u043e\\u0444\\u0438\\u043b\\u044c \\u043f\\u0440\\u043e\\u0438\\u0437\\u0432\\u043e\\u0434\\u0438\\u0442\\u0435\\u043b\\u044c\\u043d\\u043e\\u0441\\u0442\\u0438"

    invoke-virtual {p0, p1, v0}, Lorg/nxnative/android/Gamepad;->tr(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;

    move-result-object p1

    return-object p1

    :cond_ac4L3
    const/16 v0, 0xe

    if-ne p1, v0, :cond_ac4L4

    const-string p1, "Unlock Uplay rewards"

    const-string v0, "\\u041e\\u0442\\u043a\\u0440\\u044b\\u0442\\u044c \\u043d\\u0430\\u0433\\u0440\\u0430\\u0434\\u044b Uplay"

    invoke-virtual {p0, p1, v0}, Lorg/nxnative/android/Gamepad;->tr(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;

    move-result-object p1

    return-object p1

    :cond_ac4L4
    .line 465
    const/4 v0, 0x5
""")

# 4. menuValue: new values for 11/12/13
patch(GP,
""".method menuValue(I)Ljava/lang/String;
    .locals 1

    .line 473
    invoke-virtual {p0, p1}, Lorg/nxnative/android/Gamepad;->menuId(I)I

    move-result p1

    .line 474
    const/4 v0, 0x5
""",
""".method menuValue(I)Ljava/lang/String;
    .locals 1

    .line 473
    invoke-virtual {p0, p1}, Lorg/nxnative/android/Gamepad;->menuId(I)I

    move-result p1

    const/16 v0, 0xb

    if-ne p1, v0, :cond_ac4V1

    invoke-virtual {p0}, Lorg/nxnative/android/Gamepad;->getContext()Landroid/content/Context;

    move-result-object v0

    invoke-static {v0}, Lorg/nxnative/android/Ac4Mods;->frameRateValue(Landroid/content/Context;)Ljava/lang/String;

    move-result-object p1

    return-object p1

    :cond_ac4V1
    const/16 v0, 0xc

    if-ne p1, v0, :cond_ac4V2

    const-string p1, "Open"

    const-string v0, "\\u041e\\u0442\\u043a\\u0440\\u044b\\u0442\\u044c"

    invoke-virtual {p0, p1, v0}, Lorg/nxnative/android/Gamepad;->tr(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;

    move-result-object p1

    return-object p1

    :cond_ac4V2
    const/16 v0, 0xd

    if-ne p1, v0, :cond_ac4V3

    invoke-virtual {p0}, Lorg/nxnative/android/Gamepad;->getContext()Landroid/content/Context;

    move-result-object v0

    invoke-static {v0}, Lorg/nxnative/android/Ac4Mods;->profileValue(Landroid/content/Context;)Ljava/lang/String;

    move-result-object p1

    return-object p1

    :cond_ac4V3
    const/16 v0, 0xe

    if-ne p1, v0, :cond_ac4V4

    invoke-virtual {p0}, Lorg/nxnative/android/Gamepad;->getContext()Landroid/content/Context;

    move-result-object v0

    invoke-static {v0}, Lorg/nxnative/android/Ac4Mods;->uplayRewardsValue(Landroid/content/Context;)Ljava/lang/String;

    move-result-object p1

    return-object p1

    :cond_ac4V4
    .line 474
    const/4 v0, 0x5
""")

# 5. menuAct: actions for 11/12/13
patch(GP,
"""    const/4 v0, 0x3

    invoke-virtual {p0, v0}, Lorg/nxnative/android/Gamepad;->performHapticFeedback(I)Z

    .line 546
    const/4 v1, 0x0
""",
"""    const/4 v0, 0x3

    invoke-virtual {p0, v0}, Lorg/nxnative/android/Gamepad;->performHapticFeedback(I)Z

    const/16 v0, 0xb

    if-ne p1, v0, :cond_ac4A1

    invoke-static {p0}, Lorg/nxnative/android/Ac4Mods;->chooseFrameRate(Lorg/nxnative/android/Gamepad;)V

    goto :goto_0

    :cond_ac4A1
    const/16 v0, 0xc

    if-ne p1, v0, :cond_ac4A2

    invoke-static {p0}, Lorg/nxnative/android/Cheats;->open(Lorg/nxnative/android/Gamepad;)V

    goto :goto_0

    :cond_ac4A2
    const/16 v0, 0xd

    if-ne p1, v0, :cond_ac4A3

    invoke-static {p0}, Lorg/nxnative/android/Ac4Mods;->chooseProfile(Lorg/nxnative/android/Gamepad;)V

    goto :goto_0

    :cond_ac4A3
    const/16 v0, 0xe

    if-ne p1, v0, :cond_ac4A4

    invoke-static {p0}, Lorg/nxnative/android/Ac4Mods;->chooseUplayRewards(Lorg/nxnative/android/Gamepad;)V

    goto :goto_0

    :cond_ac4A4
    .line 546
    const/4 v1, 0x0
""")

# 6. fpsTick: overlay label with render height
patch(GP,
"""    sget-object v4, Ljava/util/Locale;->ROOT:Ljava/util/Locale;

    iget-wide v5, p0, Lorg/nxnative/android/Gamepad;->fpsFrames:J

    sub-long v5, v0, v5

    long-to-double v5, v5

    const-wide v7, 0x408f400000000000L    # 1000.0

    mul-double/2addr v5, v7

    iget-wide v7, p0, Lorg/nxnative/android/Gamepad;->fpsAt:J

    sub-long v7, v2, v7

    long-to-double v7, v7

    div-double/2addr v5, v7

    invoke-static {v5, v6}, Ljava/lang/Double;->valueOf(D)Ljava/lang/Double;

    move-result-object v5

    filled-new-array {v5}, [Ljava/lang/Object;

    move-result-object v5

    const-string v6, "%.0f fps"

    invoke-static {v4, v6, v5}, Ljava/lang/String;->format(Ljava/util/Locale;Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/String;

    move-result-object v4
""",
"""    iget-wide v5, p0, Lorg/nxnative/android/Gamepad;->fpsFrames:J

    sub-long v5, v0, v5

    long-to-double v5, v5

    const-wide v7, 0x408f400000000000L    # 1000.0

    mul-double/2addr v5, v7

    iget-wide v7, p0, Lorg/nxnative/android/Gamepad;->fpsAt:J

    sub-long v7, v2, v7

    long-to-double v7, v7

    div-double/2addr v5, v7

    invoke-virtual {p0}, Lorg/nxnative/android/Gamepad;->getContext()Landroid/content/Context;

    move-result-object v4

    invoke-static {v4, v5, v6}, Lorg/nxnative/android/Ac4Mods;->fpsLabel(Landroid/content/Context;D)Ljava/lang/String;

    move-result-object v4
""")

# 7. chooseRenderQuality: delegate to Ac4Mods (full body swap)
def replace_method(path, header, new_method):
    with open(path, "r", encoding="utf-8") as f:
        s = f.read()
    i = s.find(header)
    if i < 0:
        print("HEADER FAIL:", header); sys.exit(1)
    j = s.find("\n.end method", i)
    if j < 0:
        print("END FAIL:", header); sys.exit(1)
    j += len("\n.end method")
    s = s[:i] + new_method + s[j:]
    with open(path, "w", encoding="utf-8") as f:
        f.write(s)
    print("ok: replace_method", header.splitlines()[0])

replace_method(GP, ".method chooseRenderQuality()V",
""".method chooseRenderQuality()V
    .locals 1

    invoke-static {p0}, Lorg/nxnative/android/Ac4Mods;->chooseRenderQuality(Lorg/nxnative/android/Gamepad;)V

    return-void
.end method""")

# ---------- GameStart.smali ----------

# 8. renderQuality: delegate (full body swap)
replace_method(GS, ".method static renderQuality(Landroid/content/Context;)Ljava/lang/String;",
""".method static renderQuality(Landroid/content/Context;)Ljava/lang/String;
    .locals 1

    invoke-static {p0}, Lorg/nxnative/android/Ac4Mods;->renderQuality(Landroid/content/Context;)Ljava/lang/String;

    move-result-object v0

    return-object v0
.end method""")

# 9. applyBlackFlagDisplay: delegate (keep the throws annotation)
patch(GS,
"""    invoke-direct {p0}, Lorg/nxnative/android/GameStart;->applyBlackFlagDisplay()V
""",
"""    invoke-static {p0}, Lorg/nxnative/android/Ac4Mods;->applyDisplay(Lorg/nxnative/android/GameStart;)V
""")

# 10. start: applyEnv after DM_FPS_HOLD
patch(GS,
"""    const-string p1, "DM_FPS_HOLD"

    const-string p4, "off"

    invoke-static {p1, p4, p2}, Landroid/system/Os;->setenv(Ljava/lang/String;Ljava/lang/String;Z)V
""",
"""    const-string p1, "DM_FPS_HOLD"

    const-string p4, "off"

    invoke-static {p1, p4, p2}, Landroid/system/Os;->setenv(Ljava/lang/String;Ljava/lang/String;Z)V

    invoke-static {p0}, Lorg/nxnative/android/Ac4Mods;->applyEnv(Landroid/content/Context;)V
""")

# 11. Uplay reward unlock: launch param /gamerewardsPurchased:0 -> pref-driven
patch(GS,
"""    move-result-object v3

    const-string v4, " /gamerewardsPurchased:0"

    invoke-virtual {v3, v4}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;""",
"""    move-result-object v3

    invoke-static {p0}, Lorg/nxnative/android/GameStart;->uplayRewardsPurchased(Landroid/content/Context;)Ljava/lang/String;

    move-result-object v4

    invoke-virtual {v3, v4}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;""")

with open(GS, encoding="utf-8") as f:
    _gs = f.read()
_anchor = ".method private applyBlackFlagLanguages()V"
if "uplayRewardsPurchased(Landroid/content/Context;)Ljava/lang/String;" not in _gs:
    _helper = '''.method private static uplayRewardsPurchased(Landroid/content/Context;)Ljava/lang/String;
    .locals 3

    const-string v0, "game"

    const/4 v1, 0x0

    invoke-virtual {p0, v0, v1}, Landroid/content/Context;->getSharedPreferences(Ljava/lang/String;I)Landroid/content/SharedPreferences;

    move-result-object v0

    const-string v1, "unlock_uplay_rewards"

    const/4 v2, 0x0

    invoke-interface {v0, v1, v2}, Landroid/content/SharedPreferences;->getBoolean(Ljava/lang/String;Z)Z

    move-result v0

    if-eqz v0, :cond_uplay_on

    const-string v0, " /gamerewardsPurchased:65535"

    return-object v0

    :cond_uplay_on
    const-string v0, " /gamerewardsPurchased:0"

    return-object v0
.end method

'''
    _gs = _gs.replace(_anchor, _helper + _anchor, 1)
    with open(GS, "w", encoding="utf-8") as f:
        f.write(_gs)
    print("ok: uplay launch-param helper")

print("ALL PATCHES APPLIED")
