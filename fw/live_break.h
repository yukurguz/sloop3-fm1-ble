/* SPDX-License-Identifier: GPL-3.0-only
 * BT Break. CPU0 only, with the flash window on. The factory bank is
 * available before radio init. User slots require the regular flash setup. */
#pragma once

/* One extra multiple of eight bytes, outside the radio scratch and stacks.
 * Never retain pointers into a previous run. Commit a reason last. */
static volatile struct {
    uint32_t valid, scan;
    char why[24];
} bt_diag __attribute__((section(".noinit.bt_diag")));
#define BT_STOP_MAGIC 0x53544f50u

COLD __attribute__((noinline)) static void bt_scan_slices(void)
{
    /* Exactly the same termination condition as slice_scan_all(). */
    uint32_t n=0;
    do { bt_diag.scan=++n; } while (slice_scan_poll());
    bt_diag.scan=0;
}

COLD __attribute__((noinline)) static void bt_prepare_break(void)
{
    crumb_at(W_BT_BREAK);
    smp_bank_set((const uint8_t *)(uintptr_t)(FLASH_WIN + 0x45400u));
    bt_scan_slices();
    crumb_at(W_BT_CRC);
}

COLD static void bt_note_stop(const char *line)
{
    unsigned i=0;
    while (i<sizeof bt_diag.why-1 && line[i]) { bt_diag.why[i]=line[i]; ++i; }
    bt_diag.why[i]=0;
    CSYNC();
    bt_diag.valid=BT_STOP_MAGIC;
}

#ifdef S3_RF_CORE
/* Called only by the error display after restart. Never run from the
 * far LIVE slot, which has not been verified at this point. */
COLD __attribute__((noinline)) static char *bt_core_text(char *p)
{
    static const char *const names[VC_COUNT] = {
        "?", "PICK", "SEND", "HALF", "WAIT", "STOP", "RETRY", "FULL", "BUSY", "JOIN"
    };
    uint32_t a=bt_core.main, b=bt_core.worker;
    const char *worker=bt_core.held ? "HELD" :
        a==VC_SINGLE ? "OFF" : !b ? "IDLE" :
        (b>>2)!=(crumb.blocks&0x3fffffffu) ? "OLD" :
        (b&3)==VW_RUN ? "RUN" : (b&3)==VW_DONE ? "DONE" : "?";
    p=put_s(put_s(p,"C0 "),names[a<VC_COUNT ? a : 0]);
    p=put_s(put_s(p," C1 "),worker);
    *p++=' '; *p++='T'; *p++="-PUK"[bt_tick&3u];
    return p;
}
#endif
COLD static void bt_detail(void)
{
    char buf[sizeof bt_diag.why];
    if (bt_diag.valid==BT_STOP_MAGIC) {
        unsigned i=0;
        while (i<sizeof buf-1 && bt_diag.why[i]) { buf[i]=bt_diag.why[i]; ++i; }
        buf[i]=0;
        gfx_text_c(&font_s,120,148,buf,0xff80);
    } else {
        gfx_text_c(&font_s,120,148,"NO RF STOP",0xff80);
    }
    if (bt_diag.scan) {
        *put_u(put_s(buf,"SCAN "),bt_diag.scan)=0;
        gfx_text_c(&font_s,120,178,buf,0xffff);
    }
#ifdef S3_RF_CORE
    else if (crumb.where==W_VOICES) {
        *bt_core_text(buf)=0;
        gfx_text_c(&font_s,120,178,buf,0xffff);
    }
#endif
}
