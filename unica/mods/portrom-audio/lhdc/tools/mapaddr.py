#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Map a GZK4 libbluetooth_jni.so file offset to the matching GZL3 offset.

Instruction windows are compared with PC-relative immediates masked, so code
that only moved still matches. Prints candidates with their match score.
"""
import struct
import sys


def mask(w):
    if w & 0x9F000000 == 0x90000000:          # ADRP
        return w & 0x9F00001F
    if w & 0x9F000000 == 0x10000000:          # ADR
        return w & 0x9F00001F
    if w & 0x7C000000 == 0x14000000:          # B / BL
        return w & 0xFC000000
    if w & 0xFF000010 == 0x54000000:          # B.cond
        return w & 0xFF00001F
    if w & 0x7E000000 == 0x34000000:          # CBZ / CBNZ
        return w & 0xFF00001F
    if w & 0x7E000000 == 0x36000000:          # TBZ / TBNZ
        return w & 0xFFF8001F
    if w & 0x3B000000 == 0x18000000:          # LDR literal
        return w & 0xFF00001F
    if w & 0xFF800000 == 0x91000000:          # ADD Xd, Xn, #imm (lo12 pairs)
        return w & 0xFFC003FF
    return w


def words(b, off, n):
    return [mask(x) for x in struct.unpack_from('<%dI' % n, b, off)]


def find(a, b, off, before=16, after=16, lo=0x346000, hi=0xe644e0):
    pat = words(a, off - 4 * before, before + after)
    n = len(pat)
    hits = []
    allw = [mask(x) for x in struct.unpack_from('<%dI' % ((hi - lo) // 4), b, lo)]
    for i in range(len(allw) - n):
        if allw[i] == pat[0] and allw[i:i + n] == pat:
            hits.append(lo + 4 * i + 4 * before)
    return hits


def best(a, b, off, guess, radius=0x20000, before=16, after=16):
    pat = words(a, off - 4 * before, before + after)
    lo = max(0x346000, guess - radius) & ~3
    hi = min(0xe644e0, guess + radius)
    allw = [mask(x) for x in struct.unpack_from('<%dI' % ((hi - lo) // 4), b, lo)]
    scores = []
    for i in range(len(allw) - len(pat)):
        s = sum(x == y for x, y in zip(allw[i:i + len(pat)], pat))
        scores.append((s, lo + 4 * i + 4 * before))
    scores.sort(reverse=True)
    return scores[:3]


if __name__ == '__main__':
    a = open(sys.argv[1], 'rb').read()
    b = open(sys.argv[2], 'rb').read()
    for x in sys.argv[3:]:
        off = int(x, 16)
        h = find(a, b, off)
        if len(h) == 1:
            print(hex(off), '->', hex(h[0]), 'exact', 'delta', hex(h[0] - off))
        else:
            print(hex(off), 'exact hits', [hex(y) for y in h[:5]], 'best',
                  [(s, hex(y)) for s, y in best(a, b, off, off + 0x1000)])
