#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Find ADRP-based references to data addresses in an AArch64 .so (file offset == vaddr in .text)."""
import struct
import sys


def sx(v, bits):
    return v - (1 << bits) if v & (1 << (bits - 1)) else v


def lo12(w):
    """Return (rn, rd, imm, kind) for ADD imm / LDR(H/B/W/X) unsigned imm forms, else None."""
    if w & 0xFF800000 == 0x91000000:                       # ADD Xd, Xn, #imm
        return (w >> 5) & 31, w & 31, (w >> 10) & 0xFFF, 'add'
    if w & 0x3B000000 == 0x39000000 and not (w >> 26) & 1:  # LDR/STR (unsigned imm, GPR)
        size = w >> 30
        return (w >> 5) & 31, w & 31, ((w >> 10) & 0xFFF) << size, 'ldst%d' % (8 << size)
    if w & 0x3B000000 == 0x3D000000:                       # SIMD&FP LDR/STR unsigned imm
        size = w >> 30
        return (w >> 5) & 31, w & 31, ((w >> 10) & 0xFFF) << size, 'fp'
    return None


def refs(b, lo, hi, targets, window=8, slack=0):
    out = []
    for p in range(lo, hi, 4):
        a = struct.unpack_from('<I', b, p)[0]
        if a & 0x9F000000 != 0x90000000:
            continue
        rd = a & 31
        page = (p & ~4095) + 4096 * sx(((a >> 5) & 0x7FFFF) << 2 | ((a >> 29) & 3), 21)
        for q in range(p + 4, min(p + 4 * window, hi), 4):
            r = lo12(struct.unpack_from('<I', b, q)[0])
            if r and r[0] == rd:
                addr = page + r[2]
                for t in targets:
                    if t - slack <= addr <= t + slack:
                        out.append((t, p, q, addr, r[3]))
                break
    return out


if __name__ == '__main__':
    b = open(sys.argv[1], 'rb').read()
    lo, hi = int(sys.argv[2], 16), int(sys.argv[3], 16)
    targets = [int(x, 16) for x in sys.argv[4:]]
    for t, p, q, addr, kind in refs(b, lo, hi, targets, slack=0x100):
        print(hex(t), 'adrp@', hex(p), 'use@', hex(q), '->', hex(addr), kind)
