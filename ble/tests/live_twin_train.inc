/* SPDX-License-Identifier: GPL-3.0-only
 * A simulated lesson phone, speaking only command 13 of ble/TRAIN.md.
 * Simulated physical keys use the ordinary panel scanner. Vary the sound
 * workload to exercise input timing independently of the client's poll. */
enum { TR_OP=13, TR_CAPS=0, TR_START=1, TR_TICK=2, TR_END=3 };
static uint16_t tr_ack,tr_time;
static uint8_t tr_cue=254;
static uint32_t tr_crc,tr_size,tr_events,tr_midi_count;
static FILE *tr_usb;
static int tr_cmd(uint8_t op) { return tl_try(TR_OP,&op,1,1); }
static void tr_snap(void)
{
    TL_REQUIRE(tl.rn==14 && tl.r[3]==128,"missing lesson snapshot (%u bytes)",tl.rn);
    tr_ack=tl_rd16(tl.r+4); tr_time=tl_rd16(tl.r+6);
    EXPECT(tl_rd32(tl.r+8)==tw_keys,"held physical mask mismatch");
    EXPECT(tl.r[12]==(is_drum(trk)?255:note_of_key(0)+harm[trk].transpose) && tl.r[13]==trk,
           "snapshot track=%u base=%u expected track %u",tl.r[13],tl.r[12],trk);
}
static void tr_start(void)
{
    int rc=tr_cmd(TR_START);
    TL_REQUIRE(rc==LK_OK,"start returned %d, phase=%u page=%d track=%d",rc,live.phase,sticky,trk);
    tr_snap();
}
static void tr_stop(void)
{
    TL_REQUIRE(tr_cmd(TR_END)==LK_OK && tl.rn==3,"stop failed");
}
static int tr_send(uint16_t ack,uint8_t id,uint16_t at,uint32_t current,uint32_t next,unsigned direction)
{
    uint8_t buf[15]={TR_TICK};
    tl_wr16(buf+1,ack); buf[3]=id; tl_wr16(buf+4,at);
    tl_wr32(buf+6,current); tl_wr32(buf+10,next); buf[14]=direction;
    return tl_try(TR_OP,buf,sizeof buf,1);
}
static void tr_tick(uint32_t current,uint32_t next,int oct_hint,uint16_t at,
                    const uint8_t *edges,unsigned count,int ack)
{
    int rc=tr_send(tr_ack,++tr_cue,at,current,next,oct_hint);
    TL_REQUIRE(rc==LK_OK && tl.rn==8+3*count && tl.r[3]==count && tl_rd16(tl.r+4)==tr_ack,
               "tick rc=%d packet=%u count=%u wanted=%u ack=%u wanted=%u",
               rc,tl.rn,tl.r[3],count,tl_rd16(tl.r+4),tr_ack);
    uint16_t now=tl_rd16(tl.r+6);
    for (unsigned i=0;i<count;i++) {
        uint16_t when=tl_rd16(tl.r+9+3*i);
        TL_REQUIRE(tl.r[8+3*i]==edges[i] && (uint16_t)(now-when)<1500,
                   "edge %u got %02x wanted %02x age %u",i,tl.r[8+3*i],edges[i],(uint16_t)(now-when));
    }
    if (ack) { tr_ack+=count; tr_events+=count; }
    tr_time=now;
}
static void tr_lights(uint32_t now,uint32_t next,unsigned direction)
{
    wait_ms(32);
    for (unsigned k=0;k<27;k++) {
        unsigned mask=1u<<k, wanted=(now&mask)?4:(next&mask)?2:0;
        EXPECT(tw_lvl[14+k]==wanted && !!tw_led[14+k]==(wanted==4) &&
               (wanted || !!tw_glow[14+k]==(hs[HS_LIGHTS] && hs[HS_KEYS]==3)),
               "key %u level=%u bright=%u glow=%u wanted %u",k,tw_lvl[14+k],tw_led[14+k],tw_glow[14+k],wanted);
    }
    EXPECT(tw_lvl[B_OCTD]==(direction==1?4:0) && tw_lvl[B_OCTU]==(direction==2?4:0),
           "octave LEDs down/up %u/%u, hint %u",tw_lvl[B_OCTD],tw_lvl[B_OCTU],direction);
}
static void tr_midi(uint32_t on,uint32_t off)
{
    uint8_t p[32][4]; unsigned n;
    while ((n=tw_usb_take_out(p,32))) for (unsigned i=0;i<n;i++) {
        if (tr_usb && fwrite(p[i],1,4,tr_usb)!=4) twin_end(1);
        if (p[i][1]==0xf8) continue; /* the device clock also runs while stopped */
        int k=(int)p[i][2]-note_of_key(0)-harm[trk].transpose,status=p[i][1];
        int expected=midi_ch_of_track(trk);
        uint32_t *pending=status==(0x90|expected)?&on:&off;
        TL_REQUIRE((status==(0x90|expected)||status==(0x80|expected)) &&
                   k>=0 && k<27 && (*pending&(1u<<k)),
                   "unexpected MIDI %02x note %u",status,p[i][2]);
        *pending&=~(1u<<k); tr_midi_count++;
    }
    TL_REQUIRE(!on && !off,"missing physical MIDI note on=%x off=%x",on,off);
}
static void tr_track(int t)
{
    turn(ENC_ALGORITHM,POS[t]-POS[trk]);
    TL_REQUIRE(trk==t,"track selector at %d instead of %d",trk,t);
}
static void tr_keyboard(void)
{
    tap(B_HOME);
    TL_REQUIRE(!live_page && !live_release && tl.linked && !Q.playing && MC.out==MIDI_OUT_KEYS,
               "not in stopped keyboard context after HOME");
    tr_track(4);
    if (getenv("TWIN_BG_LIGHTS")) { hs[HS_LIGHTS]=1; hs[HS_KEYS]=3; }
    tl_midi();
    tr_size=proj_measure(&tr_crc);
    tl_monitor();
}
static void tr_end(void)
{
    uint32_t crc;
    EXPECT(proj_measure(&crc)==tr_size && crc==tr_crc && !tw_erases && !tw_writes,
           "lesson changed project or flash");
    EXPECT(!Q.playing && !Q.recording && !recording_armed && !usb_midi_lost(),"unexpected transport or MIDI loss");
    printf("[%8.3f] TRAIN %u acknowledged edges, %u physical MIDI messages, project %08x unchanged\n",
           tw_s(),tr_events,tr_midi_count,tr_crc);
    tl_close();
}

