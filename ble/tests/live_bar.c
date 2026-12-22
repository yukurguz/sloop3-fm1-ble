/* SPDX-License-Identifier: GPL-3.0-only
 * Host-only LIVE bar gate tests. The actual sequencer, external MIDI clock,
 * project reader and DSP run here. No radio, DMA or flash timing model. */
#include "../../fw/live_bar.h"
#include "../../app/project.h"
#include "../../hal/fm1/fm1.h"
#include <assert.h>
#include <stdio.h>
#include <string.h>

#define RATE ((float)AUDIO_RATE_NUM / AUDIO_RATE_DEN)
#define TICK (1u << 16)
static seq_t q, ref;
static live_bar gate;
static int starts[128], stops[128];
static gb_sound s;
static int16_t fx[GB_FX_MEM], punch[GB_PUNCH_MEM];
static uint8_t projects[2][STORE_PMAX];
static int size[2];

static void on(seq_t *p, int t, int n, int v)
{
    starts[n]++;
    if (p->user) snd_note_on(&s, GB_OWNER(OWN_SEQ, t), t, n, (v & 127) / 127.0f);
}

static void off(seq_t *p, int t, int n)
{
    stops[n]++;
    if (p->user) snd_note_off(&s, GB_OWNER(OWN_SEQ, t), t, n);
}

static void reset(float tempo)
{
    seq_init(&q, RATE, tempo, NULL);
    q.note_on = on; q.note_off = off;
    live_bar_cancel(&gate);
    memset(starts, 0, sizeof starts); memset(stops, 0, sizeof stops);
}

static void edge_test(void)
{
    reset(122);
    assert(seq_add(&q, 0, 0, 12, 69, 110));
    assert(seq_add(&q, 0, SEQ_BAR - 1, 12, 62, 90));
    seq_play(&q, 1);
    /* No ready file when the bar goes by. A late confirmation must never
     * start the new project in the middle of the bar. */
    seq_advance_by(&q, LIVE_BAR_SPAN);
    seq_advance_by(&q, TICK + 5);
    assert(!live_bar_due(&gate, &q) && starts[69] == 2);
    live_bar_arm(&gate, &q);
    seq_advance_by(&q, live_bar_limit(&gate, &q, LIVE_BAR_SPAN - TICK - 6));
    assert(!live_bar_due(&gate, &q) && starts[62] == 1);
    seq_advance_by(&q, live_bar_limit(&gate, &q, 7 * TICK));
    assert(q.pos == 2u * LIVE_BAR_SPAN && live_bar_due(&gate, &q));
    assert(starts[62] == 2 && starts[69] == 2);
    for (int i = 0; i < 400; i++) live_bar_advance(&gate, &q, GB_BLOCK);
    assert(q.pos == 2u * LIVE_BAR_SPAN && starts[69] == 2);
    /* A failed commit unfreezes the old project and emits its downbeat once. */
    live_bar_cancel(&gate);
    for (int i = 0; i < 4; i++) live_bar_advance(&gate, &q, GB_BLOCK);
    assert(starts[69] == 3 && !live_bar_due(&gate, &q));
    puts("late data, fractional last tick, delayed commit, cancel at gate: OK");
}

static void stop_test(void)
{
    reset(90);
    live_bar_arm(&gate, &q);
    assert(live_bar_due(&gate, &q) && !q.playing);
    live_bar_cancel(&gate);
    seq_play(&q, 1);
    seq_advance_by(&q, LIVE_BAR_SPAN - TICK);
    live_bar_arm(&gate, &q);
    seq_play(&q, 0); live_bar_stopped(&gate);
    assert(live_bar_due(&gate, &q));
    /* MIDI STOP and START can both arrive between two polls. */
    seq_play(&q, 1);
    seq_advance_by(&q, live_bar_limit(&gate, &q, LIVE_BAR_SPAN - TICK));
    assert(!live_bar_due(&gate, &q));
    seq_advance_by(&q, live_bar_limit(&gate, &q, TICK));
    assert(live_bar_due(&gate, &q) && q.tick == SEQ_BAR);
    seq_play(&q, 0); live_bar_stopped(&gate);
    live_bar_cancel(&gate);
    assert(!live_bar_due(&gate, &q) && !q.playing);
    puts("idle, STOP, STOP/START in one poll, stop at boundary: OK");
}

static void internal_test(void)
{
    const float bpm[] = {30, 59.9f, 100, 127.3f, 168, 240, 300};
    for (unsigned trial = 0; trial < sizeof bpm / sizeof *bpm; trial++) {
        reset(bpm[trial]);
        seq_set_len(&q, 0, 7); seq_set_div(&q, 0, SEQ_DIV_32);
        q.switch_now = 1;   /* a short track never changes the global bar */
        seq_play(&q, 1); ref = q;
        for (int i = 0; i < 30000; i++) {
            if (i == 3 || i == 100) live_bar_arm(&gate, &q);
            if (i == 19) live_bar_cancel(&gate);   /* disconnected */
            if (i == 600) { seq_set_bpm(&q, 118.5f); seq_set_bpm(&ref, 118.5f); }
            seq_advance(&ref, GB_BLOCK);
            live_bar_advance(&gate, &q, GB_BLOCK);
            if (ref.pos >= LIVE_BAR_SPAN) break;
            assert(!live_bar_due(&gate, &q));
            assert(q.pos == ref.pos && q.tick == ref.tick);
        }
        assert(live_bar_due(&gate, &q) && q.pos == LIVE_BAR_SPAN);
        assert(q.tick == SEQ_BAR);
    }
    puts("internal clock 30..300 BPM, tempo change, disconnect, odd loop length: OK");
}

