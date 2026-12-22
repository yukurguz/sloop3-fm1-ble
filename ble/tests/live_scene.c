/* SPDX-License-Identifier: GPL-3.0-only
 * Compare a normal SLOOP load with a prepared first loop and a second
 * pass while the music advances. No files, peripherals or BLE stack. */
#include <assert.h>
#include <stdio.h>
#include <string.h>
#include "../../app/project.h"
#include "../live_transfer.h"

typedef struct {
    seq_t q;
    seq_hist hist;
    gb_sound s;
    int16_t fx[GB_FX_MEM];
    project_extra x;
    psounds ps;
    seq_pat keep[SEQ_NTRK];
} music;

static music src, normal, fast;
static project_scene scene;
static uint8_t file[STORE_PMAX], left[STORE_PMAX], right[STORE_PMAX];
static uint32_t length, crc;
static unsigned reads, fail_read, callbacks, comparisons, tests;
static unsigned raw, packed, slots[SEQ_NTRK];

static int fetch(uint32_t off, void *dst, uint32_t n)
{
    uint32_t end = (length + 255u) & ~255u;
    assert(off < end && n <= end - off);
    if (++reads == fail_read) return -1;
    memcpy(dst, file + off, n);
    return 0;
}
static int checked(void)
{
    return crc32_ieee(0, file, length) == crc && !project_load_from(0, 0, 0, fetch, length, 1);
}
static void init(music *a)
{
    memset(a, 0, sizeof *a);
    seq_init(&a->q, 44100, 115.0f, &a->hist);
    snd_init(&a->s, a->fx, 0);
    a->x.ps = &a->ps;
    a->x.keep = a->keep;
}
static void old_project(music *a)
{
    init(a);
    for (int t = 0; t < SEQ_NTRK; t++) {
        for (int i = 0; i < SEQ_NPAT; i++) {
            seq_pat *p = &a->q.t[t].pat[i];
            p->steps = 7; p->n = p->nlock = 1;
            p->ev[0] = (seq_ev){ 1, 94, 11, 64, 0, 1 };
            p->lk[0] = (seq_lock){ 0, SP_E4, 3 };
        }
        a->q.t[t].cur = 6;
        a->q.t[t].next = 7;
    }
    a->hist.n_undo = 1;
    a->q.song_n = 2; a->q.song_play = 1;
    a->q.song_len = 12;
}
/* The part of fw/main.c load_after that fills omitted slots. */
static void inherited(music *a)
{
    for (int t = 0; t < SEQ_NTRK; t++) {
        int cur = a->q.t[t].cur;
        for (int i = 0; i < SEQ_NPAT; i++) if (i != cur && !(a->x.ps_mask[t] & (1u << i)))
            ps_copy(&a->ps, t, cur, i);
    }
}
static void defaults(music *a)
{
    for (int t = 0; t < SEQ_NTRK; t++) {
        int cur = a->q.t[t].cur;
        gb_patch *p = &a->s.trk[t].patch;
        if (!a->x.pscur_got[t]) ps_take(&a->ps, t, cur, p, p->p, a->x.preset16[t]);
        a->ps.cur[t] = (uint8_t)cur;
        if (!a->x.keep_got[t]) a->keep[t] = a->q.t[t].pat[cur];
    }
    inherited(a);
}
static void events(seq_pat *p, unsigned id, int use_raw)
{
    p->n = SEQ_PATEV; p->nlock = SEQ_LOCKS; p->steps = SEQ_MAXSTEPS;
    for (int e = 0; e < SEQ_PATEV; e++) {
        if (use_raw) {
            p->ev[e] = (seq_ev){ e * 93, 50000 + e, (e & 1 ? 90 : 15) + id % 10,
                                  e % 127 + 1, SEQ_NOFILL, 2 | SEQ_FREE };
        } else {
            p->ev[e] = (seq_ev){ e / 2 * SEQ_TPS, 94, 40 + (id + e) % 24, 100, SEQ_ALWAYS, 1 };
        }
    }
    for (int i = 0; i < SEQ_LOCKS; i++)
        p->lk[i] = (seq_lock){ i * 4, (i & 1) ? SP_E0 : SEQ_LK_PAN, i * 3 + id };
}
/* Shapes: 0 empty, 1 sparse, 2 mixed packing, 3 raw maximum. */
static void fixture(int shape, int start)
{
    init(&src);
    src.q.bpm = shape == 3 ? 300.0f : shape == 0 ? 30.0f : 87.5f + start;
    src.q.swing = 19;
    src.s.rev_fb = 0.69f; src.s.dly_fb = 0.51f;
    src.s.dust = 0.17f; src.s.duck = 0.9f;
    src.x.dly_div = 6; src.x.fade = 11; src.x.home[29] = 42;
    src.x.tex[4] = 20; src.x.fxv[0] = 35; src.x.midi[4] = 1;
    /* Format 17 has 8 track headers, but only 5 sequencer tracks. */
    for (int t = 0; t < 8; t++) {
        gb_track *k = &src.s.trk[t];
        gb_patch_default(&k->patch, t == PS_DRUM ? ENG_DRUM : t == 1 ? ENG_FM : ENG_VA);
        k->patch.p[SP_E0] = 0.05f * (t+1);
        k->patch.dtune[0] = t - 4;
        k->patch.dmute = 1u << t;
        sm_set(&k->level, (1+t)*0.1f); sm_set(&k->filt, (t-5)*0.1f);
        sm_set(&k->pan, (t+1)*0.07f); sm_set(&k->send_dly, 0.16f);
        sm_set(&k->send_rev, 0.39f); sm_set(&k->send_cho, 0.42f);
        if (t >= SEQ_NTRK) continue;
        seq_track *tr = &src.q.t[t];
        tr->cur = (start+3*t) % SEQ_NPAT;
        tr->gate = 30*t+10; tr->quant = t*25; tr->swing = t;
        tr->div = t; tr->mute = t == 4;
        src.x.preset[t] = src.x.preset16[t] = t + 1;
        src.x.strum[t] = -20 + t; src.x.vlead[t] = t & 1;
        src.x.arp[t][2] = 2; src.x.harm[t][4] = 60 + t;
        ps_fill(&src.ps, t, tr->cur, &k->patch, k->patch.p, t + 1);
        if (!shape) continue;
        for (int p = 0; p < SEQ_NPAT; p++) {
            seq_pat *pat = &tr->pat[p];
            if (shape >= 2) {
                events(pat, t*SEQ_NPAT+p, shape == 3 || (p & 1));
                src.ps.s[t][p].p[2] = 31 + p;
                if (t == PS_DRUM) src.ps.d[p].dtune[3] = p - 5;
            } else if (p == tr->cur && t == 0) {
                pat->steps = 1; pat->n = 1;
                pat->ev[0] = (seq_ev){ 0, 94, 60, 100, SEQ_ALWAYS, 1 };
            } else if (p == 5 && t == 1) pat->steps = SEQ_MAXSTEPS;
        }
        src.keep[t] = tr->pat[tr->cur];
        if (shape >= 2) src.keep[t].ev[0].note++;
    }
    if (shape < 2) { src.x.keep = 0; src.x.ps = 0; }
    src.q.song_n = shape < 2 ? 0 : SEQ_SONG;
    src.q.song_len = src.q.song_n * 3;
    for (int i = 0; i < SEQ_SONG; i++) {
        seq_song_ev *e = &src.q.song[i];
        e->bar = i*3; e->mute = i & 31;
        for (int t = 0; t < SEQ_NTRK; t++) e->pat[t] = (i+t) % SEQ_NPAT;
    }
}
static uint32_t rd16(const uint8_t *d) { return d[0] | ((uint32_t)d[1] << 8); }
static void encode(void)
{
    memset(file, 0xff, sizeof file);
    int n = project_save(&src.q, &src.s, &src.x, file, sizeof file);
    assert(n > 0 && n <= (int)sizeof file);
    length = (uint32_t)n;
    assert(project_part(&src.q, &src.s, &src.x, 0, 0, 0, &crc) == n && checked());
    unsigned off = 9 + 8 * (4 + 4 * GB_NPARAM + 16 + 3), count = rd16(file + off);
    off += 2;
    for (unsigned i = 0; i < count; i++) {
        assert(off+10 <= length);
        const uint8_t *p = file + off;
        if (p[7]) packed++; else raw++;
        off += 10 + rd16(p+8) + 3*p[6];
    }
}
static void same_pattern(const seq_pat *a, const seq_pat *b)
{
    assert(a->n == b->n && a->steps == b->steps && a->nlock == b->nlock);
    assert(!memcmp(a->ev, b->ev, a->n * sizeof *a->ev));
    assert(!memcmp(a->lk, b->lk, a->nlock * sizeof *a->lk));
}
static void active(void)
{
    assert(normal.q.playing == fast.q.playing && normal.q.pos == fast.q.pos && normal.q.tick == fast.q.tick);
    assert(normal.q.bpm == fast.q.bpm && normal.q.swing == fast.q.swing && normal.q.rnd == fast.q.rnd);
    assert(!fast.q.song_play && !fast.q.song_rec);
    assert(!memcmp(normal.s.trk, fast.s.trk, sizeof normal.s.trk));
    assert(normal.s.dly_fb == fast.s.dly_fb && normal.s.rev_fb == fast.s.rev_fb);
    for (int t = 0; t < SEQ_NTRK; t++) {
        seq_track *a = &normal.q.t[t], *b = &fast.q.t[t];
        /* Includes cur, next, origin, sounding notes, ratchets and lock_step. */
        assert(!memcmp(&a->cur, &b->cur, sizeof *a - offsetof(seq_track, cur)));
        same_pattern(&a->pat[a->cur], &b->pat[b->cur]);
    }
    comparisons++;
}
static void advance(void)
{
    active();
    seq_advance_by(&normal.q, 11u << 16);
    seq_advance_by(&fast.q, 11u << 16);
    active();
    callbacks++;
}
static unsigned set_count;
static void compare_path(int ram)
{
    assert(checked());
    old_project(&normal); old_project(&fast);
    assert(!project_load_from(&normal.q, &normal.s, &normal.x, fetch, length, 0));
    defaults(&normal);
    uint8_t copy[LIVE_SET_MAX];
    if (ram) {
        set_count++;
        memcpy(copy,file,length);
        assert(!project_set_prepare(copy,length));
    } else {
        memset(&scene, 0xa5, sizeof scene);
        assert(!project_live_prepare(&scene, fetch, length));
    }
    unsigned before = reads;
    if (ram) assert(!project_set_start(&fast.q,&fast.s,&fast.x,copy,length));
    else assert(!project_live_activate(&fast.q, &fast.s, &fast.x, &scene));
    assert(reads == before);                  /* no NOR read on the downbeat */
    defaults(&fast);
    active();
    for (int t = 0; t < SEQ_NTRK; t++) slots[t] |= 1u << fast.q.t[t].cur;
    /* Imitate a sounding parameter lock and external clock after launch.
     * Rest must not reinstate the file's current sound or restart playback. */
    seq_play(&normal.q, 1); seq_play(&fast.q, 1);
    float saved = normal.s.trk[0].patch.p[SP_E0], tempo = normal.q.bpm;
    fast.s.trk[0].patch.p[SP_E0] = normal.s.trk[0].patch.p[SP_E0] = 0.777f;
    normal.q.bpm = fast.q.bpm = 115.75f;
    advance();
    project_yield = advance;
    if (ram) {
        assert(!project_set_rest(&fast.q,&fast.s,&fast.x,copy,length));
        assert(reads == before);
    } else assert(!project_live_rest(&fast.q, &fast.s, &fast.x, fetch, length));
    inherited(&fast);                         /* as in fw/live.inc */
    project_yield = 0;
    active();
    fast.s.trk[0].patch.p[SP_E0] = normal.s.trk[0].patch.p[SP_E0] = saved;
    normal.q.bpm = fast.q.bpm = tempo;
    assert(!fast.hist.n_undo && !fast.hist.n_redo);
    assert(normal.q.song_n == fast.q.song_n && normal.q.song_len == fast.q.song_len);
    assert(!memcmp(normal.q.song, fast.q.song, fast.q.song_n * sizeof *fast.q.song));
    for (int t = 0; t < SEQ_NTRK; t++) {
        same_pattern(&normal.keep[t], &fast.keep[t]);
        for (int p = 0; p < SEQ_NPAT; p++) same_pattern(&normal.q.t[t].pat[p], &fast.q.t[t].pat[p]);
    }
    assert(!memcmp(&normal.ps, &fast.ps, sizeof normal.ps));
    int a = project_save(&normal.q, &normal.s, &normal.x, left, sizeof left);
    int b = project_save(&fast.q, &fast.s, &fast.x, right, sizeof right);
    assert(a > 0 && a == b && !memcmp(left, right, a));
    tests++;
}
static void compare(void)
{
    compare_path(0);
    if (length <= LIVE_SET_MAX) compare_path(1);
}
static void set_patterns(void)
{
    for (int i=0; i<SEQ_NPAT; ++i) {
        fixture(1,i);
        src.x.keep=src.keep;
        src.x.ps=&src.ps;
        src.q.song_n=8; src.q.song_len=24;
        for (int t=0;t<SEQ_NTRK;t++) {
            int cur=src.q.t[t].cur;
            seq_pat *a=&src.q.t[t].pat[cur], *b=&src.q.t[t].pat[(cur+1)%SEQ_NPAT];
            events(a,t,t&1); events(b,t+1,!(t&1));
            a->n=26; b->n=32;
            src.keep[t]=*a;
            src.keep[t].ev[0].note++;
            src.ps.s[t][(cur+1)%SEQ_NPAT].p[2]=69;
            src.s.trk[t].patch.p[SP_E0]=0.4625f;
        }
        encode();
        assert(length<=LIVE_SET_MAX);
        compare_path(1);
    }
    for (uint32_t n=0;n<length;n++) assert(project_set_prepare(file,n)<0);
    printf("SET all starting slots, live locks, stored sounds, SONG and %u truncations OK\n",length);
}

