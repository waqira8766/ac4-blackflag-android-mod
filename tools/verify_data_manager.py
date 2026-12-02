#!/usr/bin/env python3
"""Static verification for the AC4 Black Flag "Import/Export Data Manager" build.

No device, no emulator and no third-party Python packages are required.  The
script inspects the signed APK itself: ZIP integrity, binary manifest, DEX
strings/methods, optional freshly-built smali, ELF program headers and entry
CRC parity against the original APK.

Usage (from the repository root, after a build):

    APK=/path/to/AC4-BlackFlag-mod-signed.apk \
        REF_APK=/path/to/original.apk \
        AAPT2=/path/to/aapt2 \
        SMALI_DIR=/path/to/fresh/smali/org/nxnative/android \
        python3 tools/verify_data_manager.py

Environment:
    APK          required  signed APK to verify
    REF_APK      optional  reference original.apk (enables byte/CRC parity)
    AAPT2        optional  aapt2 binary (otherwise looked up in PATH and
                           tools/bt/; manifest package/permission checks print
                           SKIP when no aapt2 can be found)
    SMALI_DIR    optional  freshly built smali tree (or its
                           org/nxnative/android directory).  When unset the
                           patch check prints SKIP.
    DEXDUMP      optional  accepted for build-pipeline compatibility; the DEX
                           parser below is pure Python and always used.
    APKTOOL_JAR  optional  accepted for build-pipeline compatibility; not
                           needed for static verification.

Exit status: 0 = PASS (SKIPs are allowed), 1 = FAIL, 2 = usage error.
"""

import glob
import hashlib
import io
import os
import re
import shutil
import struct
import subprocess
import sys
import time
import zipfile
from collections import Counter, defaultdict

REQUIRED_PACKAGE = "org.nxnative.game.t010044700deb0000"

BASELINE_PERMISSIONS = {
    "android.permission.VIBRATE",
    "android.permission.INTERNET",
}

FORBIDDEN_DEX_STRINGS = [
    "WRITE_EXTERNAL_STORAGE",
    "MANAGE_EXTERNAL_STORAGE",
    "getExternalStoragePublicDirectory",
    "requestLegacyExternalStorage",
    "android.permission.READ_EXTERNAL_STORAGE",
]

FORBIDDEN_MANIFEST_PERMISSIONS = {
    "android.permission.WRITE_EXTERNAL_STORAGE",
    "android.permission.MANAGE_EXTERNAL_STORAGE",
    "android.permission.READ_EXTERNAL_STORAGE",
}
FORBIDDEN_MANIFEST_STRINGS = FORBIDDEN_MANIFEST_PERMISSIONS | {
    "requestLegacyExternalStorage",
}

REQUIRED_DEX_CLASSES = [
    "Lorg/nxnative/android/DataManager;",
    "Lorg/nxnative/android/DataVaultUI;",
]

# (class descriptor, method name, human label)
REQUIRED_DEX_METHODS = [
    ("Lorg/nxnative/android/DataManager;", "onActivityResult",
     "DataManager.onActivityResult"),
    ("Lorg/nxnative/android/DataManager;", "open",
     "DataManager.open"),
    ("Lorg/nxnative/android/DataVaultUI;", "showHub",
     "DataVaultUI.showHub"),
    ("Lorg/nxnative/android/Ac4Mods;", "openDataManager",
     "Ac4Mods.openDataManager"),
]

REQUIRED_DEX_LITERALS = [
    "ac4-data",
    "Download/AC4Mod",
    "ACTION_OPEN_DOCUMENT|android.intent.action.OPEN_DOCUMENT",
    "MediaStore$Downloads|MediaStore.Downloads",
    "pre-import",
    "rollback",
    "manifest.json",
    "settings.json",
]

REQUIRED_NATIVE_LIBS = [
    "lib/arm64-v8a/libac4cheats.so",
    "lib/arm64-v8a/libturniphal.so",
]

CRITICAL_IDENTICAL = [
    "assets/game/spv.zip",
    "assets/game/code/main.patched.bin",
    "AndroidManifest.xml",
    "resources.arsc",
]

ALLOWED_CHANGED_PREFIXES = ("META-INF/",)
ALLOWED_ADDED = {
    "lib/arm64-v8a/libac4cheats.so",
    "lib/arm64-v8a/libturniphal.so",
}
ALLOWED_ADDED_PREFIXES = ("META-INF/", "assets/game/turnip/")
ALLOWED_REMOVED_PREFIXES = ("META-INF/",)


# ---------------------------------------------------------------------------
# Tiny reporting framework
# ---------------------------------------------------------------------------

class Checker:
    def __init__(self):
        self.results = []       # (label, status, note)
        self._current = None

    def begin(self, label):
        self._current = label
        print("")
        print("=== %s ===" % label)

    def end(self, status, note=""):
        self.results.append((self._current, status, note))
        print("  -> %s%s" % (status, (" (%s)" % note) if note else ""))

    def ok(self, msg):
        print("  OK    %s" % msg)

    def fail(self, msg):
        print("  FAIL  %s" % msg)

    def skip(self, msg):
        print("  SKIP  %s" % msg)

    def info(self, msg):
        print("        %s" % msg)


class DexError(Exception):
    pass


# ---------------------------------------------------------------------------
# Pure-Python DEX string_ids / type_ids / method_ids / class_defs parser
# ---------------------------------------------------------------------------

def _uleb128(data, off):
    result = 0
    shift = 0
    while True:
        if off >= len(data):
            raise DexError("truncated uleb128")
        b = data[off]
        off += 1
        result |= (b & 0x7F) << shift
        if not (b & 0x80):
            return result, off
        shift += 7
        if shift > 35:
            raise DexError("invalid uleb128")


