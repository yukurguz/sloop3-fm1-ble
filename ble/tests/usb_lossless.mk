# PC only. From the root: make -f ble/tests/usb_lossless.mk usb-lossless-test
LL_DIR ?= build/live/opt/codec
LL_CFLAGS := -std=c11 -Wall -Wextra -Werror -ffp-contract=off -fno-omit-frame-pointer -O1 -g -no-pie
LL_SAN := -fsanitize=address,undefined,float-cast-overflow -fno-sanitize-recover=all
$(LL_DIR)/test: ble/tests/usb_lossless.c ble/tests/usb_lossless.mk hal/fm1/usb_lossless.h app/store.c app/store.h
	@mkdir -p $(@D)
	$(CC) $(LL_CFLAGS) $(LL_SAN) -ffunction-sections -fdata-sections $< app/store.c -Wl,--gc-sections -lm -o $@
$(LL_DIR)/side: ble/tests/usb_side.c ble/tests/usb_stems.c ble/tests/usb_lossless.mk hal/fm1/usb.c hal/fm1/usb_stem.inc hal/fm1/usb_lossless.h app/store.c app/store.h
	@mkdir -p $(@D)
	$(CC) $(LL_CFLAGS) $(LL_SAN) -DS3_LOSSLESS -DS3_WET -ffunction-sections -fdata-sections $< app/store.c -Wl,--gc-sections -lm -o $@
.PHONY: usb-lossless-test
usb-lossless-test: $(LL_DIR)/test $(LL_DIR)/side
	cd $(LL_DIR) && ./test > test.log
	cd $(LL_DIR) && python3 $(abspath ble/tests/usb_lossless.py) >> test.log
	cd $(LL_DIR) && ./side >> test.log
	cat $(LL_DIR)/test.log
