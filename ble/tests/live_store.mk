# From the repository root:
# make -j6 -f Makefile -f ble/tests/live_store.mk live-store-test
LS_OUT = build/live/store
LS_SRC = ble/tests/live_store.c app/live_store.c app/store.c app/project.c app/psound.c app/xbank.c seq/seq.c $(ENGINE)
LS_OBJ = $(LS_SRC:%.c=$(LS_OUT)/%.o)
LS_FLAGS = -std=c11 -O1 -g -ffp-contract=off -Wall -Wextra -Wno-unused-parameter -fno-omit-frame-pointer -fsanitize=address,undefined -fno-sanitize-recover=undefined -DS3_LIVE=1
-include $(LS_OBJ:.o=.d)
$(LS_OUT)/%.o: %.c
	@mkdir -p $(@D)
	@gcc $(LS_FLAGS) -MMD -MP -c $< -o $@
$(LS_OUT)/test: $(LS_OBJ)
	@gcc $(LS_FLAGS) -no-pie $^ -lm -o $@
.PHONY: live-store-test
live-store-test: $(LS_OUT)/test
	$< > $(LS_OUT)/test.log
	cat $(LS_OUT)/test.log