def _mutf8_decode(raw):
    """Decode DEX modified UTF-8 (including CESU-8 surrogate pairs)."""
    cps = []
    i = 0
    n = len(raw)
    while i < n:
        b = raw[i]
        if b < 0x80:
            cp = b
            i += 1
        elif (b & 0xE0) == 0xC0:
            if i + 1 >= n:
                raise DexError("truncated 2-byte MUTF-8")
            cp = ((b & 0x1F) << 6) | (raw[i + 1] & 0x3F)
            i += 2
        elif (b & 0xF0) == 0xE0:
            if i + 2 >= n:
                raise DexError("truncated 3-byte MUTF-8")
            cp = ((b & 0x0F) << 12) | ((raw[i + 1] & 0x3F) << 6) | (raw[i + 2] & 0x3F)
            i += 3
        elif (b & 0xF8) == 0xF0:
            if i + 3 >= n:
                raise DexError("truncated 4-byte MUTF-8")
            cp = (((b & 0x07) << 18) | ((raw[i + 1] & 0x3F) << 12)
                  | ((raw[i + 2] & 0x3F) << 6) | (raw[i + 3] & 0x3F))
            i += 4
        else:
            raise DexError("invalid MUTF-8 lead byte 0x%02x" % b)
        if cp > 0x10FFFF:
            raise DexError("MUTF-8 code point out of range")
        cps.append(cp)

    out = []
    i = 0
    while i < len(cps):
        cp = cps[i]
        if (0xD800 <= cp <= 0xDBFF and i + 1 < len(cps)
                and 0xDC00 <= cps[i + 1] <= 0xDFFF):
            cp = 0x10000 + ((cp - 0xD800) << 10) + (cps[i + 1] - 0xDC00)
            i += 2
        else:
            i += 1
        out.append(chr(cp))
    return "".join(out)


def _parse_class_data_methods(data, off, method_names):
    """Return the set of method names defined by a class_data_item."""
    if not off:
        return set()
    static_fields, off = _uleb128(data, off)
    instance_fields, off = _uleb128(data, off)
    direct_methods, off = _uleb128(data, off)
    virtual_methods, off = _uleb128(data, off)

    for _ in range(static_fields + instance_fields):
        _field_idx, off = _uleb128(data, off)
        _access, off = _uleb128(data, off)

    names = set()
    for count in (direct_methods, virtual_methods):
        method_idx = 0
        for _ in range(count):
            diff, off = _uleb128(data, off)
            method_idx += diff
            _access, off = _uleb128(data, off)
            _code_off, off = _uleb128(data, off)
            if method_idx >= len(method_names):
                raise DexError("class_data method_idx out of range")
            names.add(method_names[method_idx])
    return names


def parse_dex(data, label="<dex>"):
    if len(data) < 0x70:
        raise DexError("file is shorter than the DEX header")
    magic = data[:8]
    if not (magic.startswith(b"dex\n") and magic[7:8] == b"\x00"):
        raise DexError("bad DEX magic %r" % magic)
    version = magic[4:7].decode("ascii", "replace")
    if not re.fullmatch(r"\d{3}", version):
        raise DexError("bad DEX version %r" % version)

    (file_size, header_size, endian_tag) = struct.unpack_from("<III", data, 32)
    if header_size < 0x70:
        raise DexError("DEX header_size %d is too small" % header_size)
    if file_size > len(data):
        raise DexError("DEX file_size %d > entry size %d" % (file_size, len(data)))
    if endian_tag != 0x12345678:
        raise DexError("unsupported DEX endian tag 0x%08x" % endian_tag)

    string_ids_size, string_ids_off = struct.unpack_from("<II", data, 56)
    type_ids_size, type_ids_off = struct.unpack_from("<II", data, 64)
    method_ids_size, method_ids_off = struct.unpack_from("<II", data, 88)
    class_defs_size, class_defs_off = struct.unpack_from("<II", data, 96)

    for what, size, off, item in (
            ("string_ids", string_ids_size, string_ids_off, 4),
            ("type_ids", type_ids_size, type_ids_off, 4),
            ("method_ids", method_ids_size, method_ids_off, 8),
            ("class_defs", class_defs_size, class_defs_off, 32)):
        if size and (off < header_size or off + size * item > len(data)):
            raise DexError("%s table out of bounds" % what)

    strings = []
    for i in range(string_ids_size):
        (str_off,) = struct.unpack_from("<I", data, string_ids_off + 4 * i)
        if str_off >= len(data):
            raise DexError("string_id[%d] offset out of bounds" % i)
        _utf16_len, pos = _uleb128(data, str_off)
        end = data.find(b"\x00", pos)
        if end < 0:
            raise DexError("unterminated string_id[%d]" % i)
        strings.append(_mutf8_decode(data[pos:end]))
    string_set = set(strings)

    types = []
    for i in range(type_ids_size):
        (desc_idx,) = struct.unpack_from("<I", data, type_ids_off + 4 * i)
        if desc_idx >= len(strings):
            raise DexError("type_id[%d] descriptor index out of range" % i)
        types.append(strings[desc_idx])

    method_names = []
    method_class = []
    for i in range(method_ids_size):
        class_idx, _proto_idx, name_idx = struct.unpack_from(
            "<HHI", data, method_ids_off + 8 * i)
        if class_idx >= len(types) or name_idx >= len(strings):
            raise DexError("method_id[%d] index out of range" % i)
        method_class.append(types[class_idx])
        method_names.append(strings[name_idx])

    defined_classes = set()
    class_methods = defaultdict(set)
    for i in range(class_defs_size):
        (class_idx, _access, _super_idx, _interfaces_off, _source_idx,
         _annotations_off, class_data_off, _static_values_off) = struct.unpack_from(
            "<IIIIIIII", data, class_defs_off + 32 * i)
        if class_idx >= len(types):
            raise DexError("class_def[%d] class index out of range" % i)
        desc = types[class_idx]
        defined_classes.add(desc)
        class_methods[desc] |= _parse_class_data_methods(
            data, class_data_off, method_names)

    return {
        "label": label,
        "version": version,
        "size": len(data),
        "strings": strings,
        "string_set": string_set,
        "types": types,
        "defined_classes": defined_classes,
        "class_methods": class_methods,
    }


