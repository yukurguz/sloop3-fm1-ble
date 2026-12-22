/* SPDX-License-Identifier: GPL-3.0-only
 * Opt-in boot path, Light only. All functions run on CPU0. No persistent
 * request and no calibration from the editor, music loop or reconnect.
 * The host harness substitutes just the board and the radio peripherals. */
#pragma once

#ifndef RF_BOOT_TEST
#define RF_IMAGE ((const void *)(uintptr_t)0x02093000u)
#define RF_CRC (*(const volatile uint32_t *)(uintptr_t)0x020003fcu)
extern const uint8_t __rf_load[], __rf_end[];
#define RF_LENGTH ((uintptr_t)__rf_end - (uintptr_t)&live_work)
#define RF_BYTES __rf_load
#endif

/* Uses only the LCD and one existing display tile. No synth, USB, flash
 * updates or audio callbacks are needed to report a failed early boot. */
COLD static int rf_banner(const char *line)
{
    _Static_assert(sizeof tilebuf >= 240*8*2, "boot display tile");
    for (int y=0; y<=240; y+=8) {
        uint32_t t0=time_ticks();
        while (lcd_tile_busy())
            if ((uint32_t)(time_ticks()-t0)>30000u*lsb) return 0;
        if (y==240) break;
        gfx_target(tilebuf,0,y,240,8);
        gfx_fill(0,0,240,240,0x0843);
        gfx_text_c(&font_m,120,80,"SLOOP / BT",0x4fbf);
        gfx_text_c(&font_s,120,117,line,0xffff);
#ifdef S3_RF_BREAK
        if (line==crash_msg) bt_detail();
#endif
        gfx_finish(tilebuf,240*8);
        lcd_tile_start(0,y,240,8,tilebuf);
    }
    return 1;
}

COLD __attribute__((noreturn)) static void rf_halt(const char *line)
{
    irq_off();
    audio_stop();
    pin_out(AUDIO_DATA,0);
    rf_banner(line);
    /* Terminal fault. Only a power cycle can leave it. No radio retry. */
    for (;;) { sys_wdt_feed(); time_wait_us(100000); }
}

COLD __attribute__((noreturn)) static void rf_stop(const char *line)
{
    if (crumb.where>=W_BT_START) {
        /* The test circuit or BLE controller may be on. Masking its IRQs
         * alone is not a shutdown. Reset once into the retained error page. */
        irq_off(); audio_stop(); pin_out(AUDIO_DATA,0);
#ifdef S3_RF_BREAK
        bt_note_stop(line);
#endif
        CSYNC(); SYS_RESET();
    }
    rf_halt(line);
}
static int rf_failed_reset(uint32_t cause)
{
#ifdef S3_RF_GATE
    if ((cause & 0x44u) && crumb.magic==CRUMB_MAGIC && pair_mark==PAIR_MAGIC)
        return 1;
#endif
    return (cause & 0x44u) && crumb.magic==CRUMB_MAGIC && !crumb.blocks &&
           crumb.where>=W_BT_CRC && crumb.where<=W_BT_AUDIO;
}

static int rf_pll_ok(void)
{
    return APLL_CON0==APLL_STOCK0 && (APLL_CON1 & 0x07ffffffu)==(APLL_STOCK1 & 0x07ffffffu);
}

/* The entire one-shot section (including its entry) sits on the old file
 * buffer and two idle mix buses. Keep this caller in the near window. */
LIVE_CODE static int rf_boot_gate(void)
{
    flash_plain_from(0x93000u);
    uint32_t expected=RF_CRC;
    if (!expected || crc32_ieee(0,RF_IMAGE,32768u)!=expected) return 0;
    uint32_t n=RF_LENGTH;
    if (!n || n>sizeof live_work) return 0;
    memcpy(&live_work,RF_BYTES,n);
    CSYNC();
    int ok=!memcmp(&live_work,RF_BYTES,n);
    if (ok) {
        crumb_at(W_BT_START);
        ok=live_radio_prepare();
    }
    memset(&live_work,0,sizeof live_work);
    CSYNC();
    return ok;
}

/* Use the original test.2 power-on chord, not a latched menu request.
 * Wait for a clean release so stuck keys cannot enter or loop the test. */
