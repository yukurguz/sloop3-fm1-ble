/* SPDX-License-Identifier: GPL-3.0-only
 * S3_LIVE, included by main.c. Radio packets, UI and file decoding run
 * on CPU0 with XIP available. Only the store worker and bar gate run
 * while the flash is programming. The physical SAVE is never synthesized.
 */

#ifdef S3_TRAIN
static uint8_t live_auto;
static uint32_t live_done_at;
LIVE_CODE int train_context(uint8_t *base_note, uint8_t *track, uint32_t *held)
{
    if (!live_on || live_page || live_release || live_busy() || lay() || vis_on || splash_on ||
        Q.recording || Q.song_rec || recording_armed || ft_on || countin || cal_step >= 0 ||
        hold_step >= 0 || pat_key >= 0 || editor_held() || sticky == PG_SONG ||
        sticky == PG_SONG2 || grid_on() || notes_on()) return 0;
    if (is_drum(trk)) *base_note = 255;
    else {
        const harm_cfg *h = &harm[trk];
        int note = note_of_key(0) + h->transpose;
        /* Bass presets may move the keyboard by whole octaves. Preserve
         * the lesson's pitch classes and reject truncated keyboards. */
        if (arp_on(trk) || kbd_hold(trk) || is_slice(trk) || h->keys != KEYS_OFF ||
            h->chord != CH_OFF || h->transpose % 12 || note < 0 || note > 101) return 0;
        *base_note = (uint8_t)note;
    }
    *track = (uint8_t)trk;
    *held = panel_keys();
    return 1;
}
#endif

#ifndef S3_RF_BOOT
#include "live_silence.h"
#endif
COLD static void live_open(int again)
{
    if (Q.recording || Q.song_rec || recording_armed || ft_on || countin || hold_step >= 0 ||
        pat_key >= 0 || safe_hold || !flash_ok || vis_busy()) { say_bad("WAIT / END REC"); return; }
    if (!live_on) {
#ifdef S3_RF_BOOT
        /* No software restart, no first-time radio setup in music mode. */
        (void)again;
        if (!live_radio_prepared()) { say_bad("BT: BOOT OCT+ SAVE"); return; }
#ifdef S3_RF_GATE
        pair_mark=PAIR_MAGIC;
#endif
        live_radio_start();
#else
        if (Q.playing || store_erasing()) { say_bad("STOP TO START LIVE"); return; }
        if (!again) {
            home_arm = HK_LIVE + 1; home_arm_t = time_ticks(); say_imp("AGAIN: LIVE"); return;
        }
#ifdef S3_RF_CHECK
        /* The synchronous render has joined CPU1 before returning to the
         * UI. Never borrow the workspace while a bank or scene owns it. */
        int boot_rf = live_radio_needs_boot();
        if (boot_rf && (live_busy() || live_loading || save_soon || save_at_stop || save_said ||
            sbuf_held() || saving)) { say_bad("LIVE: BUSY"); return; }
#endif
        quiet_begin();
        crumb_at(W_BT_MUTE);
        if (!live_silence()) {
            quiet_end(); say_bad("LIVE: AUDIO BUSY"); return;
        }
        crumb_at(W_BT_CRC);
#ifndef HOST
        /* A different or missing extension must never be executed. The
         * normal instrument remains usable even after a partial update. */
        if (lsb != 60 || !flash_xip_on()) { quiet_end(); say_bad("LIVE: CLOCK"); return; }
        /* Use the RAM helper to establish the plain window before checking
         * the whole extension. The same window serves the RF records. */
        flash_plain_from(0x93000u);
        uint32_t expected = *(volatile const uint32_t *)(uintptr_t)0x020003fcu;
        if (!expected || crc32_ieee(0, (const void *)(uintptr_t)0x02093000u, 32768u) != expected) {
            quiet_end(); say_bad("LIVE: CHECK IMAGE"); return;
        }
#endif
#ifdef S3_RF_CHECK
        /* Only after the full extension check. Borrow the boot import
         * area while audio is silent and the foreground owns both buses. */
        /* The last fade can service a MIDI START. Check again after it. */
        if (Q.playing || Q.recording || Q.song_rec || recording_armed || countin ||
            saving || sbuf_held() || live_loading || save_soon || save_at_stop || save_said) {
            quiet_end(); say_bad("LIVE: BUSY"); return;
        }
        if (boot_rf) {
            extern const uint8_t __rf_load[], __rf_end[];
            uint32_t n = (uintptr_t)__rf_end - (uintptr_t)&live_work;
            if (!n || n > sizeof live_work) { quiet_end(); say_bad("LIVE: SIZE"); return; }
            sbuf_used();
            memcpy(&live_work, __rf_load, n);
            __asm__ volatile("csync" ::: "memory");
            if (memcmp(&live_work, __rf_load, n)) {
                memset(&live_work, 0, sizeof live_work);
                quiet_end(); say_bad("LIVE: RF COPY"); return;
            }
        }
#endif
        crumb_at(W_BT_START);
        live_radio_start();
        crumb_at(W_BT_READY);
#ifdef S3_RF_CHECK
        if (boot_rf) memset(&live_work, 0, sizeof live_work);
#endif
        quiet_end();
#endif
        if (!live_radio_up()) { say_bad("RADIO START FAILED"); return; }
        live_on = 1;
    }
#ifdef S3_TRAIN
    train_stop();
#endif
    /* Consume the entry chord, not its release on the music screen. */
    t_home = t_rec_down = t_octup = held_btn = locked = 0;
    menu_on = vis_on = home_eat = home_fired = home_sec = 0;
    sticky = PG_TRACKS; live_page = 1;
}