# ---------------------------------------------------------------------------
# ELF64 (AArch64) program headers + PT_DYNAMIC / DT_SONAME parser
# ---------------------------------------------------------------------------

_ELF_MODE = {"mode": None}


def _elf_parse_pure(data):
    if len(data) < 64 or data[:4] != b"\x7fELF":
        raise ValueError("not an ELF file")
    if data[4] != 2:
        raise ValueError("not ELF64")
    if data[5] != 1:
        raise ValueError("not little-endian")
    e_type, e_machine, _e_version, _e_entry, e_phoff, _e_shoff, _e_flags, \
        _e_ehsize, e_phentsize, e_phnum = struct.unpack_from(
            "<HHIQQQIHHH", data, 16)
    if e_machine != 183:
        raise ValueError("ELF machine %d is not AArch64 (183)" % e_machine)
    if e_phentsize != 56:
        raise ValueError("unexpected ELF64 program header size %d" % e_phentsize)
    if e_phoff + e_phnum * e_phentsize > len(data):
        raise ValueError("program header table out of bounds")

    loads = []
    dynamic = None
    for i in range(e_phnum):
        off = e_phoff + i * e_phentsize
        (p_type, _p_flags, p_offset, p_vaddr, _p_paddr,
         p_filesz, _p_memsz, p_align) = struct.unpack_from("<IIQQQQQQ", data, off)
        if p_type == 1:  # PT_LOAD
            loads.append((p_offset, p_vaddr, p_filesz, p_align))
        elif p_type == 2:  # PT_DYNAMIC
            dynamic = (p_offset, p_filesz)

    soname = None
    if dynamic is not None:
        dyn_off, dyn_size = dynamic
        if dyn_off + dyn_size > len(data):
            raise ValueError("PT_DYNAMIC out of bounds")
        strtab = None
        soname_off = None
        for pos in range(dyn_off, dyn_off + dyn_size - 15, 16):
            tag, val = struct.unpack_from("<qQ", data, pos)
            if tag == 0:  # DT_NULL
                break
            if tag == 5:  # DT_STRTAB
                strtab = val
            elif tag == 14:  # DT_SONAME
                soname_off = val
        if strtab is not None and soname_off is not None:
            strtab_file = None
            for p_offset, p_vaddr, p_filesz, _align in loads:
                if p_vaddr <= strtab < p_vaddr + p_filesz:
                    strtab_file = p_offset + (strtab - p_vaddr)
                    break
            if strtab_file is not None:
                pos = strtab_file + soname_off
                if pos < len(data):
                    end = data.find(b"\x00", pos)
                    if end >= 0:
                        soname = data[pos:end].decode("utf-8", "replace")

    return {
        "loads": loads,
        "soname": soname,
        "machine": e_machine,
        "type": e_type,
    }


def _elf_parse_pyelftools(data):
    from elftools.elf.elffile import ELFFile  # optional dependency
    with io.BytesIO(data) as fh:
        elf = ELFFile(fh)
        if elf.get_machine_arch() not in ("AArch64", "ARM AArch64"):
            # Some pyelftools versions report the raw machine string.
            if elf["e_machine"] != "EM_AARCH64":
                raise ValueError("not AArch64")
        loads = []
        for seg in elf.iter_segments():
            if seg["p_type"] == "PT_LOAD":
                loads.append((seg["p_offset"], seg["p_vaddr"],
                              seg["p_filesz"], seg["p_align"]))
        soname = None
        for seg in elf.iter_segments():
            if seg["p_type"] != "PT_DYNAMIC":
                continue
            for tag in seg.iter_tags():
                if tag.entry.d_tag == "DT_SONAME":
                    soname = tag.soname
                    break
        return {"loads": loads, "soname": soname, "machine": 183, "type": None}


def elf_info(data):
    """Return {'loads', 'soname', ...} using pyelftools when present."""
    try:
        from elftools.elf.elffile import ELFFile  # noqa: F401
        have_pyelftools = True
    except Exception:
        have_pyelftools = False

    if have_pyelftools:
        try:
            info = _elf_parse_pyelftools(data)
            _ELF_MODE["mode"] = "pyelftools"
            return info
        except Exception:
            # Fall through to the dependency-free parser; never mask a bad ELF.
            pass
    info = _elf_parse_pure(data)
    _ELF_MODE["mode"] = "pure-Python"
    return info


# ---------------------------------------------------------------------------
# Small helpers
# ---------------------------------------------------------------------------

def _sha256(data):
    return hashlib.sha256(data).hexdigest()


def _repo_root():
    return os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def _find_aapt2():
    """Resolve aapt2: explicit env, PATH, then common local build-tools."""
    explicit = os.environ.get("AAPT2", "").strip()
    if explicit:
        found = shutil.which(explicit)
        if not found and os.path.isfile(explicit):
            found = os.path.abspath(explicit)
        return found, ("AAPT2" if found else "AAPT2 env set but not found")

    found = shutil.which("aapt2")
    if found:
        return found, "PATH"

    roots = [_repo_root(), os.getcwd(), os.path.dirname(_repo_root())]
    patterns = [
        "tools/bt/aapt2",
        "tools/build-tools/*/aapt2",
        "build-tools/*/aapt2",
        "*/build-tools/*/aapt2",
    ]
    seen = set()
    for root in roots:
        for pattern in patterns:
            for candidate in sorted(glob.glob(os.path.join(root, pattern))):
                if candidate in seen:
                    continue
                seen.add(candidate)
                if os.path.isfile(candidate) and os.access(candidate, os.X_OK):
                    return candidate, "auto-detected"
    return None, "not found"


