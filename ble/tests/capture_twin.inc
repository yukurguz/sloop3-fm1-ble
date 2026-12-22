/* SPDX-License-Identifier: GPL-3.0-only
 * Included by host/twin.c only for ble/capture_twin.mk. These are tests of
 * fw/main.c and the real packet producers. Stand-ins stop at USB DMA and BLE
 * notifications. A second executable omits S3_CAPTURE for the audio reference.
 */
static FILE *ct_master;
static uint32_t ct_master_frames;
static FILE *ct_file(const char *name)
{
    char path[512]; snprintf(path,sizeof path,"%s/%s",tw_out,name);
    FILE *f=fopen(path,"wb"); TL_REQUIRE(f,"cannot open %s",path); return f;
}
static void ct_write(FILE *f,const void *p,size_t n)
{
    if (f && fwrite(p,1,n,f)!=n) twin_end(1);
}

#ifdef S3_CAPTURE
#include "../../hal/fm1/usb_stem.inc"
#ifdef S3_WET
#include "wet_twin.inc"
#endif
enum { CT_CAPTURE=16, CT_COURSE, CT_STOP=0, CT_START=1, CT_PING=2 };
/* Transport and collection only. No call into the synth to supply audio. */
static struct {
    unsigned cccd,valid,stall,hold,clears,bytes,blocked;
    uint8_t packets[2048][CAPTURE_PACKET_BYTES];
    unsigned nr,frames;
    int32_t pcm[2*1200000];
} ct;
static FILE *ct_stems,*ct_status,*ct_reference;
static uint32_t ct_usb_frames,ct_usb_received;
#ifdef S3_LOSSLESS
static unsigned ct_pending;
#endif
static int ct_stall_usb;
int live_audio_ready(void) { return ct.valid=tl.started && tl.linked && ct.cccd; }
int live_audio_valid(void) { return ct.valid && tl.started && tl.linked && ct.cccd; }
int live_audio_drained(void) { return !ct.hold; }
void live_audio_clear(void) { ct.valid=0; ct.clears++; }
int live_audio_notify(const uint8_t *packet)
{
    if (!live_audio_valid()) return -1;
    if (ct.stall) { ct.blocked++; return 0; }
    if (ct.nr>=sizeof ct.packets/sizeof *ct.packets) twin_end(1);
    memcpy(ct.packets[ct.nr++],packet,CAPTURE_PACKET_BYTES);
    ct.bytes+=CAPTURE_PACKET_BYTES;
    return 1;
}
/* Observe the exact input to the production codec at its external symbol.
 * Replay after STOP with a fresh scratch block and without the radio. */