LIVE_CODE static void live_controls(uint32_t pr)
{
    if (pr & (1u << BTN_REC)) { live_leave(); return; }
    if (pr & HOME_BIT) {
        if (live_busy()) return;
        live_page = 0; live_release = 1;
        return;
    }
    if ((pr & (1u << BTN_EDIT)) && !live_busy()) {
#ifdef S3_TRAIN
        train_stop();
#endif
        live_leave(); live_radio_stop();
#ifdef S3_RF_GATE
        pair_mark = 0;
#endif
        live_on = live_page = 0; live_release = 1;
        live = (struct live_session){0}; say("LIVE OFF");
        return;
    }
    if (pr == (1u << BTN_GLO) && !live_busy()) { transport(!Q.playing); return; }
    if (pr) live_input(!!(pr & (1u << BTN_OCT_UP)) - !!(pr & (1u << BTN_OCT_DOWN)),
                       pr == (1u << BTN_PLAY), 0, pr == (1u << BTN_SAVE));
}

/* Store a complete UI snapshot in existing view storage. No asynchronous
 * title pointers into the phone's catalogue survive a tile boundary. */
LIVE_FAR static void live_view(ui_view *v)
{
    v->page = UI_LIVE; live.dirty = 0;
    const char *action = "OPEN PHONE APP", *hint = "HOME MUSIC   EDIT OFF";
    const char *label = "BLUETOOTH", *name = "CONNECT";
    char *p = v->page_name;
    uint8_t phase = live.phase;
    if (phase == LIVE_IDLE && live.pin) {
        label = "PAIRING CODE"; *put_u(p, live.pin) = 0; action = "ENTER PIN ON PHONE";
    } else if (phase == LIVE_LOCKED) {
        name = "LOCKED"; action = "RECONNECT PHONE";
    } else if (phase == LIVE_BROWSING) {
        char *m = put_u(v->status, live.index + 1u); *m++ = '/'; *put_u(m,live.count) = 0;
        label = v->status; name = live_title();
        if (!name) name = "...";
        action = live.action == LIVE_LOAD ? "WAIT FOR BACKUP" : "SELECT    PLAY LOAD";
        hint = "GLO RUN    HOME MUSIC";
    } else if (phase == LIVE_READING || phase == LIVE_RECEIVING) {
        label = phase == LIVE_READING ? "BACKUP" : "RECEIVING";
        uint32_t pc = live.length ? live.received * 100u / live.length : 0;
        p = put_u(p, pc); *p++ = '%'; *p = 0;
        v->save_pct = (uint8_t)pc; action = "REC CANCEL"; hint = "KEEP PHONE NEAR";
    } else if (phase == LIVE_CONFIRM) {
        label = "CHECK CRC";
#ifdef S3_SET
        if (live.temporary) label = "SET RAM";
#endif
        for (int i = 7; i >= 0; i--) *p++ = "0123456789ABCDEF"[(live.crc >> (4*i)) & 15];
        *p = 0; action = "SAVE CONFIRM"; hint = "REC CANCEL";
    } else if (phase == LIVE_ARMED || phase == LIVE_WRITING) {
        label = "SWITCH"; name = phase == LIVE_ARMED ? "NEXT BAR" : "OPENING";
        action = phase == LIVE_ARMED ? "REC CANCEL" : "PLEASE WAIT"; hint = "";
    } else if (phase == LIVE_FAILED) {
        label = safe_hold ? "READ ERROR" : "NOT LOADED";
        name = safe_hold ? "REOPEN PROJECT" : live.error == LK_DIRTY ? "SAVE FIRST" :
            live.error == LK_STOP ? "STOP FIRST" : "TRY AGAIN";
        action = "CHECK PHONE";
    } else if (phase == LIVE_READY || phase == LIVE_DONE) {
        label = "CONNECTED"; name = phase == LIVE_READY ? "READY" : "LOADED";
#ifdef S3_RF_CORE
        if (bt_core.held) label = "CONNECTED 1C";
#endif
        action = "GLO PLAY / STOP";
#ifdef S3_SET
        if (live_set_active) label = "SET RAM";
#endif
    }
    if (!v->page_name[0]) {
        /* Panel fonts contain capitals, phone names may be mixed case. */
        while (*name && p < v->page_name + sizeof v->page_name - 1u) {
            char c = *name++;
            *p++ = c >= 'a' && c <= 'z' ? (char)(c - 'a' + 'A') : c;
        }
        *p = 0;
    }
    *put_s(v->sub, label) = 0; v->info = action; v->toast = hint;
    v->title_col = (phase == LIVE_CONFIRM || phase == LIVE_FAILED) ? RGB(255,190,75) : RGB(70,235,190);
    *put_s(put_u(v->head_r,v->bpm)," BPM") = 0;
}

