/* SPDX-License-Identifier: GPL-3.0-only
 * Real SLOOP serializer, parser and store. Reuse the NOR fixture from the
 * stock tests. All projects are synthetic and only live in this process. */
#include <assert.h>
#include "../../app/live_store.h"
#define main stock_store_main
#include "../../tests/store_test.c"
#undef main

static uint8_t scratch[LIVE_STORE_SCRATCH];
static uint32_t protected_bank, bad_read, header_bytes = 24;
static int torn, yields, retries, stuck_erase;
static void check_write(uint32_t a, uint32_t n)
{
    assert(!busy_left && a >= STORE_BASE && a + n <= STORE_BASE + 2 * STORE_PBANK);
    assert(!protected_bank || a + n <= protected_bank || a >= protected_bank + STORE_PBANK);
}
static int nor_read(uint32_t a, void *d, uint32_t n)
{
    assert(!busy_left && a >= STORE_BASE && a + n <= STORE_BASE + 2 * STORE_PBANK);
    assert(!((uintptr_t)d & 3u) && !(n & 3u));
    if (bad_read == a) { bad_read = 0; return -1; }
    return f_read(a, d, n);
}
static int nor_erase(uint32_t a)
{
    check_write(a, 4096);
    assert(!(a & 4095));
    if (stuck_erase) { busy_left = 5; return 0; } /* simulated timeout/reset */
    return f_erase(a);
}
static int nor_write(uint32_t a, const void *d, uint32_t n)
{
    check_write(a, n);
    assert(n && n <= 256 && !(a & 255u));
    if (live_store_active() && !(a & 4095u) && n == 24 && header_bytes < n) {
        memcpy(fl + a, d, header_bytes);
        torn++;
        return -1;
    }
    return f_prog(a, d, n);
}
static const store_flash flash = { nor_read, nor_erase, nor_write, f_busy };
static void tick_audio(void) { assert(!busy_left); yields++; }
static void erase_all(void)
{
    memset(fl, 255, sizeof fl);
    ops = erases = busy_left = 0;
    cut_at = -1;
    bad_read = protected_bank = 0;
    store_init(&flash);
    store_yield = project_yield = tick_audio;
}
static uint32_t small(uint8_t *out, int pitch)
{
    static seq_hist h;
    seq_init(&Q1, 44100, 100, &h);
    snd_init(&S1, fx1, 0);
    seq_step_toggle(&Q1, 2, 3, pitch, 80);
    seq_lock_set(&Q1, 2, 3, SP_E0, 255);
    seq_lock_set(&Q1, 2, 3, SEQ_LK_DLY, 91);
    int n = project_save(&Q1, &S1, 0, out, STORE_PMAX);
    assert(n > 512 && n <= 3840);
    return (uint32_t)n;
}
static uint32_t na, nb;
static void latest(const uint8_t *d, uint32_t n)
{
    uint32_t at, len, crc;
    assert(store_proj_find(&at, &len, &crc) == 0);
    assert(len == n && crc == crc_of(d, n) && !memcmp(fl + at, d, n));
    protected_bank = at < STORE_BASE + STORE_PBANK ? STORE_BASE : STORE_BASE + STORE_PBANK;
}
static void seed(void)
{
    erase_all();
    assert(!save_proj(a_, na, crc_of(a_, na), 1024));
    latest(a_, na);
}
/* Put bursts that cross page boundaries, withholding service until the
 * ring applies backpressure. Never retry an accepted packet. */