def _aapt2_run(aapt2, args, timeout=30):
    return subprocess.run(
        [aapt2] + args,
        stdout=subprocess.PIPE, stderr=subprocess.PIPE,
        timeout=timeout, check=False,
    )


def _parse_aapt2_permissions(stdout):
    perms = set()
    for line in stdout.splitlines():
        m = re.match(
            r"\s*uses-permission(?:-sdk-\d+)?:\s*name=['\"]([^'\"]+)['\"]",
            line)
        if m:
            perms.add(m.group(1))
    return perms


def _raw_manifest_has(raw, needle):
    """Compiled AXML may store strings as UTF-8 or UTF-16LE."""
    return (needle.encode("utf-8") in raw
            or needle.encode("utf-16le") in raw)


def _smali_method(text, name, descriptor_hint=""):
    pattern = re.compile(
        r"(?m)^\.method[^\n]*\b" + re.escape(name) + r"\(")
    matches = list(pattern.finditer(text))
    if descriptor_hint:
        narrowed = [m for m in matches
                    if descriptor_hint in text[m.start():text.find("\n", m.start())]]
        if narrowed:
            matches = narrowed
    if not matches:
        return None
    start = matches[0].start()
    end = text.find("\n.end method", start)
    if end < 0:
        return None
    return text[start:end]


# ---------------------------------------------------------------------------
# Checks
# ---------------------------------------------------------------------------

def check_container(ctx, ck):
    ck.begin("1. APK container integrity")
    path = ctx["apk"]
    if not os.path.isfile(path):
        ck.fail("APK not found: %s" % path)
        ck.end("FAIL")
        return
    size = os.path.getsize(path)
    ck.info("path: %s" % path)
    ck.info("size: %d bytes (%.1f MiB)" % (size, size / (1024.0 * 1024.0)))

    if not zipfile.is_zipfile(path):
        ck.fail("not a valid ZIP/APK file")
        ck.end("FAIL")
        return

    try:
        zf = zipfile.ZipFile(path, "r")
    except Exception as exc:
        ck.fail("cannot open ZIP: %s" % exc)
        ck.end("FAIL")
        return
    ctx["zf"] = zf

    ck.ok("ZIP central directory opened")
    ok = True
    try:
        bad = zf.testzip()
    except Exception as exc:
        ck.fail("ZIP CRC test raised: %s" % exc)
        bad = "<exception>"
    if bad is None:
        ck.ok("ZIP CRC test passed (all entries decompress cleanly)")
    else:
        ck.fail("ZIP CRC test failed at entry: %s" % bad)
        ok = False

    names = zf.namelist()
    counts = Counter(names)
    duplicates = sorted(n for n, c in counts.items() if c > 1)
    if duplicates:
        ck.fail("duplicate ZIP entry names: %s" % ", ".join(duplicates))
        ok = False
    else:
        ck.ok("no duplicate entry names")
    ck.info("entries: %d" % len(names))
    ck.info("uncompressed total: %.1f MiB"
            % (sum(i.file_size for i in zf.infolist()) / (1024.0 * 1024.0)))

    if not names:
        ck.fail("APK contains no entries")
        ok = False
    if "classes.dex" not in names:
        ck.fail("classes.dex is missing")
        ok = False

    ck.end("PASS" if ok else "FAIL")


