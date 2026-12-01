#!/usr/bin/env python3
"""Clean APK rebuilder: copies untouched entries raw from original.apk (no recompression of
spv.zip), strips old META-INF/* and Info-ZIP Unix extra fields, writes valid 0xd935 alignment
padding for STORED entries, and inserts updated classes.dex, 16KB-aligned .so libs, and the
Turnip zip (DEFLATED, matching spv.zip) with clean DOS timestamps and zero extra fields."""
import os
import struct
import sys
import zlib
import zipfile

# Fixed safe DOS date/time: 2024-07-16 12:00:00 (avoids future container clock timestamps)
DOS_TIME = (12 << 11) | (0 << 5) | 0
DOS_DATE = ((2024 - 1980) << 9) | (7 << 5) | 16


def align_extra_0xd935(data_off_without_extra, align=4):
    """Build a valid Android 0xd935 TLV alignment extra field (>=6 bytes) so data % align == 0.
    Always returns a TLV with padding (6..6+align-1 bytes) — deterministic and valid."""
    # TLV header = 4 bytes (id, len) + 2 bytes (alignment value) + padding zeros
    for pad in range(0, align):
        total = 6 + pad
        if (data_off_without_extra + total) % align == 0:
            return struct.pack("<HHH", 0xD935, 2 + pad, align) + (b"\x00" * pad)
    return b""


def pack_apk(orig_apk, out_apk, replacements, additions):
    """
    replacements: dict[arcname -> (filepath, compress_type)]
    additions:    list[(arcname, filepath, compress_type)]
    """
    cd_records = []
    out_pos = 0

    with open(orig_apk, "rb") as src, zipfile.ZipFile(orig_apk, "r") as zsrc, open(out_apk, "wb") as dst:
        def write_raw(b):
            nonlocal out_pos
            dst.write(b)
            out_pos += len(b)

        def write_entry(name_bytes, comp_type, raw_payload, crc, csz, usz, dos_time, dos_date, ext_attr, align_stored=4):
            lhoff = out_pos
            ver_extract = 20
            flag = 0
            extra = b""
            if comp_type == zipfile.ZIP_STORED and align_stored > 1:
                base_data_off = lhoff + 30 + len(name_bytes)
                extra = align_extra_0xd935(base_data_off, align_stored)
            lh = struct.pack(
                "<IHHHHHIIIHH",
                0x04034B50,
                ver_extract,
                flag,
                comp_type,
                dos_time,
                dos_date,
                crc & 0xFFFFFFFF,
                csz,
                usz,
                len(name_bytes),
                len(extra),
            )
            write_raw(lh)
            write_raw(name_bytes)
            write_raw(extra)
            write_raw(raw_payload)
            # Central directory record (cextra = empty, clean ver_made=20, sys=0)
            cd = struct.pack(
                "<IHHHHHHIIIHHHHHII",
                0x02014B50,
                20,              # version made by (2.0, MS-DOS/FAT, sys=0)
                ver_extract,
                flag,
                comp_type,
                dos_time,
                dos_date,
                crc & 0xFFFFFFFF,
                csz,
                usz,
                len(name_bytes),
                0,               # cextra len = 0
                0,               # comment len = 0
                0,               # disk start
                0,               # internal attr
                ext_attr,
                lhoff,
            ) + name_bytes
            cd_records.append(cd)

        def write_from_file(arcname, filepath, comp_type):
            data = open(filepath, "rb").read()
            crc = zlib.crc32(data) & 0xFFFFFFFF
            usz = len(data)
            if comp_type == zipfile.ZIP_DEFLATED:
                co = zlib.compressobj(level=6, method=zlib.DEFLATED, wbits=-15)
                payload = co.compress(data) + co.flush()
            else:
                payload = data
            write_entry(arcname.encode("utf-8"), comp_type, payload, crc, len(payload), usz, DOS_TIME, DOS_DATE, 0x81B60000)

        # 1. Copy untouched entries raw from original.apk (preserving original order & exact compressed streams)
        for info in zsrc.infolist():
            name = info.filename
            if name.startswith("META-INF/"):
                continue  # strip old signature completely before apksigner
            if name in replacements:
                fp, ctype = replacements[name]
                write_from_file(name, fp, ctype)
                continue
            # Raw-copy compressed payload directly from original.apk
            src.seek(info.header_offset)
            lh = src.read(30)
            sig, ver, flag, comp, mt, md, crc, csz, usz, nlen, elen = struct.unpack("<IHHHHHIIIHH", lh)
            assert sig == 0x04034B50, f"bad local header for {name}"
            src.seek(info.header_offset + 30 + nlen + elen)
            # Use info.compress_size / info.file_size / info.CRC from central dir (safe even if bit 3 was set)
            payload = src.read(info.compress_size)
            write_entry(
                name.encode("utf-8"),
                info.compress_type,
                payload,
                info.CRC,
                info.compress_size,
                info.file_size,
                mt,
                md,
                info.external_attr,
                align_stored=4,
            )

        # 2. Append new entries
        for arcname, fp, ctype in additions:
            write_from_file(arcname, fp, ctype)

        # 3. Write Central Directory + EOCD
        cd_off = out_pos
        for rec in cd_records:
            write_raw(rec)
        cd_size = out_pos - cd_off
        eocd = struct.pack(
            "<IHHHHIIH",
            0x06054B50,
            0,
            0,
            len(cd_records),
            len(cd_records),
            cd_size,
            cd_off,
            0,
        )
        write_raw(eocd)
    print(f"packed {out_apk}: {len(cd_records)} entries, {out_pos} bytes")


if __name__ == "__main__":
    if len(sys.argv) < 6:
        print("usage: pack_apk.py <orig.apk> <out.apk> <classes.dex> <libac4cheats.so> <libturniphal.so> [turnip.zip]")
        sys.exit(2)
    orig, out, dex, libcheat, libturnip = sys.argv[1:6]
    replacements = {"classes.dex": (dex, zipfile.ZIP_DEFLATED)}
    additions = [
        (f"lib/arm64-v8a/{os.path.basename(libcheat)}", libcheat, zipfile.ZIP_DEFLATED),
        (f"lib/arm64-v8a/{os.path.basename(libturnip)}", libturnip, zipfile.ZIP_DEFLATED),
    ]
    if len(sys.argv) >= 7 and os.path.isfile(sys.argv[6]):
        tzip = sys.argv[6]
        additions.append((f"assets/game/turnip/{os.path.basename(tzip)}", tzip, zipfile.ZIP_DEFLATED))
    pack_apk(orig, out, replacements, additions)
