# SPDX-License-Identifier: GPL-3.0-only
# From the repository root: make -f Makefile -f ble/tests/live_bar.mk test-live-bar
LIVE_BAR_OUT = build/live/bar
LIVE_BAR_SRC = ble/tests/live_bar.c seq/seq.c app/midi.c app/store.c app/project.c app/psound.c $(ENGINE)

.PHONY: test-live-bar
test-live-bar: $(LIVE_BAR_OUT)/live_bar
	ASAN_OPTIONS=detect_leaks=0 UBSAN_OPTIONS=halt_on_error=1 $< > $(LIVE_BAR_OUT)/tests.log
	cat $(LIVE_BAR_OUT)/tests.log

$(LIVE_BAR_OUT)/live_bar: $(LIVE_BAR_SRC) fw/live_bar.h seq/seq.h app/midi.h app/project.h engine/engine.h hal/fm1/fm1.h
	mkdir -p $(@D)
	$(CC) -O1 -g -std=c11 -Wall -Wextra -Wno-unused-parameter -ffp-contract=off -fno-omit-frame-pointer \
	    -fsanitize=address,undefined -fno-sanitize-recover=undefined -no-pie $(LIVE_BAR_SRC) -lm -o $@
