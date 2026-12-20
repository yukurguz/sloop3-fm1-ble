# Use with make -f Makefile -f ble/pc.mk build/ble/sim_peer
BT_SRC = ble/tests/sim.c ble/transfer.c app/store.c app/project.c app/psound.c app/xbank.c seq/seq.c $(ENGINE)
build/ble/sim_peer: $(BT_SRC) tests/store_test.c ble/mailbox.h ble/transfer.h build/ble/stack/ble_att.c
	gcc -O1 -g -std=c11 -Wno-unused-function -ffp-contract=off -fno-omit-frame-pointer -no-pie -fsanitize=address,undefined -fno-sanitize-recover=undefined -Ibuild/ble/stack $(BT_SRC) -lm -o $@
