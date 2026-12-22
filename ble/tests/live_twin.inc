/* SPDX-License-Identifier: GPL-3.0-only
 * Included by host/twin.c. The physical BLE controller is the only stand-in:
 * packets go through the real application loop, transfer and two-bank store.
 * Never use a personal project, serial port, phone or USB device here. */
#include "../live_radio.h"
#include "../live_transfer.h"
#include "../../app/live_store.h"

#define TL_REQUIRE(cond, ...) do { int ok_ = !!(cond); EXPECT(ok_, __VA_ARGS__); if (!ok_) twin_end(1); } while (0)
#define TL_BAR ((uint64_t)SEQ_BAR << 16)
enum { TL_AUTH=1, TL_INFO, TL_GET, TL_BEGIN, TL_PUT, TL_FINISH, TL_STATUS, TL_CANCEL,
       TL_OPEN, TL_TITLE, TL_POLL, TL_PING };
static struct {
    int started, linked, active;
    uint32_t epoch, starts, stops, pins, pin, requests;
    uint8_t seq, q[20], r[20];
    unsigned qn, rn;
} tl;

void live_radio_start(void) { tl.started = 1; tl.starts++; }
void live_radio_stop(void) { tl.started = tl.linked = 0; tl.stops++; tl.epoch++; }
int live_radio_up(void) { return tl.started; }
int live_radio_linked(void) { return tl.linked; }
uint32_t live_radio_epoch(void) { return tl.epoch; }
uint32_t live_radio_pin(void) { return tl.pin = 321000 + (++tl.pins); } /* synthetic */
unsigned live_radio_take(uint8_t q[20], uint32_t epoch)
{
    unsigned n = tl.qn;
    if (!n || !tl.linked || epoch != tl.epoch) return 0;
    if (tl.active) twin_end(1);
    memcpy(q, tl.q, n);
    tl.qn = 0;
    tl.active = 1;
    return n;
}
void live_radio_reply(const uint8_t r[20], unsigned n, uint32_t epoch)
{
    if (!tl.linked || epoch != tl.epoch) return;
    if (!tl.active || tl.rn || n < 3 || n > 20) twin_end(1);
    memcpy(tl.r, r, n);
    tl.rn = n;
    tl.active = 0;
}

/* Coverage of the outgoing audio, including quiet loads, with 24-bit samples.
 * Distinguish a deliberate fade/pause from a DMA underrun and an XIP miss. */
static FILE *tl_log;
#ifdef S3_TRAIN
static FILE *tl_pcm; /* full signed output before the listening copy is truncated */
#endif
static uint32_t tl_zero_halves, tl_zero_run, tl_zero_max, tl_midi_start, tl_midi_stop, tl_midi_ticks;
static uint64_t tl_target, tl_where;
static unsigned tl_changes, tl_waiting, tl_delayed, tl_stopped_dark;
static int tl_limits;
static double tl_ms(uint32_t n) { return n * 544.0 / 24000.0; }

