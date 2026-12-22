/* SPDX-License-Identifier: GPL-3.0-only
 * PC only. Exercise the actual startup, storage, LIVE authorization, UI
 * and retained fault report. No real USB, audio or Bluetooth devices. */
#include <assert.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "../../host/twin.h"
#include "../../hal/fm1/fm1.h"
#include "../../hal/fm1/board.h"
#include "../../hal/fm1/audio.h"
#include "../../hal/fm1/panel.h"
#include "../../hal/fm1/usb.h"
#undef APLL_CON0
#undef APLL_CON1
#undef CLK_CON2
#undef ALNK_CON0
#undef SYS_RESET
#undef CSYNC
#define APLL_CON0 APLL_STOCK0
#define APLL_CON1 APLL_STOCK1
#define CLK_CON2 0u
static unsigned ALNK_CON0;
#ifdef S3_RF_BREAK
#include <setjmp.h>
static jmp_buf reboot;
enum { NO_FAULT, WATCHDOG, EARLY_RESET, SCAN_RESET, IRQ_RESET };
static int inject;
#define SYS_RESET() do { assert(inject==IRQ_RESET); longjmp(reboot,IRQ_RESET); } while (0)
#else
#define SYS_RESET() abort()
#endif
#define CSYNC() ((void)0)
#define pin_out(...) ((void)0)
#define RF_BOOT_TEST
#define RF_IMAGE (tw_flash + 0x97000)
#define RF_BYTES RF_IMAGE
#define RF_LENGTH 32u
static uint32_t expected_crc;
#define RF_CRC expected_crc
static int bt, radio, ticks, audio, halves, authorized, forbid_lcd, saved, fault;
static unsigned probes, trace, seen, tiles, polls, preset_ops;
static uint64_t linked_at;
static void observe_stage(unsigned n);
static int start_audio(int32_t *buf,uint32_t words);
static int test_lcd_busy(void);
static void test_lcd_tile(int,int,int,int,const void *);
static void test_usb_poll(void);
static void test_panel_tick(void), test_usb_tick(void);
#define audio_start start_audio
#define lcd_tile_busy test_lcd_busy
#define lcd_tile_start test_lcd_tile
#define usb_midi_poll test_usb_poll
#define panel_tick test_panel_tick
#define usb_tick test_usb_tick
#include "boot.inc"
#undef audio_start
#undef lcd_tile_busy
#undef lcd_tile_start
#undef usb_midi_poll
#undef panel_tick
#undef usb_tick

#ifdef S3_RF_CORE
#include "live_core_checks.inc"
#endif

#ifdef S3_RF_BREAK
static unsigned early_polls, late_polls, registered;
static int users;
enum { FULL_ZONE=(SMP_USR_SIZE-512)*2 };
static void fill_users(void) {
    static const uint32_t offsets[]={0xa0000,0xb4000,0xc8000,0xe7000};
    for (int k=0;k<SMP_NUSR;k++) {
        uint8_t *p=tw_flash+offsets[k];
        memset(p,0,512);
        memcpy(p,"FSMP",4);
        p[4]=p[6]=1;
        uint32_t len=FULL_ZONE/2;
        smp_zone z={.n=FULL_ZONE, .le=FULL_ZONE-1, .rate=65536, .root16=960, .hi=127};
        memcpy(p+16,&len,4);
        memcpy(p+32,&z,sizeof z);
        for (uint32_t i=0;i<len;i++) p[512+i]=(uint8_t)(i*37u+k*53u);
        assert(smp_user_head_ok(p)==1);
    }
}
static slc_tab factory;
static char display[3][96];
static uint64_t restarted;
void __real_gfx_text_c(const gfx_font *,int,int,const char *,uint16_t);
void __wrap_gfx_text_c(const gfx_font *f,int x,int y,const char *s,uint16_t c) {
    if (fault && (y==117 || y==148 || y==178)) {
        int i=y==117 ? 0 : y==148 ? 1 : 2;
        assert(strlen(s)<sizeof display[i]);
        strcpy(display[i],s);
    }
    __real_gfx_text_c(f,x,y,s,c);
}
/* sample.c eagerly drains on the host. Defer only those extra calls so
 * that the tested code sees the target's queue at each boot phase. */
