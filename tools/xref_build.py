#!/usr/bin/env python3
"""Build a full ADRP-based xref map of main.patched.bin .text and query targets."""
import struct, sys, pickle, os

BIN = os.environ.get("AC4_MAIN_BIN", "ext/assets/game/code/main.patched.bin")
TEXT_END = 0x2A379F0
CACHE = os.environ.get("AC4_XREF_CACHE", "/tmp/xrefs.pkl")

def build():
    data = open(BIN, "rb").read()
    n = TEXT_END
    xrefs = {}  # resolved_addr -> list of pcs
    adrps = []
    for off in range(0, n, 4):
        w = struct.unpack_from("<I", data, off)[0]
        if (w & 0x9F000000) == 0x90000000:
            immlo = (w >> 29) & 3
            immhi = (w >> 5) & 0x7FFFF
            imm = (immhi << 2) | immlo
            if imm & (1 << 20): imm -= 1 << 21
            page = ((off & ~0xFFF) + (imm << 12)) & 0xFFFFFFFFFFFF
            adrps.append((off, w & 0x1F, page))
    print("adrps:", len(adrps))
    def add(a, pc):
        xrefs.setdefault(a, []).append(pc)
    for (pc, rd, page) in adrps:
        # scan next 4 instrs
        for k in range(1, 5):
            off = pc + 4 * k
            if off + 4 > n: break
            w = struct.unpack_from("<I", data, off)[0]
            if (w & 0x9F000000) == 0x90000000 and k > 1:
                break  # new ADRP re-bases (but ADRP+ADRP pairs happen; only break if rd used)
            # ADD imm (64-bit): 1 00 100010 sh imm12 Rn Rd
            if (w & 0xFF000000) == 0x91000000:
                rn = (w >> 5) & 0x1F
                rd2 = w & 0x1F
                imm12 = (w >> 10) & 0xFFF
                sh = (w >> 22) & 1
                if rn == rd:
                    add(page + (imm12 << (12 if sh else 0)), pc)
                    break
            # LDR Xt,[Xn,imm] 64-bit: 0xF9400000
            if (w & 0xFFC00000) == 0xF9400000:
                rn = (w >> 5) & 0x1F
                imm = ((w >> 10) & 0xFFF) * 8
                if rn == rd:
                    add(page + imm, pc)
                    break
            # LDR Wt,[Xn,imm] 32-bit: 0xB9400000
            if (w & 0xFFC00000) == 0xB9400000:
                rn = (w >> 5) & 0x1F
                imm = ((w >> 10) & 0xFFF) * 4
                if rn == rd:
                    add(page + imm, pc)
                    break
            # LDRB Wt,[Xn,imm]: 0x39400000
            if (w & 0xFFC00000) == 0x39400000:
                rn = (w >> 5) & 0x1F
                imm = (w >> 10) & 0xFFF
                if rn == rd:
                    add(page + imm, pc)
                    break
            # STR variants not needed for refs to strings/data reads
    pickle.dump(xrefs, open(CACHE, "wb"))
    print("unique addrs:", len(xrefs))
    return xrefs

if os.path.exists(CACHE):
    xrefs = pickle.load(open(CACHE, "rb"))
    print("loaded xrefs:", len(xrefs))
else:
    xrefs = build()

targets = [int(a, 16) for a in sys.argv[1:]]
for t in targets:
    pcs = xrefs.get(t, [])
    print("0x%X -> %d refs: %s" % (t, len(pcs), [hex(p) for p in pcs[:12]]))