/* Identical scheduling in plain and guided runs. Ordinary HEARTBEATs
 * stand in for the hints in the reference case. Compare every sample,
 * including both a silent keyboard and a real three-note chord. */
static void sc_train_audio(void)
{
    tl_panel(); tr_keyboard();
    int guides=getenv("TWIN_GUIDES")!=0;
    char path[512]; snprintf(path,sizeof path,"%s/audio.pcm",tw_out);
    tl_pcm=fopen(path,"wb"); TL_REQUIRE(tl_pcm,"cannot trace full PCM output");
    snprintf(path,sizeof path,"%s/midi.usb",tw_out);
    tr_usb=fopen(path,"wb"); TL_REQUIRE(tr_usb,"cannot capture USB events");
    if (guides) tr_start(); else (void)tl_ping();
    const uint32_t chord=(1u<<7)|(1u<<11)|(1u<<14);
    static const uint8_t down[]={135,139,142},up[]={7,11,14};
    for (int i=0;i<36;i++) {
        if (i==10) tw_keys=chord;
        if (i==20) tw_keys=0;
        wait_ms(48);
        if (guides) tr_tick(1u<<(i%27),1u<<((i+5)%27),i%3,0,
                            i==10?down:up,(i==10||i==20)?3:0,1);
        else (void)tl_ping();
        if (guides) tl_ok(15,0,0,17); else (void)tl_ping();
        tr_midi(i==10?chord:0,i==20?chord:0);
        if (i<10) EXPECT(!snd_voices(&S),"a cue played sound");
        if (i==15) EXPECT(snd_voices(&S)>0,"real chord was not heard");
    }
    if (guides) tr_stop(); else (void)tl_ping();
    TL_REQUIRE(!fclose(tl_pcm),"PCM output write failed"); tl_pcm=0;
    TL_REQUIRE(!fclose(tr_usb),"MIDI output write failed"); tr_usb=0;
    tr_end();
}

