/* SPDX-License-Identifier: GPL-3.0-only
 * OP17, called in the authenticated foreground with XIP available.
 * One read-only snapshot, including the selector so Android can reject
 * mismatched replies. Track selectors use panel order, not file order.
 * See SloopCheck.java for the matching field table.
 */
/* The optional effect-return build keeps the authenticated reader in
 * the CRC-checked extension. RAM helpers are beyond direct jump range
 * from that slot, so enter them through near XIP. */
#if defined(S3_WET) && !defined(HOST)
#define COURSE_CODE __attribute__((section(".capture_far"), minsize, noinline))
LIVE_CODE static int course_arp(int t) { return arp_on(t); }
LIVE_CODE static int course_drum(int t) { return is_drum(t); }
LIVE_CODE static void course_clear(uint8_t *p) { memset(p, 0, 16); }
#else
#define COURSE_CODE LIVE_CODE
#define course_arp arp_on
#define course_drum is_drum
#define course_clear(p) memset((p), 0, 16)
#endif
COURSE_CODE static int course_read(uint8_t track, uint8_t *r)
{
    if (track == 255) {
        int tracks = 0;
        for (int i = 0; i < NTRK; i++) tracks += Q.t[i].pat[Q.t[i].cur].n != 0;
        r[0] = track;
        r[1] = (uint8_t)Q.playing;
        ed_w16(r + 2, (int)(Q.bpm + 0.5f));
        r[4] = Q.swing;
        ed_w16(r + 5, Q.song_len);
        r[7] = (uint8_t)Q.song_n;
        r[8] = Q.song_play;
        r[9] = Q.song_rec;
        r[10] = (uint8_t)course_arp(trk);
        r[11] = POS[trk] + 1;
        r[12] = (uint8_t)Q.recording;
        r[13] = S.usb_full;
        r[14] = hs[HS_RATE];
        r[15] = (uint8_t)tracks;
        r[16] = Q.switch_now;
        return 17;
    }
    if ((track & 127) >= NTRK) return 0;
    int t = POS[track & 127];
    const seq_track *q = &Q.t[t];
    const seq_pat *p = &q->pat[q->cur];
    if (track & 128) {
        /* Exact step-entry lessons only. One octave of white keys
         * F G A B C D E, or pads 1..8. Unknown or doubled attacks
         * yield 255 rather than silently looking like a correct chord.
         * Use the editor's nearest-step rule, including early step 1. */
        static const uint8_t white[12] = { 16,255,32,255,64,1,255,2,255,4,255,8 };
        int drum = course_drum(t);
        r[0] = (uint8_t)(track | (drum << 6) | (q->cur << 3));
        course_clear(r + 1);
        for (int i = 0; i < p->n; i++) {
            const seq_ev *e = &p->ev[i];
            int step = ev_step(p, e->tick);
            if ((unsigned)step >= 16) continue;
            int pad = e->note & 15;
            int bit = drum ? (pad < 8 ? 1 << pad : 255) : white[e->note % 12];
            r[1 + step] |= (uint8_t)((r[1 + step] & bit) ? 255 : bit);
        }
        return 17;
    }
    r[0] = track;
    r[1] = (uint8_t)p->n;
    r[2] = p->nlock;
    r[3] = (uint8_t)p->steps;
    r[4] = q->cur + 1;
    r[5] = S.trk[t].patch.engine;
    r[6] = (uint8_t)(q->mute | (course_arp(t) << 1));
    r[7] = q->swing;
    r[8] = q->quant;
    r[9] = q->div;
    int lo = p->n ? 127 : 0, hi = 0;
    for (int i = 0; i < p->n; i++) {
        int v = p->ev[i].vel;
        if (v < lo) lo = v;
        if (v > hi) hi = v;
    }
    r[10] = (uint8_t)lo;
    r[11] = (uint8_t)hi;
    /* LEVEL, PAN, CHO, DLY and REV. Ignore temporary step locks.
     * Do not call mix_back() or interrupt the playing pattern. */
    for (int k = 0; k < 5; k++) {
        float x = ((mix_held[t] >> k) & 1u) ? mix_own[t][k] : mix_of(t, k)->tgt;
        r[12 + k] = (uint8_t)(x * 100.0f + 0.5f);
    }
    return 17;
}
#undef COURSE_CODE
#undef course_arp
#undef course_drum
#undef course_clear