void tw_live_handoff(uint64_t pos, uint64_t target)
{
    tl_changes++;
    tl_target = target;
    tl_where = pos;
    tl_waiting = Q.playing;
    tl_delayed = 0;
    printf("[%8.3f] LIVE handoff %u at %.4f ticks (target %.4f) half %u\n",
           tw_s(), tl_changes, pos / 65536., target / 65536., ay_halves);
}
static void tw_live_half(const int32_t *lr, uint32_t frames)
{
    if (!tl_log) return;
#ifdef S3_TRAIN
    if (tl_pcm && fwrite(lr,sizeof *lr,2*frames,tl_pcm)!=2*frames) twin_end(1);
#endif
    uint32_t peak = 0;
    for (unsigned i = 0; i < frames; i++) {
        unsigned l = (unsigned)llabs(lr[2*i]), r = (unsigned)llabs(lr[2*i+1]);
        if (l > peak) peak = l;
        if (r > peak) peak = r;
        if (l || r) tl_zero_run = 0;
        else if (++tl_zero_run > tl_zero_max) tl_zero_max = tl_zero_run;
    }
    tl_zero_halves += peak == 0;
    /* A held tail can be audible while the clock is at the bar. Count
     * that delay separately from silence until the first new render. */
    if (tl_waiting) {
        if (!peak || !Q.playing || Q.pos==tl_target) tl_delayed++;
        else tl_waiting = 0;
    }
    fprintf(tl_log, "%llu,%u,%u,%llu,%.2f,%d,%d,%u,%u,%u,%u,%u,%u,%u\n",
            (unsigned long long)tw_ns, tw_wav_n, ay_halves, (unsigned long long)Q.pos, Q.bpm, Q.playing, live.phase,
            live.received, peak, tw_quiet_halves, dark_halves, tw_underruns, tl_changes, tl.epoch);
}
static void tl_midi(void)
{
    uint8_t data[128][4]; unsigned n;
    while ((n = tw_usb_take_out(data, 128))) for (unsigned i = 0; i < n; i++) {
        tl_midi_start += data[i][1] == 0xfa;
        tl_midi_stop += data[i][1] == 0xfc;
        tl_midi_ticks += data[i][1] == 0xf8;
    }
}
static void tl_monitor(void)
{
    char path[512]; snprintf(path, sizeof path, "%s/halves.csv", tw_out);
    tl_log = fopen(path, "w"); TL_REQUIRE(tl_log, "open audio trace");
    fprintf(tl_log,"ns,frame,render_halves,pos_q16,bpm,playing,phase,received,peak24,quiet_count,dark_count,underruns,handoffs,epoch\n");
    wav_on("audio");
    TL_REQUIRE(tw_wav, "open WAV");
}
static void tl_close(void)
{
    fclose(tl_log); tl_log = 0;
    tw_wav_close();
    printf("[%8.3f] LIVE requests=%u starts=%u stops=%u pins=%u handoffs=%u "
           "underruns=%u dark=%u MIDI START/STOP/CLOCK=%u/%u/%u\n", tw_s(), tl.requests, tl.starts,
           tl.stops, tl.pins, tl_changes, tw_underruns, dark_halves, tl_midi_start, tl_midi_stop, tl_midi_ticks);
    EXPECT(!tw_underruns && dark_halves==tl_stopped_dark && !tw_stale_reads && !tw_window_reads_while_off,
           "late=%u dark=%u stale=%d window off=%d", tw_underruns, dark_halves, tw_stale_reads, tw_window_reads_while_off);
}

/* Fixtures A/B/C are real S3 projects containing a sustained note and the
 * normal starter groove. D exercises all five tracks, patterns and locks. */
static const char *const tl_names[] = { "Aster 112", "Birch 126", "Coral 94", "Dense 118" };
static const unsigned tl_tempi[] = {112, 126, 94, 118};
static uint8_t tl_projects[4][STORE_PMAX];
static uint32_t tl_lengths[4], tl_crcs[4];

static void sc_live_seed(void)
{
    boot_wait(); wait_ms(2800);
    int organ = preset_named("JAZZ ORGAN");
    TL_REQUIRE(organ >= 0, "missing stock organ");
    apply_preset(4, organ);
    seq_step_toggle(&Q, 4, 0, 64, 76);
    Q.t[4].pat[0].ev[0].len = SEQ_BAR;
    MC.clk_out = 1;
#ifdef S3_TRAIN
    if (getenv("TWIN_TRAIN")) {
        MC.out=MIDI_OUT_KEYS;
        MC.in=MIDI_IN_TRACKS;
        for (int i=0;i<NTRK;i++) {
            arpc[i].mode=AM_OFF; arpc[i].hold=0;
            harm[i].keys=KEYS_OFF; harm[i].chord=CH_OFF; harm[i].transpose=0;
        }
    }
#endif
    if (getenv("TWIN_EXT")) MC.sync = MIDI_SYNC_EXT;
    for (int i = 0; i < 4; i++) {
        tempo((float)tl_tempi[i]);
        Q.t[4].pat[0].ev[0].note = (uint8_t)(64 + 3*i);
        if (i == 1) {
            seq_step_toggle(&Q, 3, 9, 13, 94);
            seq_lock_set(&Q, 0, 0, SP_DEC, 80);
        }
        if (i == 2) seq_step_toggle(&Q, 3, 7, 12, 88);
        if (i == 3) fill_max();
        for (int t = 0; t < NTRK; t++) commit_trk(t);
        project_extra x; proj_extra(&x);
        int n = project_save(&Q, &S, &x, tw_pb, STORE_PMAX);
        TL_REQUIRE(n > 0 && n <= (int)STORE_PMAX && !project_check(tw_pb, n), "invalid fixture %d", i);
        char path[512]; snprintf(path, sizeof path, "%s/%d.s3p", tw_out, i);
        FILE *f = fopen(path, "wb");
        TL_REQUIRE(f && fwrite(tw_pb, 1, n, f) == (size_t)n && !fclose(f), "save fixture %d", i);
        printf("[%8.3f] LIVE fixture %s bytes=%d CRC=%08x\n", tw_s(), tl_names[i], n, crc32_ieee(0,tw_pb,n));
        if (!i) {
            save_and_wait();
            TL_REQUIRE(saved_len == (uint32_t)n && saved_crc == crc32_ieee(0,tw_pb,n), "initial flash mismatch");
        }
    }
}

