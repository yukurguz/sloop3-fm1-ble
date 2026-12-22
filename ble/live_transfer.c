/* SPDX-License-Identifier: GPL-3.0-only
 * LIVE, CPU0/XIP only. One authenticated session per radio generation.
 * No project bytes are retained here. GET reads the saved bank, PUT hands
 * a copy to live_store. Arming requires local SAVE unless quick mode
 * was explicitly selected for this one fully backed-up transaction.
 * The main loop owns the storage lock from INFO through activation.
 */
#include "live_transfer.h"
#include "live_radio.h"
#ifdef S3_TRAIN
#include "live_train.h"
#endif
#include "../app/live_store.h"
#include <string.h>

enum { AUTH=1, INFO, GET, BEGIN, PUT, FINISH, STATUS, CANCEL,
       LIST_OPEN, LIST_TITLE, LIST_POLL, HEARTBEAT };

struct live_session live;
static uint32_t epoch, tick;
static uint8_t idle, limit, tries;
#ifdef S3_TRAIN
static uint8_t quick;
int live_quick(void) { return quick!=0; }
static int can_select(void) {
    return live.phase==LIVE_READY || live.phase==LIVE_DONE || live.phase==LIVE_FAILED;
}
#endif
/* Match the Android prefetch window. A cache hit requires the exact index,
 * not just its slot. A new catalog invalidates even matching indices. */
enum { SLOTS=5, MAX_TITLE=16 };
static struct { uint16_t index; char text[MAX_TITLE+1]; } names[SLOTS];

static unsigned rd16(const uint8_t *p) { return p[0] | (unsigned)p[1]<<8; }
static uint32_t rd32(const uint8_t *p) { return rd16(p) | (uint32_t)rd16(p+2)<<16; }
static void wr16(uint8_t *p,uint32_t v) { p[0]=v; p[1]=v>>8; }
static int connected(void) {
    return live_radio_linked() && epoch==live_radio_epoch();
}
#ifdef S3_RF_GATE
uint8_t live_pair_only;
int live_pair_ready(void) {
    return live.pin && live.phase==LIVE_READY && connected();
}
#endif
static void phase(int p) {
    live.phase=p; live.dirty=1; live.error=0;
#ifdef S3_TRAIN
    if (can_select() || p==LIVE_LOCKED || p==LIVE_BROWSING) quick=0;
#endif
    limit=p==LIVE_CONFIRM ? 30 : p==LIVE_ARMED ? 60 : 0;
}
static int staged(void) {
    return live.phase==LIVE_RECEIVING || live.phase==LIVE_CONFIRM || live.phase==LIVE_ARMED;
}
static void cancel(void) {
    if (staged()) live_store_abort();
    phase(LIVE_READY);
}
void live_complete(int error) {
    if (error && staged()) live_store_abort();
    phase(error ? LIVE_FAILED : LIVE_DONE);
    live.error=error;
}
static int check_arm(void) {
    int e=live_can_arm();
    /* Re-check the epoch after the caller has checked for local edits. */
    if (!connected()) cancel();
    else if (e) live_complete(e);
    else return 1;
    return 0;
}
int live_committing(void) {
    if (live.phase!=LIVE_ARMED || !check_arm()) return 0;
    /* Irreversible local hand-off. Do not let a disconnect reassign the
     * store or deliver an old completion to a newly authenticated phone. */
    phase(LIVE_WRITING);
    return 1;
}
const char *live_title(void) {
    unsigned i=live.index%SLOTS;
    return live.phase==LIVE_BROWSING && names[i].index==live.index && names[i].text[0] ? names[i].text : 0;
}
void live_leave(void) {
#ifdef S3_TRAIN
    if (can_select()) quick=0;
#endif
    if (live.phase==LIVE_BROWSING) {
        live.action=LIVE_CLOSE;
        live.dirty=1;
    } else if (live.phase==LIVE_READING || staged()) cancel();
}
void live_input(int delta,int play,int close,int save) {
    if (close) { live_leave(); return; }
    if (live.phase==LIVE_CONFIRM && save && check_arm()) { phase(LIVE_ARMED); return; }
    if (live.phase!=LIVE_BROWSING || live.action) return;
    if (delta) {
        int at=live.index+delta%(int)live.count;
        if (at<0) at+=live.count;
        if (at>=live.count) at-=live.count;
        live.index=at;
    } else if (play && live_title()) live.action=LIVE_LOAD;
    else return;
    live.dirty=1;
}

