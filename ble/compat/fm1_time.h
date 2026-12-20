/* SPDX-License-Identifier: GPL-3.0-only
 * SLOOP's free-running T0, not fble's T4. Loader requires a 60 MHz LSB. */
#pragma once
#include <stdint.h>
#define FM1_TICKS_PER_US 60u
static inline uint32_t fm1_ticks(void) { return *(volatile uint32_t *)0x10404u; }
static inline void fm1_delay_us(uint32_t us) {
    uint32_t t=fm1_ticks();
    while (fm1_ticks()-t<us*FM1_TICKS_PER_US) {}
}
