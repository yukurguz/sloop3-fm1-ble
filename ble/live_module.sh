#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Compile into the main music image. Nothing here writes the test.2 overlay.
set -euo pipefail
tc=$1
out=${2:?missing output directory}
source ble/deps.sh
python3 ble/adapt.py "$FBLE/optimist-ble/ble" "$out/stack"
if [[ ${S3_RF_CHECK:-0} = 1 ]]; then
  python3 ble/rf_trace.py "$FBLE/bsp-radio" "$out/stack"
fi
features=()
if [[ ${S3_RF_CHECK:-0} = 1 ]]; then features+=(-DS3_RF_CHECK); fi
if [[ ${S3_RF_BOOT:-0} = 1 ]]; then features+=(-DS3_RF_BOOT); fi
if [[ ${S3_RF_GATE:-0} = 1 ]]; then features+=(-DS3_RF_GATE); fi
if [[ ${S3_RF_SOLO:-0} = 1 ]]; then features+=(-DS3_RF_SOLO); fi
txbuf=40
if [[ ${S3_CAPTURE:-0} = 1 ]]; then
  features+=(-DS3_CAPTURE)
  txbuf=128
  python3 ble/live_capture.py "$out/stack"
fi
# Hardware uses offsets from the control block. Allow 37-byte advertisements
# or a 123-byte LL payload plus MIC. Retain full-size RX for both builds.
sed -i "s/^#define HW_TXBUF 256u.*/#define HW_TXBUF ${txbuf}u/" "$out/stack/ble_hw_wl82.c"
"$tc/clang" -mcpu=ac791n -Oz -ffreestanding -fno-builtin -ffunction-sections \
  -fdata-sections -fstack-usage -Wall -Wno-unused-function -Ible/compat \
  -I"$out/stack" -I"$FBLE/module2" -I"$FBLE/module2/hal" -I"$FBLE/bsp-radio" \
  -DS3_LIVE "${features[@]}" -DBLE_CENTRAL=0 -DBLE_DIAG=0 '-DBLE_DEVICE_NAME="S3 Projects"' \
  -c ble/live_radio.c -o "$out/live_radio.raw.o"
python3 ble/live_radio_layout.py "$tc" "$out/live_radio.raw.o" "$out/live_radio.o"

# Same adapted stack and mailbox. Only the LL peer and time base are synthetic.
cc -std=c11 -O1 -g -fno-pie -no-pie -fsanitize=address,undefined -fno-sanitize-recover=undefined \
  -Wall -Wextra -Wno-unused-parameter -Wno-unused-function "${features[@]}" -I"$out/stack" \
  ble/live_radio_test.c -o "$out/host_test"
ASAN_OPTIONS=detect_leaks=0 "$out/host_test" | tee "$out/host.log"
