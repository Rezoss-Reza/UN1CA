# SPDX-License-Identifier: GPL-3.0-or-later
"""Native speaker tuning stages 1 and 2 from Speaker-profile-mod.txt.

Stage 1 (profile A): every speaker volume bank B..E reuses bank A, and the
THC/FMG threshold rows hold their first value across all five banks.
Stage 2 (legacy compressor): legacy mode2 pre/MB/OB compression is disabled
in lib_SoundBooster_ver1100.so (32 and 64 bit) and in the AL/BL tuning rows.
The adaptive mode1 path and fixed EQ stay unchanged.

The old stage 3 (adaptive26 stream routing in libcorefx.so/stage_policy.conf)
is retired: the S25 Ultra port ships its own libcorefx.so and stage policy.

Both stages work by structure, not by firmware hash. When the input is the
known S23U stock file the output must still equal the reviewed hash. Each stage
raises Skip on an unexpected layout so the caller can keep the stock files.
All checks stay active under python -O.
"""
import hashlib
import struct

PARAM = 'vendor/etc/SoundBoosterParam.txt'
LIBS = [f'{partition}/{abi}/lib_SoundBooster_ver1100.so'
        for partition in ('system/system', 'vendor') for abi in ('lib', 'lib64')]

# Reviewed S23U stock (GZK4 = GZL3) inputs and outputs.
PARAM_STOCK = '6edeb2dfdb96baa553093f236ecb79909d674e855d9c1ebdaa6878fa48eb6e6f'
PARAM_PROFILE = '3b9e2c8a5ddf888aadcf606d9a583d021b9a1efd639b27950d008229e2f79523'
PARAM_FINAL = '2b7784a6917d878566bda49dfce59272e560ec7a4917c80398b6be49db46ef3b'
LIB_KNOWN = {
    'lib64': ('0f0b8d7e155717a614c3be7c87c1f0174a3abbf40764f38f8dedee3ebb5dd16b',
              'bc1de927a68a79678d2496bdf951ea75e6fc6d037b2705f256758854e0dc490f'),
    'lib': ('0f91016fe6739cde00fd9bd436adb2c4bacc9bdca30ea7d58d55de3bbce3a72e',
            '8229a9bb6b9a09deaabd257bcaca06918c02a1ba4b27d36168d1e24005abe974'),
}
# The legacy mode2 compressor enable test, with 8 bytes of surrounding code
# that is unique in the stock library. Only the middle 4 bytes change.
#   lib64: ldr w1,[x19,#0x820]  -> mov w1,wzr
#   lib:   ldr r1,[r5,#0x81c]   -> mov r1,#0
LIB_SITE = {
    'lib64': ('a00000b4080040f9', '612248b9', 'e1031f2a', '080940f900013fd6'),
    'lib': ('0300000a003090e5', '1c1895e5', '0010a0e3', '083093e533ff2fe1'),
}


class Skip(Exception):
    """The input does not have the expected structure."""


def need(ok, why):
    if not ok:
        raise Skip(why)


def sha(b):
    return hashlib.sha256(b).hexdigest()


def profile(data):
    """Stage 1. Returns (data, changes)."""
    lines = data.decode().splitlines(keepends=True)
    rows = {l.strip().split(',')[0]: l.strip().split(',') for l in lines if ',' in l}
    result, changes = [], []
    for line in lines:
        a = line.strip().split(',')
        b = a[:]
        key = a[0]
        if len(key) == 3 and key[0] in 'ABCD' and key[1] in 'HABCDMPVK' and key[2] in 'BCDE':
            ref = rows.get(key[:2] + 'A')
            need(ref is not None and len(a) == len(ref), 'bank A row missing for ' + key)
            start = 2 if key[1] in 'MPVK' else 1
            b[start:] = ref[start:]
        if key in ('THC', 'FMG'):
            need(len(a) == 11, 'unexpected %s row' % key)
            b[1:6] = [a[1]] * 5
            b[6:11] = [a[6]] * 5
        changes += [{'row': key, 'field': i, 'before': a[i], 'after': b[i]}
                    for i in range(1, len(a)) if a[i] != b[i]]
        result.append(','.join(b) + ('\n' if line.endswith('\n') else '') if a != b else line)
    need(any(k[:2] == 'AH' for k in rows) and 'THC' in rows and 'FMG' in rows,
         'SoundBoosterParam.txt layout changed')
    out = ''.join(result).encode()
    if sha(data) == PARAM_STOCK and sha(out) != PARAM_PROFILE:
        raise ValueError('Stage 1 differs from the reviewed profile')
    return out, changes


