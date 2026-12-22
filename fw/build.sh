#!/bin/sh
# Build the firmware for flash: build/fw/fw.area, the plain application area the installer page encrypts and
# installs through m-bootloader's MIDI mode.   fw/build.sh [LLVM_BIN]
# S3_LIVE=1 creates only the offline experimental pair. See docs/LIVE-MEMORY.md.
# S3_CAPTURE=1 includes LIVE and TRAIN but writes a separate PC-only pair to build/capture.
# S3_WET=1 includes CAPTURE and two recorded effect returns, under build/wet.
# S3_LOSSLESS=1 includes WET and the experimental USB codec. S3_OPT_TEST=1
# isolates the performance build from earlier measurements and images.
set -eu
if [ "${S3_RF_CORE_DUAL:-0}" = 1 ]; then
  export S3_RF_CORE=1
fi
if [ "${S3_RF_CORE:-0}" = 1 ]; then
  export S3_RF_BREAK=1
fi
if [ "${S3_RF_BREAK:-0}" = 1 ]; then
  export S3_RF_STAGES=1
fi
if [ "${S3_RF_STAGES:-0}" = 1 ]; then
  export S3_RF_SOLO=1
fi
if [ "${S3_RF_SOLO:-0}" = 1 ]; then
  export S3_RF_GATE=1
fi
if [ "${S3_RF_GATE:-0}" = 1 ]; then
  export S3_RF_BOOT=1
fi
if [ "${S3_RF_BOOT:-0}" = 1 ]; then
  test -z "${BOOT_DIAG:-}" || { echo "RF boot requires the standard boot path" >&2; exit 2; }
  export S3_RF_CHECK=1
fi
if [ "${S3_RF_CHECK:-0}" = 1 ]; then
  test "${S3_CAPTURE:-0}${S3_WET:-0}${S3_LOSSLESS:-0}${S3_BT_CHECK:-0}" = 0000 || exit 2
  export S3_LIVE=1
