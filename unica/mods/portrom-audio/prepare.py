#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Stage the native PortROM audio integration for a merged dm3q work tree.

Three independent parts, all built in a new staging directory. The work tree
is only read here; customize.sh installs the result with UN1CA helpers.

  1. PortROM V1.0.2 sounds by Lindir Music: 194 replacements, 102 additions
     and the two power sounds, written over /system/media/audio.
  2. S25 Ultra audio port (s25u/port.py).
  3. Speaker tuning stages 1 and 2 (speaker.py).

Parts 2 and 3 skip with a warning when the firmware no longer matches their
structural checks; the ROM then keeps the existing files for that part.

Usage:
  prepare.py WORK_DIR NEW_STAGE_DIR REPO_ROOT
  prepare.py --verify WORK_DIR STAGE_DIR
"""
import hashlib
import json
from pathlib import Path
import shutil
import sys

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
sys.path.insert(0, str(HERE / 's25u'))
import port  # noqa: E402
import speaker  # noqa: E402

AUDIO = 'system/system/media/audio'
CREDITS = 'system/system/etc/unica/portrom-audio'
SOUND_COUNT = 298
# Same escapes as common_utils.sh:_HANDLE_SPECIAL_CHARS (fixed-string lookups).
ESCAPES = str.maketrans({c: '\\' + c for c in '.+[]*'})


def sha(b):
    return hashlib.sha256(b).hexdigest()


def safe(relative):
    p = Path(relative)
    if p.is_absolute() or '..' in p.parts or not p.parts:
        raise ValueError('Invalid path ' + relative)
    return p


def stage_sounds(work, stage, warnings):
    manifest = json.loads((HERE / 'assets/manifest.json').read_text())
    original = work / AUDIO
    if not original.is_dir():
        raise ValueError('Missing ' + AUDIO + ' in the work tree')
    names = set()
    for item in manifest['files']:
        relative = safe(item['path'])
        if item['path'] in names:
            raise ValueError('Duplicate asset ' + item['path'])
        names.add(item['path'])
        source = HERE / 'assets/audio' / relative
        if source.is_symlink() or sha(source.read_bytes()) != item['sha256']:
            raise ValueError('Asset integrity failure: ' + item['path'])
        target = stage / AUDIO / relative
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(source, target)
    if len(names) != SOUND_COUNT:
        raise ValueError('Expected 194 replacements, 102 additions and two power sounds')
    if not (work / 'system/system/etc/init/powersnd.rc').is_file():
        warnings.append('bootsound mod not active: PortROM PowerOn/PowerOff sounds are installed but unused')
    credits = stage / CREDITS
    credits.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(HERE / 'assets/manifest.json', credits / 'manifest.json')
    shutil.copyfile(HERE / 'PortROM-TERMS.txt', credits / 'PortROM-TERMS.txt')
    return manifest


def write_tree_metadata(stage):
    """fs_config/file_context for the two directory installs (new entries only)."""
    system = stage / 'system/system'
    entries = []
    for top in (AUDIO, CREDITS):
        root = stage / top
        for p in [root, *sorted(root.rglob('*'))]:
            entries.append(('system/' + p.relative_to(system).as_posix(), p))
    (stage / 'fs_config-system').write_text(''.join(
        f'{name} 0 0 {"755" if p.is_dir() else "644"} capabilities=0x0\n' for name, p in entries))
    (stage / 'file_context-system').write_text(''.join(
        f'/{name.translate(ESCAPES)} u:object_r:system_file:s0\n' for name, _ in entries))


def prepare(work, stage, repo):
    work, stage, repo = Path(work).resolve(strict=True), Path(stage), Path(repo).resolve(strict=True)
    if stage.exists() and any(stage.iterdir()):
        raise ValueError('Use a new, empty staging directory')
    stage.mkdir(parents=True, exist_ok=True)
    warnings, install, remove, report = [], [], [], {}

    stage_sounds(work, stage, warnings)
    write_tree_metadata(stage)

    def put(name, data, meta):
        dest = stage / safe(name)
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_bytes(data)
        install.append(meta)

    try:
        result = port.build(work, repo)
        for name, data in sorted(result['files'].items()):
            put(name, data, port.metadata(name))
        for name in result['remove']:
            part, rel = name.split('/', 1)
            remove.append((part, rel))
        warnings += result['warnings']
        report['s25u'] = result['report']
        report['s25u']['status'] = 'applied'
    except port.Skip as e:
        warnings.append('S25 Ultra audio port skipped, existing audio stack kept: ' + str(e))
        report['s25u'] = {'status': 'skipped', 'reason': str(e)}

    payload, speaker_report, speaker_warnings = speaker.generate(work)
    warnings += speaker_warnings
    for name, data in sorted(payload.items()):
        part, rel = name.split('/', 1)
        uid, gid, mode = '0', '0', '644'
        put(name, data, [part, rel, uid, gid, mode, 'u:object_r:' + speaker.label(name) + ':s0'])
    report['speaker'] = speaker_report

    credits = stage / CREDITS
    (credits / 'changes.json').write_text(json.dumps(report, indent=2, sort_keys=True) + '\n')
    write_tree_metadata(stage)  # include changes.json

    (stage / 'install.tsv').write_text(''.join('\t'.join(m) + '\n' for m in install))
    (stage / 'remove.tsv').write_text(''.join('\t'.join(r) + '\n' for r in remove))
    (stage / 'warnings.txt').write_text(''.join(w + '\n' for w in warnings))
    sums = [(sha((stage / AUDIO / p).read_bytes()), AUDIO + '/' + p)
            for p in sorted(x.relative_to(stage / AUDIO).as_posix()
                            for x in (stage / AUDIO).rglob('*') if x.is_file())]
    sums += [(sha((stage / m[0] / m[1]).read_bytes()), m[0] + '/' + m[1]) for m in install]
    (stage / 'SHA256SUMS').write_text(''.join(f'{h}  {n}\n' for h, n in sums))
    for path in stage.rglob('*'):
        if path.is_symlink():
            raise ValueError('Symlink in staging: ' + str(path))
    print(f'Staged {SOUND_COUNT} PortROM sounds, {len(install)} audio files, '
          f'{len(remove)} removals, {len(warnings)} warnings')


def verify(work, stage):
    work, stage = Path(work), Path(stage)
    bad = []
    for line in (stage / 'SHA256SUMS').read_text().splitlines():
        digest, name = line.split('  ', 1)
        path = work / name
        if not path.is_file() or path.is_symlink() or sha(path.read_bytes()) != digest:
            bad.append(name)
    for line in (stage / 'remove.tsv').read_text().splitlines():
        part, rel = line.split('\t')
        if (work / part / rel).exists():
            bad.append(part + '/' + rel + ' (not removed)')
    if bad:
        raise ValueError('Installed audio differs: ' + ', '.join(bad[:10]))
    print('PortROM audio install verified')


if __name__ == '__main__':
    try:
        if sys.argv[1:2] == ['--verify']:
            verify(*sys.argv[2:4])
        else:
            prepare(*sys.argv[1:4])
    except (OSError, ValueError, TypeError) as error:
        sys.exit('portrom-audio: ' + str(error))
