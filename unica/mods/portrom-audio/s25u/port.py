#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Build the S25 Ultra (SM-S938B S938BXXSEDZL1) audio port for a merged dm3q tree.

Firmware-independent replacement for the kit's GZK4-pinned stage.py and
rebuild_audio.py. Inputs come from the merged work tree, this folder and
prebuilts/samsung/m3qxxx. Nothing in the work tree is changed here.

  * 35 unmodified DZL1 files: s25u/payload, or m3qxxx when byte-identical.
    They are checked against the kit's DZL1 hashes (repository integrity).
  * audioserver and libaudioflinger.so: DZL1 originals, with the device
    connection key aligned to the target policy manager (routing.py).
  * stage_policy.conf: the DZL1 split SoundBooster/SoundBooster EQ placement
    and voice-call selector merged into the target policy (policy.py).
  * libaudiopolicymanagerdefault.so: S25 ring/music/alarm/notification
    speaker curves on the target library (curves.py). Optional.
  * floating_feature.xml (system and vendor): the three audio features.

A target that does not match structurally raises Skip, and the caller keeps
the existing audio stack unchanged. A damaged repository raises ValueError.
"""
import hashlib
import json
from pathlib import Path
import sys

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import audio_features  # noqa: E402
import curves  # noqa: E402
import policy  # noqa: E402
import routing  # noqa: E402

KIT = json.loads((HERE / 'kit/manifest.json').read_text())
PM = 'system/system/lib64/libaudiopolicymanagerdefault.so'
SP = 'system/system/etc/stage_policy.conf'
CONF = 'system/system/etc/audio_effects_common.conf'
ALIGN = ('system/system/bin/audioserver', 'system/system/lib64/libaudioflinger.so')
# Board files the port relies on. Presence only; their content stays stock or
# is handled by other stages (speaker.py patches lib_SoundBooster_ver1100.so).
BOARD = (
    'system/system/lib64/libaudiopolicy.so',
    'system/system/lib64/libaudiopolicycomponents.so',
    'system/system/lib64/libaudiopolicyenginedefault.so',
    'system/system/lib64/libcallaudio.so',
    'system/system/lib64/libsamsungSoundbooster_plus_legacy.so',
    'system/system/lib64/lib_SoundBooster_ver1100.so',
    'vendor/lib64/hw/audio.primary.kalama.so',
    'vendor/lib64/libar-pal.so',
    'vendor/lib64/lib_SoundAlive_AlbumArt_ver105.so',
    'vendor/lib64/libsecaudioinfo.so',
    'vendor/etc/SoundBoosterParam.txt',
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


def donor_file(repo, name):
    data = read(HERE / 'payload' / name)
    if data is None:
        part, rel = name.split('/', 1)
        prebuilt = repo / 'prebuilts/samsung/m3qxxx'
        data = read(prebuilt / 'system' / rel.split('/', 1)[1] if part == 'system'
                    else prebuilt / 'vendor' / rel)
    if data is None or sha(data) != KIT['donor'][name]:
        raise ValueError('S25U donor file missing or changed: ' + name)
    return data


def build(work, repo):
    """Return {'files': {name: bytes}, 'remove': [name], 'report': {}, 'warnings': []}."""
    work, repo = Path(work), Path(repo)
    warnings, report = [], {}

    missing = [n for n in BOARD + (PM, SP, CONF) if read(work / n) is None]
    if missing:
        raise Skip('target audio files missing: ' + ', '.join(missing))

    try:
        effects = policy.registrations((work / CONF).read_text())
    except (ValueError, KeyError) as e:
        raise Skip('audio_effects_common.conf: ' + str(e))
    if effects != json.loads((HERE / 'kit/reference/effects.json').read_text()):
        raise Skip('effect library registrations differ from the S25 port')

    files = {}
    for name in KIT['donor']:
        if name not in (PM, SP, CONF):
            files[name] = donor_file(repo, name)

    stock_pm = (work / PM).read_bytes()
    try:
        files[PM], report['speaker_curves'] = curves.patch(stock_pm)
    except curves.Skip as e:
        files[PM] = stock_pm
        warnings.append('S25 speaker curves skipped, stock policy manager kept: ' + str(e))
    try:
        for name in ALIGN:
            files[name] = routing.align_connection(files[name], files[PM])
    except ValueError as e:
        raise Skip('device-connection callback: ' + str(e))

    target_policy = (work / SP).read_bytes()
    try:
        merged, changes = policy.split_policy(target_policy.decode(),
                                              (HERE / 'donor/stage_policy.conf').read_text())
    except (ValueError, KeyError, StopIteration) as e:
        raise Skip('stage_policy.conf: ' + str(e))
    files[SP] = merged.encode()
    report['stage_policy'] = changes['changed']
    if sha(target_policy) == KIT['target'][SP] and sha(files[SP]) != KIT['audio'][SP]:
        raise ValueError('Merged stage policy differs from the reviewed kit output')

    for name, features in audio_features.FEATURES.items():
        try:
            files[name] = audio_features.transform((work / name).read_bytes(), features)
        except (ValueError, OSError) as e:
            raise Skip(name + ': ' + str(e))

    # The kit's reviewed outputs, where the inputs are the known S23U stock.
    if sha(stock_pm) in curves.KNOWN:
        for name in ALIGN + (PM,):
            if sha(files[name]) != KIT['audio'][name]:
                raise ValueError(name + ' differs from the reviewed kit output')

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
