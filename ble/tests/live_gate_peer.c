/* SPDX-License-Identifier: GPL-3.0-only
 * BT Gate host test. Use the real mailbox, dispatcher, trainer and NOR store.
 * Stand-ins are the radio, the panel, the clock and the flash chip. No device,
 * real pairing code or user project is required. */
#include <assert.h>
#include "../live_radio.h"
#include "../live_train.h"
#include "../live_transfer.h"
#include "../mailbox.h"
#include "../../app/live_store.h"
#define main pc_store_main
#include "../../tests/store_test.c"
#undef main

#if !S3_RF_GATE || !S3_TRAIN || !S3_LIVE || !S3_SET || defined(S3_CAPTURE)
#error "BT Gate Light profile required"
#endif
#if defined(S3_RF_STAGES) && !defined(S3_RF_SOLO)
#error "BT Stages requires BT Solo startup"
#endif
#if defined(S3_RF_BREAK) && !defined(S3_RF_STAGES)
#error "BT Break requires BT Stages startup"
#endif
#if defined(S3_RF_CORE) && !defined(S3_RF_BREAK)
#error "BT Core requires BT Break startup"
#endif

static uint32_t ticks=0xfff00000u;
static unsigned pumps, stops, commands, arm_queries, mix_queries, idle_calls;
static uint8_t serial, body[17];
static uint8_t original[sizeof fl], project[53];
static uint32_t scratch[LIVE_STORE_SCRATCH/4];
static int flash_ops, dirty;

/* The linker routes only the dispatcher's external calls through these. */
void __real_train_stop(void);
void __real_train_pump(uint32_t now,uint32_t rate);
void __wrap_train_stop(void) { stops++; __real_train_stop(); }
void __wrap_train_pump(uint32_t now,uint32_t rate) { pumps++; __real_train_pump(now,rate); }

int live_radio_linked(void) { return linked; }
uint32_t live_radio_epoch(void) { return generation; }
uint32_t live_radio_pin(void) { return 100001u+generation; }
unsigned live_radio_take(uint8_t q[20],uint32_t e) {
    if (!linked || e!=generation) return 0;
    memcpy(q,inbox,pending);
    return pending;
}
void live_radio_reply(const uint8_t r[20],unsigned n,uint32_t e) { publish_reply(r,n,e); }

uint8_t live_set_active;
uint8_t *live_set_data(void) { assert(!"unexpected SET write"); return NULL; }
int live_set_info(uint32_t *n,uint32_t *crc) { (void)n; (void)crc; abort(); }
int live_set_get(uint32_t at,void *dst,uint32_t n) { (void)at; (void)dst; (void)n; abort(); }
int live_can_arm(void) { arm_queries++; return dirty ? LK_DIRTY : LK_OK; }
int live_begin(uint32_t n,uint32_t crc) {
    assert(!live_pair_only && !live.temporary);
    return live_store_begin(scratch,n,crc,0) ? LK_IO : LK_OK;
}
int live_finish(void) { assert(!"unexpected FINISH"); return LK_IO; }
unsigned train_mix(uint8_t *out) {
    ++mix_queries;
    memset(out,0x55,17);
    return 17;
}
int train_context(uint8_t *base,uint8_t *track,uint32_t *held) {
    assert(!live_pair_only);
    *base=53; *track=2; *held=0;
    return 1;
}

