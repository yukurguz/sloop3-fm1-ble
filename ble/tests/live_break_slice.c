/* SPDX-License-Identifier: GPL-3.0-only
 * PC regression for BT Break. Compare the two firmware schedules using the
 * real bank, parser, IMA scanner and SLICE voices. No radio or USB drivers. */
#include "../../engine/engine.h"
#include "../../engine/sample.h"
#include "../../engine/slice.h"
#include <assert.h>
#include <stdio.h>
#include <string.h>

/* sample.c asks for an immediate drain only on the host. Suppress exactly
 * those calls. Explicit drains below run the unmodified scanner. */
static unsigned deferred;
void __wrap_slice_scan_all(void) { ++deferred; }
void __real_slice_scan_all(void);
extern const gb_engine gb_eng_slice;
const gb_engine *const gb_engines[] = { &gb_eng_slice };

enum { MAX_N = (SMP_USR_SIZE - 512) * 2, BLOCKS = 48 };
static _Alignas(4) uint8_t slot[SMP_NUSR][SMP_USR_SIZE];
static const uint8_t *image[SMP_NUSR];
static int zones[SMP_NUSR], sliced[SMP_NUSR];
static uint32_t lengths[SMP_NUSR];
static unsigned pairs, rescans, voices;

/* Positive sizes create one IMA zone. -2 to -16 create that many zones. */
enum { ABSENT = -1, ERASED = -26, VERSION = -27, COUNT = -28, OVERLAP = -17,
       SHORT_ZONE = -18, BAD_INDEX = -19, TRUNCATED = -20, BAD_RATE = -21,
       BAD_RANGE = -22, BAD_MAGIC = -23, BAD_LENGTH = -24, EMPTY = -25 };
static void fixture(int k, int size, int seed)
{
    uint8_t *s = slot[k];
    image[k] = size == ABSENT ? NULL : s;
    zones[k] = sliced[k] = lengths[k] = 0;
    memset(s, size == ERASED ? 255 : 0, SMP_USR_SIZE);
    if (size == ABSENT || size == ERASED) return;

    int nz = size <= -2 && size >= -16 ? -size : size > 0 ? 1 : 2;
    memcpy(s, "FSMP", 4);
    s[4] = 1; s[6] = (uint8_t)nz; s[8] = 'A' + k;
    uint32_t bytes = 0;
    for (int i = 0; i < nz; i++) {
        uint32_t n = size > 0 ? size : 65 + 83 * k + 211 * i;
        if (i && size == SHORT_ZONE) n = 63;
        smp_zone z = { .off = bytes, .n = n, .le = n - 1, .rate = 16384u << k,
                       .root16 = 960, .lo = i * 128 / nz, .hi = (i + 1) * 128 / nz - 1 };
        if (i && size == OVERLAP) z.off = 0;
        if (i && size == BAD_INDEX) z.idx = 89;
        if (i && size == BAD_RATE) z.rate = 0;
        if (i && size == BAD_RANGE) z.le = n;
        memcpy(s + 32 + 28 * i, &z, sizeof z);
        bytes += (n + 1) / 2;
    }
    assert(bytes <= SMP_USR_SIZE - 512);
    uint32_t x = 1 + seed * 7 + k;
    for (uint32_t j = 0; j < bytes; ++j) {
        x = x * 1664525u + 1013904223u;
        /* Sparse hits, noise, silence and alternating steps. */
        switch ((2 * seed + k) % 4) {
        case 0: s[512 + j] = j % 1800 < 6 ? 0xf7 : 0; break;
        case 1: s[512 + j] = (uint8_t)(x >> 24); break;
        case 2: break;
        case 3: s[512 + j] = j & 1 ? 0x83 : 0x9a; break;
        }
    }
    if (size == VERSION) s[4] = 2;
    if (size == COUNT) s[6] = 17;
    if (size == EMPTY) s[6] = 0;
    if (size == BAD_MAGIC) s[0] = 0;
    if (size == TRUNCATED) --bytes;
    if (size == BAD_LENGTH) bytes = SMP_USR_SIZE;
    memcpy(s + 16, &bytes, sizeof bytes);
    if (size > 0 || (size <= -2 && size >= SHORT_ZONE)) {
        zones[k] = nz;
        sliced[k] = nz > 1 && size != OVERLAP && size != SHORT_ZONE ? nz : 0;
        if (sliced[k]) lengths[k] = 2 * bytes;
        else lengths[k] = size < 0 ? 65 + 83 * k : size < 64 ? 0 : size;
    }
    assert(smp_user_head_ok(s) == zones[k]);
}