static void tl_wr16(uint8_t *p, uint32_t v) { p[0] = (uint8_t)v; p[1] = (uint8_t)(v >> 8); }
static void tl_wr32(uint8_t *p, uint32_t v) { tl_wr16(p,v); tl_wr16(p+2,v>>16); }
static uint32_t tl_rd16(const uint8_t *p) { return p[0] + ((uint32_t)p[1]<<8); }
static uint32_t tl_rd32(const uint8_t *p) { return tl_rd16(p) | tl_rd16(p+2)<<16; }

/* Single in-flight 20-byte transaction. Retrying BUSY is a new request,
 * never a second concurrent client. No calls into firmware session logic. */
static int tl_try(unsigned op, const uint8_t *data, unsigned n, int attempts)
{
    if (n > 18 || !tl.linked) twin_end(1);
    for (int tries = 0; tries < attempts; tries++) {
        tl.q[0] = ++tl.seq;
        tl.q[1] = op;
        if (n) memcpy(tl.q+2,data,n);
        tl.rn = 0; tl.qn = 2+n; tl.requests++;
        uint64_t start = tw_ns;
        do { wait_ms(1); } while (!tl.rn && tw_ns-start < 4000000000ull);
        if (!tl.rn || tl.r[0] != tl.seq || tl.r[1] != op) {
            printf("FAIL LIVE reply to op %u sequence %u phase=%d linked=%d\n", op, tl.seq, live.phase, tl.linked);
            twin_end(1);
        }
        if (tl.r[2] != LK_BUSY || tries+1==attempts) return tl.r[2];
        wait_ms(30);
    }
    return LK_BUSY;
}
static int tl_rpc(unsigned op, const uint8_t *data, unsigned n) { return tl_try(op,data,n,100); }
static void tl_ok(unsigned op, const uint8_t *data, unsigned n, unsigned response_bytes)
{
    int r=tl_rpc(op,data,n);
    TL_REQUIRE(r == LK_OK && tl.rn == response_bytes+3,
               "opcode %u returned %d/%u bytes, expected OK/%u (phase=%u, err=%u)",
               op, r, tl.rn, response_bytes+3, live.phase, live.error);
}
static int tl_ping(void)
{
    tl_ok(TL_PING,0,0,3);
    TL_REQUIRE(tl.r[3] == 1, "heartbeat version %u", tl.r[3]);
    return tl.r[4];
}

static void tl_connect(void)
{
    tl.linked = 1; tl.epoch++;
    wait_ms(250);
    TL_REQUIRE(live.pin == tl.pin && tl.pin >= 100000 && live.phase == LIVE_IDLE, "no fresh PIN");
    shot("pin");
    uint8_t data[4]; tl_wr32(data, tl.pin);
    EXPECT(tl_rpc(TL_INFO,0,0) == LK_DENIED, "read before PIN");
#ifdef S3_TRAIN
    if (getenv("TWIN_TRAIN")) {
        uint8_t query=0;
        EXPECT(tl_try(13,&query,1,1)==LK_DENIED,"lesson probe before PIN");
        EXPECT(tl_try(14,&query,1,1)==LK_DENIED && tl_try(15,0,0,1)==LK_DENIED,"quick load or mix probe before PIN");
#ifdef S3_CAPTURE
        query=1;
        EXPECT(tl_try(16,0,0,1)==LK_DENIED && tl_try(16,&query,1,1)==LK_DENIED && !capture_mode,
               "capture discovery/start before PIN");
        query=255;
        EXPECT(tl_try(17,&query,1,1)==LK_DENIED,"course read before PIN");
#endif
    }
#endif
    tl_ok(TL_AUTH,data,4,1);
    TL_REQUIRE(tl_ping() == LIVE_READY, "auth failed");
}
static void tl_menu(void) { press(B_HOME); tapkey(white_key[6]); release(B_HOME); wait_ms(120); }

