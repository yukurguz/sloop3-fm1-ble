#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-only
# Called in place of the LZ4 block from fw/build.sh for the LIVE experiment.
set -eu
TC=$1
O=$2
L=fw/livepack
"$TC/llvm-nm" "$O/ram.elf" > "$O/pack-nm.txt"
sym() { awk -v name="$1" '$3 == name {print "0x" $1}' "$O/pack-nm.txt"; }
BSS=$(sym __bss_start)
END=$(sym __bss_end)
IMAGE=$(sym __image_end)
LEN=$(wc -c < "$O/ram.bin")
[ "$(sym _start)" = 0x01c30000 ] && [ "$LEN" -ge 4 ] && \
    [ $((0x01c30000 + LEN)) -eq $((IMAGE)) ] && [ $((IMAGE)) -le $((BSS)) ] && \
    [ $((BSS % 4)) -eq 0 ] && [ $((END % 4)) -eq 0 ] && \
    [ $((END)) -le $((0x01c7fd80)) ] && [ $((END)) -gt $((BSS)) ] || {
    echo "LIVE unpack: RAM, entry or scratch range mismatch" >&2
    exit 1
}
python3 "$L/pack.py" "$O/ram.bin" "$O/ram.pk"
"$TC/clang" -mcpu=ac791n -Oz -ffreestanding -fno-builtin -Wall -Wextra -Werror \
    -DLIVE_LEN="$LEN" -DLIVE_BSS="$BSS" -DLIVE_BSS_SIZE=$((END - BSS)) \
    -c "$L/unpack.c" -o "$O/unpack.o"
test -z "$("$TC/llvm-nm" -u "$O/unpack.o")" || {
    echo "LIVE unpack: decoder has an external dependency" >&2
    exit 1
}
"$TC/llvm-size" -A "$O/unpack.o" | grep -E '^\.(text|stubc)'
cc -std=c11 -Wall -Wextra -Werror -no-pie -O1 -g -DLIVE_LEN="$LEN" \
    -fsanitize=address,undefined -fno-sanitize-recover=undefined \
    "$L/test.c" -o "$O/unpack_test"
ASAN_OPTIONS=detect_leaks=0 "$O/unpack_test" "$O/ram.pk" "$O/ram.bin" "${LIVE_UNPACK_TESTS:-20000}"
