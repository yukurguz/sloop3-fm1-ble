/* SPDX-License-Identifier: GPL-3.0-only
 * Host test for the pre-radio DMA drain. The fake ALNK reports a pending
 * half until acknowledged, just like hal/fm1/audio.c. No actual audio I/O. */
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define COLD
#define HALF_FRAMES 256u
#define WORDS (HALF_FRAMES * 2u)
static uint32_t lsb = 60, half_ticks = 348160, t_half;

enum fault { NORMAL, FROZEN, DUPLICATE, LATE_SECOND, FLIP_FIRST, FLIP_SECOND,
             FLIP_CLEAR, MISSED_CYCLE, FAULT_COUNT };
static enum fault fault;
static uint32_t origin, elapsed, due;
static unsigned playing, pending, acks, mask, polls, flipped;
static int32_t ring[2 * WORDS + 2];

#define CHECK(x) do { if (!(x)) { \
    fprintf(stderr, "live_silence case=%d line=%d elapsed=%u acks=%u: %s\n", \
            (int)fault, __LINE__, elapsed, acks, #x); exit(1); \
} } while (0)

static int32_t *half(unsigned index) { return ring + 1 + index * WORDS; }
static int32_t sample(unsigned i) { return i & 1u ? -(int32_t)(i+1) : (int32_t)(i+1); }

uint32_t time_ticks(void)
{
    CHECK(++polls < 100000u); /* fail a missing deadline without hanging CI */
    elapsed += 4u * lsb;
    return origin + elapsed;
}

int audio_half_free(void)
{
    CHECK(++polls < 100000u);
    if (!pending && fault != FROZEN && elapsed >= due) {
        if (fault != DUPLICATE || !acks) playing ^= 1u;
        pending = 1;
    }
    return (int)pending;
}

int audio_playing_half(void) { return (int)playing; }

int32_t *audio_free_half(void)
{
    CHECK(pending);
    int32_t *p = half(playing ^ 1u);
    /* DMA switches while the caller is servicing the old free pointer. */
    if (!flipped && ((fault == FLIP_FIRST && !acks) || (fault == FLIP_SECOND && acks == 1))) {
        flipped = 1;
        playing ^= 1u;
    }
    return p;
}

void audio_half_done(void)
{
    CHECK(pending);
    if (!flipped) {
        unsigned free_index = playing ^ 1u;
        for (unsigned i = 0; i < WORDS; i++) {
            CHECK(half(free_index)[i] == 0);
            /* The first service must not overwrite the playing half. */
            if (!acks) CHECK(half(playing)[i] == sample(1 + playing * WORDS + i));
        }
        mask |= 1u << free_index;
    }
    acks++;
    pending = 0;
    due = elapsed + (fault == LATE_SECOND ? 1000000u * lsb : half_ticks);
}

static void *drain_memset(void *dst, int c, size_t n)
{
    CHECK(pending && dst == half(playing ^ 1u) && !c && n == WORDS * sizeof(int32_t));
    void *result = memset(dst, c, n);
    if (acks == 1 && (fault == FLIP_CLEAR || fault == MISSED_CYCLE)) {
        /* Interrupt latency at the end of the clear. A whole ring can go
         * by while the half index still looks unchanged on the next read. */
        flipped = 1;
        elapsed += half_ticks;
        if (fault == FLIP_CLEAR) playing ^= 1u;
        else elapsed += half_ticks;
    }
    return result;
}

#define memset drain_memset
#include "../../fw/live_silence.h"
#undef memset

static void run(enum fault mode, unsigned initial, uint32_t start)
{
    fault = mode;
    playing = initial;
    t_half = origin = start;
    elapsed = pending = polls = mask = acks = flipped = 0;
    due = half_ticks;
    for (unsigned i = 0; i < 2 * WORDS + 2; i++) ring[i] = sample(i);

    int ok = live_silence();
    CHECK(ring[0] == sample(0) && ring[2 * WORDS + 1] == sample(2 * WORDS + 1));
    CHECK(elapsed < 1000000u * lsb);
    CHECK(ok == (mode == NORMAL));
    if (ok) {
        CHECK(acks == 2 && mask == 3 && !pending);
        for (unsigned i = 1; i <= 2 * WORDS; i++) CHECK(ring[i] == 0);
        if (start > UINT32_MAX - half_ticks) CHECK(start + elapsed < start);
    } else if (mode == FROZEN) {
        CHECK(!acks);
        for (unsigned i = 1; i <= 2 * WORDS; i++) CHECK(ring[i] == sample(i));
    } else if (mode == DUPLICATE || mode == LATE_SECOND) {
        CHECK(mask == (1u << initial));
        for (unsigned i = 0; i < WORDS; i++)
            CHECK(half(initial ^ 1u)[i] == sample(1 + (initial ^ 1u) * WORDS + i));
    } else {
        CHECK(flipped);
    }
}

int main(void)
{
    unsigned count = 0;
    for (int mode = NORMAL; mode < FAULT_COUNT; mode++)
        for (unsigned initial = 0; initial < 2; initial++)
            for (unsigned wrap = 0; wrap < 2; wrap++) {
                run((enum fault)mode, initial, wrap ? UINT32_MAX - half_ticks / 2u : 1234u);
                count++;
            }
    printf("PASS pre-radio DMA silence: %u cases, both halves, wrap, freeze, duplicate, timeout, flips\n", count);
    return 0;
}