static void tl_panel(void)
{
    const char *dir = getenv("TWIN_SEED_DIR");
    TL_REQUIRE(dir, "run through host/twin.sh with TWIN_LIVE=1");
    for (int i=0;i<4;i++) {
        char path[512]; snprintf(path,sizeof path,"%s/%d.s3p",dir,i);
        FILE *f=fopen(path,"rb");
        TL_REQUIRE(f, "missing %s", path);
        tl_lengths[i] = fread(tl_projects[i],1,STORE_PMAX,f);
        TL_REQUIRE(tl_lengths[i] > 0 && fgetc(f) == EOF && !fclose(f), "bad fixture %d",i);
        tl_crcs[i] = crc32_ieee(0,tl_projects[i],tl_lengths[i]);
    }
    boot_wait(); wait_ms(3400);
    TL_REQUIRE(tw_audio_on && !splash_on && proj_used && Q.bpm == tl_tempi[0], "startup %.2f BPM", Q.bpm);
    tap(B_SAVE); tap(B_SAVE); wait_ms(200);
    TL_REQUIRE(sticky == PG_PROJ, "not on PROJECT screen");
    shot("project");
    turn(ENC_KNOB4, 1); wait_ms(350); /* repeat protection for a single long turn */
    EXPECT(!tl.started, "radio enabled without confirmation");
    turn(ENC_KNOB4, 1); wait_ms(320);
    TL_REQUIRE(tl.started && !Q.playing, "radio not started from menu");
    tl_connect();
}
static void tl_open(void)
{
    tl_panel();
    tap(B_HOME);
    if (MC.sync == MIDI_SYNC_EXT) {
        midi_send(0xfa,0,0);
        tl_next_clock=tw_ns+1000000u;
        wait_ms(1800);
        TL_REQUIRE(fabsf(Q.bpm-100.f)<1.0f && MK.have, "external MIDI clock not followed");
    } else tap(B_PLAY);
    TL_REQUIRE(Q.playing && tl.linked && MC.clk_out, "HOME / PLAY did not start music");
    tl_monitor();
    tl_menu();
    TL_REQUIRE(Q.playing && tl.starts == 1 && tl.stops == 0, "re-entering LIVE interrupted show");
}

static void tl_choose(int i)
{
    uint8_t data[18]; tl_wr16(data, 4); tl_wr16(data+2,(i+3)%4);
    tl_ok(TL_OPEN,data,4,0);
    turn(ENC_SELECT,1);
    tl_ok(TL_POLL,0,0,4);
    TL_REQUIRE(tl_rd16(tl.r+3)==(uint32_t)i && tl.r[5]==LIVE_WAIT && !tl.r[6],
               "catalog cursor=%u, wanted %d, action=%d", tl_rd16(tl.r+3),i,tl.r[5]);
    tl_wr16(data,i); unsigned len=strlen(tl_names[i]); memcpy(data+2,tl_names[i],len);
    tl_ok(TL_TITLE,data,len+2,0);
    wait_ms(300);
    TL_REQUIRE(live_title() && !strcmp(live_title(),tl_names[i]), "no title after navigation");
    shot("catalog");
    tap(B_PLAY);
    tl_ok(TL_POLL,0,0,4);
    TL_REQUIRE(tl.r[5]==LIVE_LOAD && tl.r[6] && Q.playing, "panel PLAY selected wrong action or stopped transport");
    tl_ok(TL_CANCEL,0,0,0);
}

