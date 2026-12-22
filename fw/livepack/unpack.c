/* SPDX-License-Identifier: GPL-3.0-only
 * Boot-time raw LZMA1, fixed lc=3 lp=1 pb=1. Only one stream, a linear
 * dictionary (the output), and the model in a range checked against the
 * application's .bss in build.sh. _start clears it after successful decoding.
 * No library, heap, hardware I/O or dependencies on the unpacked application.
 * LZMA format reference: Igor Pavlov's public domain LZMA SDK, C/LzmaDec.c.
 */
#include <stdint.h>

/* The first 0x2dc bytes in XIP include the existing entry and small helpers. */
#define EARLY __attribute__((section(".stubc"), noinline))

/* 12 states, 2 position states. Probabilities use 11 fractional bits. */
enum {
    MATCH = 0, SHORT = MATCH + 24,
    REP = SHORT + 24, R0 = REP + 12, R1 = R0 + 12, R2 = R1 + 12,
    LEN = R2 + 12, LEN_SIZE = 2 + 2 * 16 + 256,
    SLOT = LEN + 2 * LEN_SIZE, SPEC = SLOT + 4 * 64,
    ALIGN4 = SPEC + 128, LIT = ALIGN4 + 16,
    NPROB = LIT + 16 * 768
};
typedef struct {
    const uint8_t *p, *end;
    uint32_t range, code, bad;
    uint16_t prob[NPROB];
} Model;

#ifndef LIVE_OUT
#define LIVE_OUT ((uint8_t *)(uintptr_t)0x01c30000u)
#define LIVE_MODEL ((Model *)(uintptr_t)LIVE_BSS)
_Static_assert(sizeof(Model) == 26748, "unexpected target model layout");
_Static_assert(sizeof(Model) <= LIVE_BSS_SIZE, "not enough boot scratch RAM");
#endif

static EARLY void norm(Model *m)
{
    if (m->range < (1u << 24)) {
        if (m->p == m->end) { m->bad = 1; return; }
        m->range <<= 8;
        m->code = (m->code << 8) | *m->p++;
    }
}

static EARLY unsigned bit(Model *m, unsigned i)
{
    norm(m);
    uint32_t p = m->prob[i], bound = (m->range >> 11) * p;
    if (m->code < bound) {
        m->range = bound;
        m->prob[i] = (uint16_t)(p + ((2048 - p) >> 5));
        return 0;
    }
    m->range -= bound;
    m->code -= bound;
    m->prob[i] = (uint16_t)(p - (p >> 5));
    return 1;
}

static EARLY unsigned tree(Model *m, unsigned base, unsigned limit)
{
    unsigned x = 1;
    while (x < limit) x = 2 * x + bit(m, base + x);
    return x - limit;
}

static EARLY unsigned length(Model *m, unsigned base, unsigned parity)
{
    if (!bit(m, base)) return 2 + tree(m, base + 2 + parity * 8, 8);
    if (!bit(m, base + 1)) return 10 + tree(m, base + 18 + parity * 8, 8);
    return 18 + tree(m, base + 34, 256);
}

/* Offsets are zero based until the end marker (0xffffffff) is ruled out. */
static EARLY uint32_t distance(Model *m, unsigned len)
{
    unsigned slot = tree(m, SLOT + 64 * (len >= 5 ? 3 : len - 2), 64);
    if (slot < 4) return slot;
    unsigned n = (slot >> 1) - 1;
    uint32_t x = 2 + (slot & 1);
    unsigned base;
    if (slot < 14) {
        base = SPEC + (x << n) - slot;
    } else {
        while (n > 4) {
            norm(m);
            m->range >>= 1;
            unsigned b = m->code >= m->range;
            if (b) m->code -= m->range;
            x = (x << 1) | b;
            n--;
        }
        base = ALIGN4;
    }
    unsigned index = 1;
    x <<= n;
    for (unsigned j = 0; j < n; j++) {
        unsigned b = bit(m, base + index);
        index = index * 2 + b;
        x |= b << j;
    }
    return x;
}

