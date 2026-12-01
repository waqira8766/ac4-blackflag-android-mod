#!/usr/bin/env python3
"""Stage-2 smali patches (v1.2.0): premium menu delegation + 3 new Adreno 710 rows.
One-shot on the already-patched work/ tree; every edit asserts its anchor exactly once."""
import os
import sys

BASE = os.environ.get(
    "AC4_SMALI_DIR",
    os.path.join(os.getcwd(), "work", "smali", "org", "nxnative", "android") + os.sep,
)
GP = BASE + "Gamepad.smali"


def patch(path, old, new, count=1):
    with open(path, "r", encoding="utf-8") as f:
        s = f.read()
    n = s.count(old)
    if n != count:
        print("ANCHOR FAIL in %s: found %d of:\n%s" % (path, n, old[:200]))
        sys.exit(1)
    with open(path, "w", encoding="utf-8") as f:
        f.write(s.replace(old, new, count))
    print("ok:", old.split("\n")[0][:60], "->")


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
    with open(path, "w", encoding="utf-8") as f:
        f.write(s[:i] + new_method + s[j:])
    print("ok: replace_method", header.splitlines()[0])


# 1. menuN: Black Flag rows 12 -> 15
patch(GP,
"""    if-eqz v0, :cond_1

    const/16 v0, 0xc

    goto :goto_0

    :cond_1
    const/4 v0, 0x5
""",
"""    if-eqz v0, :cond_1

    const/16 v0, 0xf

    goto :goto_0

    :cond_1
    const/4 v0, 0x5
""")

# 2. menuId: map rows 12/13/14 -> ids 15/16/17 in the Black Flag branch
patch(GP,
"""    :cond_ac4_4
    const/16 v0, 0xb

    if-ne p1, v0, :cond_8

    const/16 v0, 0xe

    return v0
""",
"""    :cond_ac4_4
    const/16 v0, 0xb

    if-ne p1, v0, :cond_ac4_5

    const/16 v0, 0xe

    return v0

    :cond_ac4_5
    const/16 v0, 0xc

    if-ne p1, v0, :cond_ac4_6

    const/16 v0, 0xf

    return v0

    :cond_ac4_6
    const/16 v0, 0xd

    if-ne p1, v0, :cond_ac4_7

    const/16 v0, 0x10

    return v0

    :cond_ac4_7
    const/16 v0, 0xe

    if-ne p1, v0, :cond_8

    const/16 v0, 0x11

    return v0
""")

# 3. menuLabel: labels for ids 15/16/17
patch(GP,
"""    :cond_ac4L4
    .line 465
    const/4 v0, 0x5
""",
"""    :cond_ac4L4
    const/16 v0, 0xf

    if-ne p1, v0, :cond_ac4L5

    const-string p1, "ADPF perf hints"

    const-string v0, "\\u041f\\u043e\\u0434\\u0441\\u043a\\u0430\\u0437\\u043a\\u0438 ADPF"

    invoke-virtual {p0, p1, v0}, Lorg/nxnative/android/Gamepad;->tr(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;

    move-result-object p1

    return-object p1

    :cond_ac4L5
    const/16 v0, 0x10

    if-ne p1, v0, :cond_ac4L6

    const-string p1, "Thermal guard"

    const-string v0, "\\u0422\\u0435\\u043f\\u043b\\u043e\\u0432\\u0430\\u044f \\u0437\\u0430\\u0449\\u0438\\u0442\\u0430"

    invoke-virtual {p0, p1, v0}, Lorg/nxnative/android/Gamepad;->tr(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;

    move-result-object p1

    return-object p1

    :cond_ac4L6
    const/16 v0, 0x11

    if-ne p1, v0, :cond_ac4L7

    const-string p1, "ADPF boost in thermal"

    const-string v0, "ADPF-\\u0431\\u0443\\u0441\\u0442 \\u043f\\u0440\\u0438 \\u043f\\u0435\\u0440\\u0435\\u0433\\u0440\\u0435\\u0432\\u0435"

    invoke-virtual {p0, p1, v0}, Lorg/nxnative/android/Gamepad;->tr(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;

    move-result-object p1

    return-object p1

    :cond_ac4L7
    .line 465
    const/4 v0, 0x5
""")

# 4. menuValue: values for ids 15/16/17
patch(GP,
"""    :cond_ac4V4
    .line 474
    const/4 v0, 0x5
""",
"""    :cond_ac4V4
    const/16 v0, 0xf

    if-ne p1, v0, :cond_ac4V5

    invoke-virtual {p0}, Lorg/nxnative/android/Gamepad;->getContext()Landroid/content/Context;

    move-result-object v0

    invoke-static {v0}, Lorg/nxnative/android/Ac4Mods;->adpfValue(Landroid/content/Context;)Ljava/lang/String;

    move-result-object p1

    return-object p1

    :cond_ac4V5
    const/16 v0, 0x10

    if-ne p1, v0, :cond_ac4V6

    invoke-virtual {p0}, Lorg/nxnative/android/Gamepad;->getContext()Landroid/content/Context;

    move-result-object v0

    invoke-static {v0}, Lorg/nxnative/android/Ac4Mods;->thermalValue(Landroid/content/Context;)Ljava/lang/String;

    move-result-object p1

    return-object p1

    :cond_ac4V6
    const/16 v0, 0x11

    if-ne p1, v0, :cond_ac4V7

    invoke-virtual {p0}, Lorg/nxnative/android/Gamepad;->getContext()Landroid/content/Context;

    move-result-object v0

    invoke-static {v0}, Lorg/nxnative/android/Ac4Mods;->adpfThermalValue(Landroid/content/Context;)Ljava/lang/String;

    move-result-object p1

    return-object p1

    :cond_ac4V7
    .line 474
    const/4 v0, 0x5
""")

# 5. menuAct: actions for ids 15/16/17
patch(GP,
"""    :cond_ac4A4
    .line 546
    const/4 v1, 0x0
""",
"""    :cond_ac4A4
    const/16 v0, 0xf

    if-ne p1, v0, :cond_ac4A5

    invoke-static {p0}, Lorg/nxnative/android/Ac4Mods;->chooseAdpf(Lorg/nxnative/android/Gamepad;)V

    goto :goto_0

    :cond_ac4A5
    const/16 v0, 0x10

    if-ne p1, v0, :cond_ac4A6

    invoke-static {p0}, Lorg/nxnative/android/Ac4Mods;->chooseThermal(Lorg/nxnative/android/Gamepad;)V

    goto :goto_0

    :cond_ac4A6
    const/16 v0, 0x11

    if-ne p1, v0, :cond_ac4A7

    invoke-static {p0}, Lorg/nxnative/android/Ac4Mods;->chooseAdpfThermal(Lorg/nxnative/android/Gamepad;)V

    goto :goto_0

    :cond_ac4A7
    .line 546
    const/4 v1, 0x0
""")

# 6. menuDraw: delegate to the premium renderer (geometry stays touch-aligned)
replace_method(GP, ".method menuDraw(Landroid/graphics/Canvas;)V",
""".method menuDraw(Landroid/graphics/Canvas;)V
    .locals 2

    invoke-static {p0, p1}, Lorg/nxnative/android/MenuUI;->draw(Lorg/nxnative/android/Gamepad;Landroid/graphics/Canvas;)V

    return-void
.end method""")

print("ALL STAGE-2 PATCHES APPLIED")
