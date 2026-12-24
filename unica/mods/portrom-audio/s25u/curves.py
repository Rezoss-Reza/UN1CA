#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Port the S25 Ultra speaker volume curves into the target policy manager.

Rebuild of the kit's port_speaker_curves.py without fixed offsets or firmware
hashes. The 12x17 float spkVolume table is located by its rows 6..9 and 11, which are
identical in SM-S918B and SM-S938B. The three fixed-ringtone instructions are
located by encoding: one scaled LDR inside VolumeCustomizer::createVolumeTables
and two identical getStreamVolume(speaker, 9, MUSIC) argument sequences.

Kit v2 also lifts five speaker accessibility steps (10..14). That edit is
applied only when the row still holds the reviewed stock values, and it can be
added to a library that already carries the v1 curves.

All edits are applied together or not at all. Anything missing or ambiguous
raises Skip; the caller then keeps the target's stock policy manager.
On the known S23U stock library (GZK4/GZL3) the result must be byte-identical
to the kit's reviewed output.
"""
import hashlib
from pathlib import Path
import struct

HERE = Path(__file__).resolve().parent
ROW = struct.Struct('<17f')
ROWS = 12
LENGTH = ROWS * ROW.size
CHANGED = (2, 3, 4, 5)          # ring, music, alarm, notification
MUSIC, ACCESSIBILITY, STEP = 3, 10, 9
CREATE_TABLES = b'_ZN7android16VolumeCustomizer18createVolumeTablesEv'
# Speaker accessibility steps 9..15: reviewed stock values and the v2 tuning of
# steps 10..14. Step 9 stays, the fixed ringtone default reads it.
ACC_STOCK = (76.0, 78.0, 80.0, 83.0, 86.0, 91.0, 100.0)
ACC_TUNED = (76.0, 79.0, 82.0, 85.5, 89.5, 94.75, 100.0)

# Known S23U stock policy manager (S918BXXSAGZK4 and S918BXXSAGZL3 are equal)
# and the kit's reviewed result for it.
KNOWN = {'bcfc866410e086855e76cc44955e525adbbbdd1fb50dba559f4bd9196877f0be':
         'ab2949c45047f392c1e5a5f7ea5b39a94e37f57a62b6e3c54cd903b3f9c5a2a1'}
# Kit v1 output (curves without the accessibility steps), upgraded in place.
V1 = '25d199579eebf5f26be00818658810fa7ac47973c2b3f21970e1df5939e8fca5'


class Skip(Exception):
    """The target library does not match the expected structure."""


def need(ok, why):
    if not ok:
        raise Skip(why)


def sha(b):
    return hashlib.sha256(b).hexdigest()


def _elf(b):
    need(b[:7] == b'\x7fELF\x02\x01\x01' and struct.unpack_from('<H', b, 18)[0] == 183,
         'policy manager is not an AArch64 ELF')
    shoff, = struct.unpack_from('<Q', b, 40)
    shentsize, shnum, shstrndx = struct.unpack_from('<HHH', b, 58)
    sections = [struct.unpack_from('<IIQQQQIIQQ', b, shoff + i * shentsize) for i in range(shnum)]
    names = sections[shstrndx]
    def name(s):
        start = names[4] + s[0]
        return b[start:b.index(b'\0', start)]
    by_name = {name(s): s for s in sections}
    phoff, = struct.unpack_from('<Q', b, 32)
    phentsize, phnum = struct.unpack_from('<HH', b, 54)
    loads = []
    for i in range(phnum):
        typ, _flags, off, va, _pa, filesz, _mem, _align = struct.unpack_from('<IIQQQQQQ', b, phoff + i * phentsize)
        if typ == 1:
            loads.append((off, va, filesz))
    symbols = {}
    for s in sections:
        if s[1] != 11:  # SHT_DYNSYM
            continue
        strtab = sections[s[6]]
        for i in range(s[5] // 24):
            st_name, _info, _other, _shndx, value, size = struct.unpack_from('<IBBHQQ', b, s[4] + i * 24)
            start = strtab[4] + st_name
            symbols[b[start:b.index(b'\0', start)]] = (value, size)
    return by_name, loads, symbols


def _offset(loads, va):
    hits = [off + va - v for off, v, size in loads if v <= va < v + size]
    need(len(hits) == 1, 'unmapped address %#x' % va)
    return hits[0]


def _word(b, off):
    return struct.unpack_from('<I', b, off)[0]


def locate(stock):
    """Return (table offset, ring-cache LDR offset, [fixed ring MOV W3 offsets])."""
    donor = (HERE / 'donor/spk_volume_s25u.bin').read_bytes()
    need(len(donor) == LENGTH, 'bundled speaker table damaged')
    sections, loads, symbols = _elf(stock)
    need(b'.data' in sections and b'.text' in sections, 'missing .data/.text')

    data = sections[b'.data']
    # Rows 6..9 locate the table; row 11 must follow. Row 10 (accessibility)
    # is tuned by this port and is not part of the anchor.
    anchor = donor[6 * ROW.size:ACCESSIBILITY * ROW.size]
    start = stock.find(anchor, data[4], data[4] + data[5])
    need(start >= 0 and stock.find(anchor, start + 1, data[4] + data[5]) < 0,
         'speaker table anchor rows not found exactly once')
    table = start - 6 * ROW.size
    need(table >= data[4], 'speaker table outside .data')
    need(stock[table + 11 * ROW.size:table + LENGTH] == donor[11 * ROW.size:LENGTH],
         'speaker table row 11 differs')

    need(CREATE_TABLES in symbols, 'VolumeCustomizer::createVolumeTables not exported')
    va, size = symbols[CREATE_TABLES]
    func = _offset(loads, va)
    loads_ = []
    for off in range(func, func + size, 4):
        w = _word(stock, off)
        # LDR St, [Xn, #imm12*4] (SIMD&FP, 32-bit, unsigned offset). Accept the
        # stock music step or an already applied accessibility step.
        if w & 0xFFC00000 == 0xBD400000 and (w >> 10) & 0xFFF in (
                MUSIC * 17 + STEP, ACCESSIBILITY * 17 + STEP):
            loads_.append(off)
    need(len(loads_) == 1, 'ring cache load not found exactly once (%d)' % len(loads_))

    text = sections[b'.text']
    calls = []
    for stream in (MUSIC, ACCESSIBILITY):
        # w1 = 0, w2 = 9 (step), w3 = stream, then BL getStreamVolume
        seq = struct.pack('<III', 0x2A1F03E1, 0x52800122, 0x52800000 | (stream << 5) | 3)
        pos = stock.find(seq, text[4], text[4] + text[5])
        while pos >= 0:
            if pos % 4 == 0:
                bl = _word(stock, pos + 12)
                if bl >> 26 == 0x25:
                    target = pos + 12 + ((bl & 0x03FFFFFF) - ((bl & 0x02000000) << 1)) * 4
                    calls.append((pos + 8, target))
            pos = stock.find(seq, pos + 4, text[4] + text[5])
    calls.sort()
    need(len(calls) == 2 and calls[0][1] == calls[1][1],
         'fixed ringtone getStreamVolume calls not found exactly twice')
    return table, loads_[0], [c[0] for c in calls]


def _accessibility(out, table, report):
    """Apply the v2 accessibility steps when the row is still stock."""
    position = table + ACCESSIBILITY * ROW.size
    steps = ROW.unpack_from(out, position)[9:16]
    if steps == ACC_TUNED:
        report['accessibility'] = 'already applied'
    elif steps == ACC_STOCK:
        struct.pack_into('<7f', out, position + 9 * 4, *ACC_TUNED)
        report['accessibility'] = 'applied'
    else:
        report['accessibility'] = 'skipped, unexpected row'


def patch(stock):
    """Return (patched library, report). Raises Skip when the target differs."""
    donor = (HERE / 'donor/spk_volume_s25u.bin').read_bytes()
    table, ldr, movs = locate(stock)
    old = [ROW.unpack_from(stock, table + r * ROW.size) for r in range(ROWS)]
    new = [ROW.unpack_from(donor, r * ROW.size) for r in range(ROWS)]
    accessibility_args = [_word(stock, m) == 0x52800000 | (ACCESSIBILITY << 5) | 3 for m in movs]
    accessibility_load = (_word(stock, ldr) >> 10) & 0xFFF == ACCESSIBILITY * 17 + STEP
    report = {'table_offset': hex(table), 'ring_cache_load': hex(ldr),
              'fixed_ring_args': [hex(m) for m in movs]}
    out = bytearray(stock)
    if all(old[r] == new[r] for r in CHANGED) and accessibility_load and all(accessibility_args):
        report['curves'] = 'already applied'
    else:
        need(not accessibility_load and not any(accessibility_args),
             'policy manager is partially patched')
        need(old[MUSIC] == old[ACCESSIBILITY],
             'accessibility row no longer mirrors the stock music curve')
        for r in CHANGED:
            need(old[r][0] == 0 and old[r][16] == 1, 'unexpected speaker row %d endpoints' % r)
        for r in CHANGED:
            out[table + r * ROW.size:table + (r + 1) * ROW.size] = donor[r * ROW.size:(r + 1) * ROW.size]
        # The fixed ringtone default reads music step 9. Read the accessibility
        # row (step 9 is never tuned) so it keeps the stock value (-24 dB on
        # GZK4) rather than the louder S25 music step.
        w = _word(stock, ldr)
        struct.pack_into('<I', out, ldr, (w & ~(0xFFF << 10)) | ((ACCESSIBILITY * 17 + STEP) << 10))
        for off in movs:
            struct.pack_into('<I', out, off, 0x52800000 | (ACCESSIBILITY << 5) | 3)  # mov w3, #10
        report['curves'] = 'applied'
    _accessibility(out, table, report)
    out = bytes(out)
    expected = KNOWN.get(sha(stock))
    if sha(stock) == V1:
        expected = next(iter(KNOWN.values()))
    if expected is not None and sha(out) != expected:
        raise ValueError('S25 speaker curves differ from the reviewed kit output')
    report['verified_against_kit'] = expected is not None
    return out, report


if __name__ == '__main__':
    import sys
    data, report = patch(Path(sys.argv[1]).read_bytes())
    print(sha(data), report)
