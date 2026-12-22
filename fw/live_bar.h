/* SPDX-License-Identifier: GPL-3.0-only
 * LIVE gates the existing sequencer at the *next* 4/4 bar. Only arm a
 * validated project. The main loop owns the file, the swap and the reset.
 * Called from the render path too, including while flash XIP is off. */
#pragma once
#include "../seq/seq.h"
#include "../app/midi.h"

/* Ticks in the same Q16 units as seq_t.pos. One bar fits in 27 bits. */
typedef struct { uint32_t left; } live_bar;
#define LIVE_BAR_SPAN ((uint32_t)SEQ_BAR << 16)
#define LIVE_BAR_HOLD UINT32_MAX

static inline void live_bar_arm(live_bar *b, const seq_t *q)
{
    b->left = LIVE_BAR_SPAN - (uint32_t)(q->pos % LIVE_BAR_SPAN);
}

static inline void live_bar_cancel(live_bar *b) { b->left = 0; }

/* STOP resets the sequencer to zero. A stopped swap is immediately due.
 * If another START arrives first, wait a full bar on the new timeline. */
static inline void live_bar_stopped(live_bar *b)
{
    if (b->left) b->left = LIVE_BAR_SPAN;
}

static inline int live_bar_due(const live_bar *b, const seq_t *q)
{
    return b->left && (!q->playing || b->left == LIVE_BAR_HOLD);
}

/* seq_advance_by plays [old tick, new tick). Stop *at* the bar so the
 * outgoing project never emits its next downbeat, even on a block that
 * straddles the bar line. Do not call project/flash code from here. */
static inline uint64_t live_bar_limit(live_bar *b, const seq_t *q, uint64_t inc)
{
    if (!b->left) return inc;
    if (live_bar_due(b, q)) return 0;
    if (inc < b->left) { b->left -= (uint32_t)inc; return inc; }
    inc = b->left;
    b->left = LIVE_BAR_HOLD;
    return inc;
}

static inline void live_bar_advance(live_bar *b, seq_t *q, uint32_t frames)
{
    if (!b->left) { seq_advance(q, frames); return; }
    /* Identical fixed-point rounding to seq_advance, including tempo changes. */
    float tpf = q->bpm * 4.0f * (float)SEQ_TPS / 60.0f / q->rate;
    uint64_t inc = (uint64_t)(uint32_t)(tpf * 65536.0f + 0.5f) * frames;
    seq_advance_by(q, live_bar_limit(b, q, inc));
}

static inline void live_bar_external(live_bar *b, seq_t *q, midi_clock *clock,
                                     uint32_t now, uint64_t cap)
{
    /* The incoming clock advances in Q16 pulses (16 ticks/pulse). Limit
     * consumption too, so subsequent pulses can be caught up at the normal
     * bounded rate on resuming. No clock reset or synthetic MIDI START. */
    if (b->left) {
        if (live_bar_due(b, q)) return;
        uint32_t pulses = (b->left + 15u) / 16u;
        if (cap > pulses) cap = pulses;
    }
    uint64_t inc = mclk_advance(clock, now, cap) * 16u;
    seq_advance_by(q, live_bar_limit(b, q, inc));
}