COLD __attribute__((noinline)) static int rf_power_on(uint32_t arg)
{
    const uint32_t chord=(1u<<BTN_OCT_UP)|(1u<<BTN_SAVE);
    for (int i=0; i<20*11; ++i) { panel_step(); time_wait_us(60); }
    if (panel_raw_buttons()!=chord || panel_keys() || (sys_reset_bits() & 0x44u)) return 0;
    irq_off();
#ifdef S3_RF_SOLO
    cpu1_stop();
#endif
    pin_out(AUDIO_DATA,0);
    sys_wdt_arm();
    crumb_at(W_BT_CRC);
    if (!rf_banner("RELEASE OCT+ SAVE")) rf_stop("BT DISPLAY");
    uint32_t t0=time_ticks();
    while (panel_raw_buttons()) {
        if ((panel_raw_buttons() & ~chord) || panel_keys() ||
            (uint32_t)(time_ticks()-t0)>=2500000u*lsb) rf_stop("BT CANCEL / OFF");
        panel_step(); time_wait_us(60);
    }
    panel_button_edges(0);
    panel_key_edges(0);
    panel_dark();
    if (arg!=60u || !flash_xip_on() || sys_p33_timeouts() || panel_keys() ||
        (ALNK_CON0 & 0x800u) || !rf_pll_ok()) rf_stop("BT NOT READY / OFF");
    if (!rf_banner("BT CHECK")) rf_stop("BT DISPLAY");
    sys_wdt_feed();
#ifdef S3_RF_BREAK
    bt_prepare_break();
    sys_wdt_feed();
#endif
    if (!rf_boot_gate() || !rf_pll_ok() || (ALNK_CON0 & 0x800u)) rf_stop("BT INIT FAIL / OFF");
    crumb_at(W_BT_READY);
    sys_wdt_feed();
    return 1;
}

/* Solo installs its vectors under CLI during RF preparation. The older
 * boot paths attach here after irq_start cleared all masks. Wait for
 * two advertising event completions or a genuine connection, never poll
 * baseband columns. Still no I2S clocks or nonzero samples. */
LIVE_CODE static void rf_advertise(void)
{
    crumb_at(W_BT_ADV);
    live_radio_start();
    uint32_t t0=time_ticks();
    while (live_radio_events()<2 && !live_radio_established())
        if ((uint32_t)(time_ticks()-t0)>=750000u*lsb) rf_stop("NO BT EVENT / OFF");
    if (!live_radio_up() || !rf_pll_ok() || (ALNK_CON0 & 0x800u)) rf_stop("BT CLOCK / OFF");
    sys_wdt_feed();
    crumb_at(W_BT_AUDIO);
}

#ifdef S3_RF_GATE
/* First prove the entire link, including the Android PIN exchange, while
 * ALNK is stopped. No MIDI poll, synth render or project jobs in this loop.
 * Solo uses the default physical panel map until boot_flash loads settings.
 * HOME must be pressed AFTER login and released on the same connection. */