fi
if [ "${S3_LOSSLESS:-0}" = 1 ]; then export S3_WET=1 S3_SET_TEST=1; fi
if [ "${S3_SET_TEST:-0}" = 1 ]; then export S3_LIVE=1; fi
if [ "${S3_WET:-0}" = 1 ]; then export S3_CAPTURE=1; fi
TC=${1:-${PI32V2_LLVM:-toolchain/bin}}
O=build/fw
if [ "${S3_BLE:-0}" = 1 ]; then O=build/ble/base; fi
LIVE=""
CAPTURE=""
if [ "${S3_LIVE:-0}" = 1 ] || [ "${S3_CAPTURE:-0}" = 1 ]; then
  test "${S3_BLE:-0}" != 1 || { echo "S3_LIVE/S3_CAPTURE and S3_BLE are separate builds" >&2; exit 1; }
  export LC_ALL=C
  O=build/live/base
  LIVE="-DS3_LIVE -DS3_TRAIN -DS3_SET"
  if [ "${S3_CAPTURE:-0}" = 1 ]; then
    O=build/capture/base
    CAPTURE=-DS3_CAPTURE
    if [ "${S3_WET:-0}" = 1 ]; then
      O=build/wet/base
      CAPTURE="$CAPTURE -DS3_WET"
      if [ "${S3_LOSSLESS:-0}" = 1 ]; then
        O=build/lossless/base
        CAPTURE="$CAPTURE -DS3_LOSSLESS"
      fi
    fi
    LIVE="$LIVE $CAPTURE"
  fi
  # Optional output tree for set-length experiments. Leave reference
  # images and their matching host traces available for comparisons.
  if [ "${S3_SET_TEST:-0}" = 1 ]; then O=build/live/continuous/${O#build/}; fi
  if [ "${S3_OPT_TEST:-0}" = 1 ]; then
    test "${S3_LOSSLESS:-0}" = 1 || exit 2
    O=build/live/opt/final/base
  fi
  if [ "${S3_STUDIO_TEST:-0}" = 1 ]; then
    test "${S3_LOSSLESS:-0}" = 1 || exit 2
    O=build/studio/target/base
  fi
  if [ "${S3_BT_CHECK:-0}" = 1 ]; then
    O=build/studio/bt-check/${O#build/}
  fi
  if [ "${S3_RF_CHECK:-0}" = 1 ]; then
    LIVE="$LIVE -DS3_RF_CHECK"
    O=build/studio/bt-rf/target/base
    if [ "${S3_RF_BOOT:-0}" = 1 ]; then
      LIVE="$LIVE -DS3_RF_BOOT"
      O=build/studio/bt-early/target/base
      if [ "${S3_RF_GATE:-0}" = 1 ]; then
        LIVE="$LIVE -DS3_RF_GATE"
        O=build/studio/bt-gate/target/base
        if [ "${S3_RF_SOLO:-0}" = 1 ]; then
          LIVE="$LIVE -DS3_RF_SOLO"
          O=build/studio/bt-solo/target/base
          if [ "${S3_RF_STAGES:-0}" = 1 ]; then
            LIVE="$LIVE -DS3_RF_STAGES"
            O=build/studio/bt-stages/target/base
            if [ "${S3_RF_BREAK:-0}" = 1 ]; then
              LIVE="$LIVE -DS3_RF_BREAK"
              O=build/studio/bt-break/target/base
              if [ "${S3_RF_CORE:-0}" = 1 ]; then
                LIVE="$LIVE -DS3_RF_CORE"
                O=build/studio/bt-core/target/base
                if [ "${S3_RF_CORE_DUAL:-0}" = 1 ]; then
                  LIVE="$LIVE -DS3_RF_CORE_DUAL"
                  O=build/studio/bt-core-dual/target/base
                fi
              fi
            fi
          fi
        fi
      fi
    fi
  fi
fi
rm -rf "$O"; mkdir -p "$O/o"
if [ "${S3_RF_BOOT:-0}" = 1 ]; then
  PAIR_TEST=""
  if [ "${S3_RF_GATE:-0}" = 1 ]; then PAIR_TEST=-DS3_RF_GATE; fi
  if [ "${S3_RF_SOLO:-0}" = 1 ]; then PAIR_TEST="$PAIR_TEST -DS3_RF_SOLO"; fi
  if [ "${S3_RF_STAGES:-0}" = 1 ]; then PAIR_TEST="$PAIR_TEST -DS3_RF_STAGES"; fi
  if [ "${S3_RF_BREAK:-0}" = 1 ]; then PAIR_TEST="$PAIR_TEST -DS3_RF_BREAK"; fi
  if [ "${S3_RF_CORE:-0}" = 1 ]; then PAIR_TEST="$PAIR_TEST -DS3_RF_CORE"; fi
  cc -std=c11 -O1 -Wall -Wextra -Werror -g -fno-pie -no-pie -fsanitize=address,undefined \
    -fno-sanitize-recover=undefined $PAIR_TEST ble/tests/live_rf_boot.c -o "$O/boot_test"
  "$O/boot_test" > "$O/boot-test.log"
  cat "$O/boot-test.log"
fi
CF="${BOOT_DIAG:+-DBOOT_DIAG} -mcpu=ac791n -O2 -ffreestanding -fno-builtin -ffunction-sections -fdata-sections -Wall -Wextra -Wno-unused-parameter"
for f in engine/sound.c engine/fx.c engine/common.c engine/va.c engine/drum.c engine/fm.c engine/lofi.c engine/pd.c engine/wheel.c engine/noise.c engine/voice.c engine/trio.c engine/phys.c engine/fm6.c engine/sample.c engine/grain.c engine/trackfx.c engine/texture.c engine/engines.c core/libc.c hal/fm1/audio.c; do
  "$TC/clang" $CF -c $f -o $O/o/$(basename $f .c).o
done
# the interface and the projects: small rather than fast (they run between audio blocks, with time to spare); the
# master bus too (its loops run once a block, on the mix: not per voice); the hardware's drivers
for f in engine/drumkits.c engine/fm6_patches.c engine/slice.c hal/fm1/irq.c hal/fm1/board.c hal/fm1/cpu1.c hal/fm1/adc.c hal/fm1/panel.c hal/fm1/flash.c hal/fm1/usb.c hal/fm1/uart.c hal/fm1/sys.c \
         engine/master.c seq/seq.c app/store.c app/harmony.c app/arp.c app/midi.c app/psound.c fw/main.c; do
  EXTRA=""; if [ "$f" = fw/main.c ] && [ "${S3_BLE:-0}" = 1 ]; then EXTRA=-DS3_BLE; fi
  case "$f" in fw/main.c|app/store.c) EXTRA="$EXTRA $LIVE";; hal/fm1/usb.c) EXTRA=$CAPTURE;; esac
  if [ "$f" = hal/fm1/irq.c ] && [ "${S3_RF_SOLO:-0}" = 1 ]; then EXTRA=-DS3_RF_SOLO; fi
  "$TC/clang" $(echo "$CF" | sed 's/-O2/-Os/') $EXTRA -c $f -o $O/o/$(basename $f .c).o
