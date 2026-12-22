/* SPDX-License-Identifier: GPL-3.0-only
 * gcc -DHOST -flto -fwhole-program -O1 -g -std=gnu11 -ffp-contract=off \
 *    -fsanitize=address,undefined -fno-sanitize-recover=all -fno-pie -no-pie \
 *    ble/tests/course_check.c seq/seq.c app/harmony.c -o build/course_check
 * build/course_check build/course.bin
 * Use the firmware globals and helpers, with no USB or radio. LTO removes
 * the unrelated hardware-dependent entry points. The OP17 payloads are
 * read back by android/tests/SloopCheckTest.java.
 */
#include <assert.h>
#include <stdio.h>
#include <string.h>
#include "../../host/twin.h"
#include "../../fw/main.c"
static uint64_t tw_ns_now(void) { return 0; }
void tw_charge(uint32_t ns) { (void)ns; }
#define LIVE_CODE
#include "../../fw/course.inc"

static gb_sound previous_sound;
static seq_t previous_seq;
static int packets;
static uint8_t envelope[19];

static void snapshot(FILE *out, int row)
{
    memcpy(&previous_sound, &S, sizeof S);
    memcpy(&previous_seq, &Q, sizeof Q);
    float own[NTRK][6];
    uint8_t held[NTRK];
    memcpy(own, mix_own, sizeof own);
    memcpy(held, mix_held, sizeof held);
    memset(envelope, 0xa5, sizeof envelope);
    uint8_t *r = envelope + 1;
    assert(course_read((uint8_t)row, r) == 17);
    assert(envelope[0] == 0xa5 && envelope[18] == 0xa5);
    if (row >= 128 && row != 255) {
        int t = POS[row & 127];
        assert(r[0] == (row | (is_drum(t) << 6) | (Q.t[t].cur << 3)));
    } else assert(r[0] == row);
    assert(!memcmp(&previous_sound, &S, sizeof S));
    assert(!memcmp(&previous_seq, &Q, sizeof Q));
    assert(!memcmp(own, mix_own, sizeof own));
    assert(!memcmp(held, mix_held, sizeof held));
    assert(fwrite(r, 1, 17, out) == 17);
    ++packets;
}

/* Real step entry on the five panel rows. Include an early first step
 * across the loop, plus every other offset attributed to the same cell. */
static void attack(int step, int key, int velocity)
{
    int note;
    if (is_drum(trk)) note = drum_note_of_key(white_key[key - 1]);
    else {
        uint8_t tones[5];
        harm_cfg scale = { .transpose = trk == 0 ? -24 : 0 };
        assert(harm_notes(&scale, white_key[key - 1], 0, 0, tones) == 1);
        note = tones[0];
    }
    seq_step_toggle(&Q, trk, step - 1, note, velocity);
}

static void grid(FILE *out)
{
    const seq_track *track = &Q.t[trk];
    assert(track->div == SEQ_DIV_16 && track->pat[track->cur].steps == 16);
    assert(seq_steps_per_bar(&Q, trk) == 16);
    snapshot(out, POS[trk]);
    snapshot(out, 128 + POS[trk]);
}

