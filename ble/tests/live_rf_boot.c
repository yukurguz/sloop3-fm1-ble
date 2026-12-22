/* SPDX-License-Identifier: GPL-3.0-only
 * Compile the actual early boot controller with inert board peripherals.
 * No Bluetooth, MIDI, audio or storage devices are opened. */
#include <assert.h>
#include <stdint.h>
#include <string.h>
#include <stdio.h>
#include <setjmp.h>

#define RF_BOOT_TEST
#define COLD
#define LIVE_CODE __attribute__((noinline))
#define CSYNC() ((void)0)
#define BTN_SAVE 9
#define BTN_OCT_UP 1
#define AUDIO_DATA 2,6
#define CRUMB_MAGIC 0x43524D42u
enum { W_BT_CRC=10,
#ifdef S3_RF_BREAK
       W_BT_BREAK,
#endif
       W_BT_START, W_BT_READY, W_BT_ADV, W_BT_AUDIO };
static struct { uint32_t magic,where,blocks; } crumb;
#define crumb_at(s) (crumb.where=(s))
static uint8_t live_work[0x4248], slot[32768];
static uint32_t slot_crc,len,lsb,buttons,keys,cause,clock_ticks,frames;
static int off,armed,fed,errors,plain,xip,damaged,fail,attempted,ready,enabled;
static int events,linked,edge,period,fixed,stuck,ticks;
static uint32_t ALNK_CON0,CLK_CON2,APLL_CON0,APLL_CON1;
#define APLL_STOCK0 0x45400203u
#define APLL_STOCK1 0x3f503026u
#define RF_CRC slot_crc
#define RF_IMAGE slot
#define RF_BYTES slot
#define RF_LENGTH len
static uint32_t crc32_ieee(unsigned seed,const void *data,unsigned n)
{
    uint32_t c=~seed;
    for (const uint8_t *p=data;n--;p++) {
        c^=*p;
        for (int k=0;k<8;k++) c=(c>>1)^((c&1)?0xedb88320u:0u);
    }
    return ~c;
}
static jmp_buf fault;
static const char *reason;
static int hung,shutdown,resets;
static uint16_t tilebuf[240*8];
static int lcd_tile_busy(void) { return hung; }
#define gfx_target(...) ((void)0)
#define gfx_fill(...) ((void)0)
#define gfx_text_c(f,x,y,m,c) ((void)(m))
#define gfx_finish(...) ((void)0)
#define lcd_tile_start(...) ((void)0)
static void audio_stop(void) { assert(off); ALNK_CON0=0; shutdown=1; }
#define SYS_RESET() do { assert(off && shutdown); ++resets; reason="RESET"; longjmp(fault,1); } while (0)
static void irq_off(void) { off=1; }
static void pin_out(int p,int i,int val) { assert(p==2 && i==6 && !val); }
static uint32_t time_ticks(void) { return clock_ticks+=ticks; }
static void time_wait_us(unsigned n) {
    if (n==100000) { assert(off && shutdown); reason="HALT"; longjmp(fault,1); }
    clock_ticks+=n*lsb;
}
static void sys_wdt_arm(void) { assert(off); armed=1; }
static void sys_wdt_feed(void) { assert(armed || shutdown); ++fed; }
static uint32_t sys_reset_bits(void) { return cause; }
static int sys_p33_timeouts(void) { return errors; }
static int panel_step(void) {
    if (++frames>242 && !stuck && !enabled) buttons=0;
    return frames%11==0;
}
#ifdef S3_RF_SOLO
static int stopped,hand_pumps,queued;
static unsigned steps;
static void cpu1_stop(void) { assert(off && !enabled); ++stopped; }
static void irq_on(void) { assert(off); off=0; }
static int live_radio_pending(void) { assert(off); return queued; }
#endif
static uint32_t panel_raw_buttons(void) { return buttons; }
static uint32_t panel_keys(void) { return keys; }
static void panel_button_edges(void *p) { assert(!p && !buttons); }
static void panel_key_edges(void *p) { assert(!p && !keys); }
static void panel_dark(void) { assert(off); }
static int flash_xip_on(void) { return xip; }
static void flash_plain_from(uint32_t n) { assert(n==0x93000 && xip); plain=1; }
static void *copy_to_scratch(void *d,const void *s,size_t n) {
    assert(plain && armed && off && n<=sizeof live_work);
    memcpy(d,s,n);
    if (damaged) live_work[n-1]^=1;
    return d;
}
static int live_radio_prepare(void) {
    assert(!attempted && armed && fed && off && !ALNK_CON0 && !enabled);
    assert(!memcmp(live_work,slot,len) && crumb.where==W_BT_START);
    ++attempted;
    if (fail==2) APLL_CON1^=1;
    return ready=fail!=1;
}
static void live_radio_start(void) {
#ifdef S3_RF_SOLO
    assert(off && stopped==1);
    irq_on(); /* models final instruction of live_radio_start */
#endif
    assert(!off && ready && !ALNK_CON0 && crumb.where==W_BT_ADV);
    for (size_t i=0;i<sizeof live_work;i++) assert(!live_work[i]);
    enabled=1;
}
static int live_radio_established(void) { return linked; }
static int live_radio_events(void) { return events; }
static int live_radio_up(void) { return enabled; }
#ifdef S3_RF_GATE
#define PAIR_MAGIC 0x42544731u
#define BTN_HOME 8
enum { W_PAIR=W_BT_AUDIO+1, W_HANDOFF, LIVE_LOCKED=8 };
static unsigned pair_mark,live_pair_only,pass,generation,mode,enc;
static int valid;
static struct { unsigned phase,pin; } live;
static unsigned panel_buttons(void) { return buttons; }
static int panel_raw_enc_take(int i) { assert((unsigned)i==enc++); return 0; }
static unsigned live_radio_epoch(void) { return generation; }
static int live_pair_ready(void) { return valid; }
static char *put_s(char *p,const char *s) { while (*s) *p++=*s++; return p; }
static char *put_u(char *p,uint32_t n) { return p+sprintf(p,"%u",n); }
static void live_transfer_pump(uint32_t now,uint32_t rate) {
    (void)now;
#ifdef S3_RF_SOLO
    if (crumb.where!=W_PAIR) {
        assert(live_pair_only && !off && enabled && pass==4200);
        ++hand_pumps;
        if (mode==4 && hand_pumps==1) valid=0;
        if (mode==5 && hand_pumps==2) ++generation;
        if (mode==6 && edge==4) valid=0;
        if (mode==7 && edge==4) ++generation;
        queued=(mode==8 || hand_pumps==3);
        return;
    }
    /* 70 us + 10 us per synthetic timer read, in place of 1 ms. */
    if (++steps%12) return;
#endif
    assert(armed && enabled && !off && !ALNK_CON0 && edge<=0 && rate==60);
    assert(live_pair_only && crumb.where==W_PAIR && pair_mark==PAIR_MAGIC);
    /* Simulated phone and button timeline. The final gesture must be fresh
     * even if a key was held during pairing or through a reconnection. */
    ++pass;
    assert(pass<=4200);
    if (pass==80) live.pin=123456;
    if (pass==110) live.phase=LIVE_LOCKED;
    if (pass==150) { live.phase=0; ++generation; valid=1; }
    if (pass==1950) ++generation;            /* replaced during HOME */
    if (pass==3000) valid=0;                /* dropped after hold, before release */
    if (pass==3150) { ++generation; valid=1; }
    buttons=((pass<750) || (pass>=800 && pass<880) ||
             (pass>=900 && pass<1600) || (pass>=1700 && pass<2340) ||
             (pass>=2400 && pass<3060) || (pass>=3300 && pass<4200)) ? 1u<<BTN_HOME : 0;
    keys=(pass==1300);
#ifdef S3_RF_SOLO
    /* A physical HOME press just before PIN success only becomes visible
     * two completed key scans later. This hold must not start audio. */
    if (mode==9 && pass<=151) buttons=0;
#endif
    if (mode==1 && pass==85) enabled=0;
    if (mode==2 && pass==85) hung=1;
    if (mode==3 && pass==85) APLL_CON1^=1;
}
#endif
static int audio_half_free(void) { return period && clock_ticks/60u>=(unsigned)(edge+1)*period; }
static int audio_playing_half(void) { return fixed?0:(edge&1); }
static void audio_half_done(void) { ++edge; }
#ifdef S3_RF_BREAK
static char crash_msg[96];
#define FLASH_WIN 0x02000000u
static void smp_bank_set(const uint8_t *p) {
    assert((uintptr_t)p==FLASH_WIN+0x45400u && armed && off && !plain && !attempted && !enabled);
    assert(crumb.where==W_BT_BREAK && !ALNK_CON0);
}
static int slice_scan_poll(void) { assert(crumb.where==W_BT_BREAK); return 0; }
#ifdef S3_RF_CORE
enum { W_VOICES=3 };
static unsigned bt_tick;
#include "../../fw/live_core.h"
#endif
#include "../../fw/live_break.h"
#endif
#define memcpy copy_to_scratch
#include "../../fw/live_rf_boot.h"
#undef memcpy

