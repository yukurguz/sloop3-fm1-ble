# Run from the repository root: make -j6 -f Makefile -f ble/tests/live_transfer.mk live-transfer-test
LT_OUT = build/live/protocol
LT_SRC = ble/tests/live_transfer_peer.c ble/live_transfer.c app/live_store.c app/store.c app/project.c app/psound.c app/xbank.c seq/seq.c $(ENGINE)
LT_OBJ = $(LT_SRC:%.c=$(LT_OUT)/%.o)
LT_FLAGS = -std=c11 -g -O1 -ffp-contract=off -Wall -Wextra -Wno-unused-parameter -fno-omit-frame-pointer -fsanitize=address,undefined -fno-sanitize-recover=undefined -DS3_LIVE=1
-include $(LT_OBJ:.o=.d)
$(LT_OUT)/%.o: %.c
	mkdir -p $(@D)
	gcc $(LT_FLAGS) -MMD -MP -c $< -o $@
$(LT_OUT)/peer: $(LT_OBJ)
	gcc $(LT_FLAGS) -no-pie $^ -lm -o $@
.PHONY: live-transfer-test
live-transfer-test: $(LT_OUT)/peer
	python3 ble/tests/live_transfer_test.py $< > $(LT_OUT)/transfer.log
	cat $(LT_OUT)/transfer.log