void __real_slice_scan_all(void);
void __wrap_slice_scan_all(void) {
    if (crumb.where==W_BT_BREAK) {
        assert(bt && !registered++ && !radio && !authorized && !ticks && !audio);
        return;
    }
    if (bt_stage==10 || bt_stage==19) { assert(!bt || bt_stage==19); return; }
    assert(!bt && bt_stage==20);
    __real_slice_scan_all();
}
int __real_slice_scan_poll(void);
int __wrap_slice_scan_poll(void) {
#ifdef S3_RF_CORE
    if (live_on) return __real_slice_scan_poll();
#endif
    assert(bt && !ticks && !audio && !polls && flash_xip_on());
    if (crumb.where==W_BT_BREAK) {
        assert(!radio && !authorized && !bt_stage && !pair_mark && registered==1);
        assert(bt_diag.scan==++early_polls);
        if (inject==EARLY_RESET && early_polls==4) longjmp(reboot,EARLY_RESET);
    } else {
        assert(crumb.where==W_HANDOFF && bt_stage==20 && live_pair_only && authorized && radio);
        assert(bt_diag.scan==++late_polls);
        if (inject==SCAN_RESET) { trace=14910; longjmp(reboot,SCAN_RESET); }
    }
    return __real_slice_scan_poll();
}
#endif

