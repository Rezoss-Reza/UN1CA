#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Build the Gemini app video bridge test APK (no third-party dependencies).
#   bash unica/mods/rezoss/geminivideo/build.sh NEW_OUTPUT_DIRECTORY
set -euo pipefail
HERE=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
REPO=$(git -C "$HERE" rev-parse --show-toplevel)
OUTPUT_DIR=${1:?Usage: build.sh NEW_OUTPUT_DIRECTORY}
[[ ! -e "$OUTPUT_DIR" ]] || { echo "Refusing existing output directory: $OUTPUT_DIR" >&2; exit 1; }
SDK=${ANDROID_HOME:-$HOME/Android/Sdk}; TOOLS=$SDK/build-tools/37.0.0
JAR=$SDK/platforms/android-37.0/android.jar
WORK=$(mktemp -d /tmp/unica-geminivideo.XXXXXX)
[[ "${UNICA_KEEP_TMP:-false}" == true ]] || trap 'rm -rf -- "$WORK"' EXIT
APP=$HERE/app
mkdir -p "$WORK/classes" "$WORK/dex" "$OUTPUT_DIR"

"$TOOLS/aapt2" compile --dir "$APP/res" -o "$WORK/res.zip"
"$TOOLS/aapt2" link --manifest "$APP/AndroidManifest.xml" -I "$JAR" \
    --min-sdk-version 34 --target-sdk-version 34 -o "$WORK/base.apk" "$WORK/res.zip"

mapfile -t SOURCES < <(find "$APP/java" -name '*.java' -type f | sort)
javac --release 17 -Xlint:all,-options,-serial -Werror -classpath "$JAR" -d "$WORK/classes" "${SOURCES[@]}"
mapfile -t CLASSES < <(find "$WORK/classes" -name '*.class' -type f | sort)
"$TOOLS/d8" --min-api 34 --lib "$JAR" --output "$WORK/dex" "${CLASSES[@]}"

python3 - "$WORK/base.apk" "$WORK/dex/classes.dex" <<'PY'
import sys, zipfile
apk, dex = sys.argv[1:]
with zipfile.ZipFile(apk, 'a', zipfile.ZIP_DEFLATED) as z:
    z.write(dex, 'classes.dex')
PY
"$TOOLS/zipalign" -P 16 -f 4 "$WORK/base.apk" "$WORK/aligned.apk"
CERT=aosp
if ${ROM_IS_OFFICIAL:-false}; then CERT=unica; fi
OUTPUT=$OUTPUT_DIR/GeminiVideoBridge.apk
"$TOOLS/apksigner" sign --key "$REPO/security/${CERT}_platform.pk8" \
    --cert "$REPO/security/${CERT}_platform.x509.pem" --out "$OUTPUT" "$WORK/aligned.apk"
"$TOOLS/apksigner" verify "$OUTPUT"
"$TOOLS/zipalign" -c -P 16 4 "$OUTPUT"
sha256sum "$OUTPUT"
