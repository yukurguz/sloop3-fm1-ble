# make -j6 -f Makefile -f ble/tests/live_set.mk build/live/continuous/android/set/peer
# Keep the LIVE and TRAIN regression peers intact.
override TR_OUT := build/live/continuous/android/set
include ble/tests/live_train.mk
TR_FLAGS += -DS3_SET=1
