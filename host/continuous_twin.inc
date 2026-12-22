/* SPDX-License-Identifier: GPL-3.0-only
 * Opt-in SET tour. The flash tour in ble/tests/live_twin.inc is unchanged.
 * The caller supplies no device, phone, key or user data. The five fixed
 * names below are an optional read-only library of synthetic lessons. */
enum { TC_OP=18, TC_MAX=8704, TC_LIMIT=256 };
static const char *const tc_lessons[] = {
    "SLOOP-3-Machine-P3-Clicks-Bubbles.s3p", "SLOOP-3-Machine-P4-Locks.s3p",
    "SLOOP-3-Machine-P5-Talkbox.s3p", "SLOOP-3-Psychill-100.s3p",
    "SLOOP-3-Psychill-Machine-100.s3p"
};
static unsigned tc_count(void)
{
    const char *value=getenv("TWIN_CONTINUOUS");
    char *end;
    unsigned long n=value ? strtoul(value,&end,10) : 0;
    TL_REQUIRE(n && n<=TC_LIMIT && !*end,"TWIN_CONTINUOUS needs a length in 1..%u",TC_LIMIT);
    return (unsigned)n;
}
static void tc_cap(unsigned active)
{
    tl_ok(TC_OP,0,0,4);
    TL_REQUIRE(tl.r[3]==1 && tl_rd16(tl.r+4)==TC_MAX && tl.r[6]==active,
               "SET capabilities version=%u size=%u active=%u, expected active=%u",
               tl.r[3],tl_rd16(tl.r+4),tl.r[6],active);
}
/* Exactly the wire protocol: every byte goes both ways before FINISH.
 * The receiver gets only the maximum permitted size for the last block. */
static void tc_send(unsigned dst)
{
    uint8_t data[18];
    unsigned size=tl_lengths[dst];
    tl_wr16(data,size); tl_wr32(data+2,tl_crcs[dst]); data[6]=1;
    tl_ok(TL_BEGIN,data,7,0);
    for (unsigned off=0;off<size;off+=16) {
        unsigned n=size-off<16 ? size-off : 16;
        tl_wr16(data,off); memcpy(data+2,tl_projects[dst]+off,n);
        tl_ok(TL_PUT,data,n+2,2);
        TL_REQUIRE(tl_rd16(tl.r+3)==off+n,"wrong SET ack at %u",off);
    }
    for (unsigned off=0;off<size;off+=17) {
        unsigned n=size-off<17 ? size-off : 17;
        tl_wr16(data,off); tl_ok(TC_OP,data,2,n);
        TL_REQUIRE(!memcmp(tl.r+3,tl_projects[dst]+off,n),"SET read-back differs at %u",off);
    }
}

/* Fingerprint musical data, not a playing cursor or a device preference.
 * Decode the actual library once in a separate twin before the show.
 * Only data in use is included, never unused entries or struct padding. */
static uint32_t tc_music(const seq_t *q)
{
    uint32_t c=crc32_ieee(0,&q->bpm,sizeof q->bpm);
    for (int t=0;t<SEQ_NTRK;t++) {
        const seq_track *track=&q->t[t];
        uint8_t mix[]={track->cur,track->mute,track->quant,track->div,track->gate,track->swing};
        c=crc32_ieee(c,mix,sizeof mix);
        for (int i=0;i<SEQ_NPAT;i++) {
            const seq_pat *p=&track->pat[i];
            TL_REQUIRE(p->n<=SEQ_PATEV && p->nlock<=SEQ_LOCKS,"pattern outside capacity");
            uint16_t h[]={p->steps,p->n,p->nlock};
            c=crc32_ieee(c,h,sizeof h);
            c=crc32_ieee(c,p->ev,p->n*sizeof p->ev[0]);
            c=crc32_ieee(c,p->lk,p->nlock*sizeof p->lk[0]);
        }
    }
    return c;
}

