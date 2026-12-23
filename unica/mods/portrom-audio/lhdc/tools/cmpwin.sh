#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# cmpwin.sh A.so B.so OFF_A OFF_B [BEFORE AFTER]: side-by-side disassembly of two windows.
set -euo pipefail
A=$1; B=$2; OA=$((16#$3)); OB=$((16#$4)); BEF=${5:-16}; AFT=${6:-16}
D=/usr/lib/llvm-18/bin/llvm-objdump
dis() { "$D" -d --no-show-raw-insn --start-address=$(( $2 - 4*BEF )) --stop-address=$(( $2 + 4*AFT )) "$1" \
        | grep -E '^ +[0-9a-f]+:' | sed -E 's/^ +([0-9a-f]+):\s+/\1 /; s/\s+\/\/.*//; s/<[^>]*>//g'; }
paste -d'|' <(dis "$A" $OA | awk '{printf "%-60s\n",$0}') <(dis "$B" $OB) | awk -F'|' '{
  split($1,a," "); split($2,b," "); x=$1; sub(/^[0-9a-f]+ /,"",x); y=$2; sub(/^[0-9a-f]+ /,"",y);
  gsub(/ +$/,"",x); gsub(/0x[0-9a-f]+/,"#",x); yy=y; gsub(/0x[0-9a-f]+/,"#",yy);
  printf "%s %s\n", (x==yy?"  ":"!!"), $0 }'