static void check_material(int has_bank)
{
    assert(!slice_scan_poll());
    if (has_bank) assert(slc_tabs[0].len == 32000 && slc_tabs[0].non > 1);
    else assert(!slc_tabs[0].len && slc_tabs[0].non == 255 && slice_zone(0) == -1);
    for (int src = 0; src < SLC_SRCS; ++src) {
        if (!src && !has_bank) continue;
        const slc_tab *t = &slc_tabs[src];
        if (src) {
            int k = src - 1, base = SMP_USR | (k << 5);
            assert(smp_user_nz(k) == zones[k]);
            assert(slice_zone(src) == (zones[k] ? base : -1));
            assert(t->len == lengths[k] && t->brk == sliced[k]);
            if (!zones[k]) { assert(t->non == 255); continue; }
            assert(smp_zone_data(base) == slot[k] + 512);
            for (int i = 0; i < zones[k]; ++i) {
                const smp_zone *z = smp_zone_of(base | i);
                assert(!memcmp(z, slot[k] + 32 + i * 28, sizeof *z));
                assert(smp_find(smp_nsets() + k, z->lo) == (base | i));
            }
            if (!t->len) { assert(t->non == 0); continue; }
            if (t->brk) { assert(t->non == t->brk); continue; }
        }
        assert(t->non && t->non <= SLC_AUTO && !t->on[0]);
        for (int i = 1; i < t->non; i++)
            assert(t->on[i] > t->on[i-1] && t->on[i] * 4u < t->len);
        for (int i = 0; i < SLC_GRID; i++) assert(t->grid[i] >> 16 <= 88);
    }
}

static void boot(const uint8_t *bank, int has_bank, int early)
{
    assert(!slice_scan_poll());
    memset(slc_tabs, 0xa5, sizeof slc_tabs); /* identical unused bytes in both runs */
    deferred = 0;
    smp_bank_set(bank);
    assert(smp_bank_ok() == has_bank && (smp_break_zone() >= 0) == has_bank);
    assert(deferred == (unsigned)has_bank);
    assert(!slc_tabs[0].len);
    if (early) __real_slice_scan_all(); /* before the radio */
    assert(slc_tabs[0].len == (early && has_bank ? 32000 : 0));
    slc_tab br;
    memcpy(&br, slc_tabs, sizeof br);
    unsigned calls = has_bank;
    for (int k = 0; k < SMP_NUSR; ++k) {
        smp_user_scan(k, image[k]);
        calls += !!zones[k];
        assert(deferred == calls && !slc_tabs[k+1].len);
        assert(!memcmp(&br, slc_tabs, sizeof br));
    }
    __real_slice_scan_all();
    if (early) assert(!memcmp(&br, slc_tabs, sizeof br));
    check_material(has_bank);
}

/* Render the same notes across every source, division (including AUTO),
 * mode and direction. Keep enough blocks to complete even a 162816-sample
 * backwards seek. Compare entire blocks, including silence and endings. */