static void tc_read(unsigned i)
{
    const char *lessons=getenv("TWIN_SET_LESSONS");
    char path[512];
    if (lessons) snprintf(path,sizeof path,"%s/%s",lessons,
                          tc_lessons[(i-1)%(sizeof tc_lessons/sizeof tc_lessons[0])]);
    else snprintf(path,sizeof path,"%s/%03u.s3p",getenv("TWIN_SET_DIR"),i);
    FILE *f=fopen(path,"rb");
    TL_REQUIRE(f,"missing SET fixture %s",path);
    unsigned n=fread(tl_projects[1],1,TC_MAX,f);
    TL_REQUIRE(fgetc(f)==EOF && !ferror(f) && !fclose(f) && !project_check(tl_projects[1],n),
               "bad SET fixture %s",path);
    tl_lengths[1]=n; tl_crcs[1]=crc32_ieee(0,tl_projects[1],n);
}
static void tc_make(unsigned i)
{
    /* A distinct tempo, pitch and velocity. A regular file is 4306 bytes.
     * Every 27th file fills the 8704-byte workspace to its final byte.
     * The inactive patterns make a lost second pass immediately visible. */
    int large=i%27==0;
    tw_q2=Q;
    tw_q2.bpm=(float)(90+53*(i-1)%111);
    seq_ev *organ=&tw_q2.t[4].pat[0].ev[0];
    organ->note=56+i%12; organ->vel=70+i%23;
    for (int k=0;k<(large ? 15 : 3);k++) {
        seq_pat *p=&tw_q2.t[k/7].pat[1+k%7];
        p->steps=128; p->n=large ? (k==14 ? 23 : 127) : 125; p->nlock=0;
        for (int j=0;j<p->n;j++)
            p->ev[j]=(seq_ev){j*SEQ_TPS,SEQ_TPS-2,60,80+(j+i)%16,SEQ_ALWAYS,1};
        if (!k) p->ev[p->n-1].len=SEQ_TPS;
    }
    project_extra x; proj_extra(&x);
    seq_pat saved[NTRK]; memcpy(saved,keep,sizeof saved); saved[4]=tw_q2.t[4].pat[0];
    x.keep=saved;
    if (i==26) x.midi[3]=0; /* CLOCK OUT is retained locally, not restored from this file. */
    int n=project_save(&tw_q2,&S,&x,tw_pb,TC_MAX);
    TL_REQUIRE(n==(large ? TC_MAX : 4306),"SET fixture %u has %d bytes",i,n);
    char path[512]; snprintf(path,sizeof path,"%s/%03u.s3p",tw_out,i);
    FILE *f=fopen(path,"wb");
    TL_REQUIRE(f && fwrite(tw_pb,1,n,f)==(unsigned)n && !fclose(f),"write %s",path);
}
static void sc_set_library(void)
{
    unsigned count=tc_count(),unique=0;
    uint32_t crcs[TC_LIMIT];
    boot_wait(); wait_ms(3400);
    TL_REQUIRE(proj_used && Q.bpm==112 && !Q.playing,"library needs the original saved seed");
    char path[512]; snprintf(path,sizeof path,"%s/music.tsv",tw_out);
    FILE *f=fopen(path,"w"); TL_REQUIRE(f,"open SET index");
    for (unsigned i=1;i<=count;i++) {
        if (!getenv("TWIN_SET_LESSONS")) tc_make(i);
        tc_read(i);
        seq_init(&tw_q2,rate_hz,120.0f,&tw_h2); snd_init(&tw_s2,tw_fx2,0);
        project_extra x={0}; x.ps=&tw_ps2;
        TL_REQUIRE(!project_load(&tw_q2,&tw_s2,&x,tl_projects[1],tl_lengths[1]),"bad project %u",i);
        unsigned j=0;
        while (j<unique && crcs[j]!=tl_crcs[1]) j++;
        if (j==unique) crcs[unique++]=tl_crcs[1];
        fprintf(f,"%u\t%u\t%08x\t%08x\t%.2f\n",i,tl_lengths[1],tl_crcs[1],tc_music(&tw_q2),tw_q2.bpm);
    }
    TL_REQUIRE(!fclose(f) && (getenv("TWIN_SET_LESSONS") || unique==count),"SET library contains duplicates");
    printf("SET library entries=%u distinct=%u\n",count,unique);
}

static unsigned tc_halves,tc_halted,tc_muted,tc_offline;
static void tc_audio(uint32_t frames)
{
    tc_halves++;
    /* An intentionally muted callback while installing the new sequencer
     * is audible as a short gap. Count it separately from a real STOP. */
    if (!Q.playing) {
        if (live.phase==LIVE_WRITING && live_loading && ay_quiet) tc_muted++;
        else tc_halted++;
    }
    tc_offline+=!tl.linked || tl.epoch!=1;
    /* No multi-minute WAV. Keep the exact frame time in halves.csv. */
    tw_wav_n+=frames;
}
static void tc_choose(unsigned i,unsigned count)
{
    uint8_t data[18];
    tl_wr16(data,count); tl_wr16(data+2,(i+count-2)%count);
    tl_ok(TL_OPEN,data,4,0);
    if (count>1) turn(ENC_SELECT,1);
    tl_ok(TL_POLL,0,0,4);
    TL_REQUIRE(tl_rd16(tl.r+3)==i-1 && tl.r[5]==LIVE_WAIT,"wrong SET list cursor %u",i);
    tl_wr16(data,i-1);
    int n=snprintf((char *)data+2,16,"SET %03u",i);
    tl_ok(TL_TITLE,data,n+2,0); wait_ms(300);
    tap(B_PLAY); tl_ok(TL_POLL,0,0,4);
    TL_REQUIRE(tl_rd16(tl.r+3)==i-1 && tl.r[5]==LIVE_LOAD && tl.r[6] && Q.playing,
               "SET selection changed the transport");
    tl_ok(TL_CANCEL,0,0,0);
}

