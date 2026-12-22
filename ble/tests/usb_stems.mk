# SPDX-License-Identifier: GPL-3.0-only
# No hardware. Drives the same endpoint and descriptor code as AC791N.
# make -f ble/tests/usb_stems.mk usb-stems-test
# make -f ble/tests/usb_stems.mk usb-stems-lossless-test
UST_OUT := build/live/recording/stems
ULL_OUT := build/live/continuous/lossless/usb
UST_FLAGS := -std=c11 -Wall -Wextra -Werror -fno-omit-frame-pointer -O1 -g -no-pie
UST_SAN := -fsanitize=address,undefined,float-cast-overflow -fno-sanitize-recover=all
UST_SRC := ble/tests/usb_stems.c
$(UST_OUT)/wet-test: UST_FLAGS += -DS3_WET
$(UST_OUT)/wet-test: hal/fm1/usb_ima.h
$(UST_OUT)/test $(UST_OUT)/wet-test: $(UST_SRC) ble/tests/usb_stems.mk hal/fm1/usb.c hal/fm1/usb_stem.inc hal/fm1/usb_stem.h
	@mkdir -p $(@D)
	$(CC) $(UST_FLAGS) $(UST_SAN) $(UST_SRC) -o $@

.PHONY: usb-stems-test
usb-stems-test: $(UST_OUT)/test $(UST_OUT)/wet-test
	cd $(UST_OUT) && ./test > test.log
	cd $(UST_OUT) && ./wet-test > wet-test.log
	cat $(UST_OUT)/test.log
	cat $(UST_OUT)/wet-test.log

$(ULL_OUT)/test: $(UST_SRC) ble/tests/usb_stems.mk ble/tests/usb_lossless.inc hal/fm1/usb.c hal/fm1/usb_stem.inc hal/fm1/usb_stem.h hal/fm1/usb_ima.h hal/fm1/usb_lossless.h app/store.c app/store.h
	@mkdir -p $(@D)
	$(CC) $(UST_FLAGS) $(UST_SAN) -DS3_WET -DS3_LOSSLESS -ffunction-sections -fdata-sections -Wl,--gc-sections $(UST_SRC) app/store.c -o $@

.PHONY: usb-lossless-test usb-stems-lossless-test usb-stems-replay
usb-lossless-test: usb-stems-lossless-test
usb-stems-lossless-test: $(ULL_OUT)/test
	cd $(ULL_OUT) && ./test > test.log
	cat $(ULL_OUT)/test.log

# Optional real-track vectors in ../codec (14-channel little-endian PCM16).
usb-stems-replay: $(ULL_OUT)/test
	cd $(ULL_OUT) && (set -e; \
	    ./test ../codec/demo.pcm 16 0; \
	    ./test ../codec/bubbles.pcm 16 0; \
	    ./test ../codec/silence.pcm 16 0; \
	    ./test ../codec/dense.pcm 17 0; \
	    ./test ../codec/noisy.pcm 16 1; \
	    ./test ../codec/noise.pcm 19 1) > replay.log
	cat $(ULL_OUT)/replay.log
