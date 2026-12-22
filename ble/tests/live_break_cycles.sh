#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Reboot the PC twin in fresh processes. No flasher, radio or device access.
set -euo pipefail
export LC_ALL=C
ulimit -c 0
cd "$(dirname "$0")/../.."
count=${1:-10}
[[ $count =~ ^[1-9][0-9]{0,2}$ ]] || { echo 'Expected 1..999 cycles' >&2; exit 2; }
d=build/studio/bt-break
profile=break
if [[ ${S3_RF_CORE:-0} == 1 ]]; then
    profile=core
    d=build/studio/bt-core
fi
sha256sum -c "$d/image-hashes.log"
make -j6 -f Makefile -f ble/tests/live_stages.mk ST_PROFILE="$profile" "$d/boot/test"
out=$(mktemp -d "$d/boot/run-XXXXXX")
trap 'rm -f "$out/banks"; rmdir "$out"' EXIT
modes=(normal calibration bluetooth saved users watchdog early-reset scan-reset irq-reset)
if [[ $profile == core ]]; then modes+=(core-run core-thread core-reset core-settings core-music); fi
for ((i=1;i<=count;i++)); do
    echo "Cycle $i/$count"
    for mode in "${modes[@]}"; do
        echo "Running $mode"
        timeout 20 "$d/boot/test" "$mode" "$d/target" "$out/banks"
    done
done
echo "PASS $count cycles, $((count*${#modes[@]})) cases on PC. No device I/O."
