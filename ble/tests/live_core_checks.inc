/* SPDX-License-Identifier: GPL-3.0-only
 * PC-only linker probes. Count actual worker calls instead of trusting
 * host/hal.c's stubbed cpu1_running(). Exercise app_main past block 45. */
enum { VOICE_RESET=5 };
static const char *core_mode,*expected_detail;
static unsigned starts,stops,ids,requests,waits,full,split,retries;
static uint32_t core_before;
static uint64_t core_start_ns;
static unsigned heartbeats;
#ifdef S3_RF_CORE_DUAL
enum { hold_bt=0 };
#else
enum { hold_bt=1 };
#endif
static int core_case(const char *s) { return core_mode && !strcmp(core_mode,s); }
static void core_check_boot(void) {
    int held=bt && hold_bt;
    assert(starts==!held && ids==!held && two==!held);
    assert(stops==(unsigned)!!bt && !requests && !waits);
    assert(bt_core.held==(unsigned)held && !bt_core.worker && !bt_core.main);
}
static void core_begin_render(void) {
    assert(authorized && !live_pair_only && !gb_blocks && halves==5 && seen==34);
    core_check_boot();
    assert(hs[HS_CORE2]);
    if (core_case("minute")) core_start_ns=tw_ns;
    if (core_case("settings")) hs[HS_CORE2]=0;
    forbid_lcd=0;
}
static void core_crash(const char *detail) {
    /* Exactly the retained radio count in the photograph. Never longjmp
     * from a real worker thread. Injection uses only the deferred twin. */
    assert(!core_case("thread") && gb_blocks==45 && crumb.blocks==45);
    assert(crumb.where==W_VOICES && !bt_diag.valid && !bt_diag.scan);
    expected_detail=detail;
    trace=5377;
    inject=VOICE_RESET;
    longjmp(reboot,VOICE_RESET);
}
int __real_cpu1_start(void);
int __wrap_cpu1_start(void) {
    assert(!bt || (!hold_bt && authorized && live_pair_only));
    ++starts; return __real_cpu1_start();
}
uint32_t __real_cpu1_core_id(void);
uint32_t __wrap_cpu1_core_id(void) {
    assert(starts==1); ++ids; return __real_cpu1_core_id();
}
void __real_cpu1_stop(void);
void __wrap_cpu1_stop(void) {
    if (audio) assert(bt_core.main==VC_STOP && core_case("timeout"));
    ++stops; __real_cpu1_stop();
}
int __real_cpu1_run(cpu1_fn,uint32_t);
int __wrap_cpu1_run(cpu1_fn fn,uint32_t arg) {
    assert(!bt_core.held && starts && two && fn==job_voices);
    assert(bt_core.main==VC_SEND && arg==gb_blocks);
    ++requests;
    if (core_case("busy") && arg==45) return 0;
    return __real_cpu1_run(fn,arg);
}
int __real_cpu1_wait(uint32_t);
int __wrap_cpu1_wait(uint32_t us) {
    assert(!bt_core.held && bt_core.main==VC_WAIT && us==4000);
    ++waits;
    if (gb_blocks==45) {
        if (core_case("wait-reset")) core_crash("C0 WAIT C1 OLD TK");
        if (core_case("timeout")) return -1;
    }
    int r=__real_cpu1_wait(us);
    assert(!r && bt_core.worker==((gb_blocks<<2)|VW_DONE));
    if (gb_blocks==45 && core_case("join-reset")) core_crash("C0 WAIT C1 DONE TK");
    return r;
}
void __real_snd_render_voices(gb_sound *,gb_bus *,int,int);
void __wrap_snd_render_voices(gb_sound *s,gb_bus *bus,int part,int parts) {
    if (!part) {
        assert(crumb.where==W_VOICES && gb_blocks==crumb.blocks);
        if (parts==1) {
            assert(bt_core.main==((core_case("busy") && gb_blocks==45) ? VC_BUSY : VC_SINGLE));
            ++full;
        } else {
            assert(parts==2 && !bt_core.held && bt_core.main==VC_HALF);
            ++split;
        }
        if (gb_blocks==45 && core_case("reset"))
            core_crash(hold_bt ? "C0 FULL C1 HELD TK" : "C0 HALF C1 OLD TK");
    } else if (core_case("timeout") && gb_blocks==45) {
        assert(bt_core.main==VC_RETRY && stops==2 && !two);
        ++retries;
    } else {
        assert(bt_core.worker==((gb_blocks<<2)|VW_RUN));
        if (gb_blocks==45 && core_case("worker-reset")) core_crash("C0 WAIT C1 RUN TK");
    }
    __real_snd_render_voices(s,bus,part,parts);
}
static void core_check_normal(void) {
    /* Ordinary boot must still be able to schedule and join real jobs. */
    assert(two && hs[HS_CORE2] && !bt_core.held);
    int32_t out[GB_BLOCK*2];
    render_block(out);
    assert(requests==1 && waits==1 && split==1 && cpu1_jobs()==1);
    assert(bt_core.main==VC_JOIN && bt_core.worker==VW_DONE);
    uint32_t where=crumb.where;
    crumb_at(W_VOICES);
    setenv("TWIN_RST","64",1);
    crumb_report();
    assert(strstr(crash_msg,"C0 JOIN C1 DONE"));
    unsetenv("TWIN_RST");
    crash_msg[0]=0;
    crumb_at(where);
    puts("PASS normal CPU1 start, worker, join and retained diagnostic");
}
static void core_half(const int32_t *lr,uint32_t frames) {
    assert(live_on && live_page && authorized==1 && audio && !live_pair_only);
    assert(bt_core.main==VC_JOIN && frames==HALF_FRAMES);
    if (core_case("music")) {
        /* Exercise the GLO transport and real voices on all tracks. No
         * hardware, external MIDI, project changes or audio file output. */
        static unsigned tracks,peak;
        if (gb_blocks==8) {
            live_controls(1u<<BTN_GLO);
            assert(Q.playing);
            for (int t=0;t<NTRK;t++)
                for (int k=0;k<4;k++)
                    snd_note_on(&S,GB_OWNER(OWN_MIDI,t),t,t==3 ? k : 48+3*k,0.65f);
        }
        if (gb_blocks>8 && gb_blocks<=900) {
            assert(Q.playing);
            tracks|=busA.live | (two ? busB.live : 0);
            unsigned n=snd_voices(&S);
            if (peak<n) peak=n;
        }
        if (gb_blocks==900) {
            for (int t=0;t<NTRK;t++) snd_owner_off(&S,GB_OWNER(OWN_MIDI,t));
            live_controls(1u<<BTN_GLO);
            assert(!Q.playing && tracks==((1u<<NTRK)-1) && peak>=NTRK);
            printf("PASS GLO play/stop, active track mask=%x, peak voices=%u\n",tracks,peak);
        }
    } else assert(!Q.playing);
    if (core_case("settings") && gb_blocks==64) hs[HS_CORE2]=1;
    unsigned goal=core_start_ns ? 45056u : 1024u;
    if (gb_blocks<goal) return;
    assert(gb_blocks==goal && full+split==goal && hs[HS_CORE2]);
    if (core_start_ns) {
        assert(heartbeats==6 && tw_ns-core_start_ns>=60000000000ull);
        printf("PASS one AUTH, %u live heartbeats, %llu simulated ms\n",
               heartbeats,(unsigned long long)((tw_ns-core_start_ns)/1000000));
    }
    assert(!strstr(core_mode,"reset") && !tw_window_reads_while_off && !tw_stale_reads);
    assert(V.page==UI_LIVE && live.phase==LIVE_READY);
    assert(!strcmp(V.sub,hold_bt ? "CONNECTED 1C" : "CONNECTED"));
    assert(core_before==crc32_ieee(0,tw_flash,TW_FLASH) && !preset_ops);
    if (hold_bt) {
        assert(!two && !starts && !requests && !waits && !cpu1_jobs() && !bt_core.worker);
        assert(full==goal && !split && stops==1 && bt_core.held);
    } else if (core_case("timeout")) {
        assert(!two && retries==1 && waits==46 && requests==46 && stops==2 && cpu1_jobs()==45);
    } else {
        unsigned skipped=core_case("busy") ? 1 : core_case("settings") ? 64 : 0;
        assert(two && split==goal-skipped && cpu1_jobs()==split && waits==split && !retries);
    }
    printf("PASS %s %u blocks, start=%u requests=%u waits=%u full=%u split=%u retry=%u, %s, flash unchanged\n",
           core_mode,goal,starts,requests,waits,full,split,retries,V.sub);
    exit(0);
}
