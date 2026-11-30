#!/usr/bin/env python3
"""Canonical APK assembly for the AC4 mod.

Copies every entry of the ORIGINAL apk byte-for-byte (same order, same
compression method, same flags/timestamps), replaces classes.dex in place,
and appends the new files at the end. No Info-ZIP pass touches the archive,
so untouched entries keep their original local records; only their
central-directory offsets change. The signature is added later by apksigner.
"""
import struct
import sys
import zlib

ORIG, OUT, DEX = sys.argv[1], sys.argv[2], sys.argv[3]
NEW_FILES = [a for a in sys.argv[4:] if a]  # paths of files to append (apk-name derived)

CD_SIG, EOCD_SIG = b"PK\x01\x02", b"PK\x05\x06"
data = open(ORIG, "rb").read()

eocd_off = data.rfind(EOCD_SIG)
cd_off = struct.unpack_from("<I", data, eocd_off + 16)[0]
cd_size = struct.unpack_from("<I", data, eocd_off + 12)[0]
n_total = struct.unpack_from("<H", data, eocd_off + 10)[0]

entries = []
p = cd_off
end = cd_off + cd_size
while p < end:
    assert data[p:p+4] == CD_SIG
    (nlen, elen, clen) = struct.unpack_from("<HHH", data, p + 28)
    name = data[p+46 : p+46+nlen].decode("utf-8")
    lho = struct.unpack_from("<I", data, p + 42)[0]
    (crc, csize, usize) = struct.unpack_from("<III", data, p + 16)
    entries.append({"name": name, "raw_cd": data[p : p+46+nlen+elen+clen],
                    "lho": lho, "crc": crc, "csize": csize, "usize": usize})
    p += 46 + nlen + elen + clen
assert len(entries) == n_total, (len(entries), n_total)

def local_span(e):
    lho = e["lho"]
    (nlen_l, elen_l) = struct.unpack_from("<HH", data, lho + 26)
    csize = struct.unpack_from("<I", data, lho + 18)[0]
    return lho, lho + 30 + nlen_l + elen_l + csize

def content(e):
    a, b = local_span(e)
    method = struct.unpack_from("<H", data, e["lho"] + 8)[0]
    start = a + 30 + struct.unpack_from("<H", data, e["lho"] + 26)[0] + struct.unpack_from("<H", data, e["lho"] + 28)[0]
    raw = data[start : start + csize_local(e)]
    return raw if method == 0 else zlib.decompress(raw, -15)

def csize_local(e):
    return struct.unpack_from("<I", data, e["lho"] + 18)[0]

def method_of(e):
    return struct.unpack_from("<H", data, e["lho"] + 8)[0]

def times_of(e):
    return struct.unpack_from("<HH", e["raw_cd"], 12)  # (time, date)

def find(name):
    for e in entries:
        if e["name"] == name:
            return e
    raise KeyError(name)

merged_dex = open(DEX, "rb").read()
lib_time = times_of(find("lib/arm64-v8a/libmain_hook.so"))
spv_time = times_of(find("assets/game/spv.zip"))

def deflated(blob):
    c = zlib.compressobj(9, zlib.DEFLATED, -15)
    return c.compress(blob) + c.flush()

# new entries: (apk name, blob, method, (time, date))
new_entries = []
for path in NEW_FILES:
    blob = open(path, "rb").read()
    name = path.split("/", 1)[-1] if "/" in path else path
    if name.startswith("turnip-"):
        name = "assets/game/turnip/" + path.split("/")[-1]
    elif name.startswith("lib"):
        name = "lib/arm64-v8a/" + path.split("/")[-1]
    else:
        name = "assets/" + name
    new_entries.append((name, blob, 8, spv_time if "turnip" in name else lib_time))

# ---- layout: local records ----
out = open(OUT, "wb")
offsets = {}
order = []  # (name, kind, payload) kind: 'raw' entry | 'new' tuple

for e in entries:
    order.append((e, "orig"))
order.append((("classes.dex", None), "skip"))  # marker handled below by replacement

# build final sequence explicitly:
seq = []
for e in entries:
    if e["name"] == "classes.dex":
        seq.append({"kind": "replaced", "name": "classes.dex", "blob": merged_dex,
                    "method": 8, "times": times_of(e), "src": e})
    else:
        seq.append({"kind": "orig", "e": e})
for name, blob, method, times in new_entries:
    seq.append({"kind": "new", "name": name, "blob": blob, "method": method,
                "times": times})

for item in seq:
    name = item["name"] if item["kind"] != "orig" else item["e"]["name"]
    offsets[name] = out.tell()
    if item["kind"] == "orig":
        a, b = local_span(item["e"])
        out.write(data[a:b])
    else:
        blob = item["blob"]
        cdata = blob if item["method"] == 0 else deflated(blob)
        crc = zlib.crc32(blob) & 0xFFFFFFFF
        t, d = item["times"]
        out.write(struct.pack("<4sHHHHHIIIHH", b"PK\x03\x04", 20, 0, item["method"],
                              t, d, crc, len(cdata), len(blob), len(item["name"]), 0))
        out.write(item["name"].encode())
        out.write(cdata)

# ---- central directory ----
cd_start = out.tell()
for item in seq:
    if item["kind"] == "orig":
        e = item["e"]
        rec = bytearray(e["raw_cd"])
        struct.pack_into("<I", rec, 42, offsets[e["name"]])
        out.write(bytes(rec))
    else:
        blob = item["blob"]
        cdata = blob if item["method"] == 0 else None  # recompute sizes below
        crc = zlib.crc32(blob) & 0xFFFFFFFF
        if item["kind"] == "replaced":
            csize = len(deflated(blob))
        else:
            csize = len(blob) if item["method"] == 0 else len(deflated(blob))
        t, d = item["times"]
        rec = struct.pack("<4sHHHHHHIIIHHHHHII", CD_SIG, 20, 20, 0, item["method"],
                          t, d, crc, csize, len(blob), len(item["name"]),
                          0, 0, 0, 0, 0, offsets[item["name"]])
        out.write(rec)
        out.write(item["name"].encode())
cd_end = out.tell()

# ---- EOCD ----
n = len(seq)
out.write(struct.pack("<4sHHHHIIH", EOCD_SIG, 0, 0, n, n,
                      cd_end - cd_start, cd_start, 0))
out.close()
print("assembled", OUT, "with", n, "entries")
