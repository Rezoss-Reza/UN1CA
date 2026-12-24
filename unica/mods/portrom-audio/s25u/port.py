#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Install the S25 Ultra (SM-S938B S938BXXSEDZL1) audio stack, kit v2, on dm3q.

The developer's 40 reviewed files live in portrom-audio/payload. Nothing in
the work tree is changed here; the caller installs what build() returns.

  * Matching target (the five tuned inputs equal the kit's GZK4 inputs, as on
    S918BXXSAGZK4 and S918BXXSAGZL3): payload/ is installed byte for byte.
  * Any other target: the 33 target-independent payload files are installed
    as they are, and the seven target-dependent files are rebuilt from the
    target by content (curves.py, tuning.py, policy.py, routing.py):
      libaudiopolicymanagerdefault.so   S25 speaker curves + accessibility steps
      audioserver, libaudioflinger.so   DZL1 originals, connection key aligned
      stage_policy.conf                 DZL1 split placement + speaker routes
      SoundBoosterParam.txt             calibration + 20 EQ rows
      lib_SoundBooster_ver1100.so       media bank map (system, 64-bit)
      libsamsungSoundbooster_plus_legacy.so   level detector row
    On the known target both paths give identical bytes (tests/run.py).
  * floating_feature.xml (system and vendor): the three audio features.

A target that does not match structurally raises Skip, and the caller keeps
the existing audio stack unchanged. A damaged repository raises ValueError.
"""
import hashlib
import json
from pathlib import Path
import sys

HERE = Path(__file__).resolve().parent
PAYLOAD = HERE.parent / 'payload'
sys.path.insert(0, str(HERE))
import audio_features  # noqa: E402
import curves  # noqa: E402
import policy  # noqa: E402
import routing  # noqa: E402
import tuning  # noqa: E402

KIT = json.loads((HERE / 'kit/manifest.json').read_text())
PM = 'system/system/lib64/libaudiopolicymanagerdefault.so'
SP = 'system/system/etc/stage_policy.conf'
CONF = 'system/system/etc/audio_effects_common.conf'
PARAM = 'vendor/etc/SoundBoosterParam.txt'
BOOSTER = 'system/system/lib64/lib_SoundBooster_ver1100.so'
WRAPPER = 'system/system/lib64/libsamsungSoundbooster_plus_legacy.so'
ALIGN = ('system/system/bin/audioserver', 'system/system/lib64/libaudioflinger.so')
DEPENDENT = (PM, SP, PARAM, BOOSTER, WRAPPER) + ALIGN
# Board files the port relies on. Presence only.
BOARD = (
    'system/system/lib64/libaudiopolicy.so',
    'system/system/lib64/libaudiopolicycomponents.so',
    'system/system/lib64/libaudiopolicyenginedefault.so',
    'system/system/lib64/libcallaudio.so',
    'vendor/lib64/hw/audio.primary.kalama.so',
    'vendor/lib64/libar-pal.so',
    'vendor/lib64/lib_SoundAlive_AlbumArt_ver105.so',
    'vendor/lib64/libsecaudioinfo.so',
)


class Skip(Exception):
    """The target tree is structurally incompatible with the port."""


def sha(b):
    return hashlib.sha256(b).hexdigest()


def read(path):
    """Read a file, joining UN1CA split chunks (name.00, name.01, ...) if needed."""
    if path.is_file() and not path.is_symlink():
        return path.read_bytes()
    chunks = sorted(path.parent.glob(path.name + '.[0-9][0-9]'))
    if chunks:
        return b''.join(c.read_bytes() for c in chunks)
    return None


def payload():
    """The developer's 40 files, checked against the kit manifest."""
    files = {}
    for name, digest in KIT['audio'].items():
        data = read(PAYLOAD / name)
        if data is None or sha(data) != digest:
            raise ValueError('S25U payload file missing or changed: ' + name)
        files[name] = data
    found = {str(p.relative_to(PAYLOAD)) for p in PAYLOAD.rglob('*') if p.is_file()}
    if found != set(KIT['audio']):
        raise ValueError('Unexpected files in payload/: ' + ', '.join(sorted(found ^ set(KIT['audio']))))
    return files


def donor(name):
    data = (HERE / 'donor' / name).read_bytes()
    if sha(data) != KIT['donor'][name]:
        raise ValueError('S25U donor original changed: ' + name)
    return data


