/* SPDX-License-Identifier: GPL-3.0-only */
#pragma once
#include <stdint.h>

/* CPU0 foreground only, with the XIP window open. No MIDI or audio writes.
 * train_context reports physical held keys, a base note (255 for drums)
 * and a zero-based track. Caller stops on leaving the keyboard page. */
int train_context(uint8_t *base,uint8_t *track,uint32_t *held);
int train_active(void);
void train_stop(void);
void train_edges(uint32_t down,uint32_t up);
void train_lights(uint32_t *now,uint32_t *next,uint8_t *oct);

/* Private to the authenticated LIVE dispatcher. See TRAIN.md. */
void train_pump(uint32_t ticks,uint32_t ticks_per_us);
int train_command(const uint8_t *q,unsigned n,uint8_t *r,unsigned *len);

uint16_t train_clock(void);       /* elapsed device ms, modulo 65536 */
unsigned train_mix(uint8_t *reply);  /* musical foreground, max 17 bytes */
