# PC only. Run from the repository root with:
# make -f Makefile -f ble/tests/capture_codec.mk capture-codec-test
CAP_OUT := build/live/recording/codec
CAP_FLAGS := -std=c11 -DS3_CAPTURE -ffp-contract=off -Wall -Wextra -Werror -fno-omit-frame-pointer
CAP_SAN := -fsanitize=address,undefined,float-cast-overflow -fno-sanitize-recover=all
CAP_SRC := fw/capture_codec.c ble/tests/capture_codec.c

$(CAP_OUT)/test: $(CAP_SRC) fw/capture_codec.h ble/tests/capture_codec.mk
	@mkdir -p $(@D)
	$(CC) $(CAP_FLAGS) $(CAP_SAN) -g -O1 -no-pie $(CAP_SRC) -lm -o $@

.PHONY: capture-codec-test
capture-codec-test: $(CAP_OUT)/test
	$< $(CAP_OUT)/fixture.bin $(CAP_OUT)/fixture.pcm > $(CAP_OUT)/test.log
	cat $(CAP_OUT)/test.log