static uint64_t tw_ns_now(void) { return tw_ns; }
const char *tw_job_name(void) { return "boot"; }
void twin_fail_hook(void) { abort(); }
void twin_flash_unerased(uint32_t a) { abort(); }
void twin_end(int code) { abort(); }
void tw_live_handoff(uint64_t a,uint64_t b) { abort(); }
void twin_flash_op(int k,uint32_t a,uint32_t n) {
    if (!bt) return;
    /* Stock first boot initializes the user sound bank on blank flash.
     * A returning instrument with that bank already present must not write. */
    assert(!saved && authorized && bt_stage==13 && crumb.where==W_HANDOFF);
    assert(a>=STORE_SOUNDS_AT && a+n<=STORE_SOUNDS_AT+8192);
    ++preset_ops;
}
void twin_audio(const int32_t *lr,uint32_t frames) {
#ifdef S3_RF_CORE
    if (live_on) { core_half(lr,frames); return; }
#endif
    assert(audio && bt && bt_stage==33 && live_pair_only);
    for (unsigned i=0;i<2*frames;i++) assert(lr[i]==0);
    ++halves;
}
static int test_lcd_busy(void) {
    if (forbid_lcd) fprintf(stderr,"Unexpected LCD wait: where=%u stage=%u tiles=%u t=%llu audio=%d\n",
                            crumb.where,bt_stage,tiles,(unsigned long long)tw_ns,audio);
    assert(!forbid_lcd); return lcd_tile_busy();
}
static void test_lcd_tile(int x,int y,int w,int h,const void *p) {
    assert(!forbid_lcd); ++tiles; lcd_tile_start(x,y,w,h,p);
}
static void test_usb_poll(void) { assert(!forbid_lcd); ++polls; usb_midi_poll(); }
static int start_audio(int32_t *buf,uint32_t words) {
    if (bt) assert(bt_stage==32 && authorized && ticks && live_pair_only);
    assert(!audio++);
    ALNK_CON0=0x800u;
    return audio_start(buf,words);
}
static void test_panel_tick(void) { assert(bt_tick==1); panel_tick(); }
static void test_usb_tick(void) { assert(bt_tick==2); usb_tick(); }
int irq_start_with_radio(void (*fn)(void)) {
    assert(bt && authorized && bt_stage==29 && !audio && !bt_tick);
#ifdef S3_RF_BREAK
    if (inject==IRQ_RESET) { trace=42; return 0; }
#endif
    for (int i=0;i<4;i++) { fn(); assert(bt_tick==3); ++ticks; }
    return 1;
}
int live_radio_prepare(void) {
#ifdef S3_RF_BREAK
    assert(registered==1 && early_polls==8 && !late_polls && !bt_diag.scan && !bt_diag.valid);
    assert(smp_bank_ok() && slc_tabs[0].len==32000 && slc_tabs[0].non==13);
    factory=slc_tabs[0];
#endif
    assert(!audio && !radio); return 1;
}
int live_radio_prepared(void) { return radio; }
void live_radio_start(void) { assert(!audio && !radio++); linked_at=tw_ns; }
int live_radio_up(void) { return radio; }
int live_radio_events(void) { return 2; }
int live_radio_established(void) { return live_radio_linked(); }
int live_radio_linked(void) { return radio && tw_ns-linked_at>=50000000; }
uint32_t live_radio_epoch(void) { return live_radio_linked(); }
int live_radio_pending(void) { return 0; }
void live_radio_stop(void) { abort(); }
uint32_t live_radio_pin(void) { return 123456; }
uint32_t live_irq_trace(void) { return trace; }
unsigned live_radio_take(uint8_t q[20],uint32_t epoch) {
#ifdef S3_RF_CORE
    if (core_start_ns && tw_ns-core_start_ns >= (heartbeats+1u)*10000000000ull) {
        assert(epoch==1 && live_on && authorized==1 && !live_pair_only);
        q[0]=(uint8_t)(8+heartbeats);
        q[1]=12;
        return 2;
    }
#endif
    if (authorized || tw_ns-linked_at<100000000) return 0;
    assert(epoch==1 && live_pair_only && !audio);
    memcpy(q,(uint8_t[]){7,1,0x40,0xe2,1,0},6);
    return 6;
}
void live_radio_reply(const uint8_t r[20],unsigned n,uint32_t epoch) {
#ifdef S3_RF_CORE
    if (core_start_ns && r[1]==12) {
        assert(epoch==1 && n==6 && r[0]==8+heartbeats && !r[2] && r[3]==1 && r[4]==LIVE_READY && !r[5]);
        ++heartbeats;
        return;
    }
#endif
    assert(epoch==1 && n==4 && r[0]==7 && r[1]==1 && r[2]==0 && r[3]==1);
    ++authorized;
}
void twin_tick(void) {
#ifdef S3_RF_CORE
    if (live_on) {
        if (forbid_lcd) core_begin_render();
        tw_btn=0;
        return;
    }
#endif
#ifdef S3_RF_BREAK
    if (fault && tw_ns-restarted>150000000) {
#ifdef S3_RF_CORE
        if (fault==VOICE_RESET) {
            assert(!radio && !audio && !polls && !splash_on && tiles==30);
            assert(!strcmp(display[0],"R40 VOICES I5377B45"));
            assert(!strcmp(display[1],"NO RF STOP") && !strcmp(display[2],expected_detail));
            printf("PASS retained [%s] [%s] [%s], no retry\n",display[0],display[1],display[2]);
            exit(0);
        }
#endif
        static const char *const codes[]={"","R04 S29U I3331B0","R40 BREAK","R40 S20- I14910B0","R40 S29- I42B0"};
        assert(!radio && !audio && !polls && !splash_on && tiles==30);
        assert(!strcmp(display[0],codes[fault]));
        assert(!strcmp(display[1],fault==IRQ_RESET ? "BT IRQ" : "NO RF STOP"));
        assert(!strcmp(display[2],fault==EARLY_RESET ? "SCAN 4" : fault==SCAN_RESET ? "SCAN 1" : ""));
        printf("PASS retained screen [%s] [%s] [%s], no radio retry or audio\n",display[0],display[1],display[2]);
        exit(0);
    }
#else
    if (fault && tw_ns>150000000) {
        assert(!radio && !audio && !polls && !splash_on && tiles==30);
        assert(!strcmp(crash_msg,"R04 S29U I3331B0"));
        printf("PASS %s: retained fault displayed without retry or sound\n",crash_msg);
        exit(0);
    }
#endif
    if (!bt || forbid_lcd) return;
    if (!radio) {
        if (tw_ns>=40000000) tw_btn=0;
    } else if (authorized) {
        uint64_t elapsed=tw_ns-linked_at;
        /* The simulated SPI at 12 MHz needs ~77 ms per complete banner.
         * Wait for the login screen and three complete released scans. */
        tw_btn=elapsed>=400000000 && elapsed<1100000000 ? 1u<<BTN_HOME : 0;
        if (elapsed>=1100000000 && !audio) forbid_lcd=1;
    }
}
static void observe_stage(unsigned n) {
    if (!bt || !n) return;
#ifdef S3_RF_BREAK
    assert(!bt_diag.valid && !bt_diag.scan && !memcmp(&factory,&slc_tabs[0],sizeof factory));
#endif
    assert(pair_mark==PAIR_MAGIC && authorized==1 && radio && live_pair_only);
    assert(forbid_lcd && !splash_on && !polls && !crumb.blocks);
    if (saved && n==18) { assert(seen==15); seen=17; } /* no migration */
    assert(n==++seen && n==bt_stage);
    assert(crumb.where==(n<=32 ? W_HANDOFF : W_BT_AUDIO));
    assert((n>=33)==!!audio && (n>=30)==!!ticks);
    assert(flash_xip_on());
    /* Simulate retained values, leaving the real sequence running.
     * R04 = watchdog, R40 = requested reset. TIMER5 can nest in BLE. */
    uint32_t saved=bt_tick;
    for (unsigned r=4;r<=64;r*=16) {
        setenv("TWIN_RST",r==4 ? "4" : "64",1);
        assert(rf_failed_reset(r) && !rf_failed_reset(1));
        for (unsigned i=0;i<8;i++) for (unsigned t=0;t<4;t++) {
            char want[32];
            trace=(i<<16)|3331;
            bt_tick=t;
            crumb_report();
            snprintf(want,sizeof want,"R%02X S%u%c %c3331B0",r,n,"-PUK"[t],"IXEACDFT"[i]);
            assert(!strcmp(crash_msg,want));
            ++probes;
        }
    }
    unsetenv("TWIN_RST"); crash_msg[0]=0; bt_tick=saved;
}
static void load(const char *dir,const char *name,unsigned addr,unsigned limit) {
    char path[512]; snprintf(path,sizeof path,"%s/%s",dir,name);
    FILE *f=fopen(path,"rb"); assert(f);
    size_t n=fread(tw_flash+addr,1,limit,f);
    assert(n && fgetc(f)==EOF && !ferror(f)); fclose(f);
}
int main(int argc,char **argv) {
    assert(argc==4);
    saved=!strcmp(argv[1],"saved");
    fault=!strcmp(argv[1],"watchdog");
    bt=saved || !strcmp(argv[1],"bluetooth");
#ifdef S3_RF_CORE
    if (!strncmp(argv[1],"core-",5)) {
        core_mode=argv[1]+5;
        bt=saved=1;
        if (!strcmp(core_mode,"thread")) setenv("TWIN_CPU1","thread",1);
    }
    bt_core.main=bt_core.worker=bt_core.held=~0u;
#endif
#ifdef S3_RF_BREAK
    users=!strcmp(argv[1],"users");
    if (users) bt=saved=1;
    if (!strcmp(argv[1],"early-reset")) inject=EARLY_RESET;
    if (!strcmp(argv[1],"scan-reset")) inject=SCAN_RESET;
    if (!strcmp(argv[1],"irq-reset")) inject=IRQ_RESET;
    if (inject) bt=1;
    /* A stale marker on cold power-on may not contaminate a later fault. */
    if (!fault) { bt_diag.valid=BT_STOP_MAGIC; bt_diag.scan=65535; }
#endif
    int calibration=!strcmp(argv[1],"calibration");
    memset(tw_flash,255,sizeof tw_flash);
    load(argv[2],"base/fw.area",0x4000,0x74000);
    load(argv[2],"projects.slot",0x97000,32768);
    memcpy(&expected_crc,tw_flash+0x43fc,4);
    enum { banks = STORE_SOUNDS_AT + 8192 - STORE_BASE };
    if (saved) {
        FILE *f=fopen(argv[3],"rb"); assert(f);
        assert(fread(tw_flash+STORE_BASE,1,banks,f)==banks); fclose(f);
    }
#ifdef S3_RF_BREAK
    if (users) fill_users();
#endif
    uint32_t project_crc=crc32_ieee(0,tw_flash+STORE_BASE,STORE_SOUNDS_AT-STORE_BASE);
    uint32_t memory_crc=crc32_ieee(0,tw_flash,sizeof tw_flash);
    tw_flash_init();
    tw_btn=bt ? (1u<<BTN_OCT_UP)|(1u<<BTN_SAVE) : calibration ? 3u : 0;
    bt_stage=34; bt_tick=2; pair_mark=PAIR_MAGIC; crumb.magic=0;
    if (fault) {
        setenv("TWIN_RST","4",1);
        bt_stage=29; trace=3331;
        crumb.magic=CRUMB_MAGIC; crumb.where=W_HANDOFF;
    }
#ifdef S3_RF_BREAK
    if (setjmp(reboot)) {
        /* Model a warm restart, keeping the actual retained words written
         * at the failure site. Do not retry even if the chord is held. */
#ifdef S3_RF_CORE
        if (inject==VOICE_RESET) {
            audio_stop();
            audio=polls=live_on=splash_on=0;
        }
#endif
        assert(!audio && !fault);
        fault=inject;
        restarted=tw_ns;
        bt=radio=authorized=forbid_lcd=tiles=0;
        tw_btn=(1u<<BTN_OCT_UP)|(1u<<BTN_SAVE);
        setenv("TWIN_RST","64",1);
    }
#endif
#ifdef S3_RF_CORE
    if (core_mode && !fault) {
        core_before=memory_crc;
        app_main(60);
        abort();
    }
#endif
    start(60);
    assert(!fault);
#ifdef S3_RF_CORE
    core_check_boot();
    if (!bt && !calibration) core_check_normal();
#endif
#ifdef S3_RF_BREAK
    assert(!bt_diag.valid && !bt_diag.scan && slc_tabs[0].len==32000);
    if (bt) {
        assert(registered==1 && early_polls==8);
        assert(!memcmp(&factory,&slc_tabs[0],sizeof factory));
        if (users) {
            assert(late_polls==SMP_NUSR*2*((FULL_ZONE+8191)/8192));
            for (int k=1;k<=SMP_NUSR;k++) assert(slc_tabs[k].len==FULL_ZONE);
            printf("PASS BREAK: no repeat, four USR slots, %u samples each, %u polls at S20\n",
                   FULL_ZONE,late_polls);
        } else {
            assert(late_polls==1);
            puts("PASS BREAK: eight pre-radio polls, no repeat after AUTH, S20 empty, table intact");
        }
    } else assert(!registered && !early_polls && !late_polls);
#endif
    assert(audio==1 && !tw_window_reads_while_off && !tw_stale_reads);
    if (!bt) {
        assert(!radio && !pair_mark && !live_on && !live_page && tiles && polls);
        assert(calibration ? (cal_step>=0 && !splash_on) : (cal_step<0 && splash_on && V.page==UI_SPLASH));
        if (!calibration) {
            Q.bpm=133.0f;
            assert(save_now()==2);
            FILE *f=fopen(argv[3],"wb"); assert(f);
            assert(fwrite(tw_flash+STORE_BASE,1,banks,f)==banks); assert(!fclose(f));
        }
        printf("PASS %s: %u display tiles before music, no radio\n",argv[1],tiles);
        return 0;
    }
    assert(probes==(saved ? 32 : 34)*64 && halves==5 && !live_pair_only && !splash_on);
    if (saved) {
        uint32_t addr,len,crc;
        assert(proj_used && Q.bpm==133.0f);
        assert(store_proj_find(&addr,&len,&crc)==0 && len && addr==proj_at);
        assert(crc32_ieee(0,tw_flash+addr,len)==crc);
    }
    assert(crc32_ieee(0,tw_flash+STORE_BASE,STORE_SOUNDS_AT-STORE_BASE)==project_crc);
    if (saved) assert(!preset_ops && crc32_ieee(0,tw_flash,sizeof tw_flash)==memory_crc);
    else assert(preset_ops);
    assert(crumb.where==W_LOOP && live_on && live_page && tile_i<0 && !polls);
    unsigned prev=tiles;
    forbid_lcd=0;
    for (int i=0;i<1000;i++) {
        ui_step();
        if (tile_i<0 && tiles>prev && !lcd_tile_busy()) break;
        time_wait_us(200);
    }
    assert(V.page==UI_LIVE && tiles-prev==NTILES && tile_i<0 && !lcd_tile_busy() && !polls);
    printf("PASS BT: one AUTH, HOME release to LIVE without LCD I/O or USB MIDI polling, %u LIVE tiles, %d silent DMA halves, project banks unchanged, %u preset operations\n",tiles-prev,halves,preset_ops);
    printf("PASS %s: %u startup stages, %u reset reports (2 causes x 8 BLE x 4 TIMER5), panel/USB nesting markers\n",
           saved ? "saved project 133 BPM" : "blank flash",probes/64,probes);
}