static void shared_presets(void)
{
    fixture(1, 1);
    src.x.ps = &src.ps;
    src.x.keep = src.keep;
    /* The stored project has unsaved timbre edits. Other slots use the
     * stored current preset, not the different live value in the header. */
    src.s.trk[0].patch.p[SP_E0] = 0.91f;
    src.s.trk[PS_DRUM].patch.dtune[1] = 7;
    src.keep[0].ev[0].note = 70;
    encode(); compare();
    assert(fast.s.trk[0].patch.p[SP_E0] == 0.91f && fast.ps.s[0][3].p[SP_E0] == src.ps.s[0][3].p[SP_E0]);
    assert(fast.keep[0].ev[0].note == 70 && fast.ps.d[0].dtune[1] != 7);
    puts("Omitted sounds inherit the retained preset, not transient live edits");
}
static void page_ends(void)
{
    const unsigned tails[] = {0, 1, 254, 255};
    for (unsigned z = 0; z < sizeof tails / sizeof *tails; z++) {
        fixture(1, 0);
        seq_pat *p = &src.q.t[0].pat[0];
        p->steps = SEQ_MAXSTEPS;
        for (int j = 0; j < SEQ_LOCKS; j++) p->lk[j] = (seq_lock){ j, SP_E0, j };
        encode();
        /* A song entry uses 11 bytes and a lock uses 3. Vary both to
         * hit the exact end of the NOR reader's 256-byte cache. */
        unsigned target = tails[z], found = 0;
        for (int i = 0; !found && i <= SEQ_SONG; i++)
            for (int j = 0; j <= SEQ_LOCKS; j++) if ((length + 11*i + 3*j) % 256 == target) {
                src.q.song_n = i;
                src.q.song_len = 3*i;
                p->nlock = j; found = 1; break;
            }
        assert(found);
        encode(); assert(length % 256 == target); compare();
    }
    puts("NOR page boundaries (0, 1, 254, 255 trailing bytes) OK");
}
static void validation(void)
{
    fixture(2, 1); encode();
    file[4] = 16;
    assert(!checked());                         /* stale CRC */
    crc = crc32_ieee(0, file, length);
    assert(checked() && project_live_prepare(&scene, fetch, length) == 1);
    old_project(&normal);
    assert(!project_load_from(&normal.q, &normal.s, &normal.x, fetch, length, 0));
    file[4] = 17;
    uint32_t full = length;
    /* The scene deliberately omits this tail. The mandatory full parser
     * must reject each prefix even with an otherwise correct file CRC. */
    unsigned cuts = 1 + PS_BYTES + 5 + 8 * SEQ_PATEV + 3 * SEQ_LOCKS;
    for (unsigned i = 1; i <= cuts; i++) {
        length = full - i;
        crc = crc32_ieee(0, file, length);
        assert(!checked());
    }
    length = full;
    crc = crc32_ieee(0, file, length);
    assert(checked());
    printf("Stale CRC rejected, format 16 falls back, %u PS/keep truncations rejected before preparation\n", cuts);
}
static void read_errors(void)
{
    fixture(2, 2); encode();
    assert(checked());
    reads = 0;
    assert(!project_live_prepare(&scene, fetch, length));
    unsigned nr = reads;
    for (unsigned i = 1; i <= nr; i++) {
        reads = 0; fail_read = i;
        assert(project_live_prepare(&scene, fetch, length) < 0);
    }
    fail_read = 0;
    assert(!project_live_prepare(&scene, fetch, length));
    old_project(&fast);
    assert(!project_live_activate(&fast.q, &fast.s, &fast.x, &scene));
    defaults(&fast);
    reads = 0;
    assert(!project_live_rest(&fast.q, &fast.s, &fast.x, fetch, length));
    unsigned rest = reads;
    for (unsigned i = 1; i <= rest; i++) {
        old_project(&fast);
        assert(!project_live_activate(&fast.q, &fast.s, &fast.x, &scene));
        defaults(&fast);
        reads = 0; fail_read = i;
        int r = project_live_rest(&fast.q, &fast.s, &fast.x, fetch, length);
        if (r >= 0) fprintf(stderr, "Missed read error %u of %u during rest\n", i, rest);
        assert(r < 0);
    }
    fail_read = 0;
    printf("All %u prepare and %u rest page-read failures detected\n", nr, rest);
}
int main(void)
{
    setbuf(stdout, NULL);
    printf("LIVE scene size %zu bytes\n", sizeof scene);
    assert(sizeof scene <= STORE_MAX);
    fixture(0, 7); encode(); compare();
    fixture(1, 0); encode(); compare();
    puts("Empty and sparse patterns replacing an existing project OK");
    for (int i = 0; i < SEQ_NPAT; i++) {
        fixture(2, i); encode(); compare();
    }
    for (int t = 0; t < SEQ_NTRK; t++) assert(slots[t] == (1u << SEQ_NPAT) - 1u);
    assert(raw && packed);
    puts("All active slots, mixed packed/raw notes, locks, song, per-pattern sounds and retained edits OK");
    fixture(3, 5); encode(); compare();
    printf("Dense project %u bytes, %u patterns checked with %u live callbacks\n",
           length, tests*SEQ_NTRK*SEQ_NPAT, callbacks);
    shared_presets();
    page_ends();
    validation();
    read_errors();
    set_patterns();
    printf("SET vs normal: %u canonical projects identical, no flash reads at or after handoff\n",set_count);
    printf("PASS: %u projects, %u playback comparisons\n", tests, comparisons);
    return 0;
}
