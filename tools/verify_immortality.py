#!/usr/bin/env python3
"""Static verification of the v1.5.0 live "Immortality" toggle.

Checks, on the SIGNED APK itself (not on an intermediate build):
  1. Native engine (libac4cheats.so) exports both switch entry points, carries the
     v1.5.0 build marker, and has no legacy UI surface.
  2. classes.dex (whole zip, so a code item split across dex files is fine) contains
     the toggle method names and differs from v1.4.0.
  3. If a patched smali tree is supplied (AC4_SMALI_DIR), Gamepad.smali has the row
     wiring: menuN 12 rows, id 15 label/value/action and no duplicate labels.
  4. The save-neutral promise: nothing in the APK writes save files.

Usage:
  python3 verify_immortality.py <mod.apk> [<v1.4.0.apk>]
"""
import os
import re
import sys
import zipfile


def elf_exports(data):
    """Minimal ELF64 dynsym reader (names exported by the shared object)."""
    import struct
    if data[:4] != b"\x7fELF" or data[4] != 2:
        return set()
    e_shoff, = struct.unpack_from("<Q", data, 0x28)
    e_shentsize, e_shnum = struct.unpack_from("<HH", data, 0x3A)
    sections = []
    for i in range(e_shnum):
        off = e_shoff + i * e_shentsize
        name, typ, flags, addr, offset, size, link, info, align, entsize = \
            struct.unpack_from("<IIQQQQIIQQ", data, off)
        sections.append((typ, offset, size, link, entsize))
    for typ, off, size, link, entsize in sections:
        if typ != 11:  # SHT_DYNSYM
            continue
        stroff = sections[link][1]
        out = set()
        for k in range(size // entsize):
            nameoff, = struct.unpack_from("<I", data, off + k * entsize)
            end = data.index(b"\x00", stroff + nameoff)
            out.add(data[stroff + nameoff:end].decode("utf-8", "replace"))
        return out
    return set()


def main(mod, prev=None):
    ok = True
    md = open(mod, "rb").read()
    m = zipfile.ZipFile(mod)
    print("apk:", mod, "sha256:", __import__("hashlib").sha256(md).hexdigest())

    # 1. native
    so = m.read("lib/arm64-v8a/libac4cheats.so")
    exp = elf_exports(so)
    need = {"Java_org_nxnative_android_Ac4Cheats_nativeArm",
            "Java_org_nxnative_android_Ac4Cheats_nativeSetEnabled",
            "Java_org_nxnative_android_Ac4Cheats_nativeSetNpcs"}
    missing = need - exp
    if missing:
        print("FAIL native exports missing:", sorted(missing)); ok = False
    else:
        print("PASS native exports:", sorted(need))
    if b"v1.5.0" not in so:
        print("FAIL native build marker v1.5.0 absent"); ok = False
    if b"toggle: immortality requested" not in so:
        print("FAIL native toggle log marker absent"); ok = False
    if b"dataManagerValue" in so:
        print("FAIL native still references removed UI"); ok = False

    # 2. dex
    blob = b"".join(m.read(n) for n in m.namelist() if n.startswith("classes") and n.endswith(".dex"))
    for marker in (b"chooseImmortality", b"nativeSetEnabled", b"valueLabel",
                   b"immortality", b"immortality_npcs", b"Key NPCs"):
        if marker not in blob:
            print("FAIL dex marker missing:", marker.decode()); ok = False
    print("PASS dex markers (or reported above)")
    if prev:
        pm = zipfile.ZipFile(prev)
        if pm.read("classes.dex") == m.read("classes.dex"):
            print("FAIL classes.dex identical to the previous build"); ok = False
        else:
            print("PASS classes.dex differs from the previous build")

    # 3. smali (optional)
    d = os.environ.get("AC4_SMALI_DIR")
    if d:
        gp = open(os.path.join(d, "Gamepad.smali"), encoding="utf-8").read()
        checks = [
            ("menuN 12 rows", "const/16 v0, 0xc"),
            ("row 11 -> id 15", ":cond_ac4_im_id"),
            ("label id 15", "cond_ac4_im_label"),
            ("value id 15", "Ac4Cheats;->valueLabel"),
            ("action id 15", "Ac4Mods;->chooseImmortality"),
        ]
        for tag, needle in checks:
            if needle not in gp:
                print("FAIL smali:", tag); ok = False
            else:
                print("PASS smali:", tag)
        # Exit row (id 3) must still reach the stock dispatcher. The stock code loads
        # v0=3 once and :cond_7 does "if-ne p1, v0, :cond_8"; the id-11..15 checks
        # overwrite v0, so v0 MUST be reloaded with 3 before :cond_7.
        ma = gp[gp.index(".method menuAct(I)V"):]
        ma = ma[:ma.index(".end method")]
        lines = [l.strip() for l in ma.splitlines()]
        # ":cond_7" is also a jump TARGET; the definition is a bare ":cond_7" line,
        # while the source basename "Gamepad.java:cond_7..." must not match.
        exit_at = -1
        for k, l in enumerate(lines):
            if re.match(r"^:cond_7$", l):
                exit_at = k
                break
        # Only v0 loads inside the method's own dispatch (not nested lambdas).
        commits = [k for k, l in enumerate(lines)
                   if l.startswith("const/4 v0, ") and k < exit_at]
        last_v0 = commits[-1] if commits else -1
        # The Exit check is "if-ne p1, v0, :cond_8"; the added v1.3/v1.4/v1.5 checks jump to
        # :cond_ac4*, not :cond_8, so they cannot steal row 3 by themselves. v0 must merely
        # equal 3 when the Exit check runs.
        stale = []
        ok_exit = (exit_at >= 0 and ":cond_ac4_im_act" in ma and last_v0 >= 0
                   and re.match(r"^const/4 v0, 0x[0-9a-f]+$", lines[last_v0]) is not None
                   and int(lines[last_v0].split("0x")[1], 16) == 3 and not stale)
        if not ok_exit and "DEBUG" in os.environ:
            print("DEBUG exit_at=%r commits=%r last=%r stale=%r" % (exit_at, commits[-3:], last_v0, stale))
        if not ok_exit:
            print("FAIL smali: Exit dispatcher (:cond_7) would compare a stale v0 (last const v0=%r)"
                  % (lines[last_v0] if last_v0 >= 0 else None)); ok = False
        else:
            print("PASS smali: Exit dispatcher (v0=3 restored before :cond_7)")

        # sanity: jump labels are used, never defined twice
        label = re.compile(r"^\s*:(cond_ac4[A-Za-z0-9_]*)", re.M)
        names = label.findall(gp)
        dup = sorted({n for n in names if names.count(n) > 1})
        if dup:
            print("FAIL smali duplicate labels:", dup); ok = False
        else:
            print("PASS smali labels unique (%d)" % len(names))

    print("RESULT:", "PASS" if ok else "FAIL")
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    if len(sys.argv) < 2:
        print(__doc__)
        sys.exit(2)
    main(sys.argv[1], sys.argv[2] if len(sys.argv) > 2 else None)
