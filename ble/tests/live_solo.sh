#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Local checks against S3_RF_SOLO (or S3_RF_STAGES=1). No installer or devices.
set -euo pipefail
export LC_ALL=C
tc=${1:-../toolchain/bin}
ref=${2:-build/ble/base}
profile=solo
extra=""
if [[ ${S3_RF_CORE:-0} == 1 ]]; then
    profile=core
    extra="-DS3_RF_STAGES=1 -DS3_RF_BREAK=1 -DS3_RF_CORE=1"
elif [[ ${S3_RF_BREAK:-0} == 1 ]]; then
    profile=break
    extra="-DS3_RF_STAGES=1 -DS3_RF_BREAK=1"
elif [[ ${S3_RF_STAGES:-0} == 1 ]]; then
    profile=stages
    extra=-DS3_RF_STAGES=1
fi
d=build/studio/bt-$profile
b=$d/target/base
mkdir -p "$d"/{trace,irq,qa,post}
grep -q 'PASS Solo:' "$b/boot-test.log"
grep -q '70000 exchanges' "$b/radio/host.log"
python3 -B tools/live_dsp.py "$b" "$ref" > "$d/dsp.log"
if test -d build/studio/bt-gate/target/base/o; then
    python3 -B tools/live_dsp.py "$b" build/studio/bt-gate/target/base >> "$d/dsp.log"
fi
python3 -B tools/live_layout.py "$b" "$tc" > "$d/layout.log"
if [[ $profile != solo ]]; then
    grep -q 'BT Stages:' "$d/layout.log"
    if test -d build/studio/bt-solo/target/base/o; then
        python3 -B tools/live_dsp.py "$b" build/studio/bt-solo/target/base >> "$d/dsp.log"
    fi
    if [[ $profile == break || $profile == core ]]; then
        grep -q 'BT Break:' "$d/layout.log"
        if test -d build/studio/bt-stages/target/base/o; then
            python3 -B tools/live_dsp.py "$b" build/studio/bt-stages/target/base >> "$d/dsp.log"
        fi
        if [[ $profile == core ]]; then
            grep -q 'BT Core:' "$d/layout.log"
            python3 -B tools/live_dsp.py "$b" build/studio/bt-break/target/base >> "$d/dsp.log"
            S3_RF_CORE=1 bash ble/tests/live_break_slice.sh
        else
            bash ble/tests/live_break_slice.sh
        fi
    fi
    make -j6 -f Makefile -f ble/tests/live_stages.mk ST_PROFILE="$profile" live-stages > "$d/handoff.log"
    cat "$d/handoff.log"
fi
python3 -B tools/xipcheck.py "$b/ram.elf" "$tc" > "$d/xip.log"
grep -q 'BLE-only login' "$d/xip.log"
python3 -B tools/stackcheck.py "$b/ram.elf" "$tc" > "$d/stack.log"
ccflags=(-std=c11 -Wall -Wextra -Werror -O1 -g -fno-pie -no-pie
         -fsanitize=address,undefined -fno-sanitize-recover=undefined)
cc "${ccflags[@]}" ble/tests/live_solo_irq.c -o "$d/irq/test"
"$d/irq/test" > "$d/irq/test.log"
python3 -B ble/tests/live_solo_trace.py > "$d/trace/test.log"
python3 -B ble/tests/live_rf_guards.py > "$d/guards.log"
for v in EARLY GATE SOLO; do
    flags=()
    if [[ $v != EARLY ]]; then flags+=(-DS3_RF_GATE); fi
    if [[ $v == SOLO ]]; then flags+=(-DS3_RF_SOLO); fi
    cc "${ccflags[@]}" "${flags[@]}" ble/tests/live_rf_boot.c -o "$d/qa/test_$v"
    "$d/qa/test_$v" > "$d/qa/boot_$v.log"
done
cmp "$d/qa/boot_SOLO.log" "$b/boot-test.log"
python3 -B ble/tests/live_gate_test.py --"$profile"
make -j6 -f Makefile -f ble/tests/live_train.mk \
    --eval="post: TR_FLAGS += -DS3_RF_GATE=1 -DS3_RF_SOLO=1 -DS3_SET=1 $extra" \
    --eval="post: $d/post/peer" TR_OUT="$d/post" post > "$d/post/build.log" 2>&1
python3 -B ble/tests/live_train_test.py "$d/post/peer" > "$d/post/train.log"
python3 -B ble/tests/live_transfer_test.py "$d/post/peer" --train-set > "$d/post/transfer.log"
sha256sum "$b/ram.elf" "$b/fw.area" "$d/target/projects.slot" > "$d/image-hashes.log"
sha256sum -c "$d/image-hashes.log"
cat "$d/dsp.log" "$d/layout.log" "$d/irq/test.log" "$d/trace/test.log"
tail -n 1 "$d/post/train.log"
tail -n 1 "$d/post/transfer.log"
echo "PC checks complete. Run live_gate_android.py --$profile separately with JDK 17."