void __real_capture_push(const int32_t *pcm);
void __wrap_capture_push(const int32_t *pcm)
{
    if (ct.frames+GB_BLOCK>sizeof ct.pcm/sizeof *ct.pcm/2) twin_end(1);
    memcpy(ct.pcm+ct.frames*2,pcm,GB_BLOCK*2*sizeof *pcm);
    ct.frames+=GB_BLOCK;
    __real_capture_push(pcm);
}
static void ct_drain_usb(void)
{
    uint8_t data[64];
    while (!ct_stall_usb && stem_host_packet(data)) {
        ct_write(ct_stems,data,sizeof data);
#ifdef S3_LOSSLESS
        if (st.wet==2) {
            if (!ct_pending) {
                TL_REQUIRE(tl_rd32(data)==ct_usb_received && tl_rd32(data+4)==0x334d3353u &&
                           data[8]>0 && data[8]<=29,"S3M3 discontinuity at %u",ct_usb_received);
                ct_pending=data[8];
            }
            if (!--ct_pending) ct_usb_received+=GB_BLOCK;
            continue;
        }
#endif
#ifdef S3_WET
        if (ct_wet) {
            if (!ct_piece && tl_rd32(data)!=ct_usb_received) twin_end(1);
            if (++ct_piece==WET_PACKETS) { ct_usb_received+=WET_FRAMES; ct_piece=0; }
            continue;
        }
#endif
        if (ct_stems && tl_rd32(data)!=ct_usb_received) {
            printf("FAIL USB packet starts %u, expected %u\n",tl_rd32(data),ct_usb_received);
            twin_end(1);
        }
        ct_usb_received+=3;
    }
}
static int ct_request(unsigned command)
{
    uint8_t q=command;
    return tl_try(CT_CAPTURE,&q,1,1);
}
static void ct_start(void)
{
    ct.cccd=1; ct.nr=ct.frames=ct.bytes=ct.blocked=0;
    TL_REQUIRE(ct_request(CT_START)==LK_OK && tl.rn==4 && tl.r[3]==1 &&
               capture_mode==CAP_BLE && !live_page && sbuf_held(),
               "START returned %u, mode %u phase %u",tl.r[2],capture_mode,live.phase);
}
static uint32_t ct_stop(void)
{
    uint8_t q=CT_STOP;
    tl_ok(CT_CAPTURE,&q,1,4);
    uint32_t total=tl_rd32(tl.r+3);
    TL_REQUIRE(!capture_mode && !capture_count() && !sbuf_held() && !capture_peek(),
               "STOP leaked shared scratch");
    TL_REQUIRE(ct_request(CT_STOP)==LK_OK && tl.rn==7 && tl_rd32(tl.r+3)==total,
               "repeated STOP lost terminal count");
    return total;
}
static void ct_replay(unsigned total,unsigned expected_gap)
{
    static uint32_t scratch[(CAPTURE_SCRATCH+3)/4];
    TL_REQUIRE(total==(ct.frames+2)/3/CAPTURE_PACKET_FRAMES && total && ct.nr<=total,
               "%u complete packets for %u frames (%u received)",total,ct.frames,ct.nr);
    TL_REQUIRE(expected_gap ? ct.nr<total : ct.nr==total,"unexpected gap, got %u of %u",ct.nr,total);
    unsigned k=0,seen=0,gap=0,flags=0;
    capture_init(scratch);
    for (unsigned i=0;i<ct.frames;i+=GB_BLOCK) {
        __real_capture_push(ct.pcm+i*2);
        const uint8_t *p=capture_peek();
        if (!p) continue;
        if (k<ct.nr && tl_rd16(ct.packets[k])==seen) {
            const uint8_t *q=ct.packets[k++];
            TL_REQUIRE(tl_rd32(q+2)==seen*CAPTURE_PACKET_FRAMES && q[9]==gap &&
                       !memcmp(q,p,9) && !memcmp(q+10,p+10,CAPTURE_PACKET_BYTES-12),
                       "altered block, sample index or gap bit at %u",seen);
            if (gap) flags++;
            gap=0;
        } else gap=1;
        seen++; capture_pop();
    }
    capture_init(0);
    TL_REQUIRE(k==ct.nr && seen==total && flags==expected_gap,"replay %u/%u gap flags %u",k,seen,flags);
    FILE *f=ct_file("audio.ble"); ct_write(f,ct.packets,ct.bytes); fclose(f);
    f=ct_file("source.pcm"); ct_write(f,ct.pcm,ct.frames*2*sizeof *ct.pcm); fclose(f);
    f=ct_file("total.txt"); fprintf(f,"%u\n",total); fclose(f);
    printf("CAPTURE BLE: %u source frames, %u complete, %u accepted, %u gap flags, %u backpressure polls\n",
           ct.frames,total,ct.nr,flags,ct.blocked);
}
#endif

/* The normal stereo tap is still called even with the bulk endpoint open.
 * Save its input and let the simulated USB host acknowledge each packet. */
void tw_capture_usb(const int32_t *lr24,uint32_t frames)
{
    if (ct_master) {
        ct_write(ct_master,lr24,frames*2*sizeof *lr24);
        ct_master_frames+=frames;
    }
#ifdef S3_CAPTURE
    if (st_info.state==ST_RUN) {
        if (ct_reference) {
            int16_t ref[GB_BLOCK][10];
            for (unsigned i=0;i<frames;i++) for (int p=0;p<5;p++) {
                int t=POS[p];
                int left=(int)(32768.f*busA.l[t][i]),right=(int)(32768.f*busA.r[t][i]);
                ref[i][2*p]=left>32767?32767:left<-32768?-32768:left;
                ref[i][2*p+1]=right>32767?32767:right<-32768?-32768:right;
            }
            ct_write(ct_reference,ref,sizeof ref);
        }
        ct_usb_frames+=frames;
    }
    ct_drain_usb();
#endif
}

/* All variants use this identical score and block clock. Each event runs
 * between rendered DMA halves. The two-core case uses a real pthread. */
