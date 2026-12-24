#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Default dm3q speaker profile of the S25 Ultra kit v2, located by content.

Same edits as kit/tools/speaker_eq.py, without its fixed GZK4 offsets:

  * SoundBoosterParam.txt: the original calibration plus 20 appended EQ rows
    (E<side><mode><bank>). The normal speaker path adds 1 dB peaks at 176 and
    220 Hz to the 95/120 Hz filters; the fast path keeps the 95/120 Hz pair.
  * lib_SoundBooster_ver1100.so (system, 64-bit) and lib_SAG_EQ_ver2060.so:
    the 16-step media bank map keeps the low bank through step 11.
  * libsamsungSoundbooster_plus_legacy.so: the private level detector keeps a
    copy of the speaker table; its music row follows the policy manager.
  * stage_policy.conf: A2DP, BLE headset and USB music drop the extra
    software effects; system, ring and notification use the integrated
    speaker stages.

Vendor HAL and 32-bit libraries stay untouched. Structural mismatches raise
Skip; the caller keeps the target files.
"""
import struct

import policy

BANK_MAP = (0, 0, 0, 0, 0, 0, 1, 1, 1, 2, 2, 3, 3, 3, 4, 4)
ENGINE_END = [3, 3, 4, 4]       # lib_SAG_EQ_ver2060.so (donor)
BOOSTER_END = [2, 3, 4, 4]      # lib_SoundBooster_ver1100.so (target)


class Skip(Exception):
    """The target file does not match the expected structure."""


def need(ok, why):
    if not ok:
        raise Skip(why)


def eq_rows():
    rows = []
    for side in 'AB':
        for mode in 'FM':
            for bank in 'ABCDE':
                values = [0] * 24
                if bank != 'E':
                    values = [1, 1, 120, 100, 2, 1, 650, 620, 0, 1, 2100, 1300, 0,
                              1, 5000, 1800, 0, 1, 8000, 2000, 0, -1, -1, -1]
                    if bank in 'ABC':
                        values[4:9] = [3, 1, 95, 108, 1]
                        if mode == 'M':
                            values[9:17] = [1, 176, 78, 1, 1, 220, 92, 1]
                rows.append('E' + side + mode + bank + ',' + ','.join(map(str, values)) + '\n')
    return ''.join(rows).encode('ascii')


def eq_table(original):
    """Append the EQ rows to the original calibration (idempotent)."""
    rows = eq_rows()
    if original.endswith(rows):
        head = original[:-len(rows)]
        need(not any(l.startswith(b'E') for l in head.splitlines()), 'mixed EQ rows')
        return original
    need(original.endswith(b'\n') and not any(l.startswith(b'E') for l in original.splitlines()),
         'SoundBoosterParam.txt already carries other E rows')
    return original + rows


def selector(data, end):
    """Rewrite the media bank map: low bank through step 11, then `end`."""
    old = struct.pack('<16i', *BANK_MAP)
    new = struct.pack('<16i', *([0] * 12 + end))
    if data.count(old) == 0 and data.count(new) == 1:
        return data
    need(data.count(old) == 1, 'media bank map not found exactly once')
    at = data.index(old)
    need(at % 4 == 0, 'unaligned media bank map')
    return data[:at] + new + data[at + 64:]


def detector(wrapper, stock_table, tuned_row, row=3):
    """Copy the tuned speaker music row into the detector's private table.

    The wrapper embeds a copy of the target's 12x17 speaker table; only the
    music row (3) follows the policy manager in use.
    """
    need(len(stock_table) == 816 and len(tuned_row) == 68, 'bad speaker table')
    done = stock_table[:row * 68] + tuned_row + stock_table[(row + 1) * 68:]
    if wrapper.count(stock_table) == 0 and wrapper.count(done) == 1:
        return wrapper
    need(wrapper.count(stock_table) == 1, 'level detector table not found exactly once')
    at = wrapper.index(stock_table) + row * 68
    return wrapper[:at] + tuned_row + wrapper[at + 68:]


def routes(text):
    """kit/tools/speaker_eq.py routes(), on the merged stage policy text."""
    try:
        tree = policy.parse(text)
        lines = text.splitlines(True)
        edits = []
        for path, device in [('a2dp', 'ALL_A2DP'), ('suboutput', 'BLE_HEADSET'), ('usb', 'ALL_USB')]:
            out = tree.child(path).child('output')
            policy.require(out.fields['opendevice'][0] == 'AUDIO_DEVICE_OUT_' + device, path)
            node = out.child('main').child('dynamic')
            policy.require([x.name for x in node.children] == ['sub1'], path)
            sub = node.child('sub1')
            policy.require(sub.fields['streamtype'][0] == 'AUDIO_STREAM_MUSIC', path)
            edits.append((sub.start + 1, sub.end, '                    streamtype AUDIO_STREAM_MUSIC\n'
                                                  '                    prefx STAGE_EFFECT_NONE\n'
                                                  '                    postfx STAGE_EFFECT_NONE\n'))
        for path in ('primary', 'media', 'low', 'low_media', 'fast_media', 'fastmixer'):
            out = tree.child(path).child('output')
            policy.require(out.fields['opendevice'][0] == 'AUDIO_DEVICE_OUT_SPEAKER', path)
            node = out.child('main').child('normal')
            policy.require(node.fields['postfx'][0] == policy.BOOST + '|' + policy.EQ, path)
            block = ''
            for kind in ('SYSTEM', 'RING', 'NOTIFICATION'):
                block += ('                speaker_' + kind.lower() + ' {\n'
                          '                    streamtype AUDIO_STREAM_' + kind + '\n'
                          '                    prefx STAGE_EFFECT_NONE\n'
                          '                    postfx STAGE_EFFECT_NONE\n'
                          '                    integ-pre ' + policy.BOOST + ':lazy\n'
                          '                    integ-post ' + policy.EQ + ':lazy\n'
                          '                }\n')
            edits.append((node.end, node.end, block))
        for start, end, value in sorted(edits, reverse=True):
            lines[start:end] = [value]
        result = ''.join(lines)
        policy.parse(result)
    except (ValueError, KeyError, IndexError, StopIteration) as e:
        raise Skip('stage_policy.conf speaker routes: ' + str(e))
    return result.encode()