LIVE_CODE static void live_draw(const ui_view *v)
{
    const uint16_t bg = RGB(11,17,24), fg = 0xffff, dim = RGB(172,190,210), c = v->title_col;
    gfx_fill(0,0,240,240,bg);
    gfx_text(&font_m,12,11,"LIVE",c);
    gfx_text_r(&font_s,226,15,v->head_r,dim);
    for (int i=0; i<4; i++) gfx_fill(12+i*55,41,51,4,v->playing && i+1==v->beat ? c : RGB(47,63,80));
    gfx_text_c(&font_s,120,65,v->sub,dim);
    int w = gfx_text_w(&font_l,v->page_name);
    if (w > 218) gfx_condense(21800 / w);
    gfx_text_c(&font_l,120,92,v->page_name,fg); gfx_condense(100);
    if (v->save_pct) gfx_fill(13,138,214*v->save_pct/100,3,c);
    gfx_rfill(9,157,222,37,6,RGB(26,42,50));
    gfx_text_c(&font_s,120,168,v->info,c);
    gfx_text_c(&font_s,120,210,v->toast,dim);
}

/* INFO takes an immutable snapshot for the phone. From then until
 * commit the page owns sbuf, blocking the editor, recording and saves.
 * Recheck on SAVE. No file walk on the downbeat. */
LIVE_CODE int live_can_arm(void)
{
#ifdef S3_TRAIN
    if (!live_page && (!live_quick() || live_release || panel_keys() || panel_buttons() ||
        lay() || vis_on || cal_step >= 0 || hold_step >= 0 || pat_key >= 0 || splash_on)) return LK_BUSY;
#else
    if (!live_page) return LK_BUSY;
#endif
    if (saving || save_said || editor_held() || save_soon || save_at_stop ||
        Q.recording || Q.song_rec || ft_on || recording_armed || countin || safe_hold ||
        !flash_ok || fav_dirty || (ed_rd.ok && (uint32_t)(time_ticks()-ed_t_last) < 2000000u*lsb))
        return LK_BUSY;
    if (!proj_used || !saved_len) return LK_DIRTY;
    if (live.phase == LIVE_ARMED) return LK_OK;
    project_extra x; proj_extra(&x);
    if (ext_on(time_ticks())) x.live_bpm = live_saved_bpm;
    uint32_t crc;
    uint32_t n = (uint32_t)project_part(&Q,&S,&x,sbuf,0,0,&crc);
    if (n != saved_len || crc != saved_crc) return LK_DIRTY;
#ifdef S3_TRAIN
    /* An explicitly opted-in phone request reserves the physical panel
     * until completion. REC can still cancel before the commit. */
    if (!live_page) live_page = live_auto = 1;
#endif
    return LK_OK;
}