static int request(const uint8_t *q,unsigned n,uint8_t *r,unsigned *len) {
    unsigned op=*q++,p=live.phase;
    --n;
    if (p==LIVE_LOCKED || !live.pin) return LK_DENIED;
    if (p==LIVE_IDLE) {
        if (op!=AUTH || n!=4) return LK_DENIED;
        if (rd32(q)!=live.pin) {
            if (++tries>=3) phase(LIVE_LOCKED);
            return LK_DENIED;
        }
        phase(LIVE_READY);
        r[0]=1; *len=1;
        return LK_OK;
    }
    /* OP12: version, phase, error. Classic PHONE answers INVALID.
     * STATUS keeps its single byte. Neither operation extends the physical
     * confirmation or clock deadline. */
    if (op==HEARTBEAT && !n) {
        r[0]=1; r[1]=p; r[2]=live.error; *len=3;
        return LK_OK;
    }
    if (op==STATUS && !n) { r[0]=p; *len=1; return LK_OK; }
#ifdef S3_RF_GATE
    if (live_pair_only) {
        /* The Android login also probes savedCode (INFO) and the meters.
         * BUSY leaves the link up without opening a storage transaction. */
        if (op==16 && !n) return LK_INVALID;
        if (!(op==14 && n==1 && !q[0]) && !(op==18 && !n)) return LK_BUSY;
    }
#endif
#ifdef S3_TRAIN
#ifdef S3_SET
    /* Read-only capability/state probe, safe while TRAIN or CAPTURE owns the buffer. */
    if (op==18 && !n) {
        r[0]=1; wr16(r+1,LIVE_SET_MAX); r[3]=live_set_active; *len=4;
        return LK_OK;
    }
#endif
    if (op==15) {
        if (n) return LK_INVALID;
        *len=train_mix(r);
        return LK_OK;
    }
#ifdef S3_CAPTURE
    if (op==16 || op==17) {
        if (n && (!can_select() || quick || train_active())) return LK_BUSY;
        return capture_request(op,q,n,r,len);
    }
    if (capture_active() && !((op==13 || op==14) && n==1 && !*q)) return LK_BUSY;
#endif
    if (op==13) {
        if (quick && n==1 && *q==1) return LK_BUSY;
        return train_command(q,n,r,len);
    }
    if (op==14 && n==1 && !*q) { r[0]=1; *len=1; return LK_OK; }
    if (train_active()) return LK_BUSY;
#ifdef S3_SET
    if (op==18) {
        if (n!=2 || p!=LIVE_RECEIVING || !live.temporary || live.received!=live.length)
            return LK_STATE;
        unsigned at=rd16(q);
        if (at!=live.echoed || at>=live.length) return LK_RANGE;
        unsigned m=live.length-at;
        if (m>17) m=17;
        memcpy(r,live_set_data()+at,m);
        live.echoed+=m; *len=m;
        return LK_OK;
    }
#endif
    if (op==14) {
        if (n!=1 || *q>2) return LK_INVALID;
        if (!can_select()) return LK_STATE;
        quick=*q==1 ? 10 : 0;
        return LK_OK;
    }
#endif
    if (p==LIVE_WRITING) return LK_STATE;
    if (op==CANCEL && !n) {
        /* A late cancellation must not claim to have undone a commit. */
        if (p==LIVE_DONE || p==LIVE_FAILED) return LK_STATE;
        cancel(); return LK_OK;
    }
    if (p==LIVE_BROWSING) {
        if (op==LIST_POLL && !n) {
            wr16(r,live.index); r[2]=live.action; r[3]=!!live_title(); *len=4;
            return LK_OK;
        }
        if (op!=LIST_TITLE) return LK_STATE;
        if (n<3 || n>2+MAX_TITLE || rd16(q)>=live.count) return LK_RANGE;
        for (unsigned i=2;i<n;i++) if (q[i]<32 || q[i]>126) return LK_INVALID;
        /* A PLAY or REC edge may have arrived during prefetch. The phone
         * sees the chosen item until it explicitly closes the catalog. */
        if (live.action) return LK_OK;
        unsigned idx=rd16(q), i=idx%SLOTS;
        if (idx==live.index || names[i].index==live.index) live.dirty=1;
        names[i].index=idx;
        memcpy(names[i].text,q+2,n-2); names[i].text[n-2]=0;
        return LK_OK;
    }
    if (p==LIVE_CONFIRM || p==LIVE_ARMED) return LK_STATE;
    if (p==LIVE_RECEIVING) {
        int e;
        if (op==PUT && n>=3) {
            unsigned at=rd16(q);
            if (at!=live.received || at+n-2>live.length) return LK_RANGE;
#ifdef S3_SET
            if (live.temporary) {
                memcpy(live_set_data()+at,q+2,n-2);
                e=0;
            } else
#endif
                e=live_store_write(at,q+2,n-2);
            if (e>0) return LK_BUSY; /* nothing consumed; retry same packet */
            if (!e) {
                live.received+=n-2;
                wr16(r,live.received); *len=2;
                live.dirty=1;
                return LK_OK;
            }
            e=LK_IO;
        } else if (op==FINISH && !n && live.received==live.length) {
#ifdef S3_SET
            if (live.temporary && live.echoed!=live.length) return LK_STATE;
#endif
            e=live_finish();
            if (e==LK_BUSY) return e;
            if (!e) {
                phase(LIVE_CONFIRM);
#ifdef S3_TRAIN
                if (quick && check_arm()) phase(LIVE_ARMED);
#endif
                return LK_OK;
            }
        } else return LK_STATE;
        live_complete(e); return e;
    }
    switch (op) {
    case FINISH:
    case PUT:
        /* The asynchronous worker may have failed since the last ACK.
         * Distinguish this from panel cancellation while a packet was
         * in flight. Never retry BUSY on a terminal state. */
        return p==LIVE_FAILED && live.error!=LK_BUSY ? live.error : LK_STATE;
    case LIST_TITLE:
    case LIST_POLL:
        return LK_STATE;
    case LIST_OPEN: {
        if (n!=2 && n!=4) return LK_RANGE;
        unsigned index=n==4 ? rd16(q+2) : 0;
        if (index>=rd16(q)) return LK_RANGE;
        live.count=rd16(q); live.index=index;
        memset(names,0,sizeof names); live.action=LIVE_WAIT;
        phase(LIVE_BROWSING);
        return LK_OK;
    }
    case INFO: {
        if (n) return LK_INVALID;
        if (p==LIVE_READING) cancel();    /* no stale snapshot on a failed refresh */
        int e=live_can_arm();
        if (e) return e;
        uint32_t size=0,crc=0;
#ifdef S3_SET
        if (live_set_active) e=live_set_info(&size,&crc);
        else
#endif
            e=live_store_info(&size,&crc);
        if (e<0 || (!e && (size<16 || size>STORE_PMAX))) return LK_IO;
        live.length=e ? 0 : size;
        live.received=0;
        phase(LIVE_READING);
        if (e) return LK_EMPTY;
        wr16(r,size); wr16(r+2,crc); wr16(r+4,crc>>16); *len=6;
        return LK_OK;
    }
    case GET: {
        if (n!=2 || p!=LIVE_READING) return LK_STATE;
        unsigned at=rd16(q);
        if (at>=live.length) return LK_RANGE;
        unsigned m=live.length-at;
        if (m>17) m=17;
        int error;
#ifdef S3_SET
        if (live_set_active) error=live_set_get(at,r,m);
        else
#endif
            error=live_store_get(at,r,m);
        if (error) { live_complete(LK_IO); return LK_IO; }
        if (at==live.received) { live.received+=m; live.dirty=1; }
        *len=m;
        return LK_OK;
    }
    case BEGIN: {
        /* A connection must first obtain all bytes of the current backup
         * (or receive EMPTY). Address, bank and approval are never on wire. */
        if (p!=LIVE_READING || live.received!=live.length) return LK_STATE;
#ifdef S3_SET
        live.temporary=n==7 && q[6]==1;
        live.echoed=0;
        if (live.temporary) {
            if (rd16(q)<16 || rd16(q)>LIVE_SET_MAX) return LK_RANGE;
        } else
#endif
        if (n!=6 || rd16(q)<16 || rd16(q)>STORE_PMAX) return LK_RANGE;
        unsigned size=rd16(q);
        uint32_t crc=rd32(q+2);
        int e=live_begin(size,crc);
        if (e) return e;
        live.crc=crc; live.length=size; live.received=0;
        phase(LIVE_RECEIVING);
        return LK_OK;
    }
    default: return LK_INVALID;
    }
}