static void external_test(int src)
{
    reset(125);
    assert(seq_add(&q, 0, 0, 30, 72, 100));
    seq_play(&q, 1);
    midi_clock k; mclk_init(&k, 1); mclk_start(&k);
    uint32_t now = UINT32_MAX - 170000u;  /* 32-bit timer wraps mid-song */
    for (int i = 0; i < 96; i++) {
        mclk_pulse(&k, now, src);
        if (i == 35) live_bar_arm(&gate, &q);
        live_bar_external(&gate, &q, &k, now + 19999u, 2 * TICK);
        assert(!live_bar_due(&gate, &q));
        now += 20000u;
    }
    /* The external pulse for this downbeat is late. Interpolation never
     * invents it. Once it arrives our render block straddles the line. */
    live_bar_external(&gate, &q, &k, now + 4000u, 2 * TICK);
    assert(q.pos < LIVE_BAR_SPAN && !live_bar_due(&gate, &q));
    now += 5000u;
    mclk_pulse(&k, now, src);
    live_bar_external(&gate, &q, &k, now + 900u, TICK);
    assert(k.done == 96u * TICK && q.pos == LIVE_BAR_SPAN);
    assert(live_bar_due(&gate, &q) && starts[72] == 1);
    for (int i = 0; i < 4; i++) {
        now += 20000u; mclk_pulse(&k, now, src);
        live_bar_external(&gate, &q, &k, now, TICK);
        assert(q.tick == SEQ_BAR && k.done == 96u * TICK);
    }
    seq_play(&q, 0); live_bar_cancel(&gate); seq_play(&q, 1);
    /* Resume without resetting the clock. Catch up in bounded increments. */
    for (int i = 0; i < 16; i++) live_bar_external(&gate, &q, &k, now, TICK / 4);
    assert(k.done == 100u * TICK && q.tick == 64 && starts[72] == 2);
    live_bar_arm(&gate, &q);
    assert(!mclk_alive(&k, now + 500001u));
    for (int i = 0; i < 2000 && !live_bar_due(&gate, &q); i++)
        live_bar_advance(&gate, &q, GB_BLOCK);
    assert(q.pos == LIVE_BAR_SPAN && live_bar_due(&gate, &q));
    printf("%s clock, wrap, late pulse, 4 held pulses, bounded catch-up, lost clock: OK\n",
           src == MIDI_FROM_USB ? "USB" : "TRS");
}

static int render(void)
{
    int32_t out[GB_BLOCK * 2];
    int nonzero = 0;
    live_bar_advance(&gate, &q, GB_BLOCK);
    snd_render(&s, out);
    for (int i = 0; i < GB_BLOCK * 2; i++) {
        assert(out[i] >= -8388608 && out[i] <= 8388607);
        nonzero |= out[i] != 0;
    }
    return nonzero;
}

static void audio_test(void)
{
    /* A sustained voice across the line makes an unintended mute visible.
     * Projects alternate tempos. Verify real note-on/off and project reads. */
    for (int i = 0; i < 2; i++) {
        reset(i ? 165 : 100); snd_init(&s, fx, punch);
        gb_patch_set(&s.trk[0].patch, SP_ATK, 0);
        gb_patch_set(&s.trk[0].patch, SP_SUS, 127);
        gb_patch_set(&s.trk[0].patch, SP_REL, 20);
        q.t[0].gate = 150;
        assert(seq_add(&q, 0, 0, SEQ_BAR - 1, 50 + 7 * i, 120));
        size[i] = project_save(&q, &s, NULL, projects[i], STORE_PMAX);
        assert(size[i] > 0 && !project_check(projects[i], size[i]));
    }
    reset(100); snd_init(&s, fx, punch); q.user = &s;
    int blocks = 0, silent = 0;
    for (int pass = 0; pass < 8; pass++) {
        int i = pass % 2, note = 50 + 7 * i;
        assert(!project_load(&q, &s, NULL, projects[i], size[i]));
        assert(!q.playing && q.bpm == (i ? 165 : 100));
        assert(starts[50] == stops[50] && starts[57] == stops[57]);
        live_bar_cancel(&gate); seq_play(&q, 1);
        for (int block = 0; block < 2500 && !live_bar_due(&gate, &q); block++) {
            if (block == 180) live_bar_arm(&gate, &q);
            int sound = render();
            if (block > 4) { blocks++; silent += !sound; }
        }
        assert(live_bar_due(&gate, &q) && q.pos == LIVE_BAR_SPAN);
        assert(starts[note] == pass / 2 + 1);
        for (int j = 0; j < 4; j++) assert(render());   /* audio still renders at hold */
        assert(starts[note] == pass / 2 + 1);
    }
    seq_play(&q, 0); live_bar_cancel(&gate);
    for (int j = 0; j < 512; j++) render();
    assert(!snd_voices(&s) && !silent);
    printf("DSP: 8 bars alternating two projects, %d sustained blocks, %d silent before gate, no stuck voice\n", blocks, silent);
    puts("No wall-clock flash/DMA timing or firmware quiet interval simulated here.");
}

int main(void)
{
    _Static_assert(sizeof(live_bar) == 4, "gate RAM budget");
    edge_test(); stop_test(); internal_test();
    external_test(MIDI_FROM_USB); external_test(MIDI_FROM_TRS);
    audio_test();
    return 0;
}
