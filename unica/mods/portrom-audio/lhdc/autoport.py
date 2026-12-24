#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Port LHDC V5 to a Bluetooth JNI that has no profile in profiles.json.

Same five stages as the reviewed builds (kit lhdc.py selector, software PCM
route, callback mask, queue fix, adaptive rate routine), with every address
found by content instead of a firmware-specific table:

  * code sites: masked instruction windows (PC-relative immediates ignored)
    taken from the reviewed GZL3 and GZK4 builds (autoport.json). A site is
    accepted only when the best candidate clearly beats the runner-up and all
    windows that resolve agree.
  * data globals: decoded from ADRP/lo12 pairs at located reference sites;
    several sites must agree. table48 (the 48 kHz encoder table) has no code
    reference; it is read from the encoder's table-pointer slot and its 60
    bytes must equal the reviewed table.
  * stock functions: decoded from located BL call sites.
  * rate routine: the reviewed 860-byte routine with its address operands
    relocated for the new layout (no assembler needed at build time).

Every rewritten instruction is checked against its expected original form
first. Anything unexpected raises Unsupported and nothing is written.
"""
import hashlib
import json
from pathlib import Path
import struct
import sys

HERE = Path(__file__).resolve().parent
DATA = HERE / 'autoport.json'
sha = lambda b: hashlib.sha256(b).hexdigest()
COND = {'eq': 0, 'ne': 1, 'ge': 10, 'lt': 11, 'gt': 12, 'le': 13}
ANCHOR = 8


class Unsupported(Exception):
    """The JNI does not match closely enough to port LHDC safely."""


def need(ok, why):
    if not ok:
        raise Unsupported(why)


def W(b, p):
    return struct.unpack_from('<I', b, p)[0]


def sx(v, bits):
    return v - (1 << bits) if v & (1 << (bits - 1)) else v


# ---------------------------------------------------------------- encoding
def mask(w):
    """Instruction with its PC-relative / page-offset immediates removed."""
    if w & 0x1F000000 == 0x10000000:          # ADR / ADRP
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


def adrp_target(pc, w):
    need(w & 0x9F000000 == 0x90000000, 'expected ADRP at %#x' % pc)
    return (pc & ~4095) + 4096 * sx(((w >> 5) & 0x7FFFF) << 2 | ((w >> 29) & 3), 21)


def adrp(pc, target, rd):
    imm = (target >> 12) - (pc >> 12)
    need(-(1 << 20) <= imm < (1 << 20), 'ADRP out of range')
    return 0x90000000 | (imm & 3) << 29 | ((imm >> 2) & 0x7FFFF) << 5 | rd


def add_imm(rd, rn, imm):
    need(0 <= imm < 4096, 'ADD immediate out of range')
    return 0x91000000 | imm << 10 | rn << 5 | rd


def add_lo12(pc, w):
    need(w & 0xFF800000 == 0x91000000, 'expected ADD imm at %#x' % pc)
    return (w >> 10) & 0xFFF


def lo12_use(w):
    """(rn, byte offset, encode(new byte offset)) for ADD/LDR/STR unsigned imm, else None."""
    if w & 0xFF800000 == 0x91000000:
        return (w >> 5) & 31, (w >> 10) & 0xFFF, lambda v: (w & ~(0xFFF << 10)) | (v & 0xFFF) << 10
    if w & 0x3B000000 == 0x39000000:          # GPR LDR/STR unsigned imm
        size = w >> 30
    elif w & 0x3F000000 == 0x3D000000:        # SIMD&FP LDR/STR unsigned imm (32/64-bit)
        size = w >> 30
    else:
        return None
    def enc(v, w=w, size=size):
        need(v % (1 << size) == 0, 'misaligned lo12 offset')
        return (w & ~(0xFFF << 10)) | ((v >> size) & 0xFFF) << 10
    return (w >> 5) & 31, ((w >> 10) & 0xFFF) << size, enc


def bcond(pc, target, cond):
    off = (target - pc) // 4
    need(-(1 << 18) <= off < (1 << 18), 'B.cond out of range')
    return 0x54000000 | (off & 0x7FFFF) << 5 | COND[cond]


def bcond_target(pc, w):
    need(w & 0xFF000010 == 0x54000000, 'expected B.cond at %#x' % pc)
    return pc + 4 * sx((w >> 5) & 0x7FFFF, 19), w & 15


def b_(pc, target, link=False):
    off = (target - pc) // 4
    need(-(1 << 25) <= off < (1 << 25), 'branch out of range')
    return (0x94000000 if link else 0x14000000) | (off & 0x3FFFFFF)


def b_target(pc, w):
    need(w >> 26 in (0x05, 0x25), 'expected B/BL at %#x' % pc)
    return pc + 4 * sx(w & 0x3FFFFFF, 26)


def cmp_w(rn, imm):
    return 0x7100001F | imm << 10 | rn << 5


def ldrh(rt, rn, off):
    need(off % 2 == 0 and off < 8192, 'LDRH offset')
    return 0x79400000 | (off // 2) << 10 | rn << 5 | rt


def ldr_w(rt, rn, off):
    need(off % 4 == 0 and off < 16384, 'LDR offset')
    return 0xB9400000 | (off // 4) << 10 | rn << 5 | rt


def put(buf, p, *words):
    for i, w in enumerate(words):
        struct.pack_into('<I', buf, p + 4 * i, w)


# --------------------------------------------------------------------- ELF
def elf(b):
    need(b[:7] == b'\x7fELF\x02\x01\x01' and struct.unpack_from('<H', b, 18)[0] == 183,
         'not an AArch64 ELF')
    phoff, = struct.unpack_from('<Q', b, 32)
    phentsize, phnum = struct.unpack_from('<HH', b, 54)
    loads = []
    for i in range(phnum):
        base = phoff + i * phentsize
        typ, flags = struct.unpack_from('<II', b, base)
        if typ == 1:
            loads.append((base, flags) + struct.unpack_from('<QQQQQ', b, base + 8))
    shoff, = struct.unpack_from('<Q', b, 40)
    shentsize, shnum, shstrndx = struct.unpack_from('<HHH', b, 58)
    secs = [struct.unpack_from('<IIQQQQ', b, shoff + i * shentsize) for i in range(shnum)]
    names = secs[shstrndx]
    bss = [shoff + i * shentsize for i, s in enumerate(secs)
           if b[names[4] + s[0]:].split(b'\0', 1)[0] == b'.bss']
    need(len(bss) == 1, 'expected one .bss')
    text = [l for l in loads if l[1] == 5]
    need(len(text) == 1, 'expected one R+X segment')
    for _base, _f, off, va, _pa, _fs, _ms in loads:
        need(off == va, 'file offsets differ from addresses')   # true for this JNI
    return loads, text[0], bss[0]


class Image:
    """Masked instruction view of the executable segment."""

    def __init__(self, b):
        self.b = b
        self.loads, text, self.bss = elf(b)
        _base, _f, off, _va, _pa, filesz, _ms = text
        self.lo, self.hi = off, off + filesz
        n = (self.hi - self.lo) // 4
        self.words = struct.unpack_from('<%dI' % n, b, self.lo)
        self.masked = struct.pack('<%dI' % n, *map(mask, self.words))

    def in_text(self, a):
        return self.lo <= a < self.hi and a % 4 == 0

    def in_data(self, a):
        return any(va <= a < va + ms and f & 2 for _b, f, _o, va, _p, _fs, ms in self.loads)

    def in_ro(self, a):
        return any(va <= a < va + fs and not f & 2 for _b, f, _o, va, _p, fs, _ms in self.loads)

    def find(self, sig):
        """Best location of a masked window, or None when not clearly unique."""
        words = sig['words']
        n = len(words)
        candidates = set()
        for k in range(0, n - ANCHOR + 1, 4):
            anchor = struct.pack('<%dI' % ANCHOR, *words[k:k + ANCHOR])
            hits, at = [], self.masked.find(anchor)
            while at >= 0 and len(hits) <= 64:
                if at % 4 == 0:
                    hits.append(at // 4 - k)
                at = self.masked.find(anchor, at + 1)
            if len(hits) <= 64:
                candidates.update(h for h in hits if 0 <= h <= len(self.words) - n)
        scores = []
        for start in candidates:
            got = struct.unpack_from('<%dI' % n, self.masked, start * 4)
            scores.append((sum(x == y for x, y in zip(got, words)), start))
        scores.sort(reverse=True)
        if not scores or scores[0][0] < n - max(3, n // 8):
            return None
        if len(scores) > 1 and scores[1][0] > n // 2:
            return None
        return self.lo + 4 * (scores[0][1] + sig['before'])

    def site(self, sigs, key):
        found = {self.find(s) for s in sigs} - {None}
        need(len(found) == 1, '%s: %s' % (key, 'not found' if not found else 'ambiguous'))
        addr = found.pop()
        need(self.in_text(addr), key + ': outside .text')
        return addr

    def global_ref(self, pc):
        """Address formed by the ADRP at pc and its first lo12 user."""
        a = W(self.b, pc)
        page = adrp_target(pc, a)
        rd = a & 31
        for q in range(pc + 4, pc + 32, 4):
            use = lo12_use(W(self.b, q))
            if use and use[0] == rd:
                return page + use[1]
        raise Unsupported('no lo12 user after ADRP at %#x' % pc)


# ------------------------------------------------------------------ locate
def locate(b, spec=None):
    spec = spec or json.loads(DATA.read_text())
    img = Image(b)
    P = {}
    for key, sigs in spec['code'].items():
        P[key] = img.site(sigs, key)
    for key, sigs in spec['data'].items():
        values = {img.global_ref(img.site([s], key)) for s in sigs if img.find(s) is not None}
        need(len(values) == 1, key + ': references disagree or missing')
        P[key] = values.pop()
        need(img.in_ro(P[key]) if key == 'table48' else img.in_data(P[key]), key + ': wrong segment')
    for key, sigs in spec.get('pointers', {}).items():
        slots = {img.global_ref(a) for a in (img.find(s) for s in sigs) if a is not None}
        need(len(slots) == 1, key + ': pointer slot sites disagree or missing')
        slot = slots.pop()
        need(img.in_data(slot) or img.in_ro(slot), key + ': slot outside data')
        P[key] = struct.unpack_from('<Q', b, slot)[0]
        need(img.in_ro(P[key]), key + ': wrong segment')
        want = bytes.fromhex(spec['contents'][key])
        need(b[P[key]:P[key] + len(want)] == want, key + ': unexpected table contents')
    for key, sigs in spec['calls'].items():
        values = {b_target(a, W(b, a)) for a in (img.find(s) for s in sigs) if a is not None}
        need(len(values) == 1, key + ': call sites disagree or missing')
        P[key] = values.pop()
    for call, stock in (('call_init', 'init_stock'), ('call_reset', 'reset_stock'),
                        ('call_block', 'block_stock')):
        need(W(b, P[call]) >> 26 == 0x25, call + ': not a BL')
        P[stock] = b_target(P[call], W(b, P[call]))
    for key in ('init_stock', 'reset_stock', 'block_stock', 'rate_stock'):
        need(img.in_text(P[key]), key + ': outside .text')
    return P


# ------------------------------------------------------------------ stages
def stage_pcm(b, P):
    out = bytearray(b)
    s1 = P['pcm_data']          # adrp x8 ; add x8,x8,#lo ; movi ; ldrh w9,[x8,#4] ; ldr w8,[x8]
    need(W(b, s1 + 8) == 0x6F00E400 and W(b, s1 + 12) == ldrh(9, 8, 4) and W(b, s1 + 16) == ldr_w(8, 8, 0),
         'pcm_data shape')
    lo = add_lo12(s1 + 4, W(b, s1 + 4))
    need(W(b, s1 + 4) == add_imm(8, 8, lo), 'pcm_data add')
    f = P['pcm_fname']          # adrp x24, page ; add x24,x24,#lo
    fpage = adrp_target(f, W(b, f))
    flo = add_lo12(f + 4, W(b, f + 4))
    need(W(b, f) & 0x9F00001F == 0x90000018 and W(b, f + 4) == add_imm(24, 24, flo), 'pcm_fname shape')
    put(out, s1 + 4, adrp(s1 + 4, fpage, 24))
    put(out, s1 + 12, ldrh(9, 8, lo + 4), ldr_w(8, 8, lo))
    s2 = P['pcm_dispatch']      # cmp #12 ; b.gt T13 ; cmp #6 ; b.eq T6 ; cmp #8 ; b.ne ERR
    need(W(b, s2) == cmp_w(8, 12) and W(b, s2 + 8) == cmp_w(8, 6) and W(b, s2 + 16) == cmp_w(8, 8),
         'pcm_dispatch shape')
    t13, c = bcond_target(s2 + 4, W(b, s2 + 4)); need(c == COND['gt'], 'pcm_dispatch gt')
    t6, c = bcond_target(s2 + 12, W(b, s2 + 12)); need(c == COND['eq'], 'pcm_dispatch eq')
    _, c = bcond_target(s2 + 20, W(b, s2 + 20)); need(c == COND['ne'], 'pcm_dispatch ne')
    put(out, s2, cmp_w(8, 7), bcond(s2 + 4, t6, 'lt'), add_imm(24, 24, flo),
        bcond(s2 + 12, P['pcm_software'], 'eq'), cmp_w(8, 8), bcond(s2 + 20, t13, 'gt'))
    return bytes(out)


def stage_mask(b, P):
    out = bytearray(b)
    s = P['mask']   # cmp w0,#3 ; mov w4,wzr ; b.gt X ; cmp #1 ; b.eq AAC ; cmp #2 ; b.ne Y ; mov w4,#8 ; b Z
    need(W(b, s) == cmp_w(0, 3) and W(b, s + 4) == 0x2A1F03E4 and W(b, s + 12) == cmp_w(0, 1)
         and W(b, s + 20) == cmp_w(0, 2) and W(b, s + 28) == 0x52800104, 'mask shape')
    x, c = bcond_target(s + 8, W(b, s + 8)); need(c == COND['gt'], 'mask gt')
    aac, c = bcond_target(s + 16, W(b, s + 16)); need(c == COND['eq'], 'mask eq')
    _, c = bcond_target(s + 24, W(b, s + 24)); need(c == COND['ne'], 'mask ne')
    z = b_target(s + 32, W(b, s + 32))
    put(out, s, cmp_w(0, 7), 0x52880004, 0x1A9F0084, cmp_w(0, 1), bcond(s + 16, aac, 'eq'),
        cmp_w(0, 2), bcond(s + 24, x, 'ne'), 0x52800104, b_(s + 32, z))
    return bytes(out)


def stage_queue(b, P):
    out = bytearray(b)
    for key, old, new in (('queue_seq', '095d1853', '091d0053'),
                          ('queue_frames', '2909162a', '2929162a'),
                          ('queue_bytes', '022100390a250039', '0a21003902250039')):
        p = P[key]
        need(b[p:p + len(old) // 2].hex() == old, key + ' shape')
        out[p:p + len(new) // 2] = bytes.fromhex(new)
    return bytes(out)


def routine(template, syms):
    """Relocate the reviewed rate routine to syms (cave, state, globals, stock functions)."""
    blob = bytearray(bytes.fromhex(template['blob']))
    cave = syms['cave']
    for r in template['relocs']:
        pc = cave + r['at']
        w = W(blob, r['at'])
        target = syms[r['sym']] + r.get('addend', 0)
        if r['kind'] == 'adrp':
            put(blob, r['at'], adrp(pc, target, w & 31))
        elif r['kind'] == 'lo12':
            put(blob, r['at'], lo12_use(w)[2](target & 0xFFF))
        else:
            put(blob, r['at'], b_(pc, target, link=r['kind'] == 'bl'))
    return bytes(blob)


def stage_abr(b, P, template):
    out = bytearray(b)
    loads, text, bss_sh = elf(b)
    base, _f, off, va, _pa, filesz, memsz = text
    cave = va + filesz
    need(cave % 4 == 0 and filesz == memsz, 'text segment layout')
    rw = loads[-1]
    rbase, rflags, _roff, rva, _rpa, _rfilesz, rmemsz = rw
    need(rflags & 2, 'last segment is not RW')
    state = (rva + rmemsz + 63) & ~63
    new_rmemsz = state + 32 - rva
    bss_size, = struct.unpack_from('<Q', b, bss_sh + 32)
    syms = dict(P, cave=cave, state=state)
    blob = routine(template, syms)
    need(cave + len(blob) <= (cave + 4095) & ~4095, 'routine does not fit the last text page')
    need(b[cave:cave + len(blob)] == bytes(len(blob)), 'routine cave is not empty')
    out[cave:cave + len(blob)] = blob
    struct.pack_into('<QQ', out, base + 32, filesz + len(blob), memsz + len(blob))
    struct.pack_into('<Q', out, rbase + 40, new_rmemsz)
    struct.pack_into('<Q', out, bss_sh + 32, bss_size + (new_rmemsz - rmemsz))
    labels = template['labels']
    for key, stock, label in (('call_init', 'init_stock', 'init'), ('call_reset', 'reset_stock', 'reset'),
                              ('call_block', 'block_stock', 'tick')):
        p = P[key]
        need(b_target(p, W(b, p)) == P[stock] and W(b, p) >> 26 == 0x25, key + ' shape')
        put(out, p, b_(p, cave + labels[label], link=True))
    return bytes(out), dict(cave=hex(cave), state=hex(state))


def ported(b, spec=None):
    """True when the reviewed rate routine already ends the text segment."""
    spec = spec or json.loads(DATA.read_text())
    template = spec['routine']
    blob = bytes.fromhex(template['blob'])
    try:
        _loads, text, _bss = elf(b)
    except Unsupported:
        return False
    end = text[3] + text[5]
    start = end - len(blob)
    if start < text[3]:
        return False
    moving = {r['at'] for r in template['relocs']}
    return all(b[start + at:start + at + 4] == blob[at:at + 4]
               for at in range(0, len(blob), 4) if at not in moving)


def build(pre, spec=None):
    """Return (final JNI, report) for a pre-LHDC JNI. Raises Unsupported."""
    spec = spec or json.loads(DATA.read_text())
    sys.path.insert(0, str(HERE / 'kit'))
    import lhdc  # kit selector stage, structural
    P = locate(pre, spec)
    try:
        sel, _rep = lhdc.patch(pre)
    except (ValueError, SystemExit) as e:
        raise Unsupported('selector: ' + str(e))
    out = stage_queue(stage_mask(stage_pcm(sel, P), P), P)
    final, abr = stage_abr(out, P, spec['routine'])
    return final, dict(addresses={k: hex(v) for k, v in sorted(P.items())}, **abr)


if __name__ == '__main__':
    data, report = build(Path(sys.argv[1]).read_bytes())
    print(sha(data), json.dumps(report, indent=1))