def check_manifest(ctx, ck):
    ck.begin("2. Manifest identity, package and permissions")
    zf = ctx.get("zf")
    if zf is None:
        ck.fail("APK ZIP is not available")
        ck.end("FAIL")
        return
    ref = ctx.get("ref_zip")
    ref_error = ctx.get("ref_error")

    try:
        manifest = zf.read("AndroidManifest.xml")
    except Exception as exc:
        ck.fail("cannot read AndroidManifest.xml: %s" % exc)
        ck.end("FAIL")
        return
    ck.info("AndroidManifest.xml: %d bytes, sha256 %s"
            % (len(manifest), _sha256(manifest)))

    identity_ok = None
    if ctx.get("ref_path"):
        if ref is None:
            ck.fail("REF_APK cannot be opened: %s" % ref_error)
            identity_ok = False
        else:
            try:
                ref_manifest = ref.read("AndroidManifest.xml")
            except Exception as exc:
                ck.fail("reference AndroidManifest.xml unreadable: %s" % exc)
                ref_manifest = None
            if ref_manifest is None:
                identity_ok = False
            elif ref_manifest == manifest:
                ck.ok("AndroidManifest.xml is byte-identical to REF_APK")
                identity_ok = True
            else:
                ck.fail("AndroidManifest.xml differs from REF_APK "
                        "(mod %d bytes / ref %d bytes)"
                        % (len(manifest), len(ref_manifest)))
                identity_ok = False
    else:
        ck.skip("REF_APK not set; byte-identity check skipped")

    # Forbidden permission names must never be present, even if aapt2 is absent.
    raw_hits = [p for p in sorted(FORBIDDEN_MANIFEST_STRINGS)
                if _raw_manifest_has(manifest, p)]
    if raw_hits:
        ck.fail("manifest references forbidden permission(s): %s"
                % ", ".join(raw_hits))
    else:
        ck.ok("manifest contains no forbidden storage permission strings")

    aapt2, source = _find_aapt2()
    ctx["aapt2"] = aapt2
    if not aapt2:
        ck.skip("aapt2 not available (%s); package/permission checks skipped"
                % source)
        if raw_hits or identity_ok is False:
            ck.end("FAIL")
        else:
            ck.end("SKIP", "aapt2 missing; byte identity passed" if identity_ok
                   else "aapt2 missing")
        return

    ck.info("aapt2: %s (%s)" % (aapt2, source))
    try:
        badging = _aapt2_run(aapt2, ["dump", "badging", ctx["apk"]])
    except Exception as exc:
        ck.fail("aapt2 dump badging failed to run: %s" % exc)
        ck.end("FAIL")
        return
    badging_out = badging.stdout.decode("utf-8", "replace")
    if badging.returncode != 0:
        ck.fail("aapt2 dump badging exited %d: %s"
                % (badging.returncode, badging.stderr.decode("utf-8", "replace")[:300]))
        ck.end("FAIL")
        return

    m = re.search(r"(?m)^package:\s+name='([^']+)'", badging_out)
    package_name = m.group(1) if m else None
    pkg_ok = package_name == REQUIRED_PACKAGE
    if pkg_ok:
        ck.ok("package: %s" % package_name)
    else:
        ck.fail("package is %r, expected %r"
                % (package_name, REQUIRED_PACKAGE))

    try:
        perms_run = _aapt2_run(aapt2, ["dump", "permissions", ctx["apk"]])
    except Exception as exc:
        ck.fail("aapt2 dump permissions failed to run: %s" % exc)
        ck.end("FAIL")
        return
    perms_out = perms_run.stdout.decode("utf-8", "replace")
    perms = _parse_aapt2_permissions(perms_out)
    if perms_run.returncode != 0:
        # dump badging also prints every uses-permission; use it as a fallback.
        ck.info("aapt2 dump permissions exited %d; using badging permission list"
                % perms_run.returncode)
        perms |= _parse_aapt2_permissions(badging_out)
    else:
        # Older/newer aapt2 versions differ slightly; take the union.
        perms |= _parse_aapt2_permissions(badging_out)
    ck.info("uses-permissions: %s"
            % (", ".join(sorted(perms)) if perms else "(none)"))
    if not perms and not (identity_ok and ctx.get("ref_path")):
        ck.fail("aapt2 returned an empty permission list; "
                "cannot verify that no permissions were added")
        ck.end("FAIL")
        return

    perm_ok = not raw_hits
    if perms & FORBIDDEN_MANIFEST_PERMISSIONS:
        ck.fail("APK requests forbidden permission(s): %s"
                % ", ".join(sorted(perms & FORBIDDEN_MANIFEST_PERMISSIONS)))
        perm_ok = False

    ref_perms = None
    if ctx.get("ref_path") and ref is not None:
        if identity_ok:
            ck.ok("permissions unchanged (manifest is byte-identical to REF_APK)")
        else:
            try:
                ref_run = _aapt2_run(aapt2, ["dump", "permissions", ctx["ref_path"]])
                if ref_run.returncode == 0:
                    ref_perms = _parse_aapt2_permissions(
                        ref_run.stdout.decode("utf-8", "replace"))
                    ck.info("reference uses-permissions: %s"
                            % (", ".join(sorted(ref_perms)) if ref_perms else "(none)"))
                else:
                    ck.fail("aapt2 dump permissions failed on REF_APK (exit %d)"
                            % ref_run.returncode)
                    perm_ok = False
            except Exception as exc:
                ck.fail("cannot inspect REF_APK permissions: %s" % exc)
                perm_ok = False
    else:
        # No reference: enforce the known stock baseline of this port.
        ref_perms = BASELINE_PERMISSIONS

    if ref_perms is not None:
        added = perms - ref_perms
        removed = ref_perms - perms
        if added:
            ck.fail("new permission(s) added: %s" % ", ".join(sorted(added)))
            perm_ok = False
        elif not (identity_ok and ctx.get("ref_path")):
            ck.ok("no permissions beyond stock baseline (%s)"
                  % (", ".join(sorted(ref_perms)) or "none"))
        if removed:
            ck.info("note: permission(s) absent vs baseline: %s"
                    % ", ".join(sorted(removed)))

    status = "PASS" if pkg_ok and perm_ok and identity_ok is not False else "FAIL"
    ck.end(status)


def check_dex_markers(ctx, ck):
    ck.begin("3. DEX Data Manager markers")
    zf = ctx.get("zf")
    if zf is None:
        ck.fail("APK ZIP is not available")
        ck.end("FAIL")
        return
    names = zf.namelist()
    dex_names = sorted(n for n in names if re.fullmatch(r"classes\d*\.dex", n))
    if not dex_names:
        ck.fail("no classes*.dex entries found")
        ck.end("FAIL")
        return
    if "classes.dex" not in dex_names:
        ck.fail("classes.dex is missing from the APK")
        ck.end("FAIL")
        return

    dexes = []
    failed = False
    for name in dex_names:
        try:
            blob = zf.read(name)
            info = parse_dex(blob, name)
            dexes.append(info)
            ck.ok("%s: %d bytes, DEX %s, %d strings, %d types, %d classes"
                  % (name, len(blob), info["version"],
                     len(info["strings"]), len(info["types"]),
                     len(info["defined_classes"])))
        except Exception as exc:
            ck.fail("%s: cannot parse DEX: %s" % (name, exc))
            failed = True

    if not dexes:
        ck.fail("no readable DEX file")
        ck.end("FAIL")
        return

    all_strings = set()
    all_classes = set()
    all_methods = defaultdict(set)
    for info in dexes:
        all_strings |= info["string_set"]
        all_classes |= info["defined_classes"]
        for cls, methods in info["class_methods"].items():
            all_methods[cls] |= methods

    ctx["dex_strings"] = all_strings
    ctx["dex_classes"] = all_classes
    ctx["dex_methods"] = all_methods
    ctx["dex_ok"] = not failed

    for desc in REQUIRED_DEX_CLASSES:
        if desc in all_classes:
            ck.ok("class defined: %s (%d methods)"
                  % (desc, len(all_methods.get(desc, ()))))
        else:
            ck.fail("class NOT defined in DEX: %s" % desc)
            failed = True

    for desc, method, label in REQUIRED_DEX_METHODS:
        if method in all_methods.get(desc, set()):
            ck.ok("method defined: %s" % label)
        else:
            owner = "class missing" if desc not in all_classes else "method missing"
            ck.fail("%s (%s)" % (label, owner))
            failed = True

    for spec in REQUIRED_DEX_LITERALS:
        alternatives = spec.split("|")
        found = [a for a in alternatives
                 if any(a in s for s in all_strings)]
        if found:
            chosen = found[0]
            extra = " (matched one of: %s)" % ", ".join(
                '"%s"' % a for a in alternatives) if len(alternatives) > 1 else ""
            ck.ok('string "%s"%s' % (chosen, extra))
        else:
            ck.fail("required string missing: %s"
                    % " or ".join('"%s"' % a for a in alternatives))
            failed = True

    ck.end("FAIL" if failed else "PASS")


