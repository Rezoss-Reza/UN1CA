# Copyright (c) 2026 UN1CA contributors
# SPDX-License-Identifier: GPL-3.0-or-later
SKIPUNZIP=1

# Native PortROM audio: PortROM V1.0.2 sounds and the S25 Ultra audio stack
# (kit v2, payload/, with its default speaker profile) are written into the
# ROM images. There is no Settings switch, init bind mount or persist property.
# Runs after paradigm's audio import block (alphabetical module order).
if [[ "$TARGET_CODENAME" == "dm3q" && "$TARGET_PLATFORM_SDK_VERSION" == "37" ]]; then
    PORTROM_STAGE="$(mktemp -d /tmp/unica-portrom-stage.XXXXXX)" || return 1
    REGISTER_TMP_CLEANUP "$PORTROM_STAGE"
    python3 -B "$MODPATH/prepare.py" "$WORK_DIR" "$PORTROM_STAGE" "$SRC_DIR" \
        || { ABORT "PortROM audio preparation failed"; return 1; }

    while IFS= read -r _PORTROM_LINE; do
        [ -n "$_PORTROM_LINE" ] && LOGW "PortROM audio: $_PORTROM_LINE"
    done < "$PORTROM_STAGE/warnings.txt"

    LOG "- Installing PortROM sounds by Lindir Music"
    ADD_TO_WORK_DIR "$PORTROM_STAGE" "system" "system/media/audio" \
        0 0 755 "u:object_r:system_file:s0" > /dev/null || return 1
    # Directory installs do not register newly created parent directories.
    SET_METADATA "system" "system/etc/unica" 0 0 755 "u:object_r:system_file:s0" > /dev/null || return 1
    ADD_TO_WORK_DIR "$PORTROM_STAGE" "system" "system/etc/unica/portrom-audio" \
        0 0 755 "u:object_r:system_file:s0" > /dev/null || return 1

    while IFS=$'\t' read -r _P _F _U _G _M _L; do
        ADD_TO_WORK_DIR "$PORTROM_STAGE" "$_P" "$_F" "$_U" "$_G" "$_M" "$_L" || return 1
    done < "$PORTROM_STAGE/install.tsv"

    # Old S26U providers replaced by the S25 Ultra port (exact copies only).
    while IFS=$'\t' read -r _P _F; do
        DELETE_FROM_WORK_DIR "$_P" "$_F" || return 1
    done < "$PORTROM_STAGE/remove.tsv"

    python3 -B "$MODPATH/prepare.py" --verify "$WORK_DIR" "$PORTROM_STAGE" \
        || { ABORT "PortROM audio verification failed"; return 1; }

    # Dirty flashes from the old switchable build: the selections are inert
    # now, nothing reads them.
    unset _PORTROM_LINE _P _F _U _G _M _L PORTROM_STAGE
fi