static int receive(const uint8_t *d, uint32_t n, uint32_t stride)
{
    uint32_t off = 0;
    for (int i = 0; i < 10000; i++) {
        while (!busy_left && off < n) {
            uint32_t m = n - off < stride ? n - off : stride;
            int r = live_store_write(off, d + off, m);
            if (r == 1) { retries++; break; }
            assert(!r);
            off += m;
        }
        int r = live_store_step();
        if (r == 1 || r == 3) continue;
        assert(!busy_left);
        if (r == 4) assert(off == n && store_proj_given() == n);
        return r;
    }
    assert(!"stalled ring");
    return -1;
}
static int publish(void)
{
    assert(!live_store_check() && !live_store_commit());
    assert(live_store_commit() < 0);
    live_store_abort();                     /* too late: header authorised */
    assert(live_store_active());
    int r;
    do r = live_store_step(); while (r == 1);
    assert(!busy_left && !live_store_active());
    return r;
}
static void nominal(void)
{
    uint32_t len, crc;
    erase_all();
    assert(live_store_info(&len, &crc) == 1);
    assert(live_store_get(0, got, 1) < 0);
    assert(live_store_begin(scratch, 15, 0, 0) < 0);
    assert(live_store_begin(scratch, STORE_PMAX+1, 0, 0) < 0);
    seed();
    assert(!live_store_info(&len, &crc) && len == na && crc == crc_of(a_, na));
    for (uint32_t i = 0; i < len; i += 17) assert(!live_store_get(i, got+i, len-i < 17 ? len-i : 17));
    assert(!memcmp(got, a_, na));
    assert(live_store_get(~0u, got, 17) < 0 && live_store_get(len-1, got, 2) < 0);
    assert(live_store_get(0, got, 257) < 0 && live_store_get(0, got, 0) < 0);
    assert(!live_store_begin(scratch, nb, crc_of(b_, nb), 1));
    assert(live_store_get(0, got, 1) < 0 && live_store_info(&len, &crc) < 0);
    assert(live_store_begin(scratch, 50, 0, 1) < 0);
    assert(live_store_write(1, a_, 1) < 0 && live_store_write(0, a_, ~0u) < 0);
    assert(!live_store_write(0, a_, 1) && live_store_write(0, a_, 1) < 0);
    live_store_abort();
    assert(!live_store_active());
    assert(!live_store_begin(scratch, nb, crc_of(b_, nb), 1));
    assert(receive(b_, nb, 16) == 4);
    assert(live_store_commit() < 0 && !live_store_check());
    int before = ops;
    for (int i = 0; i < 20; i++) assert(live_store_step() == 4);
    assert(ops == before && !store_proj_prep());
    assert(store_proj_begin(100, 0, 0) < 0 && store_sounds_begin(b_, 100) < 0);
    assert(store_raw_begin(0xA0000u, 0, b_, 100, 1) < 0);
    latest(a_, na);
    live_store_abort();                      /* CRC valid, no approval */
    latest(a_, na);
    assert(!live_store_begin(scratch, nb, crc_of(b_, nb), 1));
    assert(receive(b_, nb, 15) == 4 && publish() == 2);
    assert(store_proj_given() == nb && !memcmp(fl + store_proj_target(), b_, nb));
    latest(b_, nb);
    assert(erases == 0 && retries > 0);
    puts("LIVE store: unaligned backup, order, flow control, editor/save exclusion, cancel and retry OK");
}
static void failures(void)
{
    seed();
    uint32_t at, len, crc;
    assert(!store_proj_find(&at, 0, 0));
    bad_read = at;
    assert(live_store_info(&len, &crc) == -1);
    bad_read = STORE_BASE;
    assert(live_store_begin(scratch, nb, 0, 0) < 0 && !live_store_active());
    bad_read = STORE_BASE + STORE_PBANK;
    assert(live_store_begin(scratch, nb, 0, 1) < 0);
    assert(!live_store_begin(scratch, nb, crc_of(b_, nb)^1u, 1));
    assert(receive(b_, nb, 16) == -2 && !live_store_active());
    assert(!live_store_begin(scratch, nb-1, crc_of(b_, nb-1), 1));
    assert(receive(b_, nb-1, 16) == 4 && live_store_check() < 0);
    assert(live_store_commit() < 0);
    live_store_abort();
    assert(!live_store_begin(scratch, nb, crc_of(b_, nb), 1));
    assert(receive(b_, nb, 17) == 4);
    bad_read = store_proj_target();
    assert(live_store_check() < 0 && live_store_commit() < 0);
    live_store_abort();
    /* An embedded header must not become visible to the scanner via an
     * unapproved data page, even if the sender disconnects mid-file. */
    memset(got, 0, 5120); memcpy(got + 4096 - 256, "GBP3", 4);
    assert(!live_store_begin(scratch, 5120, crc_of(got, 5120), 1));
    assert(receive(got, 5120, 16) < 0 && !live_store_active());
    latest(a_, na);
    memset(fl + STORE_BASE + STORE_PBANK, 0x55, STORE_PBANK);
    stuck_erase = 1;
    int before = ops;
    assert(!live_store_begin(scratch, nb, crc_of(b_, nb), 0));
    assert(receive(b_, nb, 16) < 0 && !live_store_active() && ops == before);
    stuck_erase = 0;
    latest(a_, na);
    puts("LIVE store: I/O faults, CRC mismatch, malformed file, embedded sector header and stalled erase rejected");
}
static void cuts(void)
{
    int attempted = 0;
    for (int cut = 0; cut < 200; cut++) {
        seed();
        memset(fl + STORE_BASE + STORE_PBANK, 0x55, STORE_PBANK);
        cut_at = ops + cut;
        assert(!live_store_begin(scratch, nb, crc_of(b_, nb), 0));
        int r = receive(b_, nb, 16);
        if (r == 4) r = publish();
        assert(r == 2 || r == -1);
        store_init(&flash);
        if (r == 2) { latest(b_, nb); break; }
        latest(a_, na);
        attempted++;
    }
    assert(attempted == (int)((nb + 255) / 256) + 2);
    for (header_bytes = 0; header_bytes < 24; header_bytes++) {
        seed();
        assert(!live_store_begin(scratch, nb, crc_of(b_, nb), 1));
        assert(receive(b_, nb, 16) == 4 && publish() == -1);
        store_init(&flash);
        latest(a_, na);
    }
    assert(torn == 24);
    printf("LIVE store: %d operation cuts, %d torn headers, previous project intact\n", attempted, torn);
}
static void repeated(void)
{
    seed();
    int i;
    for (i = 0; i < 30; i++) {
        const uint8_t *p = (i&1) ? a_ : b_;
        uint32_t n = (i&1) ? na : nb;
        int r = live_store_begin(scratch, n, crc_of(p, n), 1);
        if (r == -3) break;
        assert(!r && receive(p, n, (uint32_t)i + 1) == 4 && publish() == 2);
        latest(p, n);
    }
    assert(i == 25 && erases == 0 && !live_store_active());
    int guard = 100;
    while (store_proj_prep()) { while (f_busy()) {} assert(--guard > 0); }
    assert(store_proj_ready() && erases == 13);
    latest(b_, nb);
    assert(!live_store_begin(scratch, na, crc_of(a_, na), 1));
    assert(receive(a_, na, 256) == 4 && publish() == 2);
    latest(a_, na);
    assert(erases == 13);
    printf("LIVE store: %d changes on PLAY with no erase, STOP prep and next change OK\n", i);
}
static void large(void)
{
    seed();
    max_tests();
    assert(!fails);
    int n = project_save(&Q1, &S1, &X1, whole, sizeof whole);
    assert(n > 48000 && n <= (int)STORE_PMAX);
    assert(!live_store_begin(scratch, n, crc_of(whole, n), 1));
    int y = yields;
    assert(receive(whole, n, 16) == 4 && publish() == 2);
    assert(yields > y && erases == 0);
    latest(whole, n);
    uint32_t len, crc;
    assert(!live_store_info(&len, &crc) && len == (uint32_t)n);
    for (uint32_t i = 0; i < len; i += 17) assert(!live_store_get(i, got+i, len-i < 17 ? len-i : 17));
    assert(!memcmp(got, whole, len));
    printf("LIVE store: %d-byte project through %u bytes of scratch, backup equals source\n", n, LIVE_STORE_SCRATCH);
}

