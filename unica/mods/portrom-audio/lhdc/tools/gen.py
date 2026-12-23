#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Regenerate the kit's five LHDC V5 JNI stages from an address profile.

gen.py PROFILE PRE_JNI KIT_BT_DIR OUT_DIR
Writes sel/pcm/mask/queue/abr stage files and edits.json (pre -> final).
"""
import hashlib
import json
from pathlib import Path
import struct
import subprocess
import sys
import tempfile

W = lambda b, p: struct.unpack_from('<I', b, p)[0]
sha = lambda b: hashlib.sha256(b).hexdigest()
COND = {'eq': 0, 'ne': 1, 'ge': 10, 'lt': 11, 'gt': 12, 'le': 13}


def sx(v, bits):
    return v - (1 << bits) if v & (1 << (bits - 1)) else v


def adrp_target(pc, w):
    assert w & 0x9F000000 == 0x90000000, hex(w)
    return (pc & ~4095) + 4096 * sx(((w >> 5) & 0x7FFFF) << 2 | ((w >> 29) & 3), 21)


def adrp(pc, target, rd):
    imm = (target >> 12) - (pc >> 12)
    assert -(1 << 20) <= imm < (1 << 20)
    return 0x90000000 | (imm & 3) << 29 | ((imm >> 2) & 0x7FFFF) << 5 | rd


def add_imm(rd, rn, imm):
    assert 0 <= imm < 4096
    return 0x91000000 | imm << 10 | rn << 5 | rd


def add_lo12(w):
    assert w & 0xFF800000 == 0x91000000, hex(w)
    return (w >> 10) & 0xFFF


def bcond(pc, target, cond):
    off = (target - pc) // 4
    assert -(1 << 18) <= off < (1 << 18)
    return 0x54000000 | (off & 0x7FFFF) << 5 | COND[cond]


def bcond_target(pc, w):
    assert w & 0xFF000010 == 0x54000000, hex(w)
    return pc + 4 * sx((w >> 5) & 0x7FFFF, 19), w & 15


def b_(pc, target, link=False):
    off = (target - pc) // 4
    assert -(1 << 25) <= off < (1 << 25)
    return (0x94000000 if link else 0x14000000) | (off & 0x3FFFFFF)


def b_target(pc, w):
    assert w >> 26 in (0x05, 0x25), hex(w)
    return pc + 4 * sx(w & 0x3FFFFFF, 26)


def cmp_w(rn, imm):
    return 0x7100001F | imm << 10 | rn << 5


def ldrh(rt, rn, off):
    assert off % 2 == 0 and off < 8192
    return 0x79400000 | (off // 2) << 10 | rn << 5 | rt


def ldr_w(rt, rn, off):
    assert off % 4 == 0 and off < 16384
    return 0xB9400000 | (off // 4) << 10 | rn << 5 | rt


def put(buf, p, *words):
    for i, w in enumerate(words):
        struct.pack_into('<I', buf, p + 4 * i, w)


def stage_pcm(b, P):
    out = bytearray(b)
    s1 = P['pcm_data']          # adrp x8 ; add x8,x8,#lo ; movi ; ldrh w9,[x8,#4] ; ldr w8,[x8]
    assert W(b, s1 + 8) == 0x6F00E400 and W(b, s1 + 12) == ldrh(9, 8, 4) and W(b, s1 + 16) == ldr_w(8, 8, 0)
    lo = add_lo12(W(b, s1 + 4))
    assert W(b, s1 + 4) == add_imm(8, 8, lo)
    f = P['pcm_fname']          # existing: adrp x24, page ; add x24,x24,#lo
    fpage = adrp_target(f, W(b, f))
    flo = add_lo12(W(b, f + 4))
    assert W(b, f) & 0x9F00001F == 0x90000018 and W(b, f + 4) == add_imm(24, 24, flo)
    put(out, s1 + 4, adrp(s1 + 4, fpage, 24))
    put(out, s1 + 12, ldrh(9, 8, lo + 4), ldr_w(8, 8, lo))
    s2 = P['pcm_dispatch']      # cmp #12 ; b.gt T13 ; cmp #6 ; b.eq T6 ; cmp #8 ; b.ne ERR
    assert W(b, s2) == cmp_w(8, 12) and W(b, s2 + 8) == cmp_w(8, 6) and W(b, s2 + 16) == cmp_w(8, 8)
    t13, c = bcond_target(s2 + 4, W(b, s2 + 4)); assert c == COND['gt']
    t6, c = bcond_target(s2 + 12, W(b, s2 + 12)); assert c == COND['eq']
    _, c = bcond_target(s2 + 20, W(b, s2 + 20)); assert c == COND['ne']
    put(out, s2, cmp_w(8, 7), bcond(s2 + 4, t6, 'lt'), add_imm(24, 24, flo),
        bcond(s2 + 12, P['pcm_software'], 'eq'), cmp_w(8, 8), bcond(s2 + 20, t13, 'gt'))
    return bytes(out)


def stage_mask(b, P):
    out = bytearray(b)
    s = P['mask']   # cmp w0,#3 ; mov w4,wzr ; b.gt X ; cmp #1 ; b.eq AAC ; cmp #2 ; b.ne Y ; mov w4,#8 ; b Z
    assert W(b, s) == cmp_w(0, 3) and W(b, s + 4) == 0x2A1F03E4 and W(b, s + 12) == cmp_w(0, 1)
    assert W(b, s + 20) == cmp_w(0, 2) and W(b, s + 28) == 0x52800104
    x, c = bcond_target(s + 8, W(b, s + 8)); assert c == COND['gt']
    aac, c = bcond_target(s + 16, W(b, s + 16)); assert c == COND['eq']
    _, c = bcond_target(s + 24, W(b, s + 24)); assert c == COND['ne']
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
        assert b[p:p + len(old) // 2].hex() == old, key
        out[p:p + len(new) // 2] = bytes.fromhex(new)
    return bytes(out)


def elf_fields(b):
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
    return loads, bss[0]


def stage_abr(b, P, kitdir):
    sys.path.insert(0, str(kitdir))
    import lhdc_abr
    out = bytearray(b)
    loads, bss_sh = elf_fields(b)
    text = [l for l in loads if l[1] == 5][0]           # R E
    rw = loads[-1]                                      # last RW (data + bss)
    base, _f, off, va, pa, filesz, memsz = text
    cave = va + filesz
    assert cave % 4 == 0 and filesz == memsz
    rbase, _f, roff, rva, rpa, rfilesz, rmemsz = rw
    end = rva + rmemsz
    state = (end + 63) & ~63
    bss_size, = struct.unpack_from('<Q', b, bss_sh + 32)
    new_rmemsz = state + 32 - rva
    syms = dict(state=state, lhdc=P['lhdc'], delay=P['delay'], table48=P['table48'],
                init_stock=P['init_stock'], reset_stock=P['reset_stock'],
                block_stock=P['block_stock'], rate_stock=P['rate_stock'])
    ld = 'ENTRY(init)\nSECTIONS {\n . = %#x;\n .text : { *(.text*) }\n /DISCARD/ : { *(.comment*) *(.note*) }\n}\n' % cave
    ld += ''.join('%s = %#x;\n' % kv for kv in syms.items())
    with tempfile.TemporaryDirectory() as t:
        t = Path(t)
        (t / 'rate.s').write_text(lhdc_abr.ASM)
        (t / 'rate.ld').write_text(ld)
        subprocess.run(['clang-18', '--target=aarch64-linux-android', '-c', 'rate.s', '-o', 'rate.o'], cwd=t, check=True)
        subprocess.run(['ld.lld-18', '--no-relax', '-T', 'rate.ld', '-o', 'rate.elf', 'rate.o'], cwd=t, check=True)
        subprocess.run(['ld.lld-18', '--no-relax', '-T', 'rate.ld', '--oformat=binary', '-o', 'rate.bin', 'rate.o'], cwd=t, check=True)
        blob = (t / 'rate.bin').read_bytes()
        nm = subprocess.run(['/usr/lib/llvm-18/bin/llvm-nm', 'rate.elf'], cwd=t, check=True,
                            capture_output=True, text=True).stdout
    labels = {l.split()[2]: int(l.split()[0], 16) for l in nm.splitlines() if len(l.split()) == 3}
    assert labels['init'] == cave
    assert cave + len(blob) <= (cave + 4095) & ~4095 and b[cave:cave + len(blob)] == bytes(len(blob))
    out[cave:cave + len(blob)] = blob
    struct.pack_into('<QQ', out, base + 32, filesz + len(blob), memsz + len(blob))
    struct.pack_into('<Q', out, rbase + 40, new_rmemsz)
    struct.pack_into('<Q', out, bss_sh + 32, bss_size + (new_rmemsz - rmemsz))
    for key, stock, label in (('call_init', 'init_stock', 'init'), ('call_reset', 'reset_stock', 'reset'),
                              ('call_block', 'block_stock', 'tick')):
        p = P[key]
        assert b_target(p, W(b, p)) == P[stock] and W(b, p) >> 26 == 0x25, key
        put(out, p, b_(p, labels[label], link=True))
    return bytes(out), dict(cave=hex(cave), blob=len(blob), state=hex(state), labels={k: hex(v) for k, v in labels.items()})


def main():
    profile = json.loads(Path(sys.argv[1]).read_text())
    P = {k: int(v, 16) if isinstance(v, str) else v for k, v in profile['addresses'].items()}
    pre = Path(sys.argv[2]).read_bytes()
    kit = Path(sys.argv[3])
    out = Path(sys.argv[4]); out.mkdir(parents=True, exist_ok=True)
    sys.path.insert(0, str(kit))
    import lhdc
    stages = {'pre': pre}
    stages['sel'], rep = lhdc.patch(pre)
    stages['pcm'] = stage_pcm(stages['sel'], P)
    stages['mask'] = stage_mask(stages['pcm'], P)
    stages['queue'] = stage_queue(stages['mask'], P)
    stages['abr'], abr = stage_abr(stages['queue'], P, kit)
    for k, v in stages.items():
        (out / (k + '.so')).write_bytes(v)
        print(k, sha(v))
    final = stages['abr']
    edits, i = [], 0
    while i < len(pre):
        if pre[i] != final[i]:
            j = i
            while j < len(pre) and (pre[j] != final[j] or (j + 1 < len(pre) and j - i < 64 and pre[j + 1] != final[j + 1] and False)):
                j += 1
            edits.append([hex(i), pre[i:j].hex(), final[i:j].hex()])
            i = j
        else:
            i += 1
    (out / 'edits.json').write_text(json.dumps(dict(pre=sha(pre), final=sha(final),
        stages={k: sha(v) for k, v in stages.items()}, selector=rep['branch'], abr=abr, edits=edits), indent=1))
    print('edits', len(edits), abr)


if __name__ == '__main__':
    main()