static void pump(void) { live_transfer_pump(ticks,60); }
static void seconds(unsigned n) {
    while (n--) { ticks+=60000000u; pump(); }
}
static void quiet(void) {
    /* No connection generation change during this entire idle window. */
    unsigned before=pumps, prior=stops;
    for (int i=0;i<100000;i++) { ticks+=60000u; pump(); ++idle_calls; }
    assert(!linked && !live.pin && !live_pair_ready() && live.phase==LIVE_IDLE);
    assert(pumps==before && stops==prior);
}
static void unchanged(void) {
    assert(!live_store_active() && ops==flash_ops && !memcmp(fl,original,sizeof fl));
#ifdef S3_RF_SOLO
    if (live_pair_only) { assert(!ops); return; } /* No store callbacks installed yet. */
#endif
    assert(load_proj(got,sizeof got)==(int)sizeof project && !memcmp(got,project,sizeof project));
}
static void lights_off(void) {
    uint32_t now,next;
    uint8_t oct;
    train_lights(&now,&next,&oct);
    assert(!train_active() && !now && !next && !oct);
}
static void drop(void) {
    connection(0);
    assert(!live_pair_ready());
    pump();
    assert(!live.pin && live.phase==LIVE_IDLE && !live_quick() && !live_title());
    assert(!live.received && !live.length && !live.count && !live.temporary);
    lights_off();
    unchanged();
    quiet();
}
static void connect_peer(void) {
    connection(1);
    pump();
    assert(!live_pair_ready() && live.phase==LIVE_IDLE && live.pin==live_radio_pin());
}
static void fixture(void) {
    memset(fl,255,sizeof fl); store_init(&F);
    for (unsigned i=0;i<sizeof project;i++) project[i]=(uint8_t)(17*i+7);
    assert(!save_proj(project,sizeof project,crc_of(project,sizeof project),256));
    memcpy(original,fl,sizeof fl);
    flash_ops=ops;
}
static int home(void) {
    if (!live_pair_ready()) return 0;
#ifdef S3_RF_SOLO
    assert(live_pair_only && !ops && !arm_queries && !mix_queries && !pumps);
    fixture();
#endif
    live_pair_only=0;
    return 1;
}
static unsigned send_cmd(uint8_t op,const uint8_t *payload,unsigned n,int expected) {
    const uint8_t *reply;
    uint8_t req[20]={++serial,op};
    assert(n<=18);
    if (n) memcpy(req+2,payload,n);
    assert(slot_write(req,n+2) && !slot_read(&reply));
    pump();
    unsigned len=slot_read(&reply);
    assert(len>=3 && len<=20 && reply[0]==serial && reply[1]==op);
    assert(reply[2]==expected && (!expected || len==3));
    memcpy(body,reply+3,len-3);
    commands++;
    return len-3;
}
#define EMPTY(op,status) send_cmd(op,NULL,0,status)
#define SEND(op,status,...) send_cmd(op,(const uint8_t[]){__VA_ARGS__},sizeof((uint8_t[]){__VA_ARGS__}),status)
static void auth(uint32_t code,int expected) {
    unsigned n=SEND(1,expected,code,code>>8,code>>16,code>>24);
    if (expected==LK_OK) assert(n==1 && body[0]==1 && live_pair_ready());
}
static void heartbeat(void) {
    assert(EMPTY(12,LK_OK)==3 && body[0]==1 && body[1]==LIVE_READY && !body[2]);
}
static void android_login(void) {
    /* LiveService.auth, Protocol.auth/probeExtras/probeSet/probeAudio,
     * savedCode and optional mix. BUSY here is nonfatal to the APK. */
    auth(live.pin,LK_OK);
    heartbeat();
    assert(SEND(14,LK_OK,0)==1 && body[0]==1);
    assert(EMPTY(18,LK_OK)==4 && body[0]==1 &&
           (body[1]+256u*body[2])==LIVE_SET_MAX && !body[3]);
    EMPTY(16,LK_INVALID);
    EMPTY(2,LK_BUSY);
    EMPTY(15,LK_BUSY);
    assert(EMPTY(7,LK_OK)==1 && body[0]==LIVE_READY);
    assert(live_pair_only && live_pair_ready());
}
static void denied_commands(void) {
    /* Every opcode with every possible payload length fits in this loop. */
    uint8_t payload[18]={0};
    for (int op=0;op<256;op++) for (unsigned n=0;n<=18;n++) {
        int permit=(!n && (op==7 || op==12 || op==18)) || (op==14 && n==1);
        send_cmd(op,payload,n,permit ? LK_OK : op==16 && !n ? LK_INVALID : LK_BUSY);
    }
    SEND(14,LK_BUSY,1);
    SEND(14,LK_BUSY,2);
    SEND(13,LK_BUSY,1);
    SEND(13,LK_BUSY,2,0,0,1,0,0,1,0,0,0,2,0,0,0,1);
    SEND(16,LK_BUSY,1);
    SEND(9,LK_BUSY,1,0);
    SEND(4,LK_BUSY,53,0,0,0,0,0,1);
    live_input(1,1,0,1);
    assert(live_pair_only && live_pair_ready() && !live_quick() && !live_title());
    assert(!live_committing() && !arm_queries && !mix_queries && !pumps);
    lights_off();
    unchanged();
}
static void after_home(void) {
    uint32_t session=live.pin;
    assert(home() && !live_pair_only);
    heartbeat();
    assert(live.pin==session && pumps>0);
    assert(EMPTY(15,LK_OK)==17 && mix_queries==1);
    SEND(9,LK_OK,1,0);
    SEND(10,LK_OK,0,0,'A');
    assert(EMPTY(11,LK_OK)==4 && body[3]==1 && !strcmp(live_title(),"A"));
    EMPTY(8,LK_OK);
    dirty=1;
    EMPTY(2,LK_DIRTY);
    dirty=0;
    SEND(14,LK_OK,1);
    assert(live_quick());
    assert(EMPTY(2,LK_OK)==6 && body[0]==sizeof project && !body[1]);
    uint8_t header[6];
    memcpy(header,body,6);
    send_cmd(4,header,6,LK_STATE); /* no replacement before backup */
    for (unsigned at=0;at<sizeof project;) {
        unsigned n=SEND(3,LK_OK,at,0);
        assert(n && at+n<=sizeof project && !memcmp(body,project+at,n));
        at+=n;
    }
    send_cmd(4,header,6,LK_OK);
    assert(live_store_active());
    SEND(5,LK_OK,0,0,4,5,6);
    assert(live.received==3);
    drop(); /* disconnect before the writer is serviced */
    connect_peer(); auth(live.pin,LK_OK);
    SEND(14,LK_OK,1);
    assert(live_quick());
    drop();
    connect_peer(); auth(live.pin,LK_OK);
    assert(!live_quick() && SEND(13,LK_OK,1)==11);
    SEND(13,LK_OK,2,0,0,1,0,0,1,0,0,0,2,0,0,0,1);
    uint32_t now,next;
    uint8_t oct;
    train_lights(&now,&next,&oct);
    assert(train_active() && now==1 && next==2 && oct==1);
    drop();
}