static void sc_train_keys(void)
{
    tl_panel(); tr_keyboard(); tr_start();
    tr_lights(0,0,0);
    for (int k=0;k<27;k++) {
        uint32_t bit=1u<<k,next=1u<<((k+1)%27);
        tr_tick(bit,bit|next,k%3,0,0,0,1);
        tr_lights(bit,next,k%3);
        tr_midi(0,0);
        uint8_t key=(uint8_t)(128+k);
        keydown(k); tr_tick(0,0,0,0,&key,1,0);
        uint16_t when=tl_rd16(tl.r+9);
        tr_midi(bit,0);
        wait_ms(30); tr_tick(0,0,0,0,&key,1,1);
        EXPECT(tl_rd16(tl.r+9)==when,"replayed edge acquired a new timestamp");
        keyup(k); key=(uint8_t)k;
        tr_tick(0,0,0,0,&key,1,1); tr_midi(0,bit);
        EXPECT(!key_nn[k] && (uint16_t)(tl_rd16(tl.r+9)-when)>=30,"release or timestamp missing");
    }
    uint32_t chord=(1u<<7)|(1u<<11)|(1u<<14);
    tw_keys=chord; wait_ms(90); tr_midi(chord,0);
    tw_keys=0; wait_ms(70); tr_midi(0,chord);
    const uint8_t events[]={135,139,142,7,11,14};
    tr_tick(0,0,0,0,events,4,1);
    uint16_t when=tl_rd16(tl.r+9);
    EXPECT(tl_rd16(tl.r+12)==when && tl_rd16(tl.r+15)==when && (uint16_t)(tr_time-when)>=120,
           "simultaneous chord timing lost during delayed read");
    tr_tick(0,0,0,0,events+4,2,1);
    tr_tick(0,0,0,0,0,0,1);
    EXPECT(tr_events==60 && tr_midi_count==60,"27 keys and a chord should yield 60 edges");
    tr_stop(); tr_lights(0,0,0); tr_end();
}