static void tl_backup(unsigned src)
{
    tl_ok(TL_INFO,0,0,6);
    uint32_t size=tl_rd16(tl.r+3), crc=tl_rd32(tl.r+5);
    TL_REQUIRE(size==tl_lengths[src] && crc==tl_crcs[src],
               "backup expected %u/%08x, got %u/%08x", tl_lengths[src],tl_crcs[src],size,crc);
    uint8_t at[2];
    for (unsigned off=0; off<size; off+=17) {
        tl_wr16(at,off);
        unsigned n=size-off < 17 ? size-off : 17;
        tl_ok(TL_GET,at,2,n);
        memcpy(tw_pb+off,tl.r+3,n);
    }
    TL_REQUIRE(crc32_ieee(0,tw_pb,size)==crc && !memcmp(tw_pb,tl_projects[src],size),
               "backup before switching not byte-identical");
}
static void tl_receive(unsigned dst, unsigned limit, int bad)
{
    uint8_t packet[18]; unsigned size=tl_lengths[dst];
    tl_wr16(packet,size); tl_wr32(packet+2,tl_crcs[dst] ^ (bad==1 ? 1u : 0u));
    tl_ok(TL_BEGIN,packet,6,0);
    if (limit > size) limit = size;
    for (unsigned off=0; off<limit; off+=16) {
        tl_wr16(packet,off);
        unsigned n=limit-off < 16 ? limit-off : 16;
        memcpy(packet+2,tl_projects[dst]+off,n);
        tl_ok(TL_PUT,packet,n+2,2);
        TL_REQUIRE(tl_rd16(tl.r+3)==off+n, "offset %u acknowledged as %u",off+n,tl_rd16(tl.r+3));
        if (off==384) shot("transfer");
    }
}
static void tl_edit_busy(void)
{
    uint8_t raw[6]={0,0,0,4,0,0}, rep[700]; uint32_t rn=0;
    int r=tw_ed(ED_WBEGIN,raw,6,rep,&rn,2000);
    TL_REQUIRE(r==ED_NONE && rn && rep[0]==ED_ERR_BUSY, "editor can steal LIVE's flash (%d)",r);
}

static void tl_stage(unsigned src, unsigned dst)
{
    uint32_t quiet=tw_quiet_halves, zeros=tl_zero_halves, erases=tw_erases, dark=dark_halves, late=tw_underruns;
    uint64_t elapsed=tw_ns, pos=Q.pos;
    tl_choose(dst);
    tl_backup(src);
    tl_receive(dst,STORE_PMAX,0);
    tl_ok(TL_FINISH,0,0,0);
    wait_ms(400);
    TL_REQUIRE(tl_ping()==LIVE_CONFIRM && !tl.r[5], "no confirmation after validation");
    shot("ready");
    printf("[%8.3f] LIVE staged %s -> %s bytes=%u in %.3fs +%.2f bars zero=%u quiet=%u dark=%u erases=%u late=%u\n",
           tw_s(), tl_names[src], tl_names[dst], tl_lengths[dst], (tw_ns-elapsed)*1e-9, (Q.pos-pos)/(double)TL_BAR,
           tl_zero_halves-zeros, tw_quiet_halves-quiet, dark_halves-dark, tw_erases-erases, tw_underruns-late);
    EXPECT(Q.playing && (tl_next_clock ? fabsf(Q.bpm-100.f)<1.f : Q.bpm==tl_tempi[src]) && Q.pos>pos,
           "source did not continue to play");
    EXPECT(tw_quiet_halves==quiet && tl_zero_halves==zeros && dark_halves==dark && tw_erases==erases,
           "output interruption or erase while staging");
    EXPECT(tw_underruns==late, "%u late audio halves preparing incoming project",tw_underruns-late);
    EXPECT(saved_crc==tl_crcs[src], "project replaced without physical approval");
}