def rebuild(work, files, report, warnings):
    """Rebuild the target-dependent files from a non-matching target."""
    stock_pm = (work / PM).read_bytes()
    try:
        files[PM], report['speaker_curves'] = curves.patch(stock_pm)
    except curves.Skip as e:
        files[PM] = stock_pm
        warnings.append('S25 speaker curves skipped, stock policy manager kept: ' + str(e))
    try:
        for name in ALIGN:
            files[name] = routing.align_connection(donor(name), files[PM])
    except ValueError as e:
        raise Skip('device-connection callback: ' + str(e))

    try:
        merged, changes = policy.split_policy((work / SP).read_text(),
                                              (HERE / 'donor/stage_policy.conf').read_text())
    except (ValueError, KeyError, StopIteration) as e:
        raise Skip('stage_policy.conf: ' + str(e))
    report['stage_policy'] = changes['changed']

    tuned = {}
    try:
        tuned[SP] = tuning.routes(merged)
        tuned[PARAM] = tuning.eq_table((work / PARAM).read_bytes())
        tuned[BOOSTER] = tuning.selector((work / BOOSTER).read_bytes(), tuning.BOOSTER_END)
        if files[PM] is stock_pm:
            tuned[WRAPPER] = (work / WRAPPER).read_bytes()
        else:
            table = curves.locate(files[PM])[0]
            music = table + curves.MUSIC * curves.ROW.size
            tuned[WRAPPER] = tuning.detector((work / WRAPPER).read_bytes(),
                                             stock_pm[table:table + curves.LENGTH],
                                             files[PM][music:music + curves.ROW.size])
        files.update(tuned)
        report['speaker_profile'] = 'rebuilt'
    except tuning.Skip as e:
        files[SP] = merged.encode()
        for name in (PARAM, BOOSTER, WRAPPER):
            files[name] = (work / name).read_bytes()
        warnings.append('S25 speaker profile skipped, target calibration kept: ' + str(e))


def build(work, repo=None, force_rebuild=False):
    """Return {'files': {name: bytes}, 'remove': [name], 'report': {}, 'warnings': []}."""
    work = Path(work)
    warnings, report = [], {}

    missing = [n for n in BOARD + DEPENDENT[:5] + (CONF,) if read(work / n) is None]
    if missing:
        raise Skip('target audio files missing: ' + ', '.join(missing))

    try:
        effects = policy.registrations((work / CONF).read_text())
    except (ValueError, KeyError) as e:
        raise Skip('audio_effects_common.conf: ' + str(e))
    if effects != json.loads((HERE / 'kit/reference/effects.json').read_text()):
        raise Skip('effect library registrations differ from the S25 port')

    files = payload()
    inputs = {n: sha((work / n).read_bytes()) for n in KIT['target']}
    installed = {n: KIT['audio'][n] for n in KIT['target']}
    if not force_rebuild and inputs in (KIT['target'], installed):
        report['mode'] = 'payload (reviewed target inputs)'
    else:
        report['mode'] = 'rebuilt for this target'
        report['changed_inputs'] = sorted(n for n in inputs if inputs[n] != KIT['target'][n])
        rebuild(work, files, report, warnings)

    for name, features in audio_features.FEATURES.items():
        try:
            files[name] = audio_features.transform((work / name).read_bytes(), features)
        except (ValueError, OSError) as e:
            raise Skip(name + ': ' + str(e))

    remove = []
    for name, digest in KIT['remove_if_exact'].items():
        path = work / name
        if not path.exists() and not path.is_symlink():
            continue
        if not path.is_symlink() and sha(path.read_bytes()) == digest:
            remove.append(name)
        else:
            warnings.append('kept unexpected old audio provider: ' + name)

    unchanged = [n for n, b in files.items() if read(work / n) == b]
    for name in unchanged:
        del files[name]
    report['installed'] = sorted(files)
    report['removed'] = remove
    return {'files': files, 'remove': remove, 'report': report, 'warnings': warnings}


def metadata(name):
    """[partition, relative path, uid, gid, mode, label] for an installed file."""
    entry = KIT['metadata'][name]
    if entry[0] + '/' + entry[1] != name or '..' in name.split('/'):
        raise ValueError('Bad metadata for ' + name)
    return entry
