/* SPDX-License-Identifier: GPL-3.0-only
 * One scratch owner at a time. Foreground runs with XIP available. USB
 * alone must not call the BLE extension before its image has passed CRC.
 * Only the two taps in render_block run on the audio path. */
#include "course.inc"
_Static_assert(CAPTURE_SCRATCH <= sizeof sbuf && STEM_SCRATCH <= sizeof sbuf, "recording scratch");
static uint32_t capture_at, capture_total;
static uint8_t capture_done;

LIVE_CODE int capture_active(void) { return capture_mode != CAP_OFF; }

/* Only BLE owns the extension pointers. A BLE disconnect, including a
 * changed connection epoch, must leave a USB recording alone. */
LIVE_CODE void capture_drop(void)
{
    capture_done = 0;
    if (capture_mode != CAP_BLE && capture_mode != CAP_DRAIN) return;
    capture_mode = CAP_OFF;
    live_audio_clear();
    capture_init(0);
}

COLD static int capture_reserve(void)
{
    if (vis_busy() || vis_on || splash_on || safe_hold || cal_step >= 0 ||
        store_erasing() || save_said || save_soon || save_at_stop ||
        (live_on && (train_active() || live_quick() || live.phase == LIVE_BROWSING)))
        return 0;
    sbuf_used();
    if (live_page) { live_page = live_auto = 0; live_release = 1; }
    return 1;
}

/* OP16: probe, START, STOP and keepalive. STOP freezes the producer.
 * Count every complete block, even if dropped locally or lost in transit.
 * Retrying a STOP after the drain returns the same terminal count. */
LIVE_CODE int capture_request(unsigned op,const uint8_t *q,unsigned n,uint8_t *r,unsigned *len)
{
    if (op == 17) {
        if (n != 1) return LK_INVALID;
        if (capture_mode || editor_held() || saving || safe_hold) return LK_BUSY;
        *len = (unsigned)course_read(*q, r);
        return *len ? LK_OK : LK_RANGE;
    }
    if (!n) {
        r[0] = 1; r[1] = CAPTURE_PACKET_BYTES;
        ed_w16(r + 2, CAPTURE_PACKET_FRAMES); *len = 4;
        return LK_OK;
    }
    if (n != 1 || *q > 2) return LK_INVALID;
    if (capture_mode == CAP_STEMS) return LK_BUSY;
    /* A rapid CCCD off/on must not resurrect a previous take. Only an
     * explicit new START can arm the radio, never STOP, ping or polling. */
    if (capture_mode && !live_audio_valid()) capture_drop();
    if (*q == 1) {
        if (capture_mode == CAP_DRAIN) return LK_BUSY;
        if (capture_mode != CAP_BLE) {
            if (!live_audio_ready()) return LK_STATE;
            if (!live_audio_drained() || !capture_reserve()) {
                live_audio_clear();
                return LK_BUSY;
            }
            capture_init(sbuf);
            capture_done = 0;
            capture_mode = CAP_BLE;
        }
        capture_at = time_ticks();
        r[0] = 1; *len = 1;
        return LK_OK;
    }
    if (*q == 2) {
        if (capture_mode != CAP_BLE) return LK_STATE;
        capture_at = time_ticks();
        ed_w32(r, capture_count());
    } else {
        if (capture_mode == CAP_BLE) {
            capture_mode = CAP_DRAIN;
            capture_at = time_ticks();
            capture_total = capture_count();
        }
        if (capture_mode == CAP_DRAIN) {
            if ((capture_peek() || !live_audio_drained()) &&
                (uint32_t)(time_ticks()-capture_at) < 1000000u*lsb) return LK_BUSY;
            capture_drop();
            capture_done = 1;
        }
        if (!capture_done) return LK_STATE;
        ed_w32(r, capture_total);
    }
    *len = 4;
    return LK_OK;
}

LIVE_CODE static void capture_send(void)
{
    if (!live_audio_valid() || (uint32_t)(time_ticks()-capture_at) >= 12000000u*lsb) {
        capture_drop();
        return;
    }
    const uint8_t *p = capture_peek();
    if (p) {
        int ok = live_audio_notify(p);
        if (ok > 0) capture_pop();
        if (ok < 0) capture_drop();
    }
}

COLD static void capture_poll(void)
{
    if (capture_mode == CAP_STEMS && !stem_active()) capture_mode = CAP_OFF;
    if (stem_requested()) {
        int allow = capture_reserve();
        stem_start(allow ? sbuf : 0, &S, Q.bpm);
        if (allow && stem_active()) capture_mode = CAP_STEMS;
    }
    if (capture_mode == CAP_BLE || capture_mode == CAP_DRAIN) capture_send();
}