static void grids(FILE *out)
{
    seq_init(&Q, 44100, 100, 0);
    keys_map();
    const int engines[] = {ENG_VA, ENG_TRIO, ENG_FM, ENG_DRUM, ENG_VOICE};
    for (int t = 0; t < NTRK; t++) {
        mix_back(t);
        S.trk[t].patch.engine = (uint8_t)engines[t];
        arpc[t].mode = AM_OFF;
        Q.t[t].cur = (uint8_t)(t == 3 ? 0 : 7 - t);
    }
    trk = 3;                              /* kick, clap, hats, softer hits and swing */
    for (int i = 1; i <= 16; i += 4) attack(i, 1, 100);
    grid(out);
    attack(5, 4, 100); attack(13, 4, 100);
    grid(out);
    for (int i = 3; i <= 16; i += 4) attack(i, 5, 100);
    attack(4, 5, 70); attack(12, 5, 70);
    seq_set_swing(&Q, trk, 24);
    grid(out);
    trk = 0;                              /* bass two octaves down */
    attack(3, 3, 100); attack(7, 3, 70); attack(11, 2, 100); attack(15, 2, 70);
    grid(out);
    trk = 1;
    S.trk[trk].send_rev.tgt = 0.30f;
    for (int i = 3; i <= 7; i += 2) { attack(1, i, 100); attack(9, i-1, 100); }
    for (int i = 0; i < 6; i++) seq_ev_set(&Q, trk, i, -1, 6 * SEQ_TPS, -1, -1);
    grid(out);
    trk = 2;                              /* arp worksheet one octave higher */
    int keys[] = {10,12,14,12,9,11,13,11};
    for (int i = 0; i < 8; ++i) attack(2 * i + 1, keys[i], 100);
    grid(out);
    trk = 4;                              /* lead, step locks, delay */
    attack(2, 7, 100);
    seq_lock_set(&Q, trk, 1, SP_E0, 180);
    grid(out);
    attack(6, 7, 100); attack(10, 6, 100); attack(14, 4, 100);
    for (int i = 5; i < 16; i += 4) seq_lock_set(&Q, trk, i, SP_E0, 80 + i);
    seq_lock_set(&Q, trk, 13, SEQ_LK_DLY, 200);
    S.trk[trk].send_dly.tgt = 0.30f;
    S.trk[trk].level.tgt = 0.32f;
    grid(out);
    trk = 3;
    seq_copy(&Q, trk, 0, 1);
    seq_queue(&Q, trk, 1);
    grid(out);
    attack(8, 8, 100); attack(16, 8, 100); // RIM pickup
    grid(out);
    seq_queue(&Q, trk, 0);
    arpc[2].mode = AM_UP;
    snapshot(out, 2);
    seq_play(&Q, 1);
    snapshot(out, 255);
    seq_play(&Q, 0);
    seq_song_set_count(&Q, 3);
    assert(seq_song_set_len(&Q, 0, 2));
    assert(seq_song_set_len(&Q, 2, 2));
    for (int i = 0; i < 3; i++) seq_song_set_pat(&Q, i, -1, i == 1);
    seq_song_play(&Q, 1);
    snapshot(out, 255);
    puts("PASS course: 5 tracks 1/16 x 16, chords on 1 and 9, arp on odd steps, SONG 2+4+2");
}

static void timing(void)
{
    uint8_t r[17];
    int cases = 0;
    for (int t = 0; t < NTRK; t++) {
        int selector = 128 + POS[t];
        seq_pat *p = &Q.t[t].pat[Q.t[t].cur];
        p->n = 1;
        for (int tick = 0; tick < p->steps * SEQ_TPS; ++tick) {
            p->ev[0].tick = (uint16_t)tick;
            int step = (tick + SEQ_TPS / 2) / SEQ_TPS % p->steps;
            for (int n = 0; n < 128; ++n) {
                p->ev[0].note = (uint8_t)n;
                int k = (n + 12 - 5) % 12; // F is the first physical key.
                int white = is_drum(t) ? n & 15 : white_of[k];
                int expected = (unsigned)white < (is_drum(t) ? 8u : 7u) ? 1 << white : 255;
                assert(course_read((uint8_t)selector, r) == 17);
                for (int i = 0; i < 16; i++) assert(r[i + 1] == (i == step ? expected : 0));
                ++cases;
            }
        }
        p->n = 2;
        p->ev[0] = (seq_ev){.note = is_drum(t) ? 1 : 57};
        p->ev[1] = (seq_ev){.note = is_drum(t) ? 1 : 69};
        assert(course_read((uint8_t)selector, r) == 17 && r[1] == 255);
    }
    printf("PASS grid: %d note/tick pairs, all rows, wrap, duplicate notes\n", cases);
}

