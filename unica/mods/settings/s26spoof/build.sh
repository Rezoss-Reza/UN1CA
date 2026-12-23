#!/usr/bin/env bash
# Copyright (c) 2026 Rezoss
# SPDX-License-Identifier: GPL-3.0-or-later
# Rebuild the S26 Ultra spoof app list (framework) and its Settings screen
# into smali patches. Run after editing java/.
set -euo pipefail
HERE=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
ANDROID_JAR="${ANDROID_JAR:-$SDK/platforms/android-37.0/android.jar}"
D8="${D8:-$SDK/build-tools/37.0.0/d8}"
WORK=$(mktemp -d /tmp/unica-s26spoof-build.XXXXXX)
mkdir -p "$WORK"/{stubs,framework,ui,m3e,tests,dex-framework,dex-ui}
JAVAC=(javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options)
mapfile -t STUBS < <(find "$HERE/stubs" -name '*.java' -type f | sort)
mapfile -t FRAMEWORK < <(find "$HERE/java/io/mesalabs/unica/spoof" -maxdepth 1 -name '*.java' -type f | sort)
mapfile -t UI < <(find "$HERE/java/io/mesalabs/unica/spoof/ui" -name '*.java' -type f | sort)
mapfile -t KIT < <(find "$HERE/../m3e/java" -name '*.java' -type f | sort)
mapfile -t FAKES < <(find "$HERE/tests/fakes" -name '*.java' -type f | sort)
"${JAVAC[@]}" -cp "$ANDROID_JAR" -d "$WORK/stubs" "${STUBS[@]}"
"${JAVAC[@]}" -cp "$WORK/stubs:$ANDROID_JAR" -d "$WORK/framework" "${FRAMEWORK[@]}"
"${JAVAC[@]}" -cp "$ANDROID_JAR" -d "$WORK/m3e" "${KIT[@]}"
"${JAVAC[@]}" -cp "$WORK/framework:$WORK/m3e:$ANDROID_JAR" -d "$WORK/ui" "${UI[@]}"
# Host test against fakes (no android.jar on the runtime classpath).
"${JAVAC[@]}" -d "$WORK/tests" "${FAKES[@]}" "${FRAMEWORK[@]}" "$HERE/tests/S26SpoofAppsTest.java"
java -cp "$WORK/tests" io.mesalabs.unica.spoof.S26SpoofAppsTest
for name in framework ui stubs m3e; do jar cf "$WORK/$name.jar" -C "$WORK/$name" .; done
"$D8" --min-api 35 --lib "$ANDROID_JAR" --classpath "$WORK/stubs.jar" --output "$WORK/dex-framework" "$WORK/framework.jar"
"$D8" --min-api 35 --lib "$ANDROID_JAR" --classpath "$WORK/framework.jar" --classpath "$WORK/m3e.jar" --output "$WORK/dex-ui" "$WORK/ui.jar"
for name in framework ui; do
    baksmali disassemble --api 35 "$WORK/dex-$name/classes.dex" -o "$WORK/smali-$name"
    smali assemble --api 35 "$WORK/smali-$name" -o "$WORK/verified-$name.dex"
done
python3 "$HERE/generate-patches.py" "$WORK/smali-framework" "$WORK/smali-ui"
echo "Compiler output retained at $WORK"