void live_transfer_pump(uint32_t now,uint32_t lsb) {
    uint32_t generation=live_radio_epoch();
    int linked=live_radio_linked();
#ifdef S3_RF_GATE
    /* Still advertising, and no outstanding session to tear down. Do not
     * continually dispatch into the training extension on an idle radio. */
    if (!linked && !live.pin && generation==epoch && live.phase==LIVE_IDLE) return;
#endif
#ifdef S3_TRAIN
    if (!linked || generation!=epoch) {
#ifdef S3_CAPTURE
        if (live.pin || generation!=epoch) capture_drop();
#endif
#ifdef S3_RF_GATE
        /* No lesson can be active until the first physical hand-off. */
        if (!live_pair_only) train_stop();
#else
        train_stop();
#endif
        quick=0;
    }
#ifdef S3_RF_GATE
    if (linked && !live_pair_only) train_pump(now,lsb);
#else
    train_pump(now,lsb);
#endif
#endif
    if (generation!=epoch || linked!=!!live.pin) {
        if (live.phase==LIVE_WRITING) return;
        if (staged()) live_store_abort();
        epoch=generation;
        live=(struct live_session){.pin=linked ? live_radio_pin() : 0, .dirty=1};
        tries=limit=idle=0; tick=now;
    }
    if (!linked || live_radio_epoch()!=epoch) return;
    /* Accumulate seconds, not a 45-second tick product. On fast clocks the
     * latter may overflow a word. The pump runs at least once per wrap. */
    uint32_t second=lsb*1000000u;
    while (now-tick>=second) {
        tick+=second;
#ifdef S3_TRAIN
        if (quick && can_select()) --quick;
#endif
        if (limit && !--limit) cancel();
        if (live.phase!=LIVE_WRITING && idle && !--idle) { cancel(); phase(LIVE_LOCKED); }
    }
    uint8_t q[20],r[20];
    unsigned n=live_radio_take(q,epoch);
    if (n<2 || n>20) return;
    unsigned len=0;
    r[0]=q[0]; r[1]=q[1];
    r[2]=request(q+1,n-1,r+3,&len);
#ifdef S3_TRAIN
    /* A refused / empty backup or a failed BEGIN never rolls the option
     * forward to a later upload. Only a stalled PUT or FINISH is retried. */
    if (r[2] && !(r[2]==LK_BUSY && (q[1]==PUT || q[1]==FINISH)) &&
        live.phase!=LIVE_WRITING && live.phase!=LIVE_ARMED) quick=0;
#endif
    if (r[2]!=LK_DENIED) idle=45;
    live_radio_reply(r,len+3,epoch);
}