static void sc_train_guard(void)
{
    tl_panel();
    TL_REQUIRE(tr_cmd(TR_CAPS)==LK_OK && tl.rn==6 && !memcmp(tl.r+3,(uint8_t[]){1,27,4},3),"lesson capabilities");
    EXPECT(tr_cmd(TR_START)==LK_BUSY,"start allowed with LIVE page open");
    tl_ok(TL_INFO,0,0,6);
    EXPECT(tr_cmd(TR_START)==LK_BUSY,"start allowed during project read");
    tl_ok(TL_CANCEL,0,0,0);
    tr_keyboard(); tr_start();
    EXPECT(tl_try(TL_INFO,0,0,1)==LK_BUSY && tl_try(TL_OPEN,(uint8_t[]){1,0},2,1)==LK_BUSY,
           "lesson and project requests overlapped");
    EXPECT(tl_try(14,(uint8_t[]){1},1,1)==LK_BUSY,"one-tap activation allowed mid lesson");
    TL_REQUIRE(tl_ping()==LIVE_READY,"lesson broke heartbeat");
    tl_ok(TL_STATUS,0,0,1);
    EXPECT(tr_send(tr_ack,0,0,1u<<27,0,0)==LK_RANGE && tr_send(tr_ack,0,0,0,0,3)==LK_RANGE,
           "out of range LED cue accepted");
    EXPECT(tr_send(tr_ack,0,tr_time+1800,1,0,0)==LK_RANGE,"unexpected long schedule");
    tr_tick(1,2,1,tr_time+280,0,0,1);
    tr_lights(0,0,0);
    EXPECT(tr_send(tr_ack,tr_cue,0,4,8,2)==LK_OK,"repeated cue rejected");
    tr_lights(0,0,0); wait_ms(320); tr_lights(1,2,1);
    TL_REQUIRE(tr_send(tr_ack+1,++tr_cue,0,8,16,2)==LK_OK,"invalid ack needs snapshot");
    tr_snap(); tr_lights(0,0,0); tr_midi(0,0);
    tr_tick(1u<<26,4,2,0,0,0,1);
    wait_ms(1600);
    EXPECT(tr_send(tr_ack,0,0,0,0,0)==LK_STATE,"stale lesson retained");
    tr_lights(0,0,0); tr_start();
    for (int k=0;k<33;k++) {
        tw_keys=1u<<(k%27); wait_ms(12); tw_keys=0; wait_ms(12);
    }
    TL_REQUIRE(tr_send(tr_ack,++tr_cue,0,4,8,1)==LK_OK,"overflow did not resynchronize");
    tr_snap(); tr_lights(0,0,0); tl_midi();
    /* Neither an external MIDI performance nor the web editor's virtual
     * keyboard is a physical lesson event, even with the same pitch. */
    midi_send(0x90|midi_ch_of_track(trk),60,92); wait_ms(70);
    midi_send(0x80|midi_ch_of_track(trk),60,0); wait_ms(70);
    tr_tick(0,0,0,0,0,0,1);
    uint8_t reply[700];
    tw_editor_live(2,7,1,0,reply); wait_ms(70);
    tw_editor_live(2,7,0,0,reply); wait_ms(70);
    tr_tick(0,0,0,0,0,0,1);
    tap(B_REC);
    TL_REQUIRE(recording_armed && tr_cmd(TR_START)==LK_BUSY,"record arm did not disable lesson");
    tap(B_REC); tr_start();
    keydown(7); tr_start();
    keyup(7); tr_tick(0,0,0,0,(uint8_t[]){7},1,1);
    tr_tick(1,2,0,0,0,0,1);
    tl.linked=0; tl.epoch++; wait_ms(120);
    EXPECT(!live.pin,"lesson PIN still valid after disconnect");
    tr_lights(0,0,0); tl_connect(); tr_start();
    tap(B_OCTU);
    EXPECT(tr_send(tr_ack,0,0,0,0,0)==LK_STATE,"octave change did not invalidate lesson");
    tr_start(); tap(B_OCTD);
    tr_track(MIDI_DRUM_TRACK); tr_start(); tr_stop(); tr_track(4);
    harm[trk].keys=KEYS_WHITE;
    EXPECT(tr_cmd(TR_START)==LK_BUSY,"scale remapping allowed");
    harm[trk].keys=KEYS_OFF; harm[trk].chord=CH_TRIAD;
    EXPECT(tr_cmd(TR_START)==LK_BUSY,"CHORD allowed");
    harm[trk].chord=CH_OFF; harm[trk].transpose=1;
    EXPECT(tr_cmd(TR_START)==LK_BUSY,"transposed keys allowed");
    harm[trk].transpose=-12; tr_start();
    unsigned bass=tl.r[12];
    tl_midi(); keydown(7);
    EXPECT(key_nn[7]==1 && key_notes[7][0]==bass+7,"bass key sounded a different note than SNAP");
    tr_tick(1u<<7,0,0,0,(uint8_t[]){135},1,1); tr_midi(1u<<7,0);
    keyup(7); tr_tick(0,0,0,0,(uint8_t[]){7},1,1); tr_midi(0,1u<<7);
    printf("[%8.3f] TRAIN octave transpose -12, base=%u key 7=%u verified on MIDI and synth\n",tw_s(),bass,bass+7);
    tr_stop();
    harm[trk].transpose=0; arpc[trk].mode=AM_UP;
    EXPECT(tr_cmd(TR_START)==LK_BUSY,"ARP allowed");
    arpc[trk].mode=AM_OFF;
    arpc[trk].hold=1;
    EXPECT(tr_cmd(TR_START)==LK_BUSY,"KBD HOLD allowed");
    arpc[trk].hold=0;
    tr_start();
    tl_menu();
    EXPECT(live_page && tr_send(tr_ack,0,0,0,0,0)==LK_STATE,"HOME chord did not end lesson");
    tl_backup(0); tl_ok(TL_CANCEL,0,0,0);
    tr_stop(); tr_stop(); tr_end();
}

/* Poll the real mixer on CPU0. A device track and its physical panel
 * position differ for drum and fourth melodic track. */
