/* SPDX-License-Identifier: GPL-3.0-only
 * The firmware's one interrupt (irq.c): fn called 4000 times a second (3.3) (from RAM: it runs during a save too). */
#pragma once
#include <stdint.h>
void irq_start(void (*fn)(void));
#ifdef S3_RF_SOLO
/* Cold radio boot enters with CPU interrupts off. Do not clear any
 * interrupt latches again when adding the music timer to that session.
 * A failed handoff leaves CPU interrupts off for the fault handler. */
void irq_reset_sources(void);
int irq_start_with_radio(void (*fn)(void));
#endif
uint32_t irq_ticks(void);
void irq_off(void), irq_on(void);