/* Comparing with saved_crc must not flatten live locks, even if a callback
 * advances the pattern between serializing its patch and its mixer. */
static float base[SEQ_NTRK][GB_NPARAM], mix[SEQ_NTRK][6];
static uint8_t held[SEQ_NTRK];
static int toggle;
static void patch_locks(void)
{
    int on = toggle++ & 1;
    for (int t = 0; t < SEQ_NTRK; t++) {
        gb_track *k = &S1.trk[t];
        gb_smooth *param[] = { &k->level, &k->pan, &k->send_cho, &k->send_dly, &k->send_rev, &k->filt };
        held[t] = on ? 63 : 0;
        Q1.t[t].lock_step = on ? 3 : -1;
        for (int j = 0; j < 6; j++) {
            mix[t][j] = 0.05f * (j + 1);
            param[j]->tgt = on ? 0.92f : mix[t][j];
        }
        k->patch.p[SP_E0] = on ? 0.87f : base[t][SP_E0];
    }
}
static void locked_crc(void)
{
    project_extra x = {0};
    for (int t = 0; t < SEQ_NTRK; t++)
        memcpy(base[t], S1.trk[t].patch.p, sizeof base[t]);
    patch_locks();                             /* base values, no locks */
    int n = project_save(&Q1, &S1, &x, got, STORE_PMAX);
    assert(n > 0);
    uint32_t good = crc_of(got, n), measured;
    patch_locks();                             /* all six mix targets + a patch parameter */
    x.live_tag = PROJECT_LIVE_TAG;
    x.live_base = base; x.live_mix = mix; x.live_held = held;
    x.live_bpm = Q1.bpm; Q1.bpm += 1.25f;
    assert(project_part(&Q1, &S1, &x, got, 0, 0, &measured) == n && measured == good);
    assert(Q1.bpm == x.live_bpm + 1.25f && Q1.t[2].lock_step == 3 && held[2] == 63 &&
           S1.trk[2].patch.p[SP_E0] == 0.87f && S1.trk[2].send_dly.tgt == 0.92f);
    project_yield = patch_locks;
    assert(project_part(&Q1, &S1, &x, got, 0, STORE_PMAX, &measured) == n && measured == good);
    assert(crc_of(got, n) == good);
    project_yield = tick_audio;
    base[2][SP_E0] += 0.037f;
    assert(project_part(&Q1, &S1, &x, got, 0, 0, &measured) == n && measured != good);
    puts("LIVE store: playback locks, callbacks and external clock drift preserve saved CRC; real edit detected");
}

int main(void)
{
    setbuf(stdout, NULL);
    na = small(a_, 50);
    nb = small(b_, 74);
    locked_crc();
    nominal();
    failures();
    cuts();
    repeated();
    large();
    puts("PASS");
    return 0;
}
