#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""LHDC V5 A2DP source for the dm3q Bluetooth JNI (libbluetooth_jni.so).

Applies the kit's five reviewed stages (native selector, Samsung software PCM
route, callback mask, primary queue sequence fix, adaptive rate routine).

  * Reviewed builds (profiles.json, keyed by the pre-LHDC JNI hash): the exact
    reviewed edit table. GZK4 reproduces the kit's published hashes.
  * Any other build: autoport.py locates every site by content and relocates
    the reviewed rate routine; on GZK4 and GZL3 it gives the reviewed bytes.
    Set UNICA_LHDC_AUTOPORT=0 to allow reviewed builds only.

The input is the extracted JNI after UN1CA's VaultKeeper patch. When neither
path fits, nothing is written and exit status 3 tells the caller to skip LHDC
and continue the build.

  lhdc_port.py apply JNI              patch in place (idempotent)
  lhdc_port.py check JNI              exit 0 if patched, 3 if unsupported, 1 if not patched
  lhdc_port.py verify-apex APEX [SHA] check the JNI and Bluetooth.apk inside a built APEX;
                                      SHA = JNI hash reported by apply (auto-ported builds)
  lhdc_port.py export JNI             print a profiles.json entry for an auto-ported JNI
"""
import hashlib
import io
import json
import os
from pathlib import Path
import shutil
import stat
import subprocess
import sys
import tempfile
import zipfile

HERE = Path(__file__).resolve().parent
PROFILES = json.loads((HERE / 'profiles.json').read_text())
FINALS = {p['final']: (pre, p) for pre, p in PROFILES.items()}
UNSUPPORTED = 3


class Unsupported(Exception):
    pass


def sha(b):
    return hashlib.sha256(b).hexdigest()


def require(ok, why):
    if not ok:
        raise ValueError(why)


def auto(data):
    """Content-located port for a JNI without a reviewed profile."""
    if os.environ.get('UNICA_LHDC_AUTOPORT', '1') == '0':
        raise Unsupported('no LHDC profile for Bluetooth JNI %s (autoport disabled)' % sha(data))
    import autoport
    if autoport.ported(data):
        return data, dict(firmware='unreviewed (autoport)', changed=False, output_sha256=sha(data))
    try:
        out, report = autoport.build(data)
    except autoport.Unsupported as e:
        raise Unsupported('no LHDC profile for Bluetooth JNI %s; autoport: %s' % (sha(data), e))
    return out, dict(firmware='unreviewed (autoport)', changed=True, source_sha256=sha(data),
                     output_sha256=sha(out), codec='LHDCV5', autoport=report)


def patch(data):
    digest = sha(data)
    if digest in FINALS:
        return data, dict(firmware=FINALS[digest][1]['firmware'], changed=False, output_sha256=digest)
    if digest not in PROFILES:
        return auto(data)
    profile = PROFILES[digest]
    out = bytearray(data)
    for offset, old, new in profile['edits']:
        offset = int(offset, 16)
        old, new = bytes.fromhex(old), bytes.fromhex(new)
        require(data[offset:offset + len(old)] == old, 'LHDC edit mismatch at %#x' % offset)
        out[offset:offset + len(new)] = new
    out = bytes(out)
    require(sha(out) == profile['final'], 'LHDC output hash mismatch')
    return out, dict(firmware=profile['firmware'], changed=True, source_sha256=digest,
                     output_sha256=profile['final'], codec='LHDCV5', software_pcm=True,
                     lhdc_callback_mask=0x4000, sequence_protected=True, adaptive_lhdc=True)


def apply(path):
    info = path.lstat()
    require(stat.S_ISREG(info.st_mode), 'expected a regular extracted JNI file')
    old = path.read_bytes()
    new, report = patch(old)
    if report['changed']:
        with tempfile.NamedTemporaryFile(dir=path.parent, prefix='.lhdc-', delete=False) as tmp:
            stage = Path(tmp.name)
        try:
            stage.write_bytes(new)
            stage.chmod(stat.S_IMODE(info.st_mode))
            require(path.read_bytes() == old, 'input changed during patch')
            os.replace(stage, path)
        finally:
            stage.unlink(missing_ok=True)
    require(sha(path.read_bytes()) == report['output_sha256'], 'installed JNI verification failed')
    return report


def check_apk(data):
    with zipfile.ZipFile(io.BytesIO(data)) as apk:
        dex = [apk.read(n) for n in apk.namelist() if n.startswith('classes') and n.endswith('.dex')]
    for item in (b'bluetooth.a2dp.source.lhdcv5_priority.config', b'LHDCV5',
                 b'mA2dpSourceCodecPriorityLhdcv5', b'setExtendedCodecType'):
        require(any(item in d for d in dex), 'Bluetooth.apk lacks ' + item.decode())


def verify_apex(apex, expect=None):
    tool = shutil.which('debugfs') or '/usr/sbin/debugfs'
    require(Path(tool).exists(), 'debugfs is required to verify the APEX')
    with tempfile.TemporaryDirectory(prefix='dm3q-bt-') as tmp, zipfile.ZipFile(apex) as z:
        img = Path(tmp) / 'payload.img'
        img.write_bytes(z.read('apex_payload.img'))

        def read(cmd):
            return subprocess.check_output([tool, '-R', cmd, str(img)], stderr=subprocess.PIPE, timeout=120)
        lib = read('cat /lib64/libbluetooth_jni.so')
        require(sha(lib) in FINALS or sha(lib) == expect,
                'packaged Bluetooth JNI is not an LHDC V5 build: ' + sha(lib))
        apps = [x.split('/')[5] for x in read('ls -p /app').decode().splitlines()
                if x.startswith('/') and len(x.split('/')) > 5 and x.split('/')[5].startswith('Bluetooth')]
        require(len(apps) == 1, 'expected one Bluetooth package')
        apk = read('cat /app/' + apps[0] + '/Bluetooth.apk')
        check_apk(apk)
        firmware = FINALS[sha(lib)][1]['firmware'] if sha(lib) in FINALS else 'unreviewed (autoport)'
        return dict(package='com.android.bt', firmware=firmware,
                    jni=sha(lib), service=sha(apk), codec='LHDCV5')


def export(data, firmware):
    """profiles.json entry (pre hash -> edits) for an auto-ported JNI."""
    out, report = patch(data)
    require(report['changed'], 'JNI is already patched; export needs the pre-LHDC JNI')
    edits, i = [], 0
    while i < len(data):
        if data[i] != out[i]:
            j = i
            while j < len(data) and data[j] != out[j]:
                j += 1
            edits.append([hex(i), data[i:j].hex(), out[i:j].hex()])
            i = j
        else:
            i += 1
    return {sha(data): dict(firmware=firmware, final=sha(out), edits=edits)}


def main():
    if not (3 <= len(sys.argv) <= 4) or sys.argv[1] not in ('apply', 'check', 'verify-apex', 'export'):
        sys.exit(__doc__)
    path = Path(sys.argv[2])
    try:
        if sys.argv[1] == 'apply':
            report = apply(path)
        elif sys.argv[1] == 'check':
            digest = sha(path.read_bytes())
            if digest in FINALS:
                report = dict(firmware=FINALS[digest][1]['firmware'], patched=True)
            elif digest in PROFILES:
                print(json.dumps(dict(firmware=PROFILES[digest]['firmware'], patched=False)))
                return 1
            else:
                _out, rep = auto(path.read_bytes())
                if not rep['changed']:
                    report = dict(firmware=rep['firmware'], patched=True)
                else:
                    print(json.dumps(dict(firmware=rep['firmware'], patched=False)))
                    return 1
        elif sys.argv[1] == 'export':
            report = export(path.read_bytes(), sys.argv[3] if len(sys.argv) == 4 else 'unknown')
        else:
            report = verify_apex(path, sys.argv[3] if len(sys.argv) == 4 else None)
    except Unsupported as e:
        print('LHDC V5: ' + str(e), file=sys.stderr)
        return UNSUPPORTED
    except (OSError, ValueError, zipfile.BadZipFile, subprocess.SubprocessError) as e:
        print('LHDC V5: ' + str(e), file=sys.stderr)
        return 1
    print(json.dumps(report, sort_keys=True))
    return 0


if __name__ == '__main__':
    sys.exit(main())