static uint8_t tr_mix[17];
static unsigned tr_meter(void)
{
    tl_ok(15,0,0,17);
    memcpy(tr_mix,tl.r+3,sizeof tr_mix);
    EXPECT(tr_mix[2]==(unsigned)(Q.bpm+0.5f) && (tr_mix[4]&1)==!!Q.playing,
           "mix tempo=%u flags=%02x",tr_mix[2],tr_mix[4]);
    EXPECT((uint8_t)(Q.tick/(SEQ_BAR/256u)-tr_mix[3])<4,"mix beat position drift");
    return tr_mix[4]>>3;
}
static void sc_train_mix(void)
{
    tl_panel(); tr_keyboard();
    TL_REQUIRE(tr_meter()==31,"not all fixture channels are enabled");
    uint16_t last=tl_rd16(tr_mix);
    for (int p=0;p<NTRK;p++) {
        int t=POS[p];
        tr_track(t);
        (void)tr_meter();
        keydown(0); wait_ms(26);
        unsigned enabled=tr_meter();
        uint16_t now=tl_rd16(tr_mix);
        TL_REQUIRE(enabled==31 && (uint16_t)(now-last)>0,"track %d disabled or stopped clock",t);
        last=now;
        unsigned hit=tr_mix[12+p],level=tr_mix[7+p];
        printf("[%8.3f] MIX panel=%d track=%d flags=%02x L/R=%u/%u meter=%u velocity=%u\n",
               tw_s(),p,t,tr_mix[4],tr_mix[5],tr_mix[6],level,hit);
        EXPECT(hit>0 && hit<=127 && hit==S.vis_vel[t],"note velocity mapped to wrong panel");
        EXPECT(!!(tr_mix[4]&2)==is_drum(t),"kick flag on wrong track");
        for (int j=0;j<NTRK;j++) if (j!=p) EXPECT(!tr_mix[12+j],"phantom hit on panel %d",j);
        EXPECT(level>0 && (tr_mix[5]||tr_mix[6]),"missing channel or stereo level on panel %d",p);
        keyup(0); wait_ms(25); (void)tr_meter();
        EXPECT(!tr_mix[12+p] && !(tr_mix[4]&2),"old hit repeated");
        seq_mute(&Q,t,1);
        EXPECT(tr_meter()==(31u^(1u<<p)) && !tr_mix[7+p] && !tr_mix[12+p],"muted panel %d active",p);
        seq_mute(&Q,t,0);
        solo[t]=1;
        EXPECT(tr_meter()==(1u<<p),"wrong solo panel %d",p);
        solo[t]=0;
        float level0=S.trk[t].level.tgt;
        sm_set(&S.trk[t].level,0);
        EXPECT(tr_meter()==(31u^(1u<<p)) && !tr_mix[7+p],"zero gain still enabled");
        sm_set(&S.trk[t].level,level0);
    }
    wait_ms(410); (void)tr_meter();
    EXPECT(!tr_mix[5] && !tr_mix[6] && !(tr_mix[4]&2),"expired mix window replayed");
    tap(B_PLAY); TL_REQUIRE(Q.playing,"mix transport did not start");
    int left=0,right=0,kicks=0;
    for (int i=0;i<64;i++) {
        wait_ms(42); (void)tr_meter();
        left+=tr_mix[5]!=0; right+=tr_mix[6]!=0; kicks+=!!(tr_mix[4]&2);
    }
    EXPECT(left && right && kicks,"no stereo activity or drums while playing");
    tap(B_PLAY);
    printf("[%8.3f] MIX playback 64 polls, L/R %d/%d kick %d\n",tw_s(),left,right,kicks);
    tl_midi(); tr_end();
}

/* Explicit, single-use phone authorization must not turn a normal
 * project selection into an automatic write. No simulated SAVE here. */
