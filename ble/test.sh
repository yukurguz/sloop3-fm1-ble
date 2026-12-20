#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Run after the BLE cross-build, from repo root. Optional paths are .s3p fixtures.
set -euo pipefail
export LC_ALL=C
o="$PWD/build/ble"
python3 ble/tests/layout.py | tee "$o/layout.log"
make -f Makefile -f ble/pc.mk build/ble/sim_peer > "$o/pc-build.log" 2>&1
"${NODE:-node}" ble/tests/roundtrip.cjs "$@" | tee "$o/roundtrip.log"
make -j2 test > "$o/upstream-tests.log" 2>&1
grep -E 'checks, [0-9]+ failed' "$o/upstream-tests.log"
make build/twin > "$o/twin-build.log" 2>&1
# The unmodified simulator expects build/fw/fw.area relative to its cwd.
mkdir -p "$o/sim/build/fw"
cp "$o/base/fw.area" "$o/sim/build/fw/"
cp build/twin "$o/sim/build/"
cp host/twin.sh "$o/sim/"
(cd "$o/sim" && bash twin.sh 60 '1 2') > "$o/twin.log" 2>&1
echo "PC twin scenarios passed: $(grep -c '0 failed' "$o/twin.log")"
