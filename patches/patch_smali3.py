#!/usr/bin/env python3
"""Consolidated v1.3.0 smali patcher for a FRESH apktool decode of original.apk.

Every edit asserts its exact stock anchor once and fails loudly otherwise.
Removes the interactive cheat menu completely, keeps stock port settings +
Frame rate & Performance profile rows, upgrades menuDraw with a stock-renderer
fallback, and enables /gamerewardsPurchased:65535 permanently.
"""
import os
import sys

BASE = os.environ.get("AC4_SMALI_DIR", "work/smali/org/nxnative/android")
GP = os.path.join(BASE, "Gamepad.smali")
GS = os.path.join(BASE, "GameStart.smali")


def patch(path, old, new, count=1):
    with open(path, "r", encoding="utf-8") as f:
        s = f.read()
    n = s.count(old)
    if n != count:
        print("ANCHOR FAIL in %s: found %d of:\n%s" % (path, n, old[:220]))
        sys.exit(1)
    with open(path, "w", encoding="utf-8") as f:
        f.write(s.replace(old, new, count))
    print("ok:", old.split("\n")[0][:60])


def replace_method(path, header, new_method):
    with open(path, "r", encoding="utf-8") as f:
        s = f.read()
    i = s.find(header)
    if i < 0:
        print("HEADER FAIL:", header)
        sys.exit(1)
    j = s.find("\n.end method", i)
    if j < 0:
        print("END FAIL:", header)
        sys.exit(1)
    j += len("\n.end method")
    with open(path, "w", encoding="utf-8") as f:
        f.write(s[:i] + new_method + s[j:])
    print("ok: replace_method", header.splitlines()[0])


# ---------- Gamepad.smali ----------

# 1. menuN: Black Flag rows 8 -> 10 (stock 8 + Frame rate + Performance profile)
patch(GP,
"""    if-eqz v0, :cond_1

    const/16 v0, 0x8

    goto :goto_0

    :cond_1
    const/4 v0, 0x5
""",
"""    if-eqz v0, :cond_1

    const/16 v0, 0xa

    goto :goto_0

    :cond_1
    const/4 v0, 0x5
""")

# 2. menuId: add row 8 -> id 11 (Frame rate), row 9 -> id 13 (Performance profile)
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

    if-ne p1, v0, :cond_8

    const/16 v0, 0xd

    return v0
""")

# 3. menuLabel: labels for ids 11 & 13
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
    const/16 v0, 0xd

    if-ne p1, v0, :cond_ac4L2

    const-string p1, "Performance profile"

    const-string v0, "\\u041f\\u0440\\u043e\\u0444\\u0438\\u043b\\u044c \\u043f\\u0440\\u043e\\u0438\\u0437\\u0432\\u043e\\u0434\\u0438\\u0442\\u0435\\u043b\\u044c\\u043d\\u043e\\u0441\\u0442\\u0438"

    invoke-virtual {p0, p1, v0}, Lorg/nxnative/android/Gamepad;->tr(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;

    move-result-object p1

    return-object p1

    :cond_ac4L2
    .line 465
    const/4 v0, 0x5
""")

# 4. menuValue: values for ids 11 & 13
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
    const/16 v0, 0xd

    if-ne p1, v0, :cond_ac4V2

    invoke-virtual {p0}, Lorg/nxnative/android/Gamepad;->getContext()Landroid/content/Context;

    move-result-object v0

    invoke-static {v0}, Lorg/nxnative/android/Ac4Mods;->profileValue(Landroid/content/Context;)Ljava/lang/String;

    move-result-object p1

    return-object p1

    :cond_ac4V2
    .line 474
    const/4 v0, 0x5
""")

# 5. menuAct: actions for ids 11 & 13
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
    const/16 v0, 0xd

    if-ne p1, v0, :cond_ac4A2

    invoke-static {p0}, Lorg/nxnative/android/Ac4Mods;->chooseProfile(Lorg/nxnative/android/Gamepad;)V

    goto :goto_0

    :cond_ac4A2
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

# 7. chooseRenderQuality: delegate to Ac4Mods (extended 360p-1080p list)
replace_method(GP, ".method chooseRenderQuality()V",
""".method chooseRenderQuality()V
    .locals 1

    invoke-static {p0}, Lorg/nxnative/android/Ac4Mods;->chooseRenderQuality(Lorg/nxnative/android/Gamepad;)V

    return-void
.end method""")

# 8. menuDraw: keep verbatim stock copy as menuDrawStock, dispatch via defensive MenuUI.draw
with open(GP, "r", encoding="utf-8") as f:
    gp_s = f.read()
hdr = ".method menuDraw(Landroid/graphics/Canvas;)V"
i = gp_s.find(hdr)
if i < 0:
    print("HEADER FAIL:", hdr)
    sys.exit(1)
j = gp_s.find("\n.end method", i)
if j < 0:
    print("END FAIL:", hdr)
    sys.exit(1)
j += len("\n.end method")
stock_body = gp_s[i:j].replace(hdr, ".method menuDrawStock(Landroid/graphics/Canvas;)V", 1)
wrapper = """.method menuDraw(Landroid/graphics/Canvas;)V
    .locals 1

    invoke-static {p0, p1}, Lorg/nxnative/android/MenuUI;->draw(Lorg/nxnative/android/Gamepad;Landroid/graphics/Canvas;)Z

    move-result v0

    if-nez v0, :cond_done

    invoke-virtual {p0, p1}, Lorg/nxnative/android/Gamepad;->menuDrawStock(Landroid/graphics/Canvas;)V

    :cond_done
    return-void
.end method

""" + stock_body
with open(GP, "w", encoding="utf-8") as f:
    f.write(gp_s[:i] + wrapper + gp_s[j:])
print("ok: menuDraw wrapped with menuDrawStock fallback")

# ---------- GameStart.smali ----------

# 9. renderQuality: delegate
replace_method(GS, ".method static renderQuality(Landroid/content/Context;)Ljava/lang/String;",
""".method static renderQuality(Landroid/content/Context;)Ljava/lang/String;
    .locals 1

    invoke-static {p0}, Lorg/nxnative/android/Ac4Mods;->renderQuality(Landroid/content/Context;)Ljava/lang/String;

    move-result-object v0

    return-object v0
.end method""")

# 10. applyBlackFlagDisplay call site: delegate
patch(GS,
"""    invoke-direct {p0}, Lorg/nxnative/android/GameStart;->applyBlackFlagDisplay()V
""",
"""    invoke-static {p0}, Lorg/nxnative/android/Ac4Mods;->applyDisplay(Lorg/nxnative/android/GameStart;)V
""")

# 11. start: applyEnv (perf/driver env + permanent cheat engine arm)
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

# 12. Permanent supported Uplay / Ubisoft Club rewards unlock mask (65535 = %hu max)
patch(GS,
"""    const-string v4, " /gamerewardsPurchased:0"
""",
"""    const-string v4, " /gamerewardsPurchased:65535"
""")

print("ALL v1.3.0 PATCHES APPLIED")