static void ct_advance(unsigned halves)
{
    uint32_t end=ct_master_frames+halves*HALF_FRAMES;
    while (ct_master_frames<end) wait_ms(0.1);
    TL_REQUIRE(ct_master_frames==end,"drifted by %d frames",ct_master_frames-end);
}
static void ct_hit(int t,int note)
{
    snd_note_on(&S,GB_OWNER(OWN_MIDI,t),t,note,0.72f);
}
static void ct_score(void)
{
    int drum=preset_of[3];
    TL_REQUIRE(drum>=0 && drum<gb_npresets && gb_presets[drum].kind==K_KIT,"seed kit %d",drum);
    /* Synthetic alignment probe only. The normal preset loader deliberately
     * keeps drums on track 5. Give all five strips a temporary identical
     * kick in the host fixture, then restore their unedited track state. */
    gb_track original[NTRK];
    memcpy(original,S.trk,sizeof original);
    for (int t=0;t<NTRK;t++) {
        S.trk[t]=original[3];
        sm_jump(&S.trk[t].level,0.55f); sm_jump(&S.trk[t].pan,0.5f);
    }
    ct_advance(12);
    for (int t=0;t<NTRK;t++) ct_hit(t,0);
    ct_advance(28);
    snd_kill(&S);
    ct_advance(24);
    memcpy(S.trk,original,sizeof original);
    /* Each strip now plays a different sound, first in isolation and
     * later together. Deliberately use the UI's fourth/fifth swap. */
    const char *names[]={"SUB BASS","RHODES","FM PLUCK","JAZZ ORGAN"};
    int notes[]={41,60,68,73,0};
    for (int p=0;p<4;p++) {
        int patch=preset_named(names[p]);
        TL_REQUIRE(patch>=0,"missing patch %s",names[p]);
        apply_preset(POS[p],patch);
    }
    for (int p=0;p<5;p++) {
        int t=POS[p];
        sm_jump(&S.trk[t].level,0.67f);
        sm_jump(&S.trk[t].pan,0.20f+0.15f*p);
        ct_hit(t,notes[p]);
        ct_advance(40);
        snd_note_off(&S,GB_OWNER(OWN_MIDI,t),t,notes[p]);
        ct_advance(12);
        snd_kill(&S);
        ct_advance(12);
    }
    for (int p=0;p<5;p++) ct_hit(POS[p],notes[p]);
    ct_advance(32);
    snd_kill(&S);
    ct_advance(32);
    /* Actual sequencer playback. Mute panel track 2 before starting,
     * unmute for the next pass. New notes must respect the mute. */
    tempo(120);
    for (int p=0;p<5;p++) {
        int t=POS[p]; seq_clear(&Q,t);
        Q.t[t].pat[Q.t[t].cur].steps=16;
        tr_note(t,0,2*SEQ_TPS,notes[p],102);
        tr_note(t,4,2*SEQ_TPS,notes[p],93);
        tr_note(t,8,2*SEQ_TPS,notes[p],90);
    }
    seq_mute(&Q,1,1); transport(1); ct_advance(68);
    seq_mute(&Q,1,0); ct_advance(134);
    transport(0); ct_advance(36); snd_kill(&S); ct_advance(34);
    TL_REQUIRE(ct_master_frames==720*HALF_FRAMES,"wrong score length");
}
/* Isolate individual effect routes with equal transport, one kit hit and
 * a long stopped section. Close no recording until the tails have run. */