def legacy_param(data):
    """Stage 2 tuning part: AL/BL fields 1 and 52 from 1 to 0."""
    lines = data.decode().splitlines(keepends=True)
    fields = []
    for i, line in enumerate(lines):
        v = line.rstrip('\r\n').split(',')
        if v[0] in ('AL', 'BL'):
            need(len(v) > 52, 'short %s row' % v[0])
            for j in (1, 52):
                need(v[j] in ('0', '1'), 'unexpected %s field %d' % (v[0], j))
                if v[j] == '1':
                    fields.append({'record': v[0], 'csv_index': j, 'before': 1, 'after': 0})
                    v[j] = '0'
            lines[i] = ','.join(v) + line[len(line.rstrip('\r\n')):]
    need(sum(1 for l in lines if l.split(',')[0] in ('AL', 'BL')) == 2, 'AL/BL rows missing')
    out = ''.join(lines).encode()
    if sha(data) == PARAM_PROFILE and sha(out) != PARAM_FINAL:
        raise ValueError('Stage 2 tuning differs from the reviewed result')
    return out, fields


def legacy_lib(data, abi):
    """Stage 2 library part. Returns (data, change)."""
    need(data[:4] == b'\x7fELF' and data[5] == 1 and data[4] == (2 if abi == 'lib64' else 1),
         'unexpected ELF class for ' + abi)
    before, old, new, after = (bytes.fromhex(x) for x in LIB_SITE[abi])
    patched = before + new + after
    if data.count(patched) == 1 and data.count(before + old + after) == 0:
        return data, {'status': 'already applied'}
    window = before + old + after
    need(data.count(window) == 1, 'compressor test not found exactly once in ' + abi)
    off = data.index(window) + len(before)
    need(off % 4 == 0, 'misaligned compressor test in ' + abi)
    need(data.count(b'/vendor/etc/SoundBoosterParam.txt\x00') == 1, 'tuning path missing in ' + abi)
    need(b'/data/local/tmp/' not in data, 'diagnostic tuning redirect present in ' + abi)
    out = data[:off] + new + data[off + 4:]
    stock, final = LIB_KNOWN[abi]
    if sha(data) == stock and sha(out) != final:
        raise ValueError('Stage 2 library differs from the reviewed result: ' + abi)
    return out, {'offset': hex(off), 'before': old.hex(), 'after': new.hex()}


def generate(work):
    """Return (payload {relative path: bytes}, report, warnings)."""
    payload, report, warnings = {}, {}, []
    param_path = work / PARAM
    if not param_path.is_file():
        return payload, report, ['speaker: ' + PARAM + ' missing, stages skipped']
    param = param_path.read_bytes()
    try:
        param, report['profile'] = profile(param)
        payload[PARAM] = param
    except Skip as e:
        warnings.append('speaker stage 1 skipped: ' + str(e))
    try:
        libs = {}
        for rel in LIBS:
            abi = rel.split('/')[-2]
            src = work / rel
            need(src.is_file() and not src.is_symlink(), rel + ' missing')
            libs[rel] = legacy_lib(src.read_bytes(), abi)
        tuned, fields = legacy_param(param)
        for rel, (data, change) in libs.items():
            payload[rel] = data
            report.setdefault('legacy', {})[rel] = change
        payload[PARAM] = tuned
        report.setdefault('legacy', {})['fields'] = fields
    except Skip as e:
        warnings.append('speaker stage 2 skipped: ' + str(e))
    original = param_path.read_bytes()
    if payload.get(PARAM) == original:
        del payload[PARAM]
    for rel in LIBS:
        if rel in payload and payload[rel] == (work / rel).read_bytes():
            del payload[rel]
    return payload, report, warnings


def label(relative):
    if relative.endswith('.so'):
        return 'vendor_file' if relative.startswith('vendor/') else 'system_lib_file'
    return 'vendor_configs_file'
