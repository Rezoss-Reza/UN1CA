#!/usr/bin/env python3
# Copyright (c) 2026 Rezoss
# SPDX-License-Identifier: GPL-3.0-or-later
"""Generate new-file patches from compiled smali; never edit decoded input smali."""
import datetime
from pathlib import Path
import shutil
import sys

here = Path(__file__).resolve().parent
fw, ui = map(Path, sys.argv[1:])


def header(subject):
    return ('From 0000000000000000000000000000000000000000 Mon Sep 17 00:00:00 2001\n'
            'From: UN1CA <unica@local>\nSubject: [PATCH] ' + subject + '\n\n'
            'Generated from settings/s26spoof/java.\n\n')


def additions(files, source, dex):
    # D8 also emits shared R8 annotations already present in the target.
    # Ship only our namespace so modules cannot get duplicate classes.
    assert files, 'Compiled classes missing'
    result = ''
    for f in files:
        path = dex + '/' + f.relative_to(source).as_posix()
        lines = f.read_text().splitlines(keepends=True)
        result += (f'diff --git a/{path} b/{path}\nnew file mode 100644\n--- /dev/null\n+++ b/{path}\n'
                   f'@@ -0,0 +1,{len(lines)} @@\n')
        result += ''.join('+' + line for line in lines)
    return result


def write(path, content):
    if path.exists() and path.read_text() != content:
        shutil.copy2(path, str(path) + '.bak.' + datetime.datetime.now().strftime('%Y%m%d_%H%M%S_%f'))
    path.write_text(content)
    print(path)


fw_files = sorted((fw / 'io/mesalabs/unica/spoof').glob('*.smali'))
ui_files = sorted((ui / 'io/mesalabs/unica/spoof/ui').glob('*.smali'))
# framework.jar smali_classes6 is at the 64K method-ref limit; new hooks go in classes7.
write(here.parent / 'smali/system/framework/framework.jar/0007-Add-S26U-spoof-app-list.patch',
      header('Add per-user app list for the S26 Ultra spoof') + additions(fw_files, fw, 'smali_classes7'))
write(here.parent / 'smali/system/priv-app/SecSettings/SecSettings.apk/0024-Add-S26U-spoof-app-selection.patch',
      header('Add searchable S26 Ultra spoof app selection') + additions(ui_files, ui, 'smali_classes4'))