static void ct_fx_score(const char *name)
{
    int both=!strcmp(name,"both");
    for (int t=0;t<NTRK;t++) {
        seq_clear(&Q,t);
        sm_jump(&S.trk[t].send_dly,both || !strcmp(name,"delay")?.70f:0.f);
        sm_jump(&S.trk[t].send_rev,both || !strcmp(name,"reverb")?.65f:0.f);
        sm_jump(&S.trk[t].send_cho,!strcmp(name,"chorus")?1.f:0.f);
    }
    sm_jump(&S.trk[3].level,.48f);
    S.dly_mix=.92f; S.dly_fb=.67f; S.rev_fb=.85f;
    tr_note(3,0,80,0,103);
    ct_advance(12);
    transport(1); sm_jump(&S.dly_time,4096.f);
    ct_advance(36);
    transport(0); snd_kill(&S);
    ct_advance(144);
    TL_REQUIRE(!Q.playing && ct_master_frames==192*HALF_FRAMES,"FX score drift");
}
static void sc_capture_audio(void)
{
    const char *mode=getenv("TWIN_SINK");
    int cores=getenv("TWIN_CORES") ? atoi(getenv("TWIN_CORES")) : 1;
    tl_panel(); tap(B_HOME);
    TL_REQUIRE(!live_page && !Q.playing && two,"not in keyboard context");
    hs[HS_CORE2]=cores==2;
    S.usb_full=mode && !strcmp(mode,"full");
    S.lowcut=0;
    /* Same observation time for all variants, independent of startup
     * and request processing. No retiming of a recorded signal. */
    while (gb_blocks<6400) wait_ms(0.1);
#ifdef S3_CAPTURE
    int wet=0;
#ifdef S3_WET
    wet=mode && !strcmp(mode,"wet");
#endif
    int usb=wet || (mode && !strcmp(mode,"stems"));
    int ble=mode && (!strcmp(mode,"ble") || S.usb_full);
    if (usb) {
        ct_stems=ct_file("stems.usb");
        ct_status=ct_file("status.bin");
        ct_reference=ct_file("reference.pcm");
#ifdef S3_WET
        if (wet) { ct_wet=ct_file("wet.pcm"); stem_host_wet_request(); }
        else
#endif
            stem_host_request();
    }
    if (ble) ct_start();
    else
#endif
        (void)tl_ping();
    while (gb_blocks<6480) wait_ms(0.1);
    TL_REQUIRE(gb_blocks==6480,"unexpected initial render block %u",gb_blocks);
#ifdef S3_CAPTURE
    TL_REQUIRE(capture_mode==(usb?CAP_STEMS:ble?CAP_BLE:CAP_OFF),"wrong sink %d",capture_mode);
    if (usb) ct_write(ct_status,&st_info,sizeof st_info);
    unsigned base=usb?ct_usb_frames:ble?ct.frames:0;
    FILE *meta=ct_file("origin.txt"); fprintf(meta,"%u\n",base); fclose(meta);
#endif
    uint32_t n=cpu1_jobs();
    ct_master=ct_file("master.pcm");
    tl_pcm=ct_file("audio.pcm"); tl_monitor();
    if (getenv("TWIN_ISO")) ct_fx_score(getenv("TWIN_ISO"));
    else ct_score();
    fclose(ct_master); ct_master=0;
    fclose(tl_pcm); tl_pcm=0; tl_close();
    TL_REQUIRE(cpu1_jobs()-n==(cores==2?ct_master_frames/GB_BLOCK:0),
               "cores %d, %u jobs after trigger",cores,cpu1_jobs()-n);
#ifdef S3_CAPTURE
    if (usb) {
        stem_host_stop(); ct_write(ct_status,&st_info,sizeof st_info);
        ct_drain_usb(); wait_ms(30); ct_write(ct_status,&st_info,sizeof st_info);
        unsigned per=3,packets=1;
#ifdef S3_WET
        if (wet) {
            per=WET_FRAMES; packets=WET_PACKETS;
            fclose(ct_wet); ct_wet=0;
            TL_REQUIRE(!ct_piece && ct_wet_frames==ct_usb_frames && ct_residual[0]<1e-6f && !ct_residual[1],
                       "wet frames %u, max residuals DLY %.9g REV %.9g",ct_wet_frames,ct_residual[0],ct_residual[1]);
            printf("CAPTURE S3M2: compared %u frames, max residual DLY %.9g REV %.9g\n",
                   ct_wet_frames,ct_residual[0],ct_residual[1]);
        }
#endif
        TL_REQUIRE(!capture_mode && !stem_active() && !sbuf_held() &&
                   ct_usb_received==ct_usb_frames/per*per && ct_usb_frames==base+ct_master_frames,
                   "USB frames %u delivered %u origin %u",ct_usb_frames,ct_usb_received,base);
        fclose(ct_stems); ct_stems=0;
        fclose(ct_status); ct_status=0;
        fclose(ct_reference); ct_reference=0;
        printf("CAPTURE USB: %u x %u samples, %u bytes in %u-byte packets\n",
               ct_usb_received,wet?14:10,ct_usb_received/per*packets*64,64u);
    } else if (ble) {
        unsigned blocks=ct_stop();
        TL_REQUIRE(ct.frames>=base+ct_master_frames,"short wireless take");
        ct_replay(blocks,0);
    }
#endif
    TL_REQUIRE(!tw_erases && !tw_writes && !tw_underruns,"flash changed or missed audio half");
    printf("CAPTURE %s: %u stereo frames, %d core(s), %u parallel jobs\n",
           mode?mode:"reference",ct_master_frames,cores,cpu1_jobs()-n);
}