int main(int argc, char **argv)
{
    assert(argc == 2);
    FILE *out = fopen(argv[1], "wb");
    assert(out);
    memset(envelope, 0xa5, sizeof envelope);
    for (int row = 5; row < 255; ++row) {
        if (row >= 128 && row <= 132) continue;
        assert(course_read((uint8_t)row, envelope + 1) == 0);
        for (unsigned i = 0; i < sizeof envelope; ++i) assert(envelope[i] == 0xa5);
    }
    const int panel[] = {0,1,2,4,3};
    const int engines[] = {ENG_FM, ENG_VA, ENG_VOICE, ENG_DRUM, ENG_TRIO};
    for (int n = 0; n <= SEQ_PATEV; ++n) {
        int selected = n % 5;
        trk = panel[selected];
        Q.bpm = 300.0f - n;
        Q.playing = n % 2;
        Q.song_n = (uint16_t)(1 + n % SEQ_SONG);
        Q.song_len = (uint16_t)(384 + n);
        Q.song_play = (uint8_t)(n % 3 == 1);
        Q.song_rec = (uint8_t)(n % 3 == 2);
        Q.recording = n % 4 == 3;
        Q.switch_now = (uint8_t)(n % 3 == 0);
        Q.swing = (uint8_t)(n % 101);
        S.usb_full = n % 2;
        hs[HS_RATE] = (uint8_t)(n % 3);
        for (int t = 0; t < NTRK; ++t) {
            seq_track *q = &Q.t[t];
            q->cur = (uint8_t)((n + t) % SEQ_NPAT);
            q->mute = (uint8_t)((n + t) % 2);
            q->swing = (uint8_t)(3 * t);
            q->quant = (uint8_t)(100 - 10 * t);
            q->div = (uint8_t)((n + t) % SEQ_NDIV);
            seq_pat *p = &q->pat[q->cur];
            p->steps = (uint16_t)(1 + (n + t) % SEQ_MAXSTEPS);
            p->n = (uint16_t)(n > t ? n - t : 0);
            p->nlock = (uint8_t)(n % (SEQ_LOCKS + 1));
            for (int i = 0; i < p->n; ++i) {
                p->ev[i].vel = 100;
                if (i == 0) p->ev[i].vel = 70;
                else if (i == p->n - 1) p->ev[i].vel = 127;
            }
            arpc[t].mode = (uint8_t)(n % AM_N);
            gb_track *sound = &S.trk[t];
            sound->patch.engine = (uint8_t)engines[t];
            mix_back(t);
            sound->level.tgt = 0.875f;
            sound->pan.tgt = 0.5f;
            sound->send_cho.tgt = 0.125f;
            sound->send_dly.tgt = 0.25f;
            sound->send_rev.tgt = 0.75f;
            /* Independently overlay all 32 combinations of send and mixer locks. */
            seq_lock locks[5];
            int count = 0;
            for (int k = 0; k < 5; ++k)
                if (n & (1 << k)) locks[count++] = (seq_lock){0, (uint8_t)(SEQ_LK_LEVEL + k), 0};
            sq_locks(&Q, t, locks, count);
        }
        snapshot(out, 255);
        uint8_t *r = envelope + 1;
        assert(r[11] == selected + 1 && r[15] == (n < 5 ? n : 5));
        for (int row = 0; row < 5; ++row) {
            snapshot(out, row);
            int t = panel[row];
            assert(r[1] == (n > t ? n - t : 0) && r[5] == engines[t]);
            assert((r[6] >> 1) == (n % AM_N != AM_OFF && row != 4));
            assert(r[10] == (n > t ? 70 : 0));
            assert(r[11] == (n > t + 1 ? 127 : r[10]));
            assert(r[12] == 88 && r[13] == 50 && r[14] == 13 && r[15] == 25 && r[16] == 75);
        }
    }
    grids(out);
    timing();
    seq_init(&Q, 44100, 100, 0);
    S.usb_full = 0;
    hs[HS_RATE] = 1;
    trk = 3;
    snapshot(out, 255);
    trk = 1;
    snapshot(out, 255);
    assert(fclose(out) == 0);
    printf("PASS OP17: %d snapshots, 245 invalid selectors, all 32 masks, state and guards intact\n", packets);
    return 0;
}
