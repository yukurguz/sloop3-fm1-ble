# S3M2 four-channel IMA and block boundary tests. No host or hardware I/O.
# Run from root: make -f ble/tests/usb_ima.mk usb-ima-test
IMA_OUT := build/live/recording/wet-codec
IMA_FLAGS := -std=c11 -ffp-contract=off -Wall -Wextra -Werror -fno-omit-frame-pointer -O1 -g -no-pie
IMA_SAN := -fsanitize=address,undefined,float-cast-overflow -fno-sanitize-recover=all
$(IMA_OUT)/test: ble/tests/usb_ima.c hal/fm1/usb_ima.h ble/tests/usb_ima.mk
	@mkdir -p $(@D)
	$(CC) $(IMA_FLAGS) $(IMA_SAN) $< -lm -o $@
.PHONY: usb-ima-test
usb-ima-test: $(IMA_OUT)/test
	cd $(IMA_OUT) && ./test > test.log
	cat $(IMA_OUT)/test.log
