# From the repository root:
# make -j6 -f Makefile -f ble/tests/live_scene.mk live-scene-test
SCENE_OUT = build/live/scene
SCENE_SRC = ble/tests/live_scene.c app/project.c app/store.c app/live_store.c app/psound.c seq/seq.c $(ENGINE)
SCENE_OBJ = $(SCENE_SRC:%.c=$(SCENE_OUT)/%.o)
SCENE_FLAGS = -std=c11 -O1 -g -ffp-contract=off -Wall -Wextra -Wno-unused-parameter -fno-omit-frame-pointer -fsanitize=address,undefined -fno-sanitize-recover=undefined -DS3_LIVE=1
SCENE_FLAGS += -DS3_SET
-include $(SCENE_OBJ:.o=.d)
$(SCENE_OUT)/%.o: %.c ble/tests/live_scene.mk
	@mkdir -p $(@D)
	@gcc $(SCENE_FLAGS) -MMD -MP -c $< -o $@
$(SCENE_OUT)/test: $(SCENE_OBJ)
	@gcc $(SCENE_FLAGS) -no-pie $^ -lm -o $@
.PHONY: live-scene-test
live-scene-test: $(SCENE_OUT)/test
	$< > $(SCENE_OUT)/test.log
	cat $(SCENE_OUT)/test.log
