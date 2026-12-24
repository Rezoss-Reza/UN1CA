#!/usr/bin/env bash
# Read-only host-side timing tracer for comparing the standalone module and
# the ROM-integrated TEE simulator. It does not reboot, clear logcat, or alter
# device properties.
set -euo pipefail

usage() {
    cat <<'EOF'
Usage: trace_process_timing.sh MODE [OUTPUT_DIR] [DURATION_SECONDS] [INTERVAL_SECONDS]

MODE must be "standalone" or "rom". The tracer records:
  - first observed start and exit of keystore2, GMS, DroidGuard-named, and TEE
    simulator processes;
  - boot/TEE simulator properties when they change;
  - a full live logcat stream from all buffers.

The script may be started before a manual reboot. It keeps waiting if adb
disconnects and resumes polling when the device returns online.

Example:
  trace_process_timing.sh standalone /tmp/tee-standalone 180 0.5
  trace_process_timing.sh rom        /tmp/tee-rom        180 0.5
EOF
}

MODE=${1:-}
if [[ "$MODE" != "standalone" && "$MODE" != "rom" ]]; then
    usage >&2
    exit 2
fi

STAMP=$(date +%Y%m%d_%H%M%S)
OUT=${2:-"/tmp/tee-simulator-${MODE}-${STAMP}"}
DURATION=${3:-180}
INTERVAL=${4:-0.5}

if [[ -x /mnt/c/platform-tools/adb.exe ]]; then
    ADB=(/mnt/c/platform-tools/adb.exe)
elif command -v adb >/dev/null 2>&1; then
    ADB=(adb)
else
    echo "adb not found" >&2
    exit 1
fi

mkdir -p "$OUT"

echo "Waiting for an online device..."
"${ADB[@]}" wait-for-device

HOST_START=$(date --iso-8601=seconds)
{
    printf 'mode=%s\n' "$MODE"
    printf 'host_start=%s\n' "$HOST_START"
    printf 'adb=%q\n' "${ADB[0]}"
    printf 'duration_seconds=%s\n' "$DURATION"
    printf 'interval_seconds=%s\n' "$INTERVAL"
    printf 'serial=%s\n' "${ANDROID_SERIAL:-default}"
} > "$OUT/meta.txt"

echo "Starting reconnect-aware logcat capture in $OUT/logcat.threadtime"
logcat_supervisor() {
    while :; do
        "${ADB[@]}" wait-for-device >/dev/null 2>&1 || {
            sleep 1
            continue
        }
        "${ADB[@]}" logcat -b all -v threadtime -T 1 >> "$OUT/logcat.threadtime" 2>&1 || true
        sleep 1
    done
}
logcat_supervisor &
LOGCAT_PID=$!

cleanup() {
    kill "$LOGCAT_PID" 2>/dev/null || true
    wait "$LOGCAT_PID" 2>/dev/null || true
}
trap cleanup EXIT INT TERM

declare -A seen=()
declare -A previous=()
START_MONO=$(date +%s.%N)
DEVICE_STATE=unknown

event() {
    # GNU date supports seconds consistently across the Ubuntu/WSL versions
    # used for this project; milliseconds is not accepted by older versions.
    printf '%s %s\n' "$(date --iso-8601=seconds)" "$*" | tee -a "$OUT/events.log"
}

event "TRACE_START mode=$MODE host=$HOST_START"