static void tr_quick(unsigned from,unsigned to,int cancel)
{
    uint8_t one=1;
    (void)tr_meter();
    unsigned gen=tr_mix[4]&4;
    tl_ok(14,&one,1,0);
    tl_backup(from);
    TL_REQUIRE(live_page && live_auto,"phone did not reserve the panel");
    /* A fragmented backup can leave longer gaps between telemetry polls.
     * Unlike the idle test, 410 ms inside a transfer must retain the peak. */
    (void)tr_meter(); wait_ms(410); (void)tr_meter();
    EXPECT(tr_mix[5] || tr_mix[6],"mix window expired during a project transfer");
    tl_receive(to,STORE_PMAX,0);
    tl_early_bar();
    uint64_t target=(Q.pos/TL_BAR+1u)*TL_BAR;
    uint32_t changes=tl_changes,quiet=tw_quiet_halves,zeros=tl_zero_halves;
    tl_ok(TL_FINISH,0,0,0);
    TL_REQUIRE(tl_ping()==LIVE_ARMED,"quick mode did not arm after validation");
    if (cancel) tap(B_REC);
    for (int k=0;k<160 && live.phase!=LIVE_DONE && live.phase!=LIVE_READY;k++) wait_ms(20);
    wait_ms(100);
    (void)tr_meter();
    if (cancel) {
        EXPECT(tl_ping()==LIVE_READY && tl_changes==changes && Q.bpm==tl_tempi[from] &&
               (tr_mix[4]&4)==gen,"REC did not cancel one-tap request");
    } else {
        EXPECT(tl_ping()==LIVE_DONE && tl_changes==changes+1 && Q.bpm==tl_tempi[to] &&
               (tr_mix[4]&4)!=gen && tl_where==target && tl_target==target,"wrong automatic activation");
        TL_REQUIRE(live_auto && live_page,"verification window closed before read-back");
        if (to==1) {
            tl_backup(to);
            tl_ok(TL_CANCEL,0,0,0);
            wait_ms(150);
            printf("[%8.3f] QUICK verified all bytes and released with CANCEL\n",tw_s());
        } else {
            wait_ms(3200);
            printf("[%8.3f] QUICK verified automatic release without client follow-up\n",tw_s());
        }
    }
    TL_REQUIRE(!live_page && !live_auto && !live_release && Q.playing && !live_store_active(),
               "keyboard did not return");
    EXPECT(tw_quiet_halves-quiet<=1 && tl_zero_halves-zeros<=1,"excessive pause on automatic switch");
    EXPECT(tl_try(TL_INFO,0,0,1)==LK_BUSY,"one-tap authorization leaked into next operation");
    printf("[%8.3f] QUICK %s %s -> %s verified without SAVE, returned to keyboard\n",
           tw_s(),cancel?"cancelled":"switched",tl_names[from],tl_names[to]);
}
static void sc_train_quick(void)
{
    tl_panel(); tr_keyboard();
    uint8_t query=0,one=1,revoke=2;
    tl_ok(14,&query,1,1);
    TL_REQUIRE(tl.r[3]==1,"quick capability mismatch");
    tl_ok(14,&one,1,0); tl_ok(14,&revoke,1,0);
    EXPECT(tl_try(TL_INFO,0,0,1)==LK_BUSY,"revoked quick permission accepted");
    tl_ok(14,&one,1,0); wait_ms(11000);
    EXPECT(tl_try(TL_INFO,0,0,1)==LK_BUSY,"expired quick permission accepted");
    tl_ok(14,&one,1,0); keydown(7);
    EXPECT(tl_try(TL_INFO,0,0,1)==LK_BUSY,"quick switch accepted over a held key");
    keyup(7);
    EXPECT(tl_try(TL_INFO,0,0,1)==LK_BUSY,"failed attempt retained permission");
    tap(B_PLAY);
    tr_quick(0,1,1);
    tr_quick(0,1,0);
    tr_quick(1,2,0);
    tr_track(4); keydown(12);
    EXPECT(key_nn[12],"keyboard unresponsive after quick load");
    keyup(12);
    tl_menu();
    tl_ok(TL_OPEN,(uint8_t[]){4,0},2,0);
    (void)tr_meter(); wait_ms(410); (void)tr_meter();
    EXPECT(tr_mix[5] || tr_mix[6],"mix window expired during catalog browsing");
    tl_ok(TL_CANCEL,0,0,0);
    tl_stage(2,0);
    TL_REQUIRE(live.phase==LIVE_CONFIRM && tl_changes==2,"manual upload bypassed SAVE");
    tap(B_REC); tl_backup(2); tl_ok(TL_CANCEL,0,0,0);
    TL_REQUIRE(tl.pins==1 && tl.starts==1 && !tl.stops,"quick switch restarted radio");
    tl_midi(); tl_close();
}

