# SPDX-License-Identifier: GPL-3.0-only
# make -j4 -f Makefile -f ble/live_twin.mk live-train live-twin live-tour live-regression
# The LIVE host executable and its outputs never replace build/twin, build/tw
# or release artifacts. Only the sample bank is read from the firmware area.
LT ?= build/live/lessons/twin
LT_SRC := $(TWINSRC) app/live_store.c ble/live_transfer.c ble/live_train.c $(LT_EXTRA_SRC)
LT_OBJ := $(patsubst %.c,$(LT)/obj/%.o,$(LT_SRC))
LT_XIP := $(patsubst %.c,$(LT)/obj/%.o,$(TWINWIN) ble/live_transfer.c ble/live_train.c)
LT_AREA := $(firstword $(wildcard build/live/base/fw.area build/fw/fw.area build/ble/base/fw.area))
LT_FLAGS := $(TWFLAGS) -DS3_LIVE -DS3_TRAIN -DS3_SET -finstrument-functions -fno-sanitize-recover=undefined $(LT_EXTRA_FLAGS)
LT_PARTIAL := -ffunction-sections -finstrument-functions-exclude-file-list=.h,core/,app/arp.c

.PHONY: live-twin live-tour live-regression live-train
live-train: $(LT)/twin
	mkdir -p $(LT)/train
	cp "$(LT_AREA)" $(LT)/train/fixtures.area
	sha256sum $< $(LT)/train/fixtures.area
	TWIN_BIN=$< TWIN_DIR=$(LT)/train TWIN_AREA=$(LT)/train/fixtures.area TWIN_LIVE=1 TWIN_TRAIN=1 sh host/twin.sh
live-twin: $(LT)/twin
	cp "$(LT_AREA)" $(LT)/fixtures.area
	sha256sum $< $(LT)/fixtures.area
	TWIN_BIN=$< TWIN_DIR=$(LT) TWIN_AREA=$(LT)/fixtures.area TWIN_LIVE=1 sh host/twin.sh
live-tour: $(LT)/twin
	mkdir -p $(LT)/tour
	cp "$(LT_AREA)" $(LT)/tour/fixtures.area
	sha256sum $< $(LT)/tour/fixtures.area
	TWIN_BIN=$< TWIN_DIR=$(LT)/tour TWIN_AREA=$(LT)/tour/fixtures.area TWIN_LIVE=1 TWIN_TOUR=1 sh host/twin.sh
live-regression: $(LT)/twin
	mkdir -p $(LT)/regression
	cp $< $(LT)/regression/twin
	cp "$(LT_AREA)" $(LT)/regression/fixtures.area
	sha256sum $(LT)/regression/twin $(LT)/regression/fixtures.area
	SLOOP28_DUMP= TWIN_BIN=$(LT)/regression/twin TWIN_DIR=$(LT)/regression TWIN_AREA=$(LT)/regression/fixtures.area sh host/twin.sh 60 "1 2"
$(LT)/xip.ld: fw/live.ld ble/tests/live_twin_xip.py $(LT_EXTRA_XIP)
	@mkdir -p $(@D)
	python3 ble/tests/live_twin_xip.py $(LT_EXTRA_XIP) > $@
$(LT)/twin: $(LT_OBJ) $(LT)/xip.ld
	gcc $(TWFLAGS) -no-pie -Wl,-T,$(LT)/xip.ld -Wl,-Map,$(LT)/twin.map $(LT_EXTRA_LD) -o $@ $(LT_OBJ) -lm
$(LT)/obj/%.o: %.c ble/live_twin.mk $(LT_EXTRA_MK)
	@mkdir -p $(@D)
	gcc $(LT_FLAGS) $(if $(filter $@,$(LT_XIP)),,$(LT_PARTIAL)) -MMD -MP -c $< -o $@
	$(if $(filter $@,$(LT_XIP)),objcopy --rename-section .text=tw_xt $@)
	$(if $(filter $@,$(LT_ALIAS_FX)),objcopy --globalize-symbol=rev_y $@ && objcopy --redefine-sym rev_y=__wet_rev_y $@)
-include $(LT_OBJ:.o=.d)