def check_dex_forbidden(ctx, ck):
    ck.begin("4. DEX forbidden storage APIs")
    all_strings = ctx.get("dex_strings")
    if all_strings is None:
        ck.fail("DEX could not be parsed; cannot prove forbidden APIs are absent")
        ck.end("FAIL")
        return
    if not ctx.get("dex_ok"):
        ck.fail("DEX parsing was incomplete; cannot prove forbidden APIs are absent")
        ck.end("FAIL")
        return

    hits = []
    for needle in FORBIDDEN_DEX_STRINGS:
        if any(needle in s for s in all_strings):
            hits.append(needle)
    if hits:
        for needle in hits:
            ck.fail('forbidden string present: "%s"' % needle)
        ck.end("FAIL")
        return

    ck.ok("none of %d forbidden strings present" % len(FORBIDDEN_DEX_STRINGS))
    for needle in FORBIDDEN_DEX_STRINGS:
        ck.info('absent: "%s"' % needle)
    ck.end("PASS")


def _resolve_smali_dir(raw):
    candidates = [
        raw,
        os.path.join(raw, "org", "nxnative", "android"),
        os.path.join(raw, "smali", "org", "nxnative", "android"),
        os.path.join(raw, "work", "smali", "org", "nxnative", "android"),
    ]
    for base in candidates:
        if (os.path.isfile(os.path.join(base, "Gamepad.smali"))
                and os.path.isfile(os.path.join(base, "GameActivity.smali"))):
            return os.path.abspath(base)
    return None


def check_smali(ctx, ck):
    ck.begin("5. Smali menu / onActivityResult patches")
    raw = os.environ.get("SMALI_DIR", "").strip()
    if not raw:
        ck.skip("SMALI_DIR not set; freshly-built smali check skipped")
        ck.end("SKIP")
        return
    if not os.path.isdir(raw):
        ck.fail("SMALI_DIR does not exist or is not a directory: %s" % raw)
        ck.end("FAIL")
        return
    base = _resolve_smali_dir(raw)
    if base is None:
        ck.fail("SMALI_DIR contains no Gamepad.smali + GameActivity.smali: %s" % raw)
        ck.end("FAIL")
        return
    ck.info("smali: %s" % base)
    gp_path = os.path.join(base, "Gamepad.smali")
    ga_path = os.path.join(base, "GameActivity.smali")
    try:
        with open(gp_path, "r", encoding="utf-8", errors="replace") as fh:
            gp = fh.read()
        with open(ga_path, "r", encoding="utf-8", errors="replace") as fh:
            ga = fh.read()
    except OSError as exc:
        ck.fail("cannot read smali files: %s" % exc)
        ck.end("FAIL")
        return

    failed = False

    # menuN(): Black Flag row count must be 0xb (11).
    body = _smali_method(gp, "menuN")
    if body is None:
        ck.fail("Gamepad.menuN() method not found")
        failed = True
    else:
        has_11 = re.search(r"\bconst(?:/4|/16)?\s+v\d+,\s*0xb\b", body)
        has_10 = re.search(r"\bconst(?:/4|/16)?\s+v\d+,\s*0xa\b", body)
        if has_11 and not has_10:
            ck.ok("menuN returns 0xb (11 Black Flag rows)")
        else:
            ck.fail("menuN is not patched to 0xb (found 0xb=%s, stale 0xa=%s)"
                    % (bool(has_11), bool(has_10)))
            failed = True

    # menuId(): row 0xa must map to id 0xe (14).
    body = _smali_method(gp, "menuId")
    if body is None:
        ck.fail("Gamepad.menuId() method not found")
        failed = True
    else:
        pat = re.compile(
            r"const(?:/4|/16)?\s+(v\d+),\s*0xa\b\s+"
            r"if-ne\s+p1,\s*\1,\s*:\S+\s+"
            r"const(?:/4|/16)?\s+\1,\s*0xe\b\s+"
            r"return\s+\1\b")
        if pat.search(body):
            ck.ok("menuId maps row 10 (0xa) to id 14 (0xe)")
        else:
            ck.fail("menuId does not contain the row 10 -> id 14 mapping")
            failed = True

    # menuAct(): id 14 must call Ac4Mods.openDataManager(Gamepad).
    body = _smali_method(gp, "menuAct")
    needle = "Lorg/nxnative/android/Ac4Mods;->openDataManager(Lorg/nxnative/android/Gamepad;)V"
    if body is None:
        ck.fail("Gamepad.menuAct() method not found")
        failed = True
    else:
        call = re.search(
            r"const(?:/4|/16)?\s+(v\d+),\s*0xe\b\s+"
            r"if-ne\s+p1,\s*\1,\s*:\S+\s+"
            r"invoke-static\s+\{[^}]*p0[^}]*\},\s*"
            + re.escape(needle), body)
        if call:
            ck.ok("menuAct id 14 calls Ac4Mods.openDataManager(Gamepad)")
        elif needle in body:
            ck.fail("openDataManager call exists but not guarded by id 14")
            failed = True
        else:
            ck.fail("menuAct does not call Ac4Mods.openDataManager(Gamepad)")
            failed = True

        # Stock menuAct reuses v0=3 for the Exit row (:cond_7). The new
        # branches overwrite v0, so the patch must restore it before the stock
        # dispatcher or the Exit action silently stops working.
        if re.search(r":cond_ac4_dm_act\s+const/4\s+v0,\s*0x3\b", body):
            ck.ok("menuAct preserves stock Exit action (restores v0=3)")
        else:
            ck.fail("menuAct overwrites v0 without restoring 3; stock Exit id 3 is broken")
            failed = True

    # GameActivity.onActivityResult(): DataManager dispatch must be present.
    body = _smali_method(ga, "onActivityResult")
    needle = ("Lorg/nxnative/android/DataManager;->onActivityResult("
              "Landroid/app/Activity;IILandroid/content/Intent;)Z")
    if body is None:
        ck.fail("GameActivity.onActivityResult() method not found")
        failed = True
    else:
        dispatch = re.search(
            r"invoke-static\s+\{[^}]*p0[^}]*p1[^}]*p2[^}]*p3[^}]*\},\s*"
            + re.escape(needle)
            + r"\s+move-result\s+v\d+", body)
        if dispatch:
            ck.ok("GameActivity.onActivityResult dispatches to DataManager.onActivityResult")
        elif needle in body:
            ck.fail("DataManager.onActivityResult call exists but return value is not checked")
            failed = True
        else:
            ck.fail("GameActivity.onActivityResult does not dispatch to DataManager.onActivityResult")
            failed = True

    ck.end("FAIL" if failed else "PASS")