#ifdef S3_SET
_Static_assert(sizeof sbuf == LIVE_SET_MAX, "SET and editor share one workspace");
LIVE_FAR uint8_t *live_set_data(void) { return sbuf; }

/* The source file lives on the phone. Once launched, its buffer is free
 * for the editor, user sounds, recording and the next transfer. A subsequent
 * backup must reflect what is playing, not the last persistent bank. Rebuild
 * it in windows for old formats which can expand on normalization. */
static uint32_t set_window;
LIVE_FAR static int set_snapshot(uint32_t off)
{
    project_extra x; proj_extra(&x);
    uint32_t crc;
    x.live_bpm = live_saved_bpm;
    sbuf_used();
    set_window = off;
    int size = project_part(&Q,&S,&x,sbuf,off,sizeof sbuf,&crc);
    return size == (int)saved_len && crc == saved_crc ? 0 : -1;
}
LIVE_FAR int live_set_info(uint32_t *len, uint32_t *crc)
{
    *len = saved_len; *crc = saved_crc;
    return set_snapshot(0);
}
LIVE_CODE int live_set_get(uint32_t off, void *dst, uint32_t n)
{
    if (off >= saved_len || n > saved_len-off || n > 17) return -1;
    if (off < set_window || off+n > set_window+sizeof sbuf)
        if (set_snapshot(off)) return -1;
    memcpy(dst,sbuf+(off-set_window),n);
    return 0;
}
#endif

LIVE_FAR int live_begin(uint32_t length, uint32_t crc)
{
    int rc = live_can_arm();
    if (rc) return rc;
    sbuf_used(); live_checked = 0; live_result = 0;
#ifdef S3_SET
    if (live.temporary) return length <= sizeof sbuf ? LK_OK : LK_RANGE;
#endif
    rc = live_store_begin(sbuf,length,crc,Q.playing);
    return rc == -3 ? LK_STOP : rc ? LK_IO : LK_OK;
}

LIVE_CODE static int live_fetch(uint32_t off, void *dst, uint32_t n)
{
    if (off >= live.length || n != 256u || (off & 255u)) return -1;
    audio_yield();
    return flash_read(store_proj_target() + off,dst,n);
}

LIVE_CODE int live_finish(void)
{
#ifdef S3_SET
    if (live.temporary) {
        if (crc32_ieee(0,sbuf,live.length) != live.crc) return LK_CRC;
        if (project_set_prepare(sbuf,live.length)) return LK_FILE;
        live_checked = 3;
        return LK_OK;
    }
#endif
    if (live_result != 4) return LK_BUSY;
    if (live_store_check()) return LK_FILE;
    /* All pages have been consumed and verified. Reuse their scratch
     * for the next loop. The active project stays fully intact on REC. */
    int rc = project_live_prepare(&live_work.run.scene,live_fetch,live.length);
    if (rc < 0) return LK_IO;
    live_checked = rc ? 1 : 2;
    return LK_OK;
}

/* Called after the final, read-back-verified header or validated SET. Leave master volume,
 * clock source, FX memory and the BLE session intact across the change. */
