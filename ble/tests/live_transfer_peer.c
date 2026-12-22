/* SPDX-License-Identifier: GPL-3.0-only
 * Stop-and-wait PC peer for LIVE command tests and Android/JVM tests. Only the
 * radio hardware, panel/clock, music state and NOR are simulated here. No USB,
 * Bluetooth, external project files or installation scripts are needed.
 */
#include <assert.h>
#include "../live_transfer.h"
#include "../live_radio.h"
#include "../mailbox.h"
#include "../../app/live_store.h"
#define main pc_store_main
#include "../../tests/store_test.c"
#undef main

int live_radio_linked(void) { return linked; }
uint32_t live_radio_epoch(void) { return generation; }
uint32_t live_radio_pin(void) { return 123456; }
unsigned live_radio_take(uint8_t q[20],uint32_t e) {
    if (e!=generation || !linked) return 0;
    memcpy(q,inbox,pending);
    return pending;
}
void live_radio_reply(const uint8_t r[20],unsigned n,uint32_t e) { publish_reply(r,n,e); }

static uint32_t ticks=0xf0000000u, lsb=60;
static int gate, verified, pause_store;
static uint32_t scratch[LIVE_STORE_SCRATCH/4];
#ifdef S3_SET
#include "live_set_peer.inc"
#endif
int live_can_arm(void) { return gate; }
int live_begin(uint32_t size,uint32_t crc) {
    if (gate) return gate;
#ifdef S3_SET
    if (live.temporary) return size<=LIVE_SET_MAX?LK_OK:LK_RANGE;
#endif
    verified=0;
    int r=live_store_begin(scratch,size,crc,0);
    return r==-3 ? LK_STOP : r ? LK_IO : LK_OK;
}
int live_finish(void) {
#ifdef S3_SET
    if (live.temporary) return set_finish();
#endif
    if (!verified) return LK_BUSY;
    return live_store_check() ? LK_FILE : LK_OK;
}
static void storage(void) {
    if (pause_store || !live_store_active() || (verified && live.phase!=LIVE_WRITING)) return;
    int r, budget=50000;
    do { r=live_store_step(); assert(--budget); } while (r==1);
    assert(!busy_left);
    if (r==4) verified=1;
    else if (r==2) {
#ifdef S3_SET
        live_set_active=0;
#endif
        live_complete(LK_OK);
    }
    else if (r!=3) live_complete(r==-2 ? LK_CRC : LK_IO);
}
static void pump(void) { live_transfer_pump(ticks,lsb); storage(); }
static void seed(int note) {
    static seq_hist hist;
    assert(!live_store_active());
    seq_init(&Q1,44100,115,&hist); snd_init(&S1,fx1,0);
    seq_step_toggle(&Q1,0,1,note ? note : 45,88);
    int n=project_save(&Q1,&S1,0,buf,sizeof buf);
    assert(n>0 && !save_proj(buf,n,crc_of(buf,n),1024));
}
static void commit(void) {
    if (!live_committing()) return;
#ifdef S3_SET
    if (live.temporary) { set_commit(); return; }
#endif
    if (live_store_commit()) live_complete(LK_IO);
}
static int reload(void) {
    int n=load_proj(buf,sizeof buf);
    if (n>0) {
        static seq_hist restored;
        static seq_pat keep[SEQ_NTRK];
        seq_init(&Q2,44100,110,&restored); snd_init(&S2,fx2,0);
        memset(&X2,0,sizeof X2); X2.ps=&PS2; X2.keep=keep;
        assert(!project_load(&Q2,&S2,&X2,buf,(uint32_t)n));
    }
    return n;
}
#ifdef S3_TRAIN
#include "live_train_controls.inc"
#endif
static void control(const char *s) {
#ifdef S3_SET
    if (set_control(s)) return;
#endif
#ifdef S3_TRAIN
    if (lesson_control(s)) return;
#endif
    int val=atoi(s+2);
    switch (s[1]) {
    case 'p': seed(val); break;
    case 'm': live_input(val,0,0,0); break;
    case 'l': live_input(0,1,0,0); break;
    case 's': live_input(0,0,0,1); break;
    case 'c': case 'x': live_input(0,0,1,0); break;
    case 'b': commit(); break;                            /* beat boundary */
    case 'f':                                             /* header write fails */
        live_input(0,0,0,1); cut_at=ops; commit(); break;
    case 'g': gate=val; break;                            /* simulate busy / dirty / stop */
    case 'h': pause_store=val; break;                     /* withhold storage service */
    case 'z': lsb=val; assert(lsb>0 && lsb<200); break;
    case 'a':                                             /* elapsed seconds across clock wraps */
        for (int i=0;i<val;i++) { ticks+=lsb*1000000u; pump(); }
        break;
    case 'd': connection(0); pump(); connection(1); break;
    case 't': puts(live_title() ? live_title() : "-"); return;
    case 'r': printf("%d\n",reload()); return;
    case 'v': printf("%u %u %u %d\n",live.phase,live.error,live.received,live_store_active()); return;
    default: assert(!"unknown control");
    }
    pump(); cut_at=-1;
    printf("%d\n",ops);
}
int main(void) {
    memset(fl,255,sizeof fl); store_init(&F);
    setbuf(stdout,NULL);
    connection(1); pump();
    char line[96];
    while (fgets(line,sizeof line,stdin)) {
        if (line[0]=='!') { control(line); continue; }
        unsigned n=strcspn(line,"\r\n")/2;
        uint8_t q[20]; const uint8_t *r;
        assert(n>=2 && n<=20);
        for (unsigned i=0;i<n;i++) assert(sscanf(line+2*i,"%2hhx",&q[i])==1);
        assert(slot_write(q,n) && !slot_read(&r));
        pump(); n=slot_read(&r);
        assert(n>=3 && n<=20);
        for (unsigned i=0;i<n;i++) printf("%02x",r[i]);
        puts("");
    }
    return 0;
}