static void compare_voices(int early, int seed)
{
    static float reference[SLC_SRCS][5][3][2][BLOCKS][GB_BLOCK];
    int audible = 0;
    for (int src = 0; src < SLC_SRCS; ++src)
    for (int div = 0; div < 5; ++div)
    for (int mode = 0; mode < 3; ++mode)
    for (int rev = 0; rev < 2; ++rev) {
        gb_patch p = { .p = { src / 4.f, div / 4.f, (seed % 32) / 31.f, mode / 2.f,
                              mode / 2.f, rev, rev ? 1.f : .75f, .85f } };
        gb_voice v = { .state = V_ON, .note = 48 + (seed + div * 5 + mode * 2 + rev) % 27 };
        gb_mod m = { .pitch = v.note };
        gb_eng_slice.start(&v, &p, 1);
        for (int b = 0; b < BLOCKS; ++b) {
            float out[GB_BLOCK];
            if (b == BLOCKS - 3) {
                v.state = V_REL;
                gb_eng_slice.release(&v, &p);
            }
            gb_eng_slice.render(&v, &p, &m, out);
            float *ref = reference[src][div][mode][rev][b];
            if (early) assert(!memcmp(ref, out, sizeof out));
            else memcpy(ref, out, sizeof out);
            for (int i = 0; i < GB_BLOCK; ++i)
                if (out[i] > .0001f || out[i] < -.0001f) audible = 1;
        }
        if (early) ++voices;
    }
    assert(audible);
}

int main(void)
{
    static const int cases[][4] = {
        {ABSENT, ABSENT, ABSENT, ABSENT},
        {ERASED, VERSION, COUNT, EMPTY},
        {BAD_INDEX, TRUNCATED, BAD_RATE, BAD_RANGE},
        {BAD_MAGIC, BAD_LENGTH, 1, 63},
        {64, 8191, 8192, 8193},
        {32000, 32001, MAX_N - 1, MAX_N},
        {-2, -3, -4, -5},
        {-7, -8, -12, -16},
        {OVERLAP, SHORT_ZONE, -16, 65537},
        {ABSENT, 162001, -8, TRUNCATED},
    };
    _Static_assert(sizeof(smp_zone) == 28 && SMP_NUSR == 4, "FSMP layout");
    assert(smp_bank_load("assets/samples.bin"));
    __real_slice_scan_all();
    const uint8_t *bank = gb_bank;
    gb_tables_init();
    _Alignas(4) uint8_t bad_bank[sizeof(smp_head)] = {0};
    for (int k = 0; k < SMP_NUSR; ++k) fixture(k, 8192 + k, k);
    for (int bad = 0; bad <= 1; ++bad) {
        slc_tab reference[SLC_SRCS];
        boot(bad ? bad_bank : NULL, 0, 0);
        memcpy(reference, slc_tabs, sizeof reference);
        boot(bad ? bad_bank : NULL, 0, 1);
        assert(!memcmp(reference, slc_tabs, sizeof reference));
    }
    for (unsigned c = 0; c < sizeof cases / sizeof cases[0]; ++c)
    for (int r = 0; r < SMP_NUSR; ++r) {
        int seed = c * 4 + r;
        for (int k = 0; k < SMP_NUSR; ++k) fixture(k, cases[c][(k+r)%4], seed);
        slc_tab reference[SLC_SRCS];
        boot(bank, 1, 0);
        memcpy(reference, slc_tabs, sizeof reference);
        compare_voices(0, seed);
        boot(bank, 1, 1);
        assert(!memcmp(reference, slc_tabs, sizeof reference));
        compare_voices(1, seed);
        ++pairs;
        for (int k = 0; k < SMP_NUSR; ++k) {
            smp_user_scan(k, image[k]);
            if (lengths[k] > 8192 && !sliced[k]) assert(slice_scan_poll());
            smp_user_drop(k);
            __real_slice_scan_all();
            assert(!slc_tabs[k+1].len && slice_zone(k+1) == -1);
            smp_user_scan(k, image[k]);
            __real_slice_scan_all();
            check_material(1);
            assert(!memcmp(reference, slc_tabs, sizeof reference));
            ++rescans;
        }
        slice_scan(0);
        assert(slice_scan_poll());
        slice_scan(0);
        __real_slice_scan_all();
        assert(!memcmp(reference, slc_tabs, sizeof reference));
    }
    printf("PASS BREAK %u samples, %u hits; %u paired boots + missing and invalid banks, %zu bytes each (all SLICE tables), "
           "%u USR drop/rescans, %u voices x %u blocks bit-identical\n",
           slc_tabs[0].len, slc_tabs[0].non, pairs, sizeof slc_tabs, rescans, voices, BLOCKS);
    return 0;
}