static void tl_early_bar(void)
{
    uint64_t end=tw_ns+4000000000ull;
    while (Q.pos%TL_BAR>TL_BAR/2 && tw_ns<end) wait_ms(12);
    TL_REQUIRE(Q.playing && Q.pos%TL_BAR<=TL_BAR/2, "clock not advancing");
}
static void tl_swap(unsigned src, unsigned dst)
{
    tl_stage(src,dst);
    tl_early_bar();
    uint64_t expected=(Q.pos/TL_BAR+1)*TL_BAR;
    uint32_t quiet=tw_quiet_halves, zeros=tl_zero_halves, changes=tl_changes, late0=tw_underruns;
    tl_zero_max=tl_zero_run=0;
    tap(B_SAVE);
    TL_REQUIRE(tl_ping()==LIVE_ARMED, "physical SAVE failed to arm (phase=%d err=%d)",live.phase,live.error);
    shot("armed");
    if (tl_limits) {
        /* A sustained chord consumes the 1.3 ms flash budget. An isolated
         * NOR read also fails when the remaining patterns are filled. */
        tw_half_us = 4610;
        tw_read_fault_at = store_proj_target(); /* first fetch in project_live_rest */
    }
    for (unsigned k=0; k<300 && live.phase!=LIVE_DONE && live.phase!=LIVE_FAILED; k++) {
        wait_ms(20);
        if (k%8==0) (void)tl_ping();
    }
    TL_REQUIRE(tl_ping()==LIVE_DONE, "commit failed phase=%d error=%d",live.phase,live.error);
    if (tl_limits) {
        tw_half_us=0;
        EXPECT(!tw_read_fault_at && !safe_hold, "transient read was not exercised and recovered");
    }
    wait_ms(350);
    shot("done");
    printf("[%8.3f] LIVE active %s handoffs=%u quiet_halves=%u (%.3fms) zero_halves=%u longest_digital_zero=%.3fms "
           "deferred_halves=%u (%.3fms) late=%u epoch=%u\n",
           tw_s(),tl_names[dst],tl_changes,tw_quiet_halves-quiet,tl_ms((tw_quiet_halves-quiet)*HALF_FRAMES),
           tl_zero_halves-zeros,tl_ms(tl_zero_max),tl_delayed,tl_ms(tl_delayed*HALF_FRAMES),tw_underruns-late0,tl.epoch);
    EXPECT(tl_changes==changes+1 && tl_target==expected && tl_where==expected,
           "not next bar, want %llu Q16 ticks, got %llu at %llu", (unsigned long long)expected,
           (unsigned long long)tl_target,(unsigned long long)tl_where);
    EXPECT(Q.playing && Q.pos && (tl_next_clock ? fabsf(Q.bpm-100.f)<1.f : Q.bpm==tl_tempi[dst]),
           "new transport stopped or wrong project %.2f",Q.bpm);
    EXPECT(tl.linked && tl.starts==1 && !tl.stops && tl.pins==1, "session replaced");
    /* Monitor digital zero even if no DMA buffer misses its deadline. */
    EXPECT(tw_underruns==late0 && tw_quiet_halves-quiet<=1 && tl_zero_halves-zeros<=1 && tl_zero_max<=HALF_FRAMES,
           "late audio or transition pause longer than a single output half");
    EXPECT(!tl_waiting && tl_delayed<=2, "late first block (%u deferred halves)",tl_delayed);
    EXPECT(!live_store_active(), "staging lock remained after activation");
}

/* The scripts receive a snapshot before each load. Verify the final copy
 * through the same radio too, then compare the reboot digest in twin.sh. */
static void tl_finish_show(int dst)
{
    tl_backup(dst);
    tl_ok(TL_CANCEL,0,0,0);
    tl_midi();
    EXPECT(tl_midi_ticks>96 && tl_midi_start==1 && !tl_midi_stop,
           "MIDI start=%u stop=%u pulses=%u",tl_midi_start,tl_midi_stop,tl_midi_ticks);
    TL_REQUIRE(tl_ping()==LIVE_READY && tl.pins==1 && tl.starts==1 && !tl.stops, "link lost");
    tl_close();
    tap(B_HOME); tap(B_PLAY); wait_ms(500);
    EXPECT(!Q.playing, "normal transport did not stop after leaving LIVE");
}
static void sc_live_show(void)
{
    tl_open();
    tl_swap(0,1);
    tl_swap(1,2);
    tl_swap(2,0);
    tl_finish_show(0);
}
static void sc_live_stress(void)
{
    tl_open();
    TL_REQUIRE(tl_lengths[3]>40000, "stress fixture too small");
    tl_swap(0,3);
    tl_finish_show(3);
}
static void sc_live_limits(void)
{
    tl_open();
    tl_limits=1;
    tl_swap(0,1);
    tl_finish_show(1);
}
static void sc_live_recover(void)
{
    tl_open();
    /* Invalid CRC. A late error may arrive between PUT and FINISH. */
    tl_backup(0); tl_receive(1,STORE_PMAX,1);
    int err=tl_rpc(TL_FINISH,0,0);
    int state=tl_ping();
    TL_REQUIRE(err!=LK_OK && state==LIVE_FAILED && tl.r[5]==LK_CRC,
               "incorrect CRC outcome: result=%d phase=%d details=%d",err,state,tl.r[5]);
    EXPECT(!live_store_active(), "stale owner after CRC");
    /* Correct checksum, invalid project structure. */
    tl_projects[1][0] ^= 1u;
    tl_crcs[1]=crc32_ieee(0,tl_projects[1],tl_lengths[1]);
    tl_backup(0); tl_receive(1,STORE_PMAX,0);
    err=tl_rpc(TL_FINISH,0,0);
    state=tl_ping();
    TL_REQUIRE(err==LK_FILE && state==LIVE_FAILED && tl.r[5]==LK_FILE,
               "incorrect bad file outcome: result=%d phase=%d details=%d",err,state,tl.r[5]);
    tl_projects[1][0] ^= 1u;
    tl_crcs[1]=crc32_ieee(0,tl_projects[1],tl_lengths[1]);
    /* Mid-page disconnect. The PC-side spectator starts a new PIN session. */
    tl_backup(0); tl_receive(1,613,0); tl_edit_busy();
    tl.linked=0; tl.epoch++; wait_ms(600);
    TL_REQUIRE(!live_store_active() && !live.pin && Q.playing, "lost connection left project locked");
    tl_connect();
    /* ACK of CANCEL on the phone, REC at confirmation, REC when armed. */
    tl_backup(0); tl_receive(1,535,0);
    tl_ok(TL_CANCEL,0,0,0);
    EXPECT(!live_store_active(), "CANCEL did not release the flash owner");
    tl_stage(0,1);
    uint8_t raw[4]={1,B_SAVE,1,0}, rep[700]; uint32_t rn=0;
    int r=tw_ed(ED_LIVE,raw,4,rep,&rn,2000);
    TL_REQUIRE(r==ED_NONE && rn && rep[0]==ED_ERR_BUSY && live.phase==LIVE_CONFIRM,
               "a remote SAVE was not rejected");
    tap(B_REC);
    EXPECT(tl_ping()==LIVE_READY && !live_store_active() && !Q.recording, "REC did not cancel confirm");
    tl_stage(0,2); tl_early_bar(); tap(B_SAVE);
    TL_REQUIRE(tl_ping()==LIVE_ARMED, "cannot test cancellation when armed");
    tap(B_REC); wait_ms(2600);
    EXPECT(tl_ping()==LIVE_READY && !live_store_active() && !Q.recording, "REC did not cancel arm");
    tl_backup(0);
    tl_ok(TL_CANCEL,0,0,0);
    EXPECT(!tl_changes && Q.playing && tl.pins==2 && tl.starts==1 && !tl.stops && !tl_zero_halves, "rollback failed");
    printf("[%8.3f] LIVE CRC, format, disconnect, editor conflict, remote SAVE rejected, remote CANCEL, REC in CONFIRM and ARMED: source retained\n",tw_s());
    tl_midi(); tl_close();
}

