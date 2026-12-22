# SPDX-License-Identifier: GPL-3.0-only
# make -j8 -f Makefile -f ble/capture_twin.mk capture-twin
# make -j8 -f Makefile -f ble/capture_twin.mk S3_WET=1 capture-twin
# Instrumented host run only. Capture tests and the no-capture reference use
# different binaries. Both include the actual fw/main.c and unmodified DSP.
ifeq ($(S3_LOSSLESS),1)
S3_WET := 1
CT := build/live/continuous/combined
CT_AREA := build/live/continuous/lossless/base/fw.area
else
CT := build/live/recording/twin$(if $(filter 1,$(S3_WET)),-wet,)
endif
LT := $(CT)/capture
LT_EXTRA_MK := ble/capture_twin.mk
LT_EXTRA_FLAGS := -DTWIN_CAPTURE_TEST -DS3_CAPTURE
ifeq ($(S3_LOSSLESS),1)
LT_EXTRA_FLAGS += -DS3_LOSSLESS
endif
LT_EXTRA_SRC := fw/capture_codec.c
LT_EXTRA_XIP := fw/capture.ld
LT_EXTRA_LD := -Wl,--wrap=capture_push
ifeq ($(S3_WET),1)
LT_EXTRA_FLAGS += -DS3_WET
LT_EXTRA_LD += -Wl,--wrap=fx_render -Wl,--wrap=snd_mix
LT_ALIAS_FX := $(LT)/obj/engine/fx.o
endif
include ble/live_twin.mk
CT_AREA ?= $(firstword $(if $(LT_ALIAS_FX),$(wildcard build/wet/base/fw.area)) $(wildcard build/capture/base/fw.area) $(LT_AREA))

.PHONY: capture-reference capture-twin capture-regression
capture-reference:
	$(MAKE) -f Makefile -f ble/live_twin.mk LT=$(CT)/reference LT_EXTRA_MK=ble/capture_twin.mk LT_EXTRA_FLAGS=-DTWIN_CAPTURE_TEST $(CT)/reference/twin
capture-twin: $(LT)/twin capture-reference
	cp "$(CT_AREA)" $(CT)/fixtures.area
	sha256sum $< $(CT)/reference/twin $(CT)/fixtures.area
	TWIN_BIN=$< TWIN_DIR=$(CT) TWIN_AREA=$(CT)/fixtures.area TWIN_REF=$(CT)/reference/twin TWIN_LIVE=1 TWIN_TRAIN=1 TWIN_CAPTURE=1 TWIN_WET=$(S3_WET) sh host/twin.sh
	python3 ble/tests/capture_twin_pcm.py $(CT)
ifeq ($(S3_WET),1)
	python3 ble/tests/wet_twin_pcm.py $(CT)
endif
capture-regression: $(LT)/twin
	$(MAKE) -f Makefile -f ble/capture_twin.mk LT_AREA="$(CT_AREA)" live-twin live-train

ifeq ($(S3_LOSSLESS),1)
.PHONY: set-chain set-faults set-show
SET_COUNT ?= 120
SET_HOLD ?= 0
set-chain: $(LT)/twin
	mkdir -p $(CT)/seed $(CT)/chain
	TWIN_AREA=$(CT_AREA) $< live-seed $(CT)/seed - 1 > $(CT)/seed/log.txt
	TWIN_AREA=$(CT_AREA) TWIN_SEED_DIR=$(CT)/seed TWIN_SET_CHAIN=1 TWIN_BYTE_NS=500 TWIN_HALF_US=3000 TWIN_DRAW_US=1500 $< capture-usb $(CT)/chain $(CT)/seed/flash.bin 1 > $(CT)/chain/log.txt
	cmp $(CT)/seed/flash.bin $(CT)/chain/flash.bin
	tail -4 $(CT)/chain/log.txt
set-faults: $(LT)/twin
	TWIN_BIN=$< TWIN_DIR=$(CT)/faults TWIN_AREA=$(CT_AREA) TWIN_LIVE=1 TWIN_SET_FAULTS=1 sh host/twin.sh
set-show: $(LT)/twin
	TWIN_BIN=$< TWIN_DIR=$(CT)/show-$(SET_COUNT)-$(SET_HOLD) TWIN_AREA=$(CT_AREA) TWIN_LIVE=1 TWIN_CONTINUOUS=$(SET_COUNT) TWIN_SET_HOLD=$(SET_HOLD) sh host/twin.sh
endif