done
# what runs seldom, or once a screen: the smallest (3.1.6: the room for the visualiser)
for f in engine/slice_scan.c app/demo_song.c app/fonts.c app/presets.c app/preset_data.c app/sloopimport.c app/sloop_kinds.c app/usersnd.c \
         app/xbank.c app/engdesc.c app/project.c app/gfx.c app/vis.c app/ui.c app/edproto.c; do
  EXTRA=""; case "$f" in app/project.c|app/usersnd.c) EXTRA=$LIVE;; esac
  "$TC/clang" $(echo "$CF" | sed 's/-O2/-Oz/') $EXTRA -c $f -o $O/o/$(basename $f .c).o
done
"$TC/clang" -mcpu=ac791n $LIVE -c hal/fm1/ramapp_start.S -o $O/o/start.o
"$TC/clang" -mcpu=ac791n $LIVE -c hal/fm1/cpu1_entry.S -o $O/o/cpu1_entry.o
"$TC/clang" -mcpu=ac791n -c hal/fm1/irq.S -o $O/o/irq_s.o
RT=$(dirname "$TC")/lib/clang/23/lib/pi32v2/libclang_rt.builtins.a
# the firmware itself, linked for RAM as the RAM apps
LD_EXTRA=""
if [ -n "$LIVE" ]; then
  bash ble/live_module.sh "$TC" "$O/radio"
  SOURCES=""
  if [ -n "$CAPTURE" ]; then SOURCES='fw/capture*.c'; fi
  for f in ble/live_transfer.c ble/live_train.c app/live_store.c fw/live*.c $SOURCES; do
    [ -f "$f" ] || continue
    "$TC/clang" $(echo "$CF" | sed 's/-O2/-Oz/') $LIVE -Ible/compat -c "$f" -o "$O/o/$(basename "$f" .c).o"
  done
  LD_EXTRA="-T fw/live.ld -Map=$O/ram.map $O/radio/live_radio.o"
  if [ "${S3_RF_CHECK:-0}" = 1 ]; then
    # Preserve the exact DMA and scratch addresses of the installed Light image.
    sed '/^  } > boot$/r fw/rf_boot.ld' fw/live.ld > "$O/rf_live.ld"
    if [ "${S3_RF_STAGES:-0}" = 1 ]; then
      # Only after slot CRC, with XIP on. No RAM branches across the
      # pi32v2 distance limit. Keep the pre-login entry points near.
      sed -i '/^  \.live : {$/a\    */live_transfer.o(.text.staged .text.phase .text.can_select .text.live_title .text.live_leave .text.live_input)' "$O/rf_live.ld"
    fi
    if [ "${S3_RF_BREAK:-0}" = 1 ]; then
      sed -i '/^  \.live : {$/a\    *(.break_far*)' "$O/rf_live.ld"
    fi
    if [ "${S3_RF_CORE:-0}" = 1 ]; then
      # Only used in authenticated LIVE operations. No RAM or IRQ callers.
      sed -i '/^  \.live : {$/a\    */live_transfer.o(.text.live_quick .text.live_complete .text.live_committing .text.check_arm .text.cancel)' "$O/rf_live.ld"
    fi
    LD_EXTRA="-T $O/rf_live.ld -Map=$O/ram.map $O/radio/live_radio.o"
  fi
  if [ -n "$CAPTURE" ]; then
    # The protected dispatcher and scene reader call RAM through two
    # near XIP relays. Both objects are entirely in XIP, never used by
    # flash workers. Leave RAM callers, the radio ISRs and libc untouched.
    "$TC/clang" -mcpu=ac791n -c fw/capture_near.S -o "$O/o/capture_near.o"
    for obj in live_transfer project; do
      "$TC/llvm-objcopy" --redefine-sym memcpy=capture_memcpy --redefine-sym memset=capture_memset \
        "$O/o/$obj.o"
    done
    LD_EXTRA="-T fw/capture.ld $LD_EXTRA"
    if [ "${S3_WET:-0}" = 1 ]; then
      LD_EXTRA="--wrap=fx_render -T fw/wet.ld $LD_EXTRA"
    fi
  fi
