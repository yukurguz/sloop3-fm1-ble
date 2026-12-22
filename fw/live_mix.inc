/* SPDX-License-Identifier: GPL-3.0-only
 * LIVE opcode 15. Both producer and reader run on CPU0. Only the reader
 * sees the panel permutation POS (in XIP) and the foreground trainer clock.
 * Neither touches synth state. The producer sleeps after ~260 ms without a
 * poll (~696 ms during transfer), so an idle phone costs one test. */
_Static_assert(NTRK == 5 && SEQ_BAR == 1536, "LIVE mix frame");
static struct mix_peaks {
    uint32_t pcm[2];
    float meter[NTRK];
    uint8_t vel[NTRK], kick;
} mix_pk;
static uint8_t mix_seen[NTRK], mix_last_kick, mix_gen;
static uint16_t mix_left;

static int mix_audible(int t, int any)
{
    return (!any || solo[t]) && !Q.t[t].mute && S.trk[t].level.tgt > 0;
}

/* The DAC words have already been attenuated by 6 dB. Keep both peaks,
 * including single-sample transients, until the phone reads the snapshot. */
static void train_audio(const int32_t *out)
{
    if (!mix_left) return;
    mix_left--;
    for (int c = 0; c < 2; c++) {
        uint32_t peak = mix_pk.pcm[c];
        for (int i = c; i < 2*GB_BLOCK; i += 2) {
            uint32_t a = out[i] < 0 ? 0u - (uint32_t)out[i] : (uint32_t)out[i];
            if (a > peak) peak = a;
        }
        mix_pk.pcm[c] = peak;
    }
    int any = solo_any();
    for (int t = 0; t < NTRK; t++) {
        int hit = mix_seen[t] != S.vis_hit[t];
        mix_seen[t] = S.vis_hit[t];
        if (!mix_audible(t, any)) continue;
        if (S.trk[t].meter > mix_pk.meter[t]) mix_pk.meter[t] = S.trk[t].meter;
        if (hit) {
            if (S.vis_vel[t] > mix_pk.vel[t]) mix_pk.vel[t] = S.vis_vel[t];
            if (S.vis_kick != mix_last_kick && is_drum(t)) mix_pk.kick |= 1u << t;
        }
    }
    mix_last_kick = S.vis_kick;
}

LIVE_CODE static void mix_next(void)
{
    mix_pk = (struct mix_peaks){0};
    for (int i = 0; i < NTRK; i++) mix_seen[i] = S.vis_hit[i];
    mix_last_kick = S.vis_kick;
    /* Android yields the radio to file and catalogue packets, polling
     * every 400+ ms. Decide here with the XIP window open. */
    mix_left = (live_busy() || live.phase == LIVE_BROWSING) ? 480 : 180;
}

LIVE_CODE static void train_mix_reset(void)
{
    mix_gen ^= 4;
    mix_next();
}

LIVE_CODE unsigned train_mix(uint8_t *r)
{
    uint16_t ms = train_clock();
    unsigned bpm = (unsigned)(Q.bpm + 0.5f);
    int any = solo_any();
    if (!mix_left) mix_next();
    r[0] = ms; r[1] = ms >> 8;
    r[2] = bpm > 255 ? 255 : bpm;
    r[3] = (uint8_t)(Q.tick / (SEQ_BAR / 256u));
    r[4] = mix_gen | !!Q.playing;
    for (int c = 0; c < 2; c++) {
        uint32_t a = mix_pk.pcm[c] >> 14;
        r[5+c] = a > 255 ? 255 : a;
    }
    for (int p = 0; p < NTRK; p++) {
        int t = POS[p], on = mix_audible(t, any);
        if (on) r[4] |= (8u << p) | ((mix_pk.kick & (1u << t)) ? 2u : 0u);
        float v = on ? mix_pk.meter[t] : 0;
        r[7+p] = v >= 1 ? 255 : (uint8_t)(v * 255.0f + 0.5f);
        r[12+p] = on ? mix_pk.vel[t] : 0;
    }
    mix_next();
    return 17;
}
