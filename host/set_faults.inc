/* SPDX-License-Identifier: GPL-3.0-only
 * PC only, in the LIVE twin. The handset sends actual 20-byte packets.
 * Project 0 is the startup bank, 1 and 2 are synthetic RAM candidates.
 * Exercise the regular save and persistent transfer paths as well. */
static int sf_begin(unsigned n, uint32_t crc, unsigned flag)
{
    uint8_t req[7];
    tl_wr16(req,n); tl_wr32(req+2,crc); req[6]=flag;
    return tl_rpc(TL_BEGIN,req,sizeof req);
}

static void sf_put(const uint8_t *file, unsigned n)
{
    uint8_t packet[18];
    for (unsigned off=0; off<n; off+=16) {
        unsigned m=n-off<16 ? n-off : 16;
        tl_wr16(packet,off); memcpy(packet+2,file+off,m);
        tl_ok(TL_PUT,packet,2+m,2);
        TL_REQUIRE(tl_rd16(tl.r+3)==off+m,"wrong SET write offset %u",off);
    }
}

static void sf_echo(const uint8_t *file, unsigned first, unsigned n)
{
    for (unsigned off=first; off<n; off+=17) {
        uint8_t at[2]; tl_wr16(at,off);
        unsigned m=n-off<17 ? n-off : 17;
        tl_ok(TC_OP,at,2,m);
        TL_REQUIRE(!memcmp(tl.r+3,file+off,m),"SET echo differs at %u",off);
    }
}

static void sf_cancelled(unsigned src)
{
    TL_REQUIRE(tl_ping()==LIVE_READY && Q.playing && !Q.recording &&
               !sbuf_held() && !live_store_active() && saved_crc==tl_crcs[src],
               "SET cancellation left a lock, stopped transport or lost source %u",src);
    tc_cap(src!=0);
    tl_backup(src); tl_ok(TL_CANCEL,0,0,0);
}

static void sf_bad(unsigned src, unsigned dst, int expect)
{
    /* A full project with a bad CRC, or a valid header and CRC but
     * a truncated final field. The latter exercises deep validation. */
    unsigned changes=tl_changes, n=tl_lengths[dst];
    const uint8_t *file=tl_projects[dst];
    if (expect==LK_FILE) n--;
    uint32_t crc=crc32_ieee(0,file,n);
    if (expect==LK_CRC) crc^=1;
    tl_backup(src);
    TL_REQUIRE(sf_begin(n,crc,1)==LK_OK,"SET begin rejected");
    sf_put(file,n); sf_echo(file,0,n);
    int rc=tl_rpc(TL_FINISH,0,0);
    TL_REQUIRE(rc==expect && tl_ping()==LIVE_FAILED && tl.r[5]==expect,
               "SET validation gave %d, expected %d",rc,expect);
    wait_ms(400);
    TL_REQUIRE(V.page==UI_LIVE && !strcmp(V.sub,"NOT LOADED") && V.info && *V.info,
               "missing panel error for SET failure %d",expect);
    shot(expect==LK_FILE ? "set-format" : "set-crc");
    TL_REQUIRE(!sbuf_held() && !live_store_active() && tl_changes==changes &&
               Q.playing && saved_crc==tl_crcs[src],
               "failed SET took ownership of the project");
    tc_cap(src!=0);
}

static void sf_limits(void)
{
    uint8_t zero[2]={0}, skip[2]={17,0};
    TL_REQUIRE(sf_begin(100,0,1)==LK_STATE,"SET accepted without backup");
    tl_ok(TL_INFO,0,0,6); tl_ok(TL_GET,zero,2,17);
    TL_REQUIRE(sf_begin(100,0,1)==LK_STATE,"SET accepted after partial backup");
    tl_ok(TL_CANCEL,0,0,0);
    tl_backup(0);
    TL_REQUIRE(sf_begin(LIVE_SET_MAX+1,0,1)==LK_RANGE &&
               sf_begin(15,0,1)==LK_RANGE && sf_begin(100,0,2)==LK_RANGE,
               "SET accepted invalid size or flags");
    /* Exercise every byte of the buffer, including the final echo.
     * This opaque transport test stops before parsing it as a project. */
    for (unsigned i=0; i<LIVE_SET_MAX; i++) tw_pb2[i]=(uint8_t)((i*57u)^(i>>8));
    TL_REQUIRE(sf_begin(LIVE_SET_MAX,crc32_ieee(0,tw_pb2,LIVE_SET_MAX),1)==LK_OK,
               "exact SET capacity refused");
    TL_REQUIRE(tl_rpc(TC_OP,zero,2)==LK_STATE,"exposed incomplete upload");
    sf_put(tw_pb2,LIVE_SET_MAX);
    uint8_t past[3]={0}; tl_wr16(past,LIVE_SET_MAX);
    TL_REQUIRE(tl_rpc(TL_PUT,past,3)==LK_RANGE,"SET accepted a byte past its end");
    TL_REQUIRE(tl_rpc(TL_FINISH,0,0)==LK_STATE && tl_ping()==LIVE_RECEIVING,
               "SET armed without readback");
    TL_REQUIRE(tl_rpc(TC_OP,skip,2)==LK_RANGE,"SET readback skipped a chunk");
    tl_ok(TC_OP,zero,2,17);
    TL_REQUIRE(!memcmp(tl.r+3,tw_pb2,17) && tl_rpc(TC_OP,zero,2)==LK_RANGE,
               "bad or replayed first SET echo");
    TL_REQUIRE(tl_rpc(TL_FINISH,0,0)==LK_STATE && tl_ping()==LIVE_RECEIVING,
               "SET armed after partial readback");
    sf_echo(tw_pb2,17,LIVE_SET_MAX);
    TL_REQUIRE(tl_rpc(TC_OP,past,2)==LK_RANGE,"SET read past its end");
    tl_ok(TL_CANCEL,0,0,0);
    TL_REQUIRE(tl_rpc(TC_OP,zero,2)==LK_STATE,"SET read after cancellation");
    sf_cancelled(0);
    printf("[%8.3f] SET backup, lengths 15 / %u / %u, flags, overrun, missing, partial and out-of-order echo checked\n",
           tw_s(),LIVE_SET_MAX,LIVE_SET_MAX+1);
}

