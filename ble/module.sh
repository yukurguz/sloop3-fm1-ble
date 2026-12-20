#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
set -euo pipefail
tc=$1
base=$2
out=build/ble
source ble/deps.sh
python3 ble/adapt.py "$FBLE/optimist-ble/ble" "$out/stack"
python3 ble/bind.py "$tc" "$base"
cc=("$tc/clang" -mcpu=ac791n -Oz -ffreestanding -fno-builtin -ffunction-sections -fdata-sections -Wall -Wno-unused-function -Ible/compat)
ld=("$tc/ld.lld" -T "$out/imports.ld" --gc-sections)
rt="$(dirname "$tc")/lib/clang/23/lib/pi32v2/libclang_rt.builtins.a"
"${cc[@]}" -I"$out/stack" -I"$FBLE/module2" -I"$FBLE/module2/hal" -I"$FBLE/bsp-radio" \
  -DBLE_CENTRAL=0 -DBLE_DIAG=0 '-DBLE_DEVICE_NAME="S3 Projects"' -c ble/radio.c -o "$out/radio.o"
"${cc[@]}" -c ble/transfer.c -o "$out/transfer.o"
"${ld[@]}" -T ble/radio.ld -Map="$out/radio.map" "$out/radio.o" "$out/transfer.o" "$rt" -o "$out/radio.elf"
"$tc/llvm-size" -A "$out/radio.elf"
"$tc/llvm-objcopy" -O binary --only-section=.image "$out/radio.elf" "$out/radio.bin"
python3 ble/pack.py "$out"
for src in "$SDK/C/LzmaDec.c" ble/loader.c; do
  "${cc[@]}" -I"$out" -I"$SDK/C" -DZ7_LZMA_SIZE_OPT -c "$src" -o "$out/$(basename "$src" .c).o"
done
printf '.section .packed,"a"\n.incbin "build/ble/radio.lzma"\n' > "$out/packed.S"
"$tc/clang" -mcpu=ac791n -c "$out/packed.S" -o "$out/packed.o"
"${ld[@]}" -T ble/loader.ld -Map="$out/slot.map" "$out/loader.o" "$out/LzmaDec.o" "$out/packed.o" "$rt" -o "$out/slot.elf"
"$tc/llvm-objcopy" -O binary --only-section=.image "$out/slot.elf" "$out/slot.bin"
"$tc/llvm-size" -A "$out/slot.elf"
cc -O2 -DTEST_DECODER -DZ7_LZMA_SIZE_OPT -I"$SDK/C" ble/tests/decoder.c ble/loader.c "$SDK/C/LzmaDec.c" -o "$out/check_decoder"
"$out/check_decoder" "$out/radio.bin" "$out/radio.lzma"
python3 ble/bind_slot.py "$base"