LIVE_CODE static uint32_t rf_pair_gate(void)
{
    uint32_t last=~0u, gen=0, down=0, fed_at=time_ticks();
    int state=0;
#ifdef S3_RF_SOLO
    int clear_frames=0;
#endif
    live_pair_only=1;
    crumb_at(W_PAIR);
    pair_mark=PAIR_MAGIC;
    for (;;) {
        uint32_t now=time_ticks();
        if ((ALNK_CON0 & 0x800u) || !rf_pll_ok() || !live_radio_up())
            rf_stop("BT GATE");
        live_transfer_pump(now,lsb);
        uint32_t id=live_radio_epoch();
        int ok=live_pair_ready();
#ifdef S3_RF_SOLO
        int frame=panel_step(); /* one column per pass, as in PHONE, no TIMER5 */
#endif
        uint32_t b=panel_buttons();
        if (!ok || gen!=id || panel_keys() || (b & ~(1u<<BTN_HOME))) {
            state=0;
            gen=id;
#ifdef S3_RF_SOLO
            clear_frames=0;
        } else if (!state) {
            /* AUTH can arrive midway through a scan. Discard that partial
             * frame, then allow two full scans for debouncing a held HOME. */
            if (b) clear_frames=0;
            else if (frame && ++clear_frames==3) state=1;
#endif
        } else if (!b) {
            if (state==3 && live_pair_ready() && gen==live_radio_epoch()) break;
            state=1;
        } else if (state==1) {
            state=2;
            down=now;
        } else if (state==2 && (uint32_t)(now-down)>=500000u*lsb) state=3;
        uint32_t show=ok ? (state==3 ? 3u : 2u) :
                      live.phase==LIVE_LOCKED ? 1u : live.pin;
        if (last!=show) {
            char code[16];
            const char *line=show==0 ? "CONNECT PHONE" : show==1 ? "RECONNECT PHONE" :
                             show==2 ? "OK / HOLD HOME" : "RELEASE FOR AUDIO";
            if (show>3) { *put_u(put_s(code,"PIN "),show)=0; line=code; }
            if (!rf_banner(line)) rf_stop("BT DISPLAY");
            last=show;
        }
        if ((uint32_t)(now-fed_at)>=100000u*lsb) {
            sys_wdt_feed();
            fed_at=now;
        }
#ifdef S3_RF_SOLO
        time_wait_us(70);
#else
        time_wait_us(1000);
#endif
    }
    crumb_at(W_HANDOFF);
    panel_button_edges(0);
    panel_key_edges(0);
    for (int i=0;i<7;i++) (void)panel_raw_enc_take(i);
#ifndef S3_RF_SOLO
    live_pair_only=0;
#endif
    return gen;
}
#ifdef S3_RF_SOLO
/* Booting the second core and reading the project can outlast the link.
 * Pump a waiting command under the *old* restrictions. Never apply a
 * queued request to a newly opened project, or a HOME from an old epoch.
 * The IRQ-off interval contains no protocol work, waits or screen I/O. */
LIVE_CODE static void rf_handoff_check(uint32_t gen,int finish)
{
    for (int tries=0;tries<3;tries++) {
        live_transfer_pump(time_ticks(),lsb);
        irq_off();
#ifdef S3_RF_BREAK
        if (live_radio_epoch()!=gen) rf_stop("BT LINK CHANGED");
        if (!live_pair_ready()) rf_stop("BT AUTH LOST");
#else
        if (!live_pair_ready() || live_radio_epoch()!=gen) rf_stop("BT LINK LOST");
#endif
        int pending=finish && live_radio_pending();
        if (finish && !pending) live_pair_only=0;
        irq_on();
        if (!pending) return;
    }
    rf_stop("BT BUSY");
}
#endif
#endif

/* audio_start has filled both halves with zeroes. Discard stale pending
 * status, then measure three intervals (17408 us at 24 MHz / 544). */
COLD static void rf_check_silence(void)
{
    uint32_t t0=time_ticks(), first=0;
    int half=-1;
    if (audio_half_free()) audio_half_done();
    for (int count=0; count<4; ) {
        uint32_t now=time_ticks();
#ifdef S3_RF_BREAK
        if ((uint32_t)(now-t0)>=30000u*lsb) rf_stop("DMA TIMEOUT");
        if (!(ALNK_CON0 & 0x800u)) rf_stop("ALNK STOPPED");
        if ((CLK_CON2 & 0xf00u) || !rf_pll_ok()) rf_stop("AUDIO CLOCK");
#else
        if ((uint32_t)(now-t0)>=30000u*lsb || !(ALNK_CON0 & 0x800u) ||
            (CLK_CON2 & 0xf00u) || !rf_pll_ok()) rf_stop("AUDIO CLOCK / OFF");
#endif
        if (!audio_half_free()) continue;
        int next=audio_playing_half();
        audio_half_done();
        if (next==half) rf_stop("AUDIO DMA / OFF");
        if (!count) first=now;
        if (++count==4) {
            uint32_t dt=now-first;
#ifdef S3_RF_BREAK
            if (dt<16712u*lsb || dt>18104u*lsb) rf_stop("DMA RATE");
#else
            if (dt<16712u*lsb || dt>18104u*lsb) rf_stop("AUDIO DMA / OFF");
#endif
        }
        half=next;
    }
}
