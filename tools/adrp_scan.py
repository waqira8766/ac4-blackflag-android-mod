#!/usr/bin/env python3
"""Scan main.patched.bin .text for ADRP+ADD/LDR pairs that materialize known data addresses."""
import os
import struct, sys

BIN = os.environ.get("AC4_MAIN_BIN", "ext/assets/game/code/main.patched.bin")
TEXT_END = 0x2A379F0
TEXT_START = 0x0

# known anchor addresses (from confirmed Atmosphere cheats, module-relative)
ANCHORS = {
    0x059BBA60: "health/air root",
    0x05A800D0: "money root",
    0x05494F28: "ship root",
    0x05A13418: "speed root",
}

data = open(BIN, "rb").read()

# 1) collect ADRP instructions: compute (pc, reg, imm)
adrps = []  # (pc, reg, target_page)
pc = 0
# scan 4-byte aligned
n = TEXT_END
buf = data[:n]
for off in range(0, n, 4):
    w = struct.unpack_from("<I", buf, off)[0]
    if (w & 0x9F000000) == 0x90000000:  # ADRP
        rd = w & 0x1F
        immlo = (w >> 29) & 3
        immhi = (w >> 5) & 0x7FFFF
        imm = (immhi << 2) | immlo
        # sign-extend 21 bits
        if imm & (1 << 20):
            imm -= 1 << 21
        page = ((off & ~0xFFF) + (imm << 12)) & ((1 << 48) - 1)
        adrps.append((off, rd, page))

print(f"ADRP count: {len(adrps)}")

# 2) find ADRP+ADD or ADRP+LDR(off) pairs that resolve to anchors
def resolve_add_word(w):
    # ADD (immediate) 64-bit: sf=1, op=0: 100100010 -> 0x91000000 mask 0x7F000000? precise:
    # ADD Xd, Xn, imm12 (shifted by 12 for ADD with sh=1)
    if (w & 0x7F000000) == 0x11000000 and (w >> 31) & 1:
        rd = w & 0x1F
        rn = (w >> 5) & 0x1F
        imm12 = (w >> 10) & 0xFFF
        sh = (w >> 22) & 1
        return rd, rn, (imm12 << (12 if sh else 0))
    return None

def resolve_ldr_imm(w):
    # LDR (unsigned offset) 64-bit: 11 111 0 01 01 imm12 Rn Rt : 0xF9400000
    if (w & 0xFFC00000) == 0xF9400000:
        imm12 = (w >> 10) & 0xFFF
        rn = (w >> 5) & 0x1F
        rt = w & 0x1F
        return rt, rn, imm12 * 8
    return None

hits = []
for (pc_addr, rd, page) in adrps:
    # look at the next 3 instructions for an ADD/LDR using rd
    for k in range(1, 4):
        off = pc_addr + 4 * k
        if off + 4 > n:
            break
        w = struct.unpack_from("<I", buf, off)[0]
        r = resolve_add_word(w)
        if r:
            rrd, rn, imm = r
            if rn == rd:
                addr = page + imm
                if addr in ANCHORS:
                    hits.append((pc_addr, "ADRP+ADD", addr, ANCHORS[addr]))
        l = resolve_ldr_imm(w)
        if l:
            rt, rn, imm = l
            if rn == rd:
                addr = page + imm
                if addr in ANCHORS:
                    hits.append((pc_addr, "ADRP+LDR", addr, ANCHORS[addr]))
        if (w & 0x9F000000) == 0x90000000:
            break  # another ADRP overrides

seen = set()
out = open(os.environ.get("AC4_OUT", "anchor_hits.txt"), "w")
for h in sorted(hits):
    if h in seen:
        continue
    seen.add(h)
    out.write("%s\t%s\t0x%X\t%s\n" % (hex(h[0]), h[1], h[2], h[3]))
    print(hex(h[0]), h[1], hex(h[2]), h[3])
out.close()
print("total hits:", len(seen))