LIVE_CODE static void live_activate(void)
{
    const int resume = Q.playing;
    const uint32_t n = live.length;
    if (live_checked != 3) proj_at = store_proj_target();
    live_loading = 1;
    /* No deliberate silent half: a short, cached open can finish before
     * DMA needs data. A longer open must never render a half-decoded Q. */
    ay_quiet = 2; project_yield = store_yield = audio_quiet;
    midi_all_off(-1);
    for (int i=0; i<27; i++) { key_off(i,0); roll[i].on=0; }
    kh_release(); arp_release();
    A.n = A.latched = A.keys = 0; A.trk = -1;
    for (int i=0; i<8; i++) st_q[i].on = 0;
    chain_on = chain_n = chain_pos = 0; Q.switch_now = 0;
    seq_play(&Q,0); snd_all_off(&S);
    dm_live = 0; page = 0; sg_cur = 0; midi_kept = 1;
    project_extra x; memset(&x,0,sizeof x); x.ps=&PS; x.keep=keep;
    int err =
#ifdef S3_SET
              live_checked == 3 ? project_set_start(&Q,&S,&x,sbuf,n) :
#endif
              live_checked == 2 ? project_live_activate(&Q,&S,&x,&live_work.run.scene)
                                : project_load_from(&Q,&S,&x,proj_fetch,n,0);
    if (!err) {
        proj_used = 1; proj = 0;
        load_after(&x);
        if (ext_on(time_ticks()) && MK.bpm >= 30.f) seq_set_bpm(&Q,MK.bpm);
    } else {
        /* A committed bank that could not be opened must not be replaced
         * by an autosave of a damaged working copy. Recover via HOME. */
        safe_hold = 1;
    }
#ifdef S3_TRAIN
    if (!err) train_mix_reset();
#endif
    if (resume && !err) { seq_play(&Q,1); co_pulse = 0; }
    project_yield = store_yield = audio_yield;
    ay_quiet = live_loading = 0;
    if (!err && live_checked >= 2) {
        /* No input that can queue a pattern switch is accepted until the
         * other patterns, arrangement and stored voices are available. */
        audio_yield();
#ifdef S3_SET
        if (live_checked == 3) err = project_set_rest(&Q,&S,&x,sbuf,n);
        else
#endif
        {
            err = project_live_rest(&Q,&S,&x,live_fetch,n);
            /* Retry one transient page fault. The current patterns are not
             * modified by either pass, so playback can continue throughout. */
            if (err) err = project_live_rest(&Q,&S,&x,live_fetch,n);
        }
        if (!err) for (int t=0; t<NTRK; t++) {
            int cur = Q.t[t].cur;
            for (int i=0; i<SEQ_NPAT; i++)
                if (i != cur && !(x.ps_mask[t] & (1u << i))) ps_copy(&PS,t,cur,i);
        }
    }
    if (!err) {
#ifdef S3_SET
        live_set_active = live_checked == 3;
#endif
        proj_extra(&x); x.live_bpm = live_saved_bpm;
        saved_len = (uint32_t)project_part(&Q,&S,&x,sbuf,0,0,&saved_crc);
    } else safe_hold = 1;
#ifdef S3_TRAIN
    live_done_at = time_ticks();
#endif
    live_complete(err ? LK_IO : LK_OK);
}

LIVE_CODE static void live_pump(void)
{
    if (live_result < 0 || live_result == 2) {
        int r = live_result; live_result = 0;
        live_bar_cancel(&lb);
        if (r == 2) live_activate();
        else live_complete(r == -2 ? LK_CRC : LK_IO);
        live_checked = 0;
    }
    live_transfer_pump(time_ticks(),lsb);
#ifdef S3_TRAIN
    /* After COMMIT keep the temporary panel through the phone's
     * INFO/GET verification. An idle client cannot strand the player. */
    if (live_auto && !live_busy() && (live.phase != LIVE_DONE ||
        (uint32_t)(time_ticks()-live_done_at) >= 3000000u*lsb)) {
        live_auto = live_page = 0;
        live_release = 1;
    }
#endif
    if (live.phase != LIVE_ARMED) {
        if (live.phase != LIVE_WRITING) live_bar_cancel(&lb);
        return;
    }
    if (!lb.left) {
        live_bar_arm(&lb,&Q);
#ifdef HOST
        live_target = Q.playing ? Q.pos + lb.left : Q.pos;
#endif
    }
    if (!live_bar_due(&lb,&Q)) return;
    if (!live_checked || !live_committing()) { live_bar_cancel(&lb); return; }
#ifdef HOST
    tw_live_handoff(Q.pos, Q.playing ? live_target : Q.pos);
#endif
#ifdef S3_SET
    if (live_checked == 3) {
        live_bar_cancel(&lb);
        live_activate();
        live_checked = 0;
        return;
    }
#endif
    if (live_store_commit()) {
        live_bar_cancel(&lb); live_store_abort(); live_complete(LK_IO);
    }
    live_result = 0;
}
