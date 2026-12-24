#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Generate lhdc/autoport.json from two reviewed pre-LHDC JNIs.

mksig.py GZK4_PRE.so GZL3_PRE.so OUT.json

Signatures are kept only when they locate the right address in BOTH builds
(the other build acts as a stand-in for a future firmware). The rate routine
template is the reviewed GZL3 routine with its address operands listed; it
must reproduce the reviewed routine of both builds byte for byte.
"""
import json
from pathlib import Path
import struct
import sys

HERE = Path(__file__).resolve().parents[1]
sys.path[:0] = [str(HERE), str(HERE / 'kit')]
import autoport as A  # noqa: E402
import lhdc_port  # noqa: E402

CODE = ('pcm_data', 'pcm_fname', 'pcm_dispatch', 'pcm_software', 'mask', 'queue_seq',
        'queue_frames', 'queue_bytes', 'call_init', 'call_reset', 'call_block')
DATA = ('lhdc', 'delay')
POINTERS = ('table48',)
CALLS = ('rate_stock',)
STOCK = ('init_stock', 'reset_stock', 'block_stock', 'rate_stock')
GZK4_SIZE = 15857224
WINDOWS = ((16, 16), (24, 8), (8, 24), (12, 12), (32, 32), (32, 0), (0, 32))


def addresses(name):
    p = json.loads((HERE / 'tools' / ('profile-%s.json' % name)).read_text())['addresses']
    return {k: int(v, 16) for k, v in p.items()}


def sig(img, addr, before, after):
    start = addr - 4 * before
    src = 'gzk4' if len(img.b) == GZK4_SIZE else 'gzl3'
    if start < img.lo or addr + 4 * after > img.hi:
        return None
    i = (start - img.lo) // 4
    return dict(src=src, before=before, after=after,
                words=list(struct.unpack_from('<%dI' % (before + after), img.masked, i * 4)))


def per_src(sigs, n=3):
    out = []
    for src in ('gzl3', 'gzk4'):
        out += [s for s in sigs if s['src'] == src][:n]
    return out


def adrp_refs(img, target):
    out = []
    for i, w in enumerate(img.words):
        if w & 0x9F000000 != 0x90000000:
            continue
        pc = img.lo + 4 * i
        try:
            if img.global_ref(pc) == target:
                out.append(pc)
        except A.Unsupported:
            pass
    return out


def adrp_refs_any(img):
    out = []
    for i, w in enumerate(img.words):
        if w & 0x9F000000 == 0x90000000:
            pc = img.lo + 4 * i
            try:
                slot = img.global_ref(pc)
            except A.Unsupported:
                continue
            if img.in_data(slot) and slot + 8 <= len(img.b):
                out.append(pc)
    return out


def bl_refs(img, target):
    out = []
    for i, w in enumerate(img.words):
        if w >> 26 == 0x25:
            pc = img.lo + 4 * i
            if A.b_target(pc, w) == target:
                out.append(pc)
    return out


def main():
    pre = {n: Path(p).read_bytes() for n, p in zip(('gzk4', 'gzl3'), sys.argv[1:3])}
    img = {n: A.Image(b) for n, b in pre.items()}
    adr = {n: addresses(n) for n in pre}
    other = {'gzk4': 'gzl3', 'gzl3': 'gzk4'}
    spec = dict(code={}, data={}, calls={})

    for key in CODE:
        keep = []
        for n in pre:
            for before, after in WINDOWS:
                s = sig(img[n], adr[n][key], before, after)
                if s and img[n].find(s) == adr[n][key] and img[other[n]].find(s) == adr[other[n]][key]:
                    keep.append(s)
        assert keep, key
        spec['code'][key] = per_src(keep)

    def site_sigs(key, refs_of, decode):
        keep = []
        for n in pre:
            for pc in refs_of(img[n], adr[n][key]):
                for before, after in ((16, 16), (8, 8), (24, 24)):
                    s = sig(img[n], pc, before, after)
                    if not s or img[n].find(s) != pc:
                        continue
                    q = img[other[n]].find(s)
                    if q is not None and decode(other[n], q) == adr[other[n]][key]:
                        keep.append(s)
                        break
        assert keep, key
        return per_src(keep)

    for key in DATA:
        spec['data'][key] = site_sigs(key, adrp_refs, lambda n, q: img[n].global_ref(q))
    def slot_refs(image, target):
        b = image.b
        return [pc for pc in adrp_refs_any(image)
                if struct.unpack_from('<Q', b, image.global_ref(pc))[0] == target]

    def slot_value(n, q):
        return struct.unpack_from('<Q', pre[n], img[n].global_ref(q))[0]

    spec['pointers'], spec['contents'] = {}, {}
    for key in POINTERS:
        spec['pointers'][key] = site_sigs(key, slot_refs, slot_value)
        spec['contents'][key] = pre['gzl3'][adr['gzl3'][key]:adr['gzl3'][key] + 60].hex()
        assert pre['gzk4'][adr['gzk4'][key]:adr['gzk4'][key] + 60].hex() == spec['contents'][key]
    for key in CALLS:
        spec['calls'][key] = site_sigs(key, bl_refs, lambda n, q: A.b_target(q, A.W(pre[n], q)))

    # Rate routine template from the reviewed GZL3 build.
    final = {n: lhdc_port.patch(pre[n])[0] for n in pre}
    cave = {n: A.elf(pre[n])[1][3] + A.elf(pre[n])[1][5] for n in pre}   # va + filesz
    size = 860
    syms = {}
    for n in pre:
        state = A.elf(pre[n])[0][-1]
        _b, _f, _o, rva, _p, _fs, rms = state
        syms[n] = dict({k: adr[n][k] for k in DATA + POINTERS + STOCK}, cave=cave[n],
                       state=(rva + rms + 63) & ~63)
    blob = final['gzl3'][cave['gzl3']:cave['gzl3'] + size]
    relocs = []
    pages = {k: v for k, v in syms['gzl3'].items() if k in DATA + POINTERS + ('state',)}
    funcs = {v: k for k, v in syms['gzl3'].items() if k in STOCK}
    for at in range(0, size, 4):
        pc = cave['gzl3'] + at
        w = A.W(blob, at)
        if w & 0x9F000000 == 0x90000000:
            page = A.adrp_target(pc, w)
            names = [k for k, v in pages.items() if v & ~4095 == page]
            assert len(names) == 1, (hex(pc), names)
            relocs.append(dict(at=at, kind='adrp', sym=names[0]))
            for q in range(at + 4, at + 32, 4):
                use = A.lo12_use(A.W(blob, q))
                if use and use[0] == w & 31:
                    addend = use[1] - (pages[names[0]] & 0xFFF)
                    assert addend == 0, (hex(pc), addend)
                    relocs.append(dict(at=q, kind='lo12', sym=names[0]))
                    break
        elif w >> 26 in (0x05, 0x25):
            t = A.b_target(pc, w)
            if not cave['gzl3'] <= t < cave['gzl3'] + size:
                relocs.append(dict(at=at, kind='bl' if w >> 26 == 0x25 else 'b', sym=funcs[t]))
    labels = {'init': 0, 'reset': 0x84, 'tick': 0x98}
    template = dict(blob=blob.hex(), relocs=relocs, labels=labels)
    for n in pre:
        got = A.routine(template, syms[n])
        assert got == final[n][cave[n]:cave[n] + size], 'routine template does not reproduce ' + n
    spec['routine'] = template
    Path(sys.argv[3]).write_text(json.dumps(spec, separators=(',', ':')) + '\n')
    print('code', {k: len(v) for k, v in spec['code'].items()})
    print('data', {k: len(v) for k, v in spec['data'].items()}, 'calls', {k: len(v) for k, v in spec['calls'].items()})
    print('relocs', len(relocs))


if __name__ == '__main__':
    main()