static void sf_stage(unsigned src, unsigned dst)
{
    tl_backup(src); tc_send(dst);
    tl_ok(TL_FINISH,0,0,0);
    TL_REQUIRE(tl_ping()==LIVE_CONFIRM,"SET skipped physical approval");
}

static void sf_switch(unsigned src, unsigned dst, int quick)
{
    unsigned changes=tl_changes, writes=tw_writes, erases=tw_erases;
    if (quick) {
        uint8_t enable=1;
        tl_ok(14,&enable,1,0);
        tl_backup(src); tc_send(dst);
    } else sf_stage(src,dst);
    tl_early_bar();
    uint64_t at=(Q.pos/TL_BAR+1)*TL_BAR;
    if (quick) tl_ok(TL_FINISH,0,0,0);
    else tap(B_SAVE);
    TL_REQUIRE(tl_ping()==LIVE_ARMED,"SET was not armed (quick=%d)",quick);
    for (int i=0; i<300 && live.phase==LIVE_ARMED; i++) wait_ms(20);
    for (int i=0; i<100 && live.phase==LIVE_WRITING; i++) wait_ms(20);
    TL_REQUIRE(tl_ping()==LIVE_DONE && Q.playing && tl_changes==changes+1 &&
               tl_target==at && tl_where==at && Q.bpm==tl_tempi[dst] &&
               tw_erases==erases && tw_writes==writes,"SET handoff or flash changed");
    tc_cap(1);
}

static void sf_reconnect(void)
{
    unsigned pins=tl.pins;
    uint8_t code[4], offset[2]={0};
    tl_wr32(code,tl.pin);
    tl.linked=0; tl.epoch++; wait_ms(600);
    TL_REQUIRE(!live.pin && !sbuf_held() && !live_store_active() && Q.playing,
               "SET disconnect did not release the upload");
    tl.linked=1; tl.epoch++; wait_ms(250);
    TL_REQUIRE(tl.pins==pins+1 && tl_rpc(TC_OP,0,0)==LK_DENIED &&
               tl_rpc(TC_OP,offset,2)==LK_DENIED && tl_rpc(TL_AUTH,code,4)==LK_DENIED,
               "stale PIN or SET read accepted on a fresh link");
    tl_wr32(code,tl.pin); tl_ok(TL_AUTH,code,4,1);
    sf_cancelled(1);
}

/* A completed SET is independent of the scratch buffer and radio link. */
static void sf_recover(void)
{
    tl_backup(1);
    TL_REQUIRE(sf_begin(tl_lengths[2],tl_crcs[2],1)==LK_OK,"SET begin refused");
    sf_put(tl_projects[2],613); tl_edit_busy();
    tl_ok(TL_CANCEL,0,0,0); sf_cancelled(1);
    tl_backup(1);
    TL_REQUIRE(sf_begin(tl_lengths[2],tl_crcs[2],1)==LK_OK,"SET restart refused");
    sf_put(tl_projects[2],613); sf_reconnect();
    sf_stage(1,2);
    uint8_t raw[4]={1,B_SAVE,1,0}, rep[700]; uint32_t rn=0;
    int rc=tw_ed(ED_LIVE,raw,4,rep,&rn,2000);
    TL_REQUIRE(rc==ED_NONE && rn && rep[0]==ED_ERR_BUSY && live.phase==LIVE_CONFIRM,
               "remote SAVE reached SET confirmation");
    tap(B_REC); sf_cancelled(1);
    sf_stage(1,2); tl_early_bar(); tap(B_SAVE);
    TL_REQUIRE(tl_ping()==LIVE_ARMED,"cannot test armed cancellation");
    tap(B_REC); wait_ms(2600); sf_cancelled(1);
    sf_stage(1,2); tl_early_bar(); tap(B_SAVE);
    TL_REQUIRE(tl_ping()==LIVE_ARMED,"cannot test armed disconnect");
    sf_reconnect(); wait_ms(2600);
    TL_REQUIRE(tl_changes==1 && Q.playing && Q.bpm==tl_tempi[1],
               "cancelled SET took effect on a later bar");
    printf("[%8.3f] SET retained active RAM through CANCEL, editor conflict, REC and disconnect during receive and arm\n",tw_s());
}

