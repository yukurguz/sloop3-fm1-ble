/* SPDX-License-Identifier: GPL-3.0-only
 * LIVE command 13. Capture physical edges before the editor merges keys.
 * The hint output is a pair of light masks only. No synthetic notes.
 */
#include "live_train.h"
#include "live_transfer.h"

enum { KEYS=27, MASK=(1u<<KEYS)-1, FIFO=64, BATCH=4, TTL=1500 };
struct hint { uint32_t now,next; uint8_t oct; };
static struct {
    struct hint shown, pending;
    uint32_t anchor, held;
    uint16_t ms, remaining, due, seq;
    /* Structure of arrays: three bytes per edge without unaligned loads. */
    uint16_t when[FIFO];
    uint8_t event[FIFO];
    uint8_t count, offered, overflow, base, track, cue, seen, scheduled, rate;
} t;

static uint16_t rd16(const uint8_t *p) { return p[0] | (uint16_t)p[1]<<8; }
static uint32_t rd32(const uint8_t *p) { return rd16(p) | (uint32_t)rd16(p+2)<<16; }
static void wr16(uint8_t *p,uint32_t v) { p[0]=v; p[1]=v>>8; }
uint16_t train_clock(void) { return t.ms; }
int train_active(void) { return t.remaining!=0; }

static void clear_hints(void) {
    t.seen=t.scheduled=0;
    t.shown=(struct hint){0};
}
void train_stop(void) {
    t.remaining=t.count=t.offered=t.overflow=0;
    clear_hints();
}
void train_lights(uint32_t *now,uint32_t *next,uint8_t *oct) {
    *now=t.shown.now; *next=t.shown.next; *oct=t.shown.oct;
}

void train_pump(uint32_t ticks,uint32_t rate) {
    /* Advance only by whole milliseconds, retaining sub-ms ticks across
     * calls and the hardware counter's unsigned wrap. The system clock
     * rate is fixed at boot. No wall-clock or BLE delivery time is used. */
    if (t.rate!=rate) { t.rate=rate; t.anchor=ticks; }
    uint32_t dt=ticks-t.anchor, unit=rate*1000u;
    unsigned elapsed=0;
    if (dt>=unit && unit) {
        elapsed=dt/unit;
        t.anchor+=elapsed*unit;
        t.ms+=elapsed;
    }
    if (!train_active()) return;
    uint8_t base,track;
    uint32_t held;
    if (elapsed>=t.remaining || !train_context(&base,&track,&held) ||
        base!=t.base || track!=t.track) {
        train_stop();
        return;
    }
    t.remaining-=elapsed;
    if (t.scheduled && (int16_t)(t.ms-t.due)>=0) {
        t.shown=t.pending;
        t.scheduled=0;
    }
}

void train_edges(uint32_t down,uint32_t up) {
    if (!train_active()) return;
    uint32_t bits=(down|up)&MASK;
    while (bits) {
        unsigned k=__builtin_ctz(bits);
        uint32_t bit=1u<<k;
        int pressed=(down&bit)!=0;
        /* If the scanner latched a quick tap (or release and retrigger)
         * in one pass, reconstruct its order from the previous key state. */
        if (down&up&bit) pressed=!(t.held&bit);
        if (pressed) { t.held|=bit; down&=~bit; }
        else { t.held&=~bit; up&=~bit; }
        bits=(down|up)&MASK;
        unsigned i=t.seq++%FIFO;
        if (t.count==FIFO) {
            t.overflow=1; clear_hints();
        } else {
            t.event[i]=(uint8_t)(k|(pressed?128u:0u));
            t.when[i]=t.ms;
            t.count++;
        }
    }
}

static int snapshot(uint8_t *r,unsigned *len) {
    train_stop();
    if ((live.phase!=LIVE_READY && live.phase!=LIVE_DONE && live.phase!=LIVE_FAILED) ||
        !train_context(&t.base,&t.track,&t.held)) return LK_BUSY;
    t.remaining=TTL;
    t.held&=MASK;
    r[0]=128; wr16(r+1,t.seq); wr16(r+3,t.ms);
    wr16(r+5,t.held); wr16(r+7,t.held>>16);
    r[9]=t.base; r[10]=t.track; *len=11;
    return LK_OK;
}

int train_command(const uint8_t *q,unsigned n,uint8_t *r,unsigned *len) {
    if (n==1) {
        if (q[0]==0) { r[0]=1; r[1]=KEYS; r[2]=BATCH; *len=3; return LK_OK; }
        if (q[0]==1) return snapshot(r,len);
        if (q[0]==3) { train_stop(); return LK_OK; }
    }
    if (n!=15 || q[0]!=2) return LK_INVALID;
    if (!train_active()) return LK_STATE;
    uint32_t now=rd32(q+6),next=rd32(q+10);
    uint16_t at=rd16(q+4);
    int delay=at ? (int16_t)(at-t.ms) : 0;
    int fresh=!t.seen || t.cue!=q[3];
    if (((now|next)&~MASK) || q[14]>2 || (fresh && delay>1000)) return LK_RANGE;
    /* Acknowledge only a contiguous prefix actually returned to the peer.
     * A repeated ACK replays all outstanding edges, including after wrap. */
    uint16_t ack=rd16(q+1);
    uint16_t used=(uint16_t)(ack-(t.seq-t.count));
    if (t.overflow || used>t.offered) return snapshot(r,len);
    t.count-=used;
    t.remaining=TTL;
    if (fresh) {
        t.seen=1; t.cue=q[3];
        t.pending=(struct hint){now,next&~now,q[14]};
        t.due=at;
        t.scheduled=delay>0;
        if (!t.scheduled) t.shown=t.pending;
    }
    t.offered=t.count>BATCH ? BATCH : t.count;
    r[0]=t.offered; wr16(r+1,ack); wr16(r+3,t.ms);
    for (unsigned j=0;j<t.offered;j++) {
        unsigned i=(ack+j)%FIFO;
        r[5+3*j]=t.event[i];
        wr16(r+6+3*j,t.when[i]);
    }
    *len=5+3*t.offered;
    return LK_OK;
}