while :; do
    NOW_MONO=$(date +%s.%N)
    if awk -v start="$START_MONO" -v now="$NOW_MONO" -v duration="$DURATION" \
        'BEGIN { exit !((now - start) < duration) }'; then
        :
    else
        break
    fi

    if ! SNAPSHOT=$(
        "${ADB[@]}" shell 'ps -A -o PID,NAME,ARGS 2>/dev/null || ps -A' 2>/dev/null \
            | tr -d '\r' \
            | awk '
                NR == 1 && $1 !~ /^[0-9]+$/ { next }
                $1 !~ /^[0-9]+$/ { next }
                {
                    pid = $1
                    name = $2
                    cmd = $0
                    sub(/^[[:space:]]*[0-9]+[[:space:]]+[^[:space:]]+[[:space:]]*/, "", cmd)
                    gsub(/[[:space:]]+/, " ", cmd)
                    haystack = tolower(pid " " name " " cmd)
                    if (haystack ~ /droidguard|com\.google\.android\.gms|keystore2|teesim/) {
                        if (length(cmd) > 180) cmd = substr(cmd, 1, 180) "..."
                        print pid "\t" name "\t" cmd
                    }
                }'
    ); then
        if [[ "$DEVICE_STATE" != offline ]]; then
            event "DEVICE_OFFLINE waiting_for_adb"
            DEVICE_STATE=offline
            seen=()
            previous=()
        fi
        sleep "$INTERVAL"
        continue
    fi
    if [[ "$DEVICE_STATE" != online ]]; then
        event "DEVICE_ONLINE"
        DEVICE_STATE=online
    fi

    declare -A current=()
    while IFS=$'\t' read -r pid name cmd; do
        [[ -n "${pid:-}" ]] || continue
        signature="$pid|$name|$cmd"
        current["$signature"]=1
        if [[ -z "${seen[$signature]+present}" ]]; then
            event "OBSERVED_START pid=$pid name=$name cmd=$cmd"
        fi
    done <<< "$SNAPSHOT"

    for signature in "${!seen[@]}"; do
        if [[ -z "${current[$signature]+present}" ]]; then
            event "OBSERVED_EXIT $signature"
        fi
    done
    seen=()
    for signature in "${!current[@]}"; do
        seen["$signature"]=1
    done

    PROPS=$(
        "${ADB[@]}" shell '
            printf "sys.boot_completed=%s\n" "$(getprop sys.boot_completed)"
            printf "persist.sys.unica.keybox=%s\n" "$(getprop persist.sys.unica.keybox)"
            printf "sys.unica.teesim.ready=%s\n" "$(getprop sys.unica.teesim.ready)"
            printf "sys.unica.teesim.ack=%s\n" "$(getprop sys.unica.teesim.ack)"
            printf "sys.unica.teesim.connected=%s\n" "$(getprop sys.unica.teesim.connected)"
            printf "sys.unica.teesim.loaded=%s\n" "$(getprop sys.unica.teesim.loaded)"
            printf "sys.unica.teesim.heartbeat=%s\n" "$(getprop sys.unica.teesim.heartbeat)"
            printf "device_uptime=%s\n" "$(cut -d" " -f1 /proc/uptime)"
        ' 2>/dev/null | tr -d '\r'
    )
    PROPS=${PROPS//$'\n'/;}
    CORE_PROPS=$(sed -E 's/;sys\.unica\.teesim\.ready=[^;]*//;s/;sys\.unica\.teesim\.heartbeat=[^;]*//;s/;device_uptime=[^;]*//' <<< "$PROPS")
    READY=$(sed -nE 's/.*;sys\.unica\.teesim\.ready=([^;]*).*/\1/p' <<< "$PROPS")
    HEARTBEAT=$(sed -nE 's/.*;sys\.unica\.teesim\.heartbeat=([^;]*).*/\1/p' <<< "$PROPS")
    UPTIME=$(sed -nE 's/.*;device_uptime=([^;]*).*/\1/p' <<< "$PROPS")
    if [[ "${previous[props]-}" != "$CORE_PROPS" ]]; then
        event "STATE $CORE_PROPS device_uptime=$UPTIME"
        previous[props]=$CORE_PROPS
    fi
    if [[ -n "$READY" && "${previous[ready]-}" != "$READY" ]]; then
        event "READY value=$READY device_uptime=$UPTIME"
        previous[ready]=$READY
    fi
    if [[ -n "$HEARTBEAT" && "${previous[heartbeat]-}" != "$HEARTBEAT" ]]; then
        event "HEARTBEAT value=$HEARTBEAT device_uptime=$UPTIME"
        previous[heartbeat]=$HEARTBEAT
    fi

    sleep "$INTERVAL"
done

event "TRACE_END mode=$MODE"