static void sc_set_faults(void)
{
    static uint8_t original[TW_FLASH];
    tl_open(); tc_cap(0);
    memcpy(original,tw_flash,sizeof original);
    unsigned writes=tw_writes, erases=tw_erases;
    sf_limits(); sf_bad(0,1,LK_CRC);
    sf_switch(0,1,0);
    sf_bad(1,2,LK_FILE);
    printf("[%8.3f] SET CRC and truncated project rejected with panel feedback\n",tw_s());
    sf_recover();

    tap(B_HOME);
    float level=S.trk[trk].level.tgt;
    press(B_GLO); turn(ENC_KNOB1,3); release(B_GLO);
    TL_REQUIRE(S.trk[trk].level.tgt!=level,"no local edit to protect");
    tl_menu();
    TL_REQUIRE(tl_rpc(TL_INFO,0,0)==LK_DIRTY && !sbuf_held() && !live_store_active(),
               "unsaved RAM project was exposed for replacement");
    tc_cap(1);
    TL_REQUIRE(tw_writes==writes && tw_erases==erases && !memcmp(original,tw_flash,sizeof original),
               "temporary activation or rejection modified flash");
    printf("[%8.3f] SET dirty edit refused, entire flash unchanged before explicit SAVE\n",tw_s());

    /* The panel saves the edited RAM project. Use the canonical bytes
     * of that edit as the expected backup for the next transfer. */
    tap(B_HOME);
    project_extra x; proj_extra(&x);
    int n=project_save(&Q,&S,&x,tl_projects[1],STORE_PMAX);
    TL_REQUIRE(n>0 && n<=(int)STORE_PMAX,"could not measure edited project");
    tl_lengths[1]=(unsigned)n;
    uint32_t crc=crc32_ieee(0,tl_projects[1],n);
    TL_REQUIRE(crc!=tl_crcs[1],"edit did not change project");
    tl_crcs[1]=crc;
    save_and_wait();
    uint32_t a, size, c;
    TL_REQUIRE(tw_writes>writes && !saving && !save_said &&
               !store_proj_find(&a,&size,&c) && size==(unsigned)n && c==crc &&
               !memcmp(tw_flash+a,tl_projects[1],size),"explicit SAVE lost the edited RAM project");
    tl_menu(); tc_cap(0);
    printf("[%8.3f] SET explicit SAVE persisted the edited project and cleared RAM mode\n",tw_s());
    sf_switch(1,0,1);
    writes=tw_writes;
    tl_backup(0); tl_receive(2,STORE_PMAX,0);
    tl_ok(TL_FINISH,0,0,0);
    TL_REQUIRE(tl_ping()==LIVE_CONFIRM,"quick permission leaked into ordinary LIVE");
    tl_early_bar(); tap(B_SAVE);
    for (int i=0; i<300 && (live.phase==LIVE_ARMED || live.phase==LIVE_WRITING); i++) wait_ms(20);
    TL_REQUIRE(tl_ping()==LIVE_DONE && Q.playing && Q.bpm==tl_tempi[2],"persistent LIVE failed");
    tc_cap(0);
    TL_REQUIRE(tw_writes>writes && !store_proj_find(&a,&size,&c) &&
               size==tl_lengths[2] && c==tl_crcs[2] && !memcmp(tw_flash+a,tl_projects[2],size),
               "ordinary LIVE did not restore persistent storage");
    tl_backup(2); tl_ok(TL_CANCEL,0,0,0);
    TL_REQUIRE(tl_changes==3 && tl.pins==3 && tl.starts==1 && !tl.stops,
               "unexpected SET handoff or radio restart");
    tl_midi(); tl_close();
    tap(B_HOME); tap(B_PLAY); wait_ms(300);
    TL_REQUIRE(!Q.playing,"transport did not stop at end of SET test");
    printf("[%8.3f] SET returned to persistent LIVE with matching flash and backup\n",tw_s());
}