#ifdef S3_CAPTURE
static void ct_usb_start(void)
{
    stem_host_request();
    TL_REQUIRE(stem_requested() && !st_info.frames,"new pending USB take kept old number of frames");
    wait_ms(55);
    TL_REQUIRE(capture_mode==CAP_STEMS && stem_active() && !live_page && sbuf_held(),
               "stems did not start, mode=%d state=%u",capture_mode,st_info.state);
}
static void ct_usb_stop(void)
{
    stem_host_stop(); ct_drain_usb(); wait_ms(40);
    TL_REQUIRE(!capture_mode && !stem_active() && !sbuf_held(),"USB STOP leaked scratch");
}
#ifdef S3_LOSSLESS
/* Exercise all three owners of the editor workspace on one connection.
 * While the USB producer owns it, the original file can no longer happen
 * to survive in RAM. GET must still recover the same canonical project. */
static void sc_set_chain(void)
{
    tl_open(); tc_cap(0);
    for (unsigned item=1;item<=2;item++) {
        if (!live_page) tl_menu();
        tc_backup(item>1);
        tc_send(item);
        stem_host_lossless_request(); wait_ms(40);
        TL_REQUIRE(!stem_active() && st_info.state==ST_BUSY,"capture took staged RAM");
        tl_ok(TL_FINISH,0,0,0);
        tl_early_bar(); tap(B_SAVE);
        for (int n=0;n<500 && live.phase==LIVE_ARMED;n++) wait_ms(10);
        TL_REQUIRE(tl_ping()==LIVE_DONE && Q.playing && Q.bpm==tl_tempi[item] &&
                   tl_changes==item && tl_target==tl_where,"SET launch %u failed",item);
        tc_cap(1);
        if (item==2) break;
        uint32_t canonical=saved_crc;
        tap(B_HOME); wait_ms(160);
        tr_start();
        stem_host_lossless_request(); wait_ms(40);
        TL_REQUIRE(!stem_active() && st_info.state==ST_BUSY,"capture took TRAIN workspace");
        tr_stop();
        ct_stems=ct_file("s3m3.usb");
        stem_host_lossless_request(); wait_ms(300);
        TL_REQUIRE(stem_wet() && capture_mode==CAP_STEMS,"S3M3 did not start");
        tc_cap(1);
        TL_REQUIRE(tl_try(TL_INFO,0,0,1)==LK_BUSY && tr_cmd(TR_START)==LK_BUSY,
                   "another owner overwrote S3M3");
        wait_ms(900);
        stem_host_stop(); ct_drain_usb(); wait_ms(80);
        fclose(ct_stems); ct_stems=0;
        TL_REQUIRE(!ct_pending && !stem_active() && !capture_mode && ct_usb_received>50000 &&
                   ct_usb_received==st_info.frames && Q.playing && saved_crc==canonical,
                   "incomplete recording or SET changed");
        tr_start(); tr_stop();
    }
    tl_midi();
    TL_REQUIRE(tl.pins==1 && !tw_quiet_halves && !tw_erases && !tw_writes &&
               !tl_midi_stop && tl_midi_start==1 && !tl_zero_halves,"session discontinuity");
    printf("SET -> TRAIN -> S3M3 (%u frames) -> TRAIN -> SET, one PIN, unchanged flash\n",ct_usb_received);
    tl_close();
}
#endif
static void sc_capture_usb(void)
{
#ifdef S3_LOSSLESS
    if (getenv("TWIN_SET_CHAIN")) { sc_set_chain(); return; }
#endif
    boot_wait(); wait_ms(3400);
    TL_REQUIRE(!live_on && !tl.started && !live_checked,"standalone USB started LIVE");
    ct_usb_start();
    const uint8_t *status=(const uint8_t *)&st_info;
    TL_REQUIRE(tl_rd16(status+10)==1120 && tl_rd32(status+16)==44117647,"USB tempo/sample rate");
    for (int p=0;p<5;p++)
        EXPECT(st_info.eng[p]==S.trk[POS[p]].patch.engine,"stem %d engine metadata",p);
    tap(B_PLAY); wait_ms(550);
    EXPECT(Q.playing && ct_usb_received>25000 && !tl.started,"USB alone failed");
    tl_edit_busy();
    ct_usb_stop();
    EXPECT(Q.playing && !tw_underruns,"USB STOP interrupted music");
    ct_usb_start(); wait_ms(40);
    stem_stop(); wait_ms(55);
    EXPECT(!capture_mode && !stem_active() && Q.playing,"USB disconnect did not release scratch");
    ct_usb_start(); ct_usb_stop();
#ifdef S3_WET
    /* Hold every simulated DMA ACK until the real ten-group queue fills.
     * Recovery must keep all seven tracks on the same sample timeline. */
    ct_stall_usb=1; stem_host_wet_request();
    TL_REQUIRE(stem_requested() && !st_info.frames,"S3M1 count leaked into pending S3M2");
    wait_ms(200);
    TL_REQUIRE(stem_wet() && st_info.frames>WET_FRAMES*WET_GROUPS,"S3M2 queue did not overflow");
    uint8_t data[64]; unsigned frames=0,count=0,gap=0;
    for (int pass=0;pass<2;pass++) {
        while (stem_host_packet(data)) {
            if (!(count%WET_PACKETS)) {
                unsigned offset=tl_rd32(data);
                if (offset!=frames) {
                    TL_REQUIRE(pass==1 && !gap && offset>frames && !(offset%WET_FRAMES),"S3M2 gap");
                    gap=offset-frames;
                }
                frames=offset+WET_FRAMES;
            }
            count++;
        }
        if (!pass) {
            TL_REQUIRE(count==WET_PACKETS*WET_GROUPS,"partial group at queue limit");
            wait_ms(1); stem_host_stop();
        }
    }
    TL_REQUIRE(gap && !(count%WET_PACKETS) && frames==st_info.frames && !stem_active(),
               "bad S3M2 restart: %u packets, %u missing frames, last frame %u/%u",
               count,gap,frames,st_info.frames);
    ct_stall_usb=0; wait_ms(55);
    EXPECT(!capture_mode && !sbuf_held() && Q.playing,"S3M2 did not release scratch");
    printf("CAPTURE USB loss: %u skipped frames in complete S3M2 groups\n",gap);
#endif
    EXPECT(!tw_writes && !tw_erases && !tl.started,"USB touched flash or radio");
    printf("CAPTURE USB standalone: START/play, STOP, disconnect and restart\n");
}
static void ct_exclusion(void)
{
    uint8_t one=1,global=255;
    EXPECT(tl_try(TL_INFO,0,0,1)==LK_BUSY && tl_try(TL_OPEN,(uint8_t[]){2,0},2,1)==LK_BUSY &&
           tl_try(14,&one,1,1)==LK_BUSY && tr_cmd(TR_START)==LK_BUSY &&
           tl_try(CT_COURSE,&global,1,1)==LK_BUSY,"another operation can steal capture");
    tl_edit_busy(); tl_ok(15,0,0,17);
    EXPECT(tl_ping()==LIVE_READY,"capture changed link phase");
    uint32_t writes=tw_writes,old=saved_crc;
    save_project(1); wait_ms(120);
    EXPECT(!saving && tw_writes==writes && saved_crc==old,"manual save stole scratch");
}
static void sc_capture_guard(void)
{
    tl_panel();
    tl_ok(CT_CAPTURE,0,0,4);
    TL_REQUIRE(!memcmp(tl.r+3,(uint8_t[]){1,116,209,0},4),"wrong capabilities");
    EXPECT(ct_request(CT_START)==LK_STATE && !capture_mode,"started without subscription");
    EXPECT(ct_request(3)==LK_INVALID && ct_request(CT_STOP)==LK_STATE && ct_request(CT_PING)==LK_STATE,
           "illegal/idle capture command accepted");
    ct.cccd=1;
    tl_ok(TL_OPEN,(uint8_t[]){2,0},2,0);
    EXPECT(ct_request(CT_START)==LK_BUSY,"catalog allowed capture");
    tl_ok(TL_CANCEL,0,0,0);
    tl_backup(0);
    EXPECT(ct_request(CT_START)==LK_BUSY,"read allowed capture");
    tl_receive(1,128,0);
    EXPECT(ct_request(CT_START)==LK_BUSY,"staged upload allowed capture");
    tl_ok(TL_CANCEL,0,0,0); wait_ms(200);
    ct_start(); wait_ms(120);
    TL_REQUIRE(ct.nr>4 && !live_page && !live_release,"no sound capture after panel exit");
    unsigned count=ct.nr;
    EXPECT(ct_request(CT_START)==LK_OK && capture_count()>=count,"duplicate START reset take");
    stem_host_request(); wait_ms(50);
    EXPECT(capture_mode==CAP_BLE && !stem_active() && !stem_requested(),"USB superseded radio");
    ct_exclusion();
    /* Stopped + dirty for >20 seconds. Heartbeats keep the take open.
     * Normal autosave must run only once scratch is released. */
    uint32_t crc=saved_crc;
    tempo(125); unsigned before=tw_writes;
    for (unsigned i=0;i<6;i++) {
        wait_ms(3700); TL_REQUIRE(ct_request(CT_PING)==LK_OK && tl.rn==7 &&
                                  tl_rd32(tl.r+3)>count,"capture ping %d",i);
        count=tl_rd32(tl.r+3);
        EXPECT(!saving && saved_crc==crc && tw_writes==before && !tw_erases,"autosave during BLE take");
        tl_midi();
    }
    unsigned total=ct_stop();
    TL_REQUIRE(total==ct.nr,"packet lost during autosave guard (%u/%u)",ct.nr,total);
    wait_ms(23000);
    EXPECT(saved_crc!=crc && !saving && tw_writes>before,"autosave did not resume after STOP");
    /* This is still the same authenticated session. */
    tr_track(4); tr_start();
    EXPECT(ct_request(CT_START)==LK_BUSY,"lesson allowed recording");
    tr_stop();
    uint8_t one=1;
    tl_ok(14,&one,1,0);
    EXPECT(ct_request(CT_START)==LK_BUSY,"pending one-tap allowed recording");
    ct_usb_start();
    EXPECT(ct_request(CT_START)==LK_BUSY,"radio superseded USB");
    ct_exclusion();
    tl.linked=0; tl.epoch++; wait_ms(80);
    TL_REQUIRE(capture_mode==CAP_STEMS && stem_active(),"BLE disconnect broke USB");
    ct_usb_stop(); tl_connect();
    EXPECT(!saving && !tw_underruns && !tw_stale_reads,"host deadlines or storage violated");
    printf("CAPTURE guard: %u blocks, autosave held then resumed, PIN refreshed after disconnect\n",total);
}
static void sc_capture_loss(void)
{
    tl_panel(); ct_start();
    tap(B_PLAY); wait_ms(250);
    /* Real codec queue saturation, resume with one visible discontinuity. */
    ct.stall=1; wait_ms(1100);
    TL_REQUIRE(ct.blocked && capture_count()>ct.nr+CAPTURE_QUEUE_SLOTS,"codec queue did not fill");
    ct.stall=0; wait_ms(650);
    ct.hold=1;
    TL_REQUIRE(ct_request(CT_STOP)==LK_BUSY && capture_mode==CAP_DRAIN,
               "STOP ignored unacknowledged notification");
    unsigned n=ct.frames;
    wait_ms(120);
    EXPECT(ct.frames==n && ct_request(CT_START)==LK_BUSY,"producer continued or restarted during drain");
    ct.hold=0;
    unsigned total=ct_stop(); ct_replay(total,1);
    /* A lost final acknowledgement must not pin the editor forever. */
    ct_start(); wait_ms(160);
    ct.stall=1; wait_ms(100);
    TL_REQUIRE(ct_request(CT_STOP)==LK_BUSY && capture_mode==CAP_DRAIN,"no drain on pending data");
    wait_ms(1100);
    TL_REQUIRE(ct_stop()>ct.nr,"STOP did not count undeliverable frames");
    ct.stall=0;
    ct_start(); wait_ms(150); ct.cccd=0; wait_ms(170);
    EXPECT(!capture_mode && !capture_count() && !sbuf_held(),"CCCD disable left producer active");
    ct_start();
    TL_REQUIRE(!capture_count() && !ct.nr,"test requires an empty encoder");
    /* Link-layer disable followed by a new subscription before the next
     * foreground poll. No packet should leak without a new START. */
    ct.valid=0; wait_ms(110);
    EXPECT(!capture_mode && !ct.nr && !sbuf_held(),"fast unsubscribe/resubscribe leaked old take");
    ct_start(); wait_ms(230);
    unsigned pin=tl.pin,clears=ct.clears;
    tl.linked=0; tl.epoch++; wait_ms(70);
    TL_REQUIRE(!capture_mode && !capture_count() && ct.clears>clears && !sbuf_held() && Q.playing,
               "disconnect did not release recording");
    tl_connect(); TL_REQUIRE(tl.pin!=pin && ct_request(CT_STOP)==LK_STATE,"terminal count crossed PIN");
    ct_start(); wait_ms(160);
    EXPECT(ct.nr && tl_rd32(ct.packets[0]+2)==0,"reconnect carried old frames");
    for (int i=0;i<3;i++) { wait_ms(4200); (void)tl_ping(); tl_midi(); }
    EXPECT(!capture_mode && !sbuf_held() && ct_request(CT_PING)==LK_STATE,
           "generic keepalive kept an abandoned recording session");
    EXPECT(!tw_underruns && !tw_writes && !tw_erases && Q.playing,"capture loss interrupted playback");
    printf("CAPTURE loss: drain ACK and timeout, de-subscribe, disconnect, stale PIN and 12s expiry\n");
}
static const uint8_t *ct_course(uint8_t p)
{
    tl_ok(CT_COURSE,&p,1,17);
    TL_REQUIRE(tl.r[3]==p,"course selector %u, expected %u",tl.r[3],p);
    return tl.r+3;
}
static void sc_capture_course(void)
{
    tl_panel(); tap(B_HOME); tr_track(4);
    uint8_t bad=5;
    EXPECT(tl_try(CT_COURSE,&bad,1,1)==LK_RANGE && tl_try(CT_COURSE,0,0,1)==LK_INVALID &&
           tl_try(CT_COURSE,(uint8_t[]){0,1},2,1)==LK_INVALID,"invalid course selector accepted");
    for (int p=0;p<5;p++) {
        int t=POS[p];
        seq_clear(&Q,t); Q.t[t].pat[Q.t[t].cur].steps=16;
        Q.t[t].swing=10+p; Q.t[t].quant=95+p;
        for (int j=0;j<p;j++) tr_note(t,4*j,48,p==4?0:48+p,70+10*j);
    }
    seq_mute(&Q,2,1); Q.swing=6;
    seq_lock_set(&Q,3,0,SEQ_LK_LEVEL,25);
    const int levels[]={85,50,23,47,61};
    for (int k=0;k<5;k++) sm_jump(mix_of(3,k),levels[k]*.01f);
    uint32_t before,after,size=proj_measure(&before);
    for (unsigned p=0;p<5;p++) {
        int t=POS[p];
        const uint8_t *r=ct_course(p);
        EXPECT(r[1]==p && r[2]==(p==4) && r[3]==16 && r[4]==1 && r[5]==S.trk[t].patch.engine &&
               r[6]==(p==2) && r[7]==10+p && r[8]==95+p && r[9]==Q.t[t].div &&
               r[10]==(p?70:0) && r[11]==(p?60+10*p:0),"course track %d fields inconsistent",p+1);
        const uint8_t grid=128+p;
        tl_ok(CT_COURSE,&grid,1,17);
        TL_REQUIRE(tl.r[3]==(p==4?0xc4:grid),"course grid selector wrong");
        /* Empty, C# (foreign), D (sixth white), D# (foreign), kick. */
        const uint8_t notes[5]={0,255,32,255,1};
        for (unsigned j=0;j<16;j++)
            EXPECT(tl.r[4+j]==(j%4==0 && j/4<p?notes[p]:0),"grid track %u step %u",p+1,j+1);
    }
    EXPECT(proj_measure(&after)==size && before==after,"reading course edited project");
    const uint8_t *r=ct_course(255);
    EXPECT(!r[1] && tl_rd16(r+2)==112 && r[4]==6 && tl_rd16(r+5)==Q.song_len &&
           r[7]==Q.song_n && !r[8] && !r[9] && !r[10] && r[11]==4 && !r[12] &&
           r[13]==S.usb_full && r[14]==hs[HS_RATE] && r[15]==4 && r[16]==Q.switch_now,
           "global lesson snapshot wrong");
    transport(1); wait_ms(20);
    TL_REQUIRE(mix_held[3]&1,"test did not activate drum lock");
    r=ct_course(4);
    for (int k=0;k<5;k++) EXPECT(r[12+k]==levels[k],"mix %d locked or rounded to %u",k,r[12+k]);
    EXPECT((mix_held[3]&1) && S.trk[3].level.tgt<.11f && ct_course(255)[1],"lock or PLAY broken by read");
    for (int i=0;i<120;i++) (void)ct_course(i%5);
    EXPECT(Q.playing && !tw_underruns && !tw_writes && !tw_erases,"course changed playback or flash");
    transport(0);
    tr_note(0,0,50,53,84); tr_note(0,0,50,57,89); tr_note(0,0,50,60,90);
    uint8_t row=128; tl_ok(CT_COURSE,&row,1,17);
    EXPECT(tl.r[4]==21,"F A C did not produce three chord bits");
    tr_note(0,0,40,65,71); tl_ok(CT_COURSE,&row,1,17);
    EXPECT(tl.r[4]==255,"another F did not flag duplicate key");
    tr_note(3,1,40,7,91); row=132; tl_ok(CT_COURSE,&row,1,17);
    EXPECT(tl.r[3]==0xc4 && tl.r[5]==128,"RIM pad 8 changed meaning");
    row=133; EXPECT(tl_try(CT_COURSE,&row,1,1)==LK_RANGE,"invalid grid selector accepted");
    printf("CAPTURE course: global, all five panel tracks, velocity range, active lock, read-only\n");
}
#endif