static void reset(void) {
#ifdef S3_RF_SOLO
    stopped=hand_pumps=queued=steps=0;
#endif
#ifdef S3_RF_GATE
    live.phase=live.pin=pair_mark=live_pair_only=pass=generation=mode=enc=valid=0;
#endif
    crumb.magic=CRUMB_MAGIC; crumb.blocks=crumb.where=0;
#ifdef S3_RF_BREAK
    bt_diag.valid=bt_diag.scan=0;
#endif
    buttons=(1<<9)|2; keys=cause=frames=0;
    clock_ticks=UINT32_MAX-300000; lsb=60;
    ALNK_CON0=CLK_CON2=0; APLL_CON0=APLL_STOCK0; APLL_CON1=APLL_STOCK1;
    off=armed=fed=errors=plain=damaged=fail=attempted=ready=enabled=0;
    events=2; fixed=stuck=linked=edge=0; ticks=60*10; period=5803; xip=1;
    hung=shutdown=resets=0;
    len=14820;
    memset(live_work,0x52,sizeof live_work); memset(slot,0xa5,sizeof slot);
    slot_crc=crc32_ieee(0,slot,sizeof slot);
}
static void good(void) {
    assert(rf_power_on(60)==1 && ready && attempted==1 && !enabled && off);
#ifndef S3_RF_SOLO
    off=0;
#endif
    rf_advertise(); assert(enabled);
#ifdef S3_RF_GATE
    clock_ticks=UINT32_MAX-3480000u;
#ifdef S3_RF_SOLO
    unsigned cols=frames, id=rf_pair_gate();
    assert(live_pair_only && pass==4200 && !buttons && valid && enc==7);
    assert(id==generation && frames-cols==steps && steps==4200*12);
    rf_handoff_check(id,0);
    rf_handoff_check(id,0);
    assert(live_pair_only && hand_pumps==2 && !off);
#else
    rf_pair_gate();
    assert(!live_pair_only && pass==4200 && !buttons && valid && enc==7);
#endif
    assert(crumb.where==W_HANDOFF && pair_mark==PAIR_MAGIC);
    assert(rf_failed_reset(0x40) && rf_failed_reset(4) && !rf_failed_reset(1));
    crumb.where=1; crumb.blocks=43;
    assert(rf_failed_reset(0x40));
    pair_mark=0; assert(!rf_failed_reset(0x40));
#ifdef S3_RF_SOLO
    crumb.where=W_BT_AUDIO;
    crumb.blocks=0; pair_mark=PAIR_MAGIC;
#endif
#endif
    clock_ticks=0; ALNK_CON0=0x800; rf_check_silence(); assert(edge==4);
#ifdef S3_RF_SOLO
    rf_handoff_check(id,1);
    assert(!live_pair_only && !queued && hand_pumps==4 && !off);
#endif
}
#define REJECT(expr) do { reason=0; if (!setjmp(fault)) { expr; assert(0); } assert(reason && shutdown && !ALNK_CON0); } while(0)
int main(void)
{
    for (unsigned b=0;b<16384;b++) {
        if (b==514) continue;
        buttons=b; frames=0; lsb=60;
        assert(!rf_power_on(60) && !attempted && !armed);
    }
    reset(); keys=1; assert(!rf_power_on(60));
    reset(); cause=4; assert(!rf_power_on(60));
    for (volatile unsigned stage=W_BT_CRC;stage<=W_BT_AUDIO;stage++) {
        reset(); crumb.where=stage;
        assert(rf_failed_reset(4) && !rf_failed_reset(1));
        assert(rf_failed_reset(0x40));
        REJECT(rf_halt("BT FAIL"));
        assert(!resets && rf_failed_reset(4));
        assert(!attempted && !enabled && !frames);
        crumb.blocks=1; assert(!rf_failed_reset(4));
    }
    reset(); stuck=1; REJECT(rf_power_on(60)); assert(!attempted);
    reset(); hung=1; REJECT(rf_power_on(60)); assert(!attempted && !resets);
    reset(); REJECT(rf_power_on(0)); assert(!attempted);
    reset(); ALNK_CON0=0x800; REJECT(rf_power_on(60)); assert(!attempted);
    reset(); APLL_CON0^=1; REJECT(rf_power_on(60)); assert(!attempted);
    reset(); errors=1; REJECT(rf_power_on(60)); assert(!attempted);
    reset(); xip=0; REJECT(rf_power_on(60)); assert(!attempted);
    reset(); slot_crc=0; REJECT(rf_power_on(60)); assert(!attempted);
    reset(); slot[32767]^=1; REJECT(rf_power_on(60)); assert(!attempted);
    reset(); len=sizeof live_work+4; REJECT(rf_power_on(60)); assert(!attempted);
    reset(); damaged=1; REJECT(rf_power_on(60)); assert(!attempted && !live_work[0]);
    reset(); fail=1; REJECT(rf_power_on(60)); assert(attempted==1 && !enabled && !live_work[0]);
    assert(resets==1 && rf_failed_reset(0x40));
    REJECT(rf_halt("RF INIT")); assert(resets==1 && attempted==1);
    reset(); fail=2; REJECT(rf_power_on(60)); assert(attempted==1 && !enabled);
    reset(); events=1; REJECT(good()); assert(!ALNK_CON0 && resets==1 && crumb.where==W_BT_ADV);
    reset(); linked=1; events=0; good();
    reset(); fixed=1; REJECT(good());
    reset(); period=0; REJECT(good());
    reset(); period=4500; REJECT(good());
    reset(); period=5333; REJECT(good());
    reset(); edge=-1; good(); /* pending status on entry is discarded */
    reset(); period=7150; REJECT(good());
#ifdef S3_RF_GATE
    for (volatile int i=1;i<=3;i++) {
        reset(); mode=i; REJECT(good());
        assert(resets==1 && !edge && rf_failed_reset(0x40));
    }
    puts("PASS silent gate: pre-held HOME, short tap, notes, epoch change, disconnect, clock wrap, display, PLL, radio failure and R40");
#ifdef S3_RF_SOLO
    for (volatile int i=4;i<=8;i++) {
        reset(); mode=i; REJECT(good());
        assert(resets==1 && live_pair_only && off && rf_failed_reset(0x40));
        assert(edge==(i<6?0:4));
#ifdef S3_RF_BREAK
        assert(bt_diag.valid==BT_STOP_MAGIC && !bt_diag.scan);
        const char *expected=i==8 ? "BT BUSY" : i%2 ? "BT LINK CHANGED" : "BT AUTH LOST";
        assert(!strcmp((const char *)bt_diag.why,expected));
#endif
    }
    reset(); mode=9; good();
    puts("PASS Solo: CLI to radio, 50400 polled columns, delayed HOME debounce, link loss and epoch change before/after silent DMA, pending request, bounded retries");
#endif
#endif
    reset(); good();
    puts("PASS cold boot: 16384 button masks, WDT, release, clock, CRC, copy, RF failure, IRQ wait, DMA timing, wrap and success (simulated)");
}