def check_native_libs(ctx, ck):
    ck.begin("6. Native libraries: 16 KB LOAD alignment + DT_SONAME")
    zf = ctx.get("zf")
    if zf is None:
        ck.fail("APK ZIP is not available")
        ck.end("FAIL")
        return
    names = zf.namelist()
    libs = sorted(n for n in names
                  if re.fullmatch(r"lib/arm64-v8a/[^/]+\.so", n))

    failed = False
    for required in REQUIRED_NATIVE_LIBS:
        if required in libs:
            ck.ok("present: %s" % required)
        else:
            ck.fail("missing required library: %s" % required)
            failed = True

    if not libs:
        ck.fail("no .so files under lib/arm64-v8a/")
        ck.end("FAIL")
        return

    for name in libs:
        try:
            blob = zf.read(name)
            info = elf_info(blob)
        except Exception as exc:
            ck.fail("%s: cannot parse ELF: %s" % (name, exc))
            failed = True
            continue

        base = os.path.basename(name)
        aligns = [load[3] for load in info["loads"]]
        bad_aligns = sorted(set(a for a in aligns if a != 0x4000))
        if not aligns:
            ck.fail("%s: no PT_LOAD segments" % base)
            failed = True
            continue
        if bad_aligns:
            ck.fail("%s: PT_LOAD p_align not 0x4000: %s"
                    % (base, ", ".join("0x%x" % a for a in bad_aligns)))
            failed = True
        else:
            ck.ok("%s: %d PT_LOAD segment(s), all p_align 0x4000"
                  % (base, len(aligns)))

        soname = info.get("soname")
        if not soname:
            ck.fail("%s: DT_SONAME missing" % base)
            failed = True
        elif soname != base:
            ck.fail("%s: DT_SONAME %r does not match filename" % (base, soname))
            failed = True
        else:
            ck.ok("%s: DT_SONAME %s" % (base, soname))

    ck.info("ELF parser: %s" % (_ELF_MODE["mode"] or "unknown"))
    ck.end("FAIL" if failed else "PASS")