static int decode(Model *m, uint8_t *out, uint32_t len)
{
    uint32_t at = 0, r0 = 1, r1 = 1, r2 = 1, r3 = 1;
    unsigned state = 0;
    while (!m->bad) {
        unsigned odd = at & 1, index = 2 * state + odd;
        if (!bit(m, MATCH + index)) {
            if (at == len) return 1;
            unsigned ctx = (odd << 3) | (at ? out[at - 1] >> 5 : 0);
            unsigned base = LIT + 768 * ctx, symbol = 1;
            /* A matching literal uses the previous match until its first
             * differing bit. r0 was checked when that match was copied. */
            unsigned same = state >= 7, prev = same ? out[at - r0] : 0;
            while (symbol < 256) {
                unsigned expected = (prev >> 7) & 1;
                unsigned extra = same ? 256 * (1 + expected) : 0;
                unsigned b = bit(m, base + extra + symbol);
                if (b != expected) same = 0;
                prev <<= 1;
                symbol = 2 * symbol + b;
            }
            out[at++] = (uint8_t)symbol;
            state = state < 4 ? 0 : state - (state < 10 ? 3 : 6);
            continue;
        }

        unsigned count;
        if (!bit(m, REP + state)) {
            count = length(m, LEN, odd);
            uint32_t dist = distance(m, count);
            if (dist == UINT32_MAX) {
                norm(m);
                return m->bad || count != 2 || at != len || m->p != m->end || m->code;
            }
            r3 = r2; r2 = r1; r1 = r0; r0 = dist + 1;
            state = state < 7 ? 7 : 10;
        } else {
            count = 0;
            if (!bit(m, R0 + state)) {
                if (!bit(m, SHORT + index)) count = 1;
            } else {
                uint32_t next = r1;
                if (bit(m, R1 + state)) {
                    next = r2;
                    if (bit(m, R2 + state)) { next = r3; r3 = r2; }
                    r2 = r1;
                }
                r1 = r0;
                r0 = next;
            }
            state = state < 7 ? (count ? 9 : 8) : 11;
            if (!count) count = length(m, LEN + LEN_SIZE, odd);
        }
        if (r0 > at || count > len - at) return 1;
        do { out[at] = out[at - r0]; at++; } while (--count);
    }
    return 1;
}

static EARLY uint32_t word(const uint8_t *p)
{
    return p[0] | (uint32_t)p[1] << 8 | (uint32_t)p[2] << 16 | (uint32_t)p[3] << 24;
}

/* Same two word sums as fw/unpack.c. Check the input too, before decoding. */
static EARLY int good(const uint8_t *p, uint32_t n, const uint8_t *want)
{
    uint32_t a = 0, b = 0;
    for (; n; n -= 4, p += 4) {
        a = a * 0x01000193u + word(p);
        a ^= a >> 15;
        b = (b ^ a) * 0x9e3779b1u;
    }
    return a == word(want) && b == word(want + 4);
}

int xip_unpack(const uint8_t *s, const uint8_t *end)
{
    if (end - s < 24) return 1;
    uint32_t len = word(s), n = word(s + 4);
    uint32_t padded = (uint32_t)(end - s - 24);
    const uint8_t *data = s + 24;
    if (len != LIVE_LEN || n < 5 || n > padded || padded - n > 3 || (padded & 3)) return 2;
    if (!good(data, padded, s + 16) || data[0]) return 3;
    Model *m = LIVE_MODEL;
    m->range = UINT32_MAX;
    m->code = m->bad = 0;
    m->p = data + 5;
    m->end = data + n;
    for (unsigned i = 1; i < 5; i++) m->code = (m->code << 8) | data[i];
    for (unsigned i = 0; i < NPROB; i++) m->prob[i] = 1024;
    if (decode(m, LIVE_OUT, len)) return 4;
    return good(LIVE_OUT, len, s + 8) ? 0 : 5;
}
