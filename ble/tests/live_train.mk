# Run from the repository root: make -j6 -f Makefile -f ble/tests/live_train.mk live-train-test
TR_OUT = build/train/protocol
TR_SRC = ble/tests/live_transfer_peer.c ble/live_transfer.c ble/live_train.c app/live_store.c app/store.c app/project.c app/psound.c app/xbank.c seq/seq.c $(ENGINE)
TR_OBJ = $(TR_SRC:%.c=$(TR_OUT)/%.o)
TR_FLAGS = -std=c11 -g -O1 -ffp-contract=off -Wall -Wextra -Wno-unused-parameter -fno-omit-frame-pointer -fsanitize=address,undefined -fno-sanitize-recover=undefined -DS3_LIVE=1 -DS3_TRAIN=1
-include $(TR_OBJ:.o=.d)
$(TR_OUT)/%.o: %.c
	mkdir -p $(@D)
	gcc $(TR_FLAGS) -MMD -MP -c $< -o $@
$(TR_OUT)/peer: $(TR_OBJ)
	gcc $(TR_FLAGS) -no-pie $^ -lm -o $@
.PHONY: live-train-test
live-train-test: $(TR_OUT)/peer
	mkdir -p build/live/lessons
	python3 ble/tests/live_train_test.py $< > build/live/lessons/protocol.log
	cat build/live/lessons/protocol.log