def check_crc_parity(ctx, ck):
    ck.begin("7. Entry CRC parity vs REF_APK")
    if not ctx.get("ref_path"):
        ck.skip("REF_APK not set; CRC parity check skipped")
        ck.end("SKIP")
        return
    ref = ctx.get("ref_zip")
    if ref is None:
        ck.fail("REF_APK cannot be opened: %s" % ctx.get("ref_error"))
        ck.end("FAIL")
        return
    zf = ctx.get("zf")
    if zf is None:
        ck.fail("APK ZIP is not available")
        ck.end("FAIL")
        return

    o_infos = {i.filename: i for i in ref.infolist()}
    m_infos = {i.filename: i for i in zf.infolist()}
    common = sorted(set(o_infos) & set(m_infos))
    added = sorted(set(m_infos) - set(o_infos))
    removed = sorted(set(o_infos) - set(m_infos))
    changed = [n for n in common
               if (o_infos[n].CRC != m_infos[n].CRC
                   or o_infos[n].file_size != m_infos[n].file_size)]

    ck.info("added:   %s" % (", ".join(added) if added else "(none)"))
    ck.info("removed: %s" % (", ".join(removed) if removed else "(none)"))
    ck.info("changed: %s" % (", ".join(changed) if changed else "(none)"))

    failed = False

    unexpected_added = [
        n for n in added
        if n not in ALLOWED_ADDED and not n.startswith(ALLOWED_ADDED_PREFIXES)]
    if unexpected_added:
        ck.fail("unexpected added entries: %s" % ", ".join(unexpected_added))
        failed = True
    else:
        ck.ok("all added entries are expected (signature, mod libs, Turnip asset)")

    unexpected_removed = [
        n for n in removed if not n.startswith(ALLOWED_REMOVED_PREFIXES)]
    if unexpected_removed:
        ck.fail("unexpected removed entries: %s" % ", ".join(unexpected_removed))
        failed = True
    else:
        ck.ok("only META-INF signature entries were removed")

    unexpected_changed = [
        n for n in changed
        if n != "classes.dex" and not n.startswith(ALLOWED_CHANGED_PREFIXES)]
    if unexpected_changed:
        ck.fail("unexpected changed entries: %s" % ", ".join(unexpected_changed))
        failed = True
    else:
        ck.ok("only classes.dex and META-INF/* changed")

    for name in CRITICAL_IDENTICAL:
        if name not in o_infos or name not in m_infos:
            ck.fail("critical entry missing: %s" % name)
            failed = True
            continue
        oi, mi = o_infos[name], m_infos[name]
        if oi.CRC != mi.CRC or oi.file_size != mi.file_size:
            ck.fail("critical entry differs: %s (CRC 0x%08x vs 0x%08x, size %d vs %d)"
                    % (name, oi.CRC, mi.CRC, oi.file_size, mi.file_size))
            failed = True
            continue
        # For the two small files, also compare bytes directly.
        if name in ("AndroidManifest.xml", "resources.arsc"):
            try:
                same = ref.read(name) == zf.read(name)
            except Exception as exc:
                ck.fail("cannot read %s for byte comparison: %s" % (name, exc))
                failed = True
                continue
            if not same:
                ck.fail("critical entry bytes differ: %s" % name)
                failed = True
                continue
        ck.ok("critical entry identical (CRC+size): %s" % name)

    ck.end("FAIL" if failed else "PASS")


# ---------------------------------------------------------------------------
# Main
# ---------------------------------------------------------------------------

def main():
    started = time.time()
    apk = os.environ.get("APK", "").strip()
    if not apk:
        print("ERROR: APK environment variable is required.", file=sys.stderr)
        print("Usage: APK=/path/to/signed.apk python3 tools/verify_data_manager.py",
              file=sys.stderr)
        print("Optional: REF_APK=... AAPT2=... SMALI_DIR=... DEXDUMP=... APKTOOL_JAR=...",
              file=sys.stderr)
        return 2

    ctx = {
        "apk": os.path.abspath(apk),
        "ref_path": os.environ.get("REF_APK", "").strip() or None,
        "ref_zip": None,
        "ref_error": None,
        "zf": None,
        "aapt2": None,
    }
    if ctx["ref_path"]:
        ctx["ref_path"] = os.path.abspath(ctx["ref_path"])
        if not os.path.isfile(ctx["ref_path"]):
            ctx["ref_error"] = "file not found"
        else:
            try:
                ctx["ref_zip"] = zipfile.ZipFile(ctx["ref_path"], "r")
            except Exception as exc:
                ctx["ref_error"] = str(exc)

    print("AC4 Data Manager static verification")
    print("APK:      %s" % ctx["apk"])
    print("REF_APK:  %s" % (ctx["ref_path"] or "(not set)"))
    print("SMALI_DIR: %s" % (os.environ.get("SMALI_DIR") or "(not set)"))
    print("AAPT2:    %s" % (os.environ.get("AAPT2") or "(auto-detect)"))
    print("DEXDUMP:  %s" % (os.environ.get("DEXDUMP") or "(not set; pure parser)"))
    print("APKTOOL:  %s" % (os.environ.get("APKTOOL_JAR") or "(not set; not needed)"))

    ck = Checker()
    for label, fn in (
            ("1. APK container integrity", check_container),
            ("2. Manifest identity, package and permissions", check_manifest),
            ("3. DEX Data Manager markers", check_dex_markers),
            ("4. DEX forbidden storage APIs", check_dex_forbidden),
            ("5. Smali menu / onActivityResult patches", check_smali),
            ("6. Native libraries: 16 KB LOAD alignment + DT_SONAME", check_native_libs),
            ("7. Entry CRC parity vs REF_APK", check_crc_parity)):
        try:
            fn(ctx, ck)
        except Exception as exc:
            # Keep a clear check-level failure even for an unexpected parser bug.
            print("  FAIL  unexpected error: %s" % exc)
            if os.environ.get("VERIFY_DEBUG"):
                import traceback
                traceback.print_exc()
            # A check may have recorded PASS before raising. Replace that result
            # with FAIL; otherwise the summary could report PASS for a crashed check.
            ck.results = [r for r in ck.results if r[0] != label]
            ck.results.append((label, "FAIL",
                               "unexpected error: %s" % type(exc).__name__))

    if ctx.get("zf") is not None:
        try:
            ctx["zf"].close()
        except Exception:
            pass
    if ctx.get("ref_zip") is not None:
        try:
            ctx["ref_zip"].close()
        except Exception:
            pass

    print("")
    print("=" * 78)
    print("SUMMARY")
    print("=" * 78)
    failed = 0
    skipped = 0
    for label, status, note in ck.results:
        if status == "FAIL":
            failed += 1
        elif status == "SKIP":
            skipped += 1
        suffix = ("  (%s)" % note) if note else ""
        print("%-4s  %s%s" % (status, label, suffix))
    print("-" * 78)
    if failed:
        print("RESULT: FAIL  (%d failed, %d skipped)" % (failed, skipped))
    else:
        print("RESULT: PASS  (%d skipped)" % skipped)
    print("elapsed: %.2f s" % (time.time() - started))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