/* A reproducible five-part, four-bar phrase for the phone display demo.
 * Host-only fixture, no saved user material. Pauses are physical PLAY
 * taps. The FM-1 mixer is polled over the normal 20-byte packet path. */
static void tr_note(unsigned track,unsigned step,unsigned length,unsigned note,unsigned velocity)
{
    TL_REQUIRE(seq_add(&Q,track,step*SEQ_TPS,length,note,velocity),"demo pattern full");
}
static void sc_train_demo(void)
{
    tl_panel(); tr_keyboard();
    const char *names[]={"SUB BASS","RHODES","FM PLUCK",0,"TRAP BELL"};
    for (int i=0;i<NTRK;i++) {
        if (names[i]) {
            int p=preset_named(names[i]);
            TL_REQUIRE(p>=0,"missing demo patch");
            apply_preset(i,p);
        }
        seq_clear(&Q,i);
        Q.t[i].pat[Q.t[i].cur].steps=64;
    }
    static const unsigned root[]={41,37,44,39};
    static const unsigned notes[][4]={{60,65,68,72},{61,65,68,72},{60,63,68,72},{58,63,67,72}};
    static const unsigned arp[]={0,2,3,1,2,0};
    for (unsigned bar=0;bar<4;bar++) {
        unsigned b=16*bar;
        for (int k=0;k<4;k++) {
            tr_note(3,b+4*k,35,0,106);
            tr_note(3,b+4*k+2,28,4,61+6*k);
            tr_note(0,b+4*k+2,142,root[bar]+(k==3?12:0),98);
        }
        tr_note(3,b+4,42,2,88); tr_note(3,b+12,42,2,95);
        tr_note(3,b+15,25,6,49);
        for (int k=0;k<3;k++) {
            tr_note(1,b,403,notes[bar][k]-12,86);
            tr_note(1,b+8,310,notes[bar][k]-12,79);
        }
        for (int k=0;k<6;k++) tr_note(2,b+1+k*2,73,notes[bar][arp[k]],76+7*(k%3));
        tr_note(4,b+3,145,notes[bar][2]+12,87);
        tr_note(4,b+9,162,notes[bar][1]+12,83);
        tr_note(4,b+14,98,notes[bar][0]+12,79);
    }
    tempo(100);
    char path[512]; snprintf(path,sizeof path,"%s/mix.csv",tw_out);
    FILE *file=fopen(path,"w"); TL_REQUIRE(file,"cannot write mix trace");
    fputs("frame",file); for(int k=0;k<17;k++) fprintf(file,",b%d",k); fputc('\n',file);
    unsigned hits[5]={0},frames=0;
    uint32_t taps[]={26471,449970,494118,917637};
    int j=0;
    while (tw_wav_n<970588) {
        if (j<4 && tw_wav_n>=taps[j]) { tw_btn|=1u<<B_PLAY; j++; }
        else tw_btn=0;
        uint32_t frame=tw_wav_n;
        tl_ok(15,0,0,17);
        fprintf(file,"%u",frame);
        for(int k=0;k<17;k++) fprintf(file,",%u",tl.r[3+k]);
        fputc('\n',file);
        for(int p=0;p<5;p++) if (tl.r[15+p]) hits[p]++;
        frames++;
        wait_ms(27);
    }
    TL_REQUIRE(!fclose(file),"mix trace truncated");
    printf("[%8.3f] MIX demo %u snapshots %u samples, 5 panels %u/%u/%u/%u/%u note attacks\n",
           tw_s(),frames,tw_wav_n,hits[0],hits[1],hits[2],hits[3],hits[4]);
    for (int k=0;k<5;k++) EXPECT(hits[k]>4,"panel %d missing notes",k);
    EXPECT(!Q.playing,"demo did not stop");
    tl_midi(); tl_close();
}