static void tl_full(unsigned dst)
{
    uint8_t request[6];
    tl_wr16(request,tl_lengths[dst]); tl_wr32(request+2,tl_crcs[dst]);
    int rc=tl_rpc(TL_BEGIN,request,6);
    TL_REQUIRE(rc==LK_STOP && Q.playing && !live_store_active() && !tw_erases,
               "no free bank: BEGIN returned %d, erases %u",rc,tw_erases);
    tl_ok(TL_CANCEL,0,0,0);
}
static void tl_stopped_swap(unsigned src,unsigned dst)
{
    unsigned changes=tl_changes;
    TL_REQUIRE(!Q.playing, "panel STOP ignored");
    tl_backup(src); tl_receive(dst,STORE_PMAX,0);
    tl_ok(TL_FINISH,0,0,0);
    TL_REQUIRE(tl_ping()==LIVE_CONFIRM, "cannot confirm while stopped");
    tap(B_SAVE); wait_ms(500);
    TL_REQUIRE(tl_ping()==LIVE_DONE && !Q.playing && Q.bpm==tl_tempi[dst] && tl_changes==changes+1,
               "stopped commit failed or started music unexpectedly");
    tl_backup(dst); tl_ok(TL_CANCEL,0,0,0);
}

/* Each small project fits in one sector. A fresh two-bank device has
 * 26 sectors, one occupied by the initial saved project. This is a test
 * of a specific library, not a fixed limit on the phone's catalog. */