static void radio_off(void) {
    /* Mirror EDIT in live_controls and reopen before a new phone arrives.
     * A queued command and the one-shot permission must not survive OFF. */
    connect_peer(); auth(live.pin,LK_OK);
    SEND(14,LK_OK,1);
    assert(live_quick() && slot_write((uint8_t[]){0,2},2));
    train_stop();
    live_leave();
    connection(0);
    live=(struct live_session){0};
    assert(!pending && !available && !live_pair_ready() && !live_quick());
    lights_off();
    unchanged();
    pump(); /* retire the prior generation once when advertising resumes */
    quiet();
}

int main(void) {
#ifndef S3_RF_SOLO
    fixture();
#endif
    live_pair_only=1;
    quiet(); /* from reset, before any link */
    assert(!home() && !pumps && !stops);
    connect_peer();
    assert(!home());
    EMPTY(12,LK_DENIED); EMPTY(7,LK_DENIED); EMPTY(18,LK_DENIED);
    SEND(14,LK_DENIED,0); EMPTY(1,LK_DENIED);
    for (int i=0;i<3;i++) auth(0,LK_DENIED);
    auth(live.pin,LK_DENIED);
    assert(live.phase==LIVE_LOCKED && !home() && live_pair_only);
    drop();
    connect_peer(); android_login();
    denied_commands();
    for (int i=0;i<12;i++) { seconds(20); heartbeat(); }
    seconds(45);
    assert(live.phase==LIVE_LOCKED && !home());
    EMPTY(12,LK_DENIED);
    drop();
    connect_peer(); android_login();
    uint32_t old=live.pin;
    assert(slot_write((uint8_t[]){0,14,1},3));
    connection(0); connection(1); /* race before next pump and HOME */
    assert(!pending && !available && !home() && live_pair_only);
    pump();
    assert(live.pin!=old && !home());
    auth(old,LK_DENIED);
    android_login();
    assert(!pumps && !live_quick());
    after_home();
    radio_off();
    assert(!fails);
#ifdef S3_RF_SOLO
#ifdef S3_RF_CORE
    const char *profile="BT Core";
#elif defined(S3_RF_BREAK)
    const char *profile="BT Break";
#elif defined(S3_RF_STAGES)
    const char *profile="BT Stages";
#else
    const char *profile="BT Solo";
#endif
    printf("PASS %s: no project or store initialized before authorized HOME, no DSP or USB linked.\n",profile);
#else
    const char *profile="BT Gate";
#endif
    printf("PASS %s: %u mailbox commands, Android login order, lockout, "
           "lease, stale epoch, HOME, project guard, trainer, disconnect.\n",profile,commands);
    printf("PASS: %u idle polls without train_stop/train_pump, "
           "1 MiB simulated flash unchanged. PC only.\n",idle_calls);
    return 0;
}
