/* SPDX-License-Identifier: GPL-3.0-only
 * Test-only adapter for rf_handoff_check and the real LIVE mailbox.
 * This is included only by the generated Solo peer, never by firmware. */
#include <setjmp.h>
static jmp_buf fault_env;
static const char *reason;
static int masked;
static unsigned inject;
static int disconnect;
static uint32_t time_ticks(void) { return ticks; }
int live_radio_pending(void) { assert(masked); return pending; }
static void irq_off(void) {
    assert(!masked);
    if (disconnect) {
        disconnect=0;
        connection(0);
    }
    /* Race a one-tap request against the final mask. It arrived while
     * restricted, so the next pump must still answer LK_BUSY. */
    if (inject) {
        --inject;
        assert(slot_write((uint8_t[]){0,14,1},3));
    }
    masked=1;
}
static void irq_on(void) { assert(masked); masked=0; }
static _Noreturn void rf_stop(const char *why) {
    reason=why;
    longjmp(fault_env,1);
}
#define LIVE_CODE
#include "handoff.inc"
#undef LIVE_CODE

static const char *transition(uint32_t epoch,int finish,unsigned packets) {
    inject=packets;
    if (setjmp(fault_env)) {
        masked=0;
        return reason;
    }
    rf_handoff_check(epoch,finish);
    assert(!masked && !inject);
    if (packets) {
        const uint8_t *reply;
        assert(!pending && slot_read(&reply)==3 && !reply[0] &&
               reply[1]==14 && reply[2]==LK_BUSY);
    }
    return NULL;
}
#ifdef S3_RF_STAGES
static unsigned checks_left;
static uint32_t checkpoint_epoch;
static void checkpoint_or_pump(void) {
    if (!checks_left) { pump(); return; }
    /* A real Android heartbeat, then a savedCode probe. Each must be
     * serviced under the restrictions in effect when its packet arrived. */
    assert(live_pair_only && pending==2 && inbox[1]==(checks_left==2 ? 12 : 2));
    assert(!transition(checkpoint_epoch,0,0));
    const uint8_t *reply;
    assert(!pending && live_pair_only && live_pair_ready() && !live_quick());
    assert(slot_read(&reply)>=3 && reply[2]==(checks_left==2 ? LK_OK : LK_BUSY));
    --checks_left;
}
#endif
