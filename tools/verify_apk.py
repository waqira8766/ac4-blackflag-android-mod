#!/usr/bin/env python3
"""Entry-by-entry comparison of the original and modded APKs.

Verifies the mod's core safety property: only classes.dex (plus the signer's
manifest) changes; ROMFS/game/host files stay byte-identical; only the three
declared files are added.
"""
import hashlib
import sys
import zipfile

EXPECTED_ADDED = {
    "lib/arm64-v8a/libcheatmenu.so",
    "lib/arm64-v8a/libturniphal.so",
}
ALLOWED_ADDED_PREFIXES = ("META-INF/", "assets/game/turnip/")
CRITICAL = [
    "assets/game/spv.zip",
    "assets/game/code/main.patched.bin",
    "assets/game/code/main.cuts.tsv",
    "assets/game/code/main.gates.tsv",
    "assets/game/code/main.fixups.tsv",
    "assets/game/code/main.sites.tsv",
    "assets/game/code/sdk.patched.bin",
    "assets/game/game.json",
    "assets/game/defaults.txt",
    "assets/game/control.nacp",
    "lib/arm64-v8a/libdmhost_010044700DEB0000.so",
    "lib/arm64-v8a/libadrenotools.so",
    "lib/arm64-v8a/libhook_impl.so",
    "lib/arm64-v8a/libmain_hook.so",
    "AndroidManifest.xml",
    "resources.arsc",
]


def main(orig_path, mod_path):
    o = zipfile.ZipFile(orig_path)
    m = zipfile.ZipFile(mod_path)
    on = {i.filename for i in o.infolist()}
    mn = {i.filename for i in m.infolist()}

    added = sorted(mn - on)
    removed = sorted(on - mn)
    changed = [n for n in sorted(on & mn) if o.read(n) != m.read(n)]

    ok = True

    bad_added = [n for n in added
                 if n not in EXPECTED_ADDED and not n.startswith(ALLOWED_ADDED_PREFIXES)]
    bad_removed = [n for n in removed if not n.startswith("META-INF/")]
    bad_changed = [n for n in changed if n not in ("classes.dex", "META-INF/MANIFEST.MF")]

    if bad_added:
        print("FAIL unexpected added entries:", bad_added); ok = False
    if bad_removed:
        print("FAIL unexpected removed entries:", bad_removed); ok = False
    if bad_changed:
        print("FAIL unexpected changed entries:", bad_changed); ok = False
    for n in CRITICAL:
        if n not in mn or o.read(n) != m.read(n):
            print("FAIL critical file not identical:", n); ok = False

    print("added:  ", added)
    print("removed:", removed)
    print("changed:", changed)
    print("critical ROMFS/game/host files byte-identical:",
          all(o.read(n) == m.read(n) for n in CRITICAL if n in mn))
    print("mod apk sha256:", hashlib.sha256(open(mod_path, "rb").read()).hexdigest())
    print("RESULT:", "PASS" if ok else "FAIL")
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    if len(sys.argv) != 3:
        print("usage: verify_apk.py <original.apk> <mod.apk>")
        sys.exit(2)
    main(sys.argv[1], sys.argv[2])
