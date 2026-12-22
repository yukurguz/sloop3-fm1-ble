#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
set -euo pipefail
export LC_ALL=C
ulimit -c 0
cd "$(dirname "$0")/../.."
d=build/studio/bt-break/slice
if [[ ${S3_RF_CORE:-0} == 1 ]]; then d=build/studio/bt-core/slice; fi
mkdir -p "$d"
export TMPDIR="$PWD/$d"
gcc -std=c11 -O1 -g -ffunction-sections -fdata-sections -fno-pie -no-pie \
    -ffp-contract=off -fno-omit-frame-pointer -Wall -Wextra -Werror -Wno-unused-parameter \
    -fsanitize=address,undefined -fno-sanitize-recover=undefined \
    ble/tests/live_break_slice.c engine/sample.c engine/slice_scan.c engine/slice.c engine/common.c \
    -Wl,--wrap=slice_scan_all,--gc-sections -lm -o "$d/test" 2>&1 | tee "$d/build.log"
"$d/test" 2>&1 | tee "$d/test.log"