fi
"$TC/ld.lld" $LD_EXTRA -T fw/ram.ld --gc-sections -o $O/ram.elf $O/o/*.o "$RT"
if [ "${S3_LOSSLESS:-0}" = 1 ]; then
  "$TC/llvm-nm" "$O/ram.elf" | grep -E ' [tT] usb_lossless_encode$' > /dev/null ||
    { echo 'S3_LOSSLESS requested but USB encoder missing' >&2; exit 1; }
fi
"$TC/llvm-objcopy" -O binary --only-section=.entry --only-section=.text --only-section=.data $O/ram.elf $O/ram.bin
"$TC/llvm-objcopy" -O binary --only-section=.cold --only-section=.xtext $O/ram.elf $O/xcode.bin
# the entry's own words (hal/fm1/ramapp_start.S) on a word: a word stored off it faults at the very start (3.0)
"$TC/llvm-nm" $O/ram.elf | python3 -c "import sys; a=[int(l.split()[0],16) for l in sys.stdin if l.split()[-1]=='__caller_sp']; sys.exit('__caller_sp is not on a word' if not a or a[0]%4 else 0)"
# the flash window's rule: nothing that runs while a save has it off may be in it, or read it
python3 tools/xipcheck.py "$O/ram.elf" "$TC" > "$O/xip.txt" || { cat "$O/xip.txt"; exit 1; }
cat "$O/xip.txt"
# (3.4.1) the stacks' worst case against their room (the main stack, the interrupts', the second core's)
python3 tools/stackcheck.py $O/ram.elf "$TC" > $O/stack.txt || { cat $O/stack.txt; exit 1; }
# app.bin: the XIP stub and the RAM image after it, packed (3.2: tools/lz4pack.py, unpacked by fw/unpack.c at the start;
# tests/unpack_test.c runs that same code on the PC over this very image, and over damaged ones)
if [ -n "$LIVE" ]; then
  # One resident image. The plain slot carries cold LIVE code only.
  # PC experiment: no installer or release metadata is generated.
  bash fw/livepack/build.sh "$TC" "$O"
  "$TC/clang" -mcpu=ac791n -DPACKED -DPAYLOAD="\"$O/ram.pk\"" -DXCODE="\"$O/xcode.bin\"" -c fw/xip.S -o "$O/xip.o"
  "$TC/ld.lld" -T fw/livepack/xip.ld -o "$O/app.elf" "$O/xip.o" "$O/unpack.o"
  "$TC/llvm-objcopy" -O binary "$O/app.elf" "$O/app.bin"
  "$TC/llvm-objcopy" -O binary --only-section=.rfboot --only-section=.capture --only-section=.live "$O/ram.elf" "$O/../slot.bin"
  python3 ble/bind_slot.py "$O"
  python3 tools/mkfw.py "$O/app.bin" "$O/fw.area" assets/samples.bin
  python3 tools/live_layout.py "$O" "$TC" > "$O/layout.txt" || { cat "$O/layout.txt"; exit 1; }
  cat "$O/layout.txt"
  exit 0
fi
python3 tools/lz4pack.py $O/ram.bin $O/ram.pk
cc -O1 -g -std=c11 -Wall -Wextra -fsanitize=address,undefined -fno-sanitize-recover=undefined -o build/unpack_test tests/unpack_test.c
ASAN_OPTIONS=detect_leaks=0 ./build/unpack_test $O/ram.pk $O/ram.bin
"$TC/clang" -mcpu=ac791n -Os -ffreestanding -fno-builtin -Wall -Wextra -c fw/unpack.c -o $O/unpack.o
test -z "$("$TC/llvm-nm" -u $O/unpack.o)" || { echo "fw/unpack.c calls something"; exit 1; }
# BOOT_DIAG: the sum of the RAM image's words, which the stub checks its copy against (fw/xip.S)
XS=""
[ -n "${BOOT_DIAG:-}" ] && XS="-DXSUM=$(python3 -c "
import struct; b=open('$O/ram.bin','rb').read(); b+=bytes(-len(b)%4); print(hex(sum(struct.unpack('<%dI'%(len(b)//4),b))&0xFFFFFFFF))")"
"$TC/clang" -mcpu=ac791n ${BOOT_DIAG:+-DBOOT_DIAG} -DPACKED -DPAYLOAD="\"$O/ram.pk\"" -DXCODE="\"$O/xcode.bin\"" -c fw/xip.S -o $O/xip.o
"$TC/ld.lld" -T fw/xip.ld -o $O/app.elf $O/xip.o $O/unpack.o
"$TC/llvm-objcopy" -O binary $O/app.elf $O/app.bin
if [ "${S3_BLE:-0}" = 1 ]; then
  # The overlay binds to this exact application ELF. Never publish a standalone
  # installer for half the package.
  bash ble/module.sh "$TC" "$O"
  python3 tools/mkfw.py "$O/app.bin" "$O/fw.area" assets/samples.bin
  python3 ble/package.py "$O"
  exit 0
fi
# the area: the firmware, then the sample bank at flash 0x49400 (3.4.2) (assets/samples.bin, tools/mksamples.py); the projects
# begin at 0x7A000 (app/store.h): the area, from 0x4000, must end before
python3 tools/mkfw.py $O/app.bin $O/fw.area assets/samples.bin
test $(wc -c < $O/fw.area) -le $((0x78000 - 0x4000)) || { echo "the area would run into your FM6 bank and SYN kits (0x78000, app/xbank.h)"; exit 1; }
"$TC/llvm-size" $O/ram.elf | tail -1
# the installer page: through m-bootloader's MIDI MODE only (3.3.1: the way straight from SLOOP 2.8 is gone)
VER=$(sed -n 's/^#define VERSION "\([^"]*\)".*/\1/p' fw/main.c)   # (3.4.2: the page says the firmware's own number)
python3 tools/mkpage.py $O/fw.area "$VER" $O/installer-fm1.html
python3 tools/mkeditor.py web/editor.html > /dev/null
cp web/editor.html $O/editor-sloop3.html
# the page against a simulated m-bootloader: the package it serves, decrypted, is fw.area (tests/install_sim.js)
node tests/install_sim.js $O/installer-fm1.html $O/fw.area | tail -1
# the web editor's FM6 bank and SYN kits (tests/editor_test.js)
node tests/editor_test.js web/editor.html | tail -1
# the whole editor in Chromium against the PC twin (tests/editor_e2e.js; EDITOR_E2E=0 to skip)
if [ "${EDITOR_E2E:-1}" = 1 ] && [ -x build/twin ]; then node tests/editor_e2e.js web/editor.html build/e2e | tail -1; fi
# the installer page in Chromium, as a user goes through it, in English and in French (tests/installer_e2e.js; INSTALLER_E2E=0 to skip)
if [ "${INSTALLER_E2E:-1}" = 1 ]; then node tests/installer_e2e.js $O/installer-fm1.html build/inst-e2e | tail -1; fi
