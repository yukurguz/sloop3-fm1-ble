# PC only. In a private translation unit observe each retained store in
# start() and boot_flash(). All hardware calls go to the twin or test doubles.
ST_PROFILE ?= stages
ST_OUT = build/studio/bt-$(ST_PROFILE)/boot
ST_MODES = normal calibration bluetooth saved watchdog
ST_SRC = $(filter-out host/twin.c,$(TWINSRC)) ble/live_transfer.c ble/live_train.c app/live_store.c
ST_FLAGS = $(TWFLAGS) -fno-sanitize-recover=undefined -fno-pie -no-pie -I$(ST_OUT) -Ifw \
    -DS3_RF_STAGES -DS3_RF_SOLO -DS3_RF_GATE -DS3_RF_BOOT -DS3_LIVE -DS3_SET -DS3_TRAIN
ifneq ($(filter break core core-dual,$(ST_PROFILE)),)
ST_FLAGS += -DS3_RF_BREAK
ST_WRAP = -Wl,--wrap=slice_scan_all,--wrap=slice_scan_poll,--wrap=gfx_text_c
ST_MODES += users early-reset scan-reset irq-reset
endif
ifneq ($(filter core core-dual,$(ST_PROFILE)),)
ST_FLAGS += -DS3_RF_CORE
ST_WRAP += -Wl,--wrap=cpu1_start,--wrap=cpu1_run,--wrap=cpu1_wait,--wrap=cpu1_stop,--wrap=cpu1_core_id,--wrap=snd_render_voices
ST_MODES += core-run core-thread core-reset core-settings core-music core-minute
ifeq ($(ST_PROFILE),core-dual)
ST_FLAGS += -DS3_RF_CORE_DUAL
ST_MODES += core-busy core-timeout core-wait-reset core-worker-reset core-join-reset
endif
endif
ST_OBJ = $(ST_SRC:%.c=$(ST_OUT)/%.o)
-include $(ST_OBJ:.o=.d) $(ST_OUT)/boot.d
$(ST_OUT)/%.o: %.c
	@mkdir -p $(@D)
	@gcc $(ST_FLAGS) -MMD -MP -c $< -o $@
$(ST_OUT)/boot.o: ble/tests/live_stages.c fw/main.c
	@mkdir -p $(@D)
	@sed 's/^#define BT_STEP(n) (bt_stage = (n))$$/#define BT_STEP(n) (bt_stage = (n), observe_stage(n))/' fw/main.c > $(ST_OUT)/boot.inc
	@gcc $(ST_FLAGS) -MMD -MP -c $< -o $@
$(ST_OUT)/test: $(ST_OUT)/boot.o $(ST_OBJ)
	@gcc $(ST_FLAGS) $(ST_WRAP) $^ -lm -o $@
.PHONY: live-stages
live-stages: $(ST_OUT)/test
	@for mode in $(ST_MODES); do \
	    timeout 60 $< $$mode $(ST_OUT)/../target $(ST_OUT)/synthetic.banks || exit 1; done
