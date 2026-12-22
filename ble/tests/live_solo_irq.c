/* SPDX-License-Identifier: GPL-3.0-only
 * Run the FM-1 interrupt setup on a PC. Only CPU masking, the assembly
 * entry and memory-mapped registers are modelled. No device access. */
#include <assert.h>
#include <stdio.h>
#include <string.h>
#include "../../hal/fm1/fm1.h"

#define S3_IRQ_MODEL 1
#define S3_RF_SOLO 1
static struct registers {
    uint32_t cfg[32], vec[128], clear, con, cnt, prd;
} hw, expected;
static unsigned enabled, masks, unmasks, clears, callbacks;

static uint32_t *source_word(uint32_t address)
{
    uint32_t offset = address - 0x1EEF100u;
    assert(!enabled && !(offset & 3u) && offset < sizeof hw.cfg);
    return &hw.cfg[offset / 4u];
}

static uint32_t *clear_latch(void)
{
    assert(!enabled);
    ++clears;  /* Even a write of the previous value must be detected. */
    return &hw.clear;
}

#undef REG32
#define REG32(a) (*source_word(a))
#define ICFG(n) REG32(0x1EEF100u + 4u * ((n) >> 3))
#define ILAT_CLR (*clear_latch())
#define VEC hw.vec
#define T5_CON hw.con
#define T5_CNT hw.cnt
#define T5_PRD hw.prd
#include "../../hal/fm1/irq.c"

static void on_tick(void)
{
    ++callbacks;
    assert((hw.con & 0x4000u) && irq_ticks() == callbacks);
}
void isr_tick(void) { irq_tick(); }
void irq_off(void) { ++masks; enabled = 0; }
void irq_on(void)
{
    /* All source changes and the handler must be visible before STI. */
    assert(!enabled && tick_fn == on_tick);
    assert(!memcmp(&hw, &expected, sizeof hw));
    ++unmasks;
    enabled = 1;
}

static void dirty_boot(void)
{
    memset(&hw, 0xff, sizeof hw);
    hw.clear = 0;
    for (unsigned i = 0; i < 128; ++i) hw.vec[i] = 0x10000u + 4u*i;
    expected = hw;
    memset(expected.cfg, 0, sizeof expected.cfg);
    expected.clear = 0xffu;
    enabled = 1;
    clears = masks = unmasks = callbacks = ticks = 0;
    tick_fn = NULL;
}

static void expect_timer(void)
{
    expected.cfg[7] = (expected.cfg[7] & 0x0fffffffu) | 0x30000000u;
    expected.vec[63] = (uint32_t)(uintptr_t)isr_tick;
    expected.con = 0x4019u;
    expected.cnt = 0;
    expected.prd = 1500;
}

static void check_tick(void)
{
    assert(enabled && unmasks == 1 && !irq_ticks() && !callbacks);
    for (unsigned n = 1; n <= 3; ++n) {
        hw.con &= ~0x4000u;
        isr_tick();
        assert(callbacks == n && irq_ticks() == n && hw.con == 0x4019u);
    }
}

static void radio_boot(unsigned rx, unsigned event)
{
    dirty_boot();
    enabled = 0;  /* RF entry is already inside CLI. */
    irq_reset_sources();
    assert(!enabled && masks == 1 && clears == 1 && !unmasks && !tick_fn);
    assert(!memcmp(&hw, &expected, sizeof hw));

    /* Set up radio vectors and nonzero priority bits in neighbouring
     * disabled fields. The only permitted latch clear has already run. */
    for (unsigned i = 0; i < 32; ++i) hw.cfg[i] = 0xaaaaaaaau;
    hw.cfg[3] = 0xaa0aaaaau | (rx << 20);
    hw.cfg[5] = 0xaa0aaaaau | (event << 20);
    hw.vec[29] = 0x1c30084u;
    hw.vec[45] = 0x1c30074u;
    hw.con = 0;
    expected = hw;
    enabled = 1;
}

int main(void)
{
    dirty_boot();
    expect_timer();
    irq_start(on_tick);
    assert(masks == 1 && clears == 1);
    check_tick();

    for (unsigned rx = 0; rx < 16; ++rx) {
        for (unsigned event = 0; event < 16; ++event) {
            radio_boot(rx, event);
            if (rx == 5 && event == 5) {
                expected.cfg[3] = expected.cfg[5] = 0xaa1aaaaau;
                expect_timer();
                assert(irq_start_with_radio(on_tick) == 1);
                check_tick();
            } else {
                assert(!irq_start_with_radio(on_tick));
                assert(!enabled && !unmasks && !tick_fn && !irq_ticks());
            }
            assert(masks == 2 && clears == 1);
            assert(!memcmp(&hw, &expected, sizeof hw));
        }
    }
    puts("PASS IRQ: normal/cold reset, BLE 2->0, no pending clear, vectors, TIMER5, 255 invalid pairs fail closed");
    return 0;
}