static unsigned tc_backups;
static void tc_backup(int ram)
{
    /* After activation the canonical snapshot retains local MIDI/HOME.
     * Check every returned byte against the advertised CRC and the current
     * firmware snapshot. The raw incoming file is checked before FINISH. */
    tl_ok(TL_INFO,0,0,6);
    unsigned n=tl_rd16(tl.r+3),crc=tl_rd32(tl.r+5);
    TL_REQUIRE(n>=16 && n<=STORE_PMAX && n==saved_len && crc==saved_crc,
               "INFO got %u/%08x, saved %u/%08x",n,crc,saved_len,saved_crc);
    for (unsigned off=0;off<n;off+=17) {
        uint8_t at[2]; tl_wr16(at,off);
        unsigned take=n-off<17 ? n-off : 17;
        tl_ok(TL_GET,at,2,take);
        memcpy(tw_pb+off,tl.r+3,take);
    }
    TL_REQUIRE(crc32_ieee(0,tw_pb,n)==crc && !project_check(tw_pb,n),"damaged canonical snapshot");
    if (!ram) TL_REQUIRE(n==tl_lengths[0] && !memcmp(tw_pb,tl_projects[0],n),"wrong initial snapshot");
    tc_backups++;
}
static void sc_live_continuous(void)
{
    unsigned count=tc_count(),quick_count=0,limit_count=0;
    const char *dwell=getenv("TWIN_SET_HOLD");
    char *end;
    unsigned long hold=dwell ? strtoul(dwell,&end,10) : 0;
    TL_REQUIRE(!dwell || (dwell!=end && !*end && hold<=3600),"invalid hold time in seconds");
    char path[512]; snprintf(path,sizeof path,"%s/music.tsv",getenv("TWIN_SET_DIR"));
    FILE *index=fopen(path,"r"); TL_REQUIRE(index,"missing SET library");
    tl_panel(); tc_cap(0);
    tap(B_HOME); tap(B_PLAY);
    TL_REQUIRE(Q.playing && MC.clk_out && !tw_wav && !tw_erases && !tw_writes,"SET not ready");
    snprintf(path,sizeof path,"%s/halves.csv",tw_out);
    tl_log=fopen(path,"w"); TL_REQUIRE(tl_log,"open SET trace");
    fprintf(tl_log,"ns,frame,render_halves,pos_q16,bpm,playing,phase,received,peak24,quiet_count,dark_count,underruns,handoffs,epoch\n");
    tc_tracking=1;
    for (unsigned i=1;i<=count;i++) {
        unsigned quiet=tw_quiet_halves,zero=tl_zero_halves;
        unsigned row,size,crc,music; float bpm;
        TL_REQUIRE(fscanf(index,"%u%u%x%x%f",&row,&size,&crc,&music,&bpm)==5 && row==i,"bad SET index %u",i);
        tc_read(i);
        TL_REQUIRE(size==tl_lengths[1] && crc==tl_crcs[1],"file %u changed after indexing",i);
        int quick=!(i&1);
        quick_count+=quick; limit_count+=size==TC_MAX;
        if (quick) {
            if (live_page) { tap(B_HOME); wait_ms(150); }
            tl_ok(14,(uint8_t[]){1},1,0);
        } else {
            if (!live_page) tl_menu();
            tc_choose(i,count);
        }
        float source=Q.bpm;
        uint64_t before=Q.pos;
        tc_backup(i>1);
        tc_send(1);
        TL_REQUIRE(Q.playing && Q.bpm==source && Q.pos>before && tl_changes==i-1,
                   "transport changed while preparing %u",i);
        TL_REQUIRE(quiet==tw_quiet_halves && zero==tl_zero_halves,"silent block while preparing %u",i);
        if (!quick) {
            tl_ok(TL_FINISH,0,0,0);
            wait_ms(400);
            TL_REQUIRE(tl_ping()==LIVE_CONFIRM,"SET %u bypassed SAVE",i);
        }
        tl_early_bar();
        uint64_t target=(Q.pos/TL_BAR+1)*TL_BAR;
        if (quick) tl_ok(TL_FINISH,0,0,0);
        else tap(B_SAVE);
        TL_REQUIRE(tl_ping()==LIVE_ARMED,"SET %u failed to arm",i);
        for (int k=0;k<250 && live.phase==LIVE_ARMED;k++) wait_ms(20);
        for (int k=0;k<50 && live.phase==LIVE_WRITING;k++) wait_ms(20);
        TL_REQUIRE(tl_ping()==LIVE_DONE && !safe_hold,"SET %u ended with %d/%d",i,live.phase,live.error);
        tc_cap(1);
        wait_ms(180);
        TL_REQUIRE(tl_changes==i && tl_where==target && tl_target==target,"SET %u missed the bar",i);
        TL_REQUIRE(Q.playing && Q.bpm==bpm && MC.clk_out && tc_music(&Q)==music,"wrong playing project %u",i);
        TL_REQUIRE(!tw_writes && !tw_erases && !tw_underruns && !dark_halves && !tc_halted && !tc_offline,
                   "SET %u writes=%u erases=%u late=%u dark=%u halted=%u offline=%u",
                   i,tw_writes,tw_erases,tw_underruns,dark_halves,tc_halted,tc_offline);
        TL_REQUIRE(!tl_waiting && !tl_delayed && !tw_quiet_halves && !tl_zero_halves && !tc_muted,
                   "SET %u deferred=%u muted=%u quiet=%u zero=%u",i,tl_delayed,tc_muted,tw_quiet_halves,tl_zero_halves);
        if (!getenv("TWIN_SET_LESSONS") && i==26)
            TL_REQUIRE(saved_crc!=crc,"SET failed to retain the local MIDI preference");
        tl_midi();
        TL_REQUIRE(tl_midi_start==1 && !tl_midi_stop && tl_midi_ticks>0 && tl.starts==1 &&
                   tl.pins==1 && !tl.stops && tl.epoch==1,"SET %u restarted",i);
        printf("[%8.3f] SET %03u %s BPM=%.2f bytes=%u wire=%08x music=%08x snapshot=%08x deferred=%u late=%u\n",
               tw_s(),i,quick?"QUICK":"SAVE",bpm,size,crc,music,saved_crc,tl_delayed,tw_underruns);
        if (quick || i==count) {
            if (!live_page) tl_menu();
            tc_backup(1); tl_ok(TL_CANCEL,0,0,0); wait_ms(160);
        }
        /* Longer than the session timeout, with only ordinary keepalives.
         * Each project gets the full dwell time before the next request. */
        for (unsigned left=hold;left;) {
            unsigned seconds=left<9 ? left : 9, ticks=tl_midi_ticks;
            uint64_t pos=Q.pos;
            wait_ms(1000*seconds);
            int phase=tl_ping(); tl_midi();
            TL_REQUIRE((phase==LIVE_READY || phase==LIVE_DONE) && tl_midi_ticks>ticks && Q.pos>pos &&
                       Q.playing && Q.bpm==bpm && !tl_midi_stop && !usb_midi_lost() &&
                       !tw_writes && !tw_erases,"SET %u lost session, play or flash during dwell",i);
            left-=seconds;
        }
    }
    fclose(index); tl_midi(); tc_tracking=0;
    TL_REQUIRE(tl_changes==count && tl_midi_start==1 && !tl_midi_stop && tl_midi_ticks>96*count &&
               Q.playing && !tc_halted && !tc_offline && !tw_erases && !tw_writes &&
               !tc_muted && !tw_quiet_halves && !tl_zero_halves &&
               tl.pins==1 && tl.starts==1 && !tl.stops && tl.epoch==1 && !live_store_active() && !usb_midi_lost(),
               "SET final transport, radio or storage invariant failed");
    printf("SET transitions=%u save=%u quick=%u at_limit=%u hold=%lu backups=%u halves=%u halted=%u offline=%u "
           "muted=%u quiet=%u zero=%u dark=%u erases=%u writes=%u late=%u\n",count,count-quick_count,quick_count,
           limit_count,hold,tc_backups,tc_halves,tc_halted,tc_offline,tc_muted,tw_quiet_halves,tl_zero_halves,
           dark_halves,tw_erases,tw_writes,tw_underruns);
    tl_close();
}
