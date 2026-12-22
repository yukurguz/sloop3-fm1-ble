#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Run from the repository root on Linux or WSL. No firmware image needed.
set -euo pipefail
export LC_ALL=C
if [[ $# -gt 1 || ( $# -eq 1 && $1 != --test ) ]]; then
    echo "usage: bash host/studio.sh [--test]" >&2
    exit 2
fi
d=build/studio/bounce
mkdir -p "$d"
o=$(mktemp -d "$d/objects.XXXXXXXX")
trap 'rm -rf -- "$o"' EXIT
export flags="-O2 -std=gnu11 -ffunction-sections -fdata-sections -ffp-contract=off -fvisibility=hidden -DS3_STUDIO -DS3_LIVE -DS3_TRAIN -DS3_SET -DS3_CAPTURE -DS3_WET"
export o
export cc=${CC:-gcc}
compile_studio() {
    local src=$1 name=$1 extra=""
    name=$(basename "$src" .c)
    case "$src" in
        engine/voice.c|engine/wheel.c|engine/grain.c|engine/phys.c|engine/fm6.c)
            src=host/studio_"$name".c ;;
        host/studio_render.c) extra=-DHOST ;;
    esac
    "$cc" $flags $extra -c "$src" -o "$o/$name.o"
}
export -f compile_studio
printf '%s\n' engine/*.c seq/seq.c \
    app/{project,psound,presets,preset_data,xbank,usersnd,store,midi,arp,demo_song,harmony}.c \
    host/studio_render.c | xargs -n1 -P "${JOBS:-4}" bash -ec 'compile_studio "$1"' _
# Same read-only view of the eight delay lines as the LIVE wet stem tap.
"${OBJCOPY:-objcopy}" --globalize-symbol=rev_y "$o/fx.o"
"${OBJCOPY:-objcopy}" --redefine-sym rev_y=__wet_rev_y "$o/fx.o"
"$cc" -O2 -std=gnu11 -Wall -Wextra -o "$o/studio" host/studio_cli.c "$o"/*.o \
    -Wl,--gc-sections,--wrap=fx_render -lm
if [[ ${1:-} == --test ]]; then
    "$cc" $flags -Wall -Wextra -o "$o/studio_test" host/studio_test.c "$o"/*.o \
        -Wl,--gc-sections,--wrap=fx_render -lm
    "$o/studio_test"
fi
mv "$o/studio" "$d/studio"
echo "Built $d/studio"