static void sc_live_tour(void)
{
    tl_open();
    for (unsigned i=0;i<25;i++) { tl_swap(i%3,(i+1)%3); tl_midi(); }
    tl_backup(1); tl_full(2);
    TL_REQUIRE(!dark_halves && !tw_underruns, "overrun before stop");
    printf("[%8.3f] LIVE 25 switches without erasing; full bank now needs STOP\n",tw_s());
    uint64_t start=tw_ns;
    /* Let normal stopped housekeeping prepare one bank, switch, then
     * prepare the second before continuing the set on the same PIN. */
    tap(B_GLO); wait_ms(5800);
    TL_REQUIRE(store_proj_ready(), "first bank not prepared");
    tl_stopped_swap(1,2);
    wait_ms(6000);
    TL_REQUIRE(store_proj_ready() && !Q.playing, "second bank not prepared");
    tl_stopped_dark=dark_halves;
    printf("[%8.3f] LIVE switch 26 stopped %.3fs, erases=%u dark_while_stopped=%u\n",
           tw_s(),(tw_ns-start)*1e-9,tw_erases,tl_stopped_dark);
    tap(B_GLO);
    for (unsigned i=26;i<30;i++) { tl_swap(i%3,(i+1)%3); tl_midi(); }
    tl_backup(0); tl_ok(TL_CANCEL,0,0,0);
    EXPECT(tl.pins==1 && tl_changes==30 && tl.starts==1 && !tl.stops &&
           tl_midi_start==2 && tl_midi_stop==1,"unexpected reconnect, handoff or transport event");
    tl_close();
}

/* A disconnect after the bar, during local activation, cannot discard
 * the approved project or allow a new session to take the store early. */
static void sc_live_race(void)
{
    tl_open();
    tl_stage(0,3);
    tl_early_bar(); tap(B_SAVE);
    for (unsigned i=0; i<1000 && live.phase==LIVE_ARMED; i++) wait_ms(1);
    TL_REQUIRE(live.phase==LIVE_WRITING && tl_changes==1, "missed commit window");
    tl.linked=0; tl.epoch++; wait_ms(1200);
    TL_REQUIRE(!live.pin && !live_store_active() && Q.playing && Q.bpm==tl_tempi[3],
               "disconnect undid a confirmed project or left stale ownership");
    tl_connect();
    tl_backup(3);
    /* Dense fills 13 sectors. The previous project still occupies at
     * least one sector of the other bank. An erase must wait for STOP. */
    tl_full(3);
    printf("[%8.3f] LIVE disconnect during activation, new PIN, identical backup, full bank refused while playing\n",tw_s());
    tl_midi(); tl_close();
    tap(B_GLO); wait_ms(300);
    tl_stopped_swap(3,0);
    tap(B_GLO);
    EXPECT(Q.playing, "panel PLAY ignored after stopped activation");
    printf("[%8.3f] LIVE stopped swap, backup and panel restart verified\n",tw_s());
}

static void sc_live_clock(void)
{
    tl_open();
    uint32_t pulses=MK.pulses;
    tl_swap(0,1);
    TL_REQUIRE(tl_next_clock && MC.sync==MIDI_SYNC_EXT && MK.have && MK.pulses>pulses,
               "clock reset during transition");
    EXPECT((MK.done*16u)%TL_BAR == Q.pos%TL_BAR, "external clock phase not recovered");
    tl_backup(1);
    tl_ok(TL_CANCEL,0,0,0);
    printf("[%8.3f] LIVE external USB clock: %u pulses, %.2f BPM, source phase=%llu project phase=%llu Q16 ticks\n",
           tw_s(),tl_in,Q.bpm,(unsigned long long)(MK.done*16u%TL_BAR),(unsigned long long)(Q.pos%TL_BAR));
    midi_send(0xfc,0,0); wait_ms(100);
    TL_REQUIRE(!Q.playing && !live_store_active(), "external STOP ignored");
    tl_midi(); tl_close();
}

static void sc_live_guard(void)
{
    tl_open();
    /* Exercise an idle client past the old idle limit without a new PIN. */
    for (int i=0;i<6;i++) {
        wait_ms(9000);
        TL_REQUIRE(tl_ping()==LIVE_READY && tl.pins==1 && tl.starts==1,
                   "heartbeat did not preserve the authenticated session");
    }
    tap(B_HOME);
    float level=S.trk[trk].level.tgt;
    press(B_GLO); turn(ENC_KNOB1,3); release(B_GLO);
    TL_REQUIRE(S.trk[trk].level.tgt != level, "mix edit missing");
    tl_menu();
    int err=tl_rpc(TL_INFO,0,0);
    TL_REQUIRE(err==LK_DIRTY && saved_crc==tl_crcs[0] && !live_store_active(),
               "local edit at risk: INFO returned %d", err);
    tap(B_EDIT);
    EXPECT(!live_radio_up() && !live_on && tl.stops==1 && Q.playing, "EDIT did not leave the radio cleanly");
    printf("[%8.3f] LIVE kept PIN for idle client, refused overwrite of unsaved mix, returned to music\n",tw_s());
    tl_midi(); tl_close();
}
