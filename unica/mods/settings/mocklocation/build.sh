#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Builds the UN1CA Mock Location toggle + mock app picker controllers and
# installs their smali into ../SecSettings.apk/smali_classes4 (a changed file
# is backed up first as <name>.bak.<timestamp>, which the overlay copy skips).
set -euo pipefail
HERE=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
ANDROID_JAR="${ANDROID_JAR:-$SDK/platforms/android-37.0/android.jar}"
D8="${D8:-$SDK/build-tools/37.0.0/d8}"
DEST="$HERE/../SecSettings.apk/smali_classes4/io/mesalabs/unica/settings/extra"
WORK=$(mktemp -d /tmp/unica-mocklocation-build.XXXXXX)
mkdir -p "$WORK/stubs" "$WORK/classes" "$WORK/dex"
mapfile -t STUBS < <(find "$HERE/stubs" -name '*.java' -type f | sort)
mapfile -t SOURCES < <(find "$HERE/java" -name '*.java' -type f | sort)
JAVAC=(javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options)
"${JAVAC[@]}" -cp "$ANDROID_JAR" -d "$WORK/stubs" "${STUBS[@]}"
"${JAVAC[@]}" -cp "$WORK/stubs:$ANDROID_JAR" -d "$WORK/classes" "${SOURCES[@]}"
jar cf "$WORK/classes.jar" -C "$WORK/classes" .
jar cf "$WORK/stubs.jar" -C "$WORK/stubs" .
"$D8" --min-api 35 --lib "$ANDROID_JAR" --classpath "$WORK/stubs.jar" \
    --output "$WORK/dex" "$WORK/classes.jar"
baksmali disassemble --api 35 "$WORK/dex/classes.dex" -o "$WORK/smali"
smali assemble --api 35 "$WORK/smali" -o "$WORK/verified.dex"

TS=$(date +%Y%m%d_%H%M%S)
mkdir -p "$DEST"
while IFS= read -r f; do
    name=$(basename "$f")
    if [ -f "$DEST/$name" ]; then
        cmp -s "$f" "$DEST/$name" && continue
        cp "$DEST/$name" "$DEST/$name.bak.$TS"
    fi
    cp "$f" "$DEST/$name"
    echo "Installed $name"
done < <(find "$WORK/smali/io/mesalabs/unica/settings/extra" -name '*.smali' -type f | sort)
echo "Compiler output retained at $WORK"
