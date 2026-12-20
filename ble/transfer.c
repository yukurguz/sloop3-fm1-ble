/* SPDX-License-Identifier: GPL-3.0-only
 * One connection. Commands never carry addresses. The complete file stays
 * in RAM until its checksum, structure and physical approval all pass. */
#include "transfer.h"
#include "../app/project.h"
#include "../hal/fm1/flash.h"
#include <string.h>

/* The normal scanner tolerates incomplete copies. In transfer mode fail
 * closed on I/O errors, even if the scanner also finds an older copy. */
static unsigned io_fault;
static int allowed(uint32_t a,uint32_t n) {
    return a>=STORE_BASE && a<STORE_SOUNDS_AT && n && n<=STORE_SOUNDS_AT-a;
}
static int guarded_read(uint32_t a,void *dst,uint32_t n) {
    if (!allowed(a,n) || flash_read(a,dst,n)) { io_fault=1; return -1; }
    return 0;
}
static int guarded_erase(uint32_t a) {
    if (io_fault || (a&4095) || !allowed(a,4096)) return -1;
    return flash_erase_start(a);
}
static int guarded_program(uint32_t a,const void *src,uint32_t n) {
    if (io_fault || !allowed(a,n) || (a&255u)+n>256u) return -1;
    return flash_program_start(a,src,n);
}
void project_storage(void) {
    static const store_flash ops={guarded_read,guarded_erase,guarded_program,flash_busy};
    store_init(&ops);
}
static uint8_t file[STORE_PMAX] __attribute__((aligned(4)));
static uint32_t rd16(const uint8_t *p) { return p[0] | (uint32_t)p[1]<<8; }
static uint32_t rd32(const uint8_t *p) { return rd16(p) | rd16(p+2)<<16; }
static void wr16(uint8_t *p,uint32_t v) { p[0]=v; p[1]=v>>8; }
static void wr32(uint8_t *p,uint32_t v) { wr16(p,v); wr16(p+2,v>>16); }
static int fetch(uint32_t at, void *dst, uint32_t n) {
    if (at>sizeof file || n>sizeof file-at) return -1;
    memcpy(dst,file+at,n);
    return 0;
}

void reset_session(struct session *s, uint32_t pin) {
    *s=(struct session){.pin=pin};
}
static int stage(struct session *s) {
    uint32_t at;
    s->phase=READY;
    io_fault=0;
    int found=store_proj_find(&at,&s->length,&s->crc);
    if (io_fault) return IO_ERROR;
    if (found) return EMPTY;
    if (s->length<16 || s->length>sizeof file ||
        guarded_read(at,file,(s->length+3u)&~3u)) return IO_ERROR;
    if (crc32_ieee(0,file,s->length)!=s->crc) return BAD_CRC;
    s->phase=READING;
    return OK;
}

const char *list_title(const struct session *s) {
    const struct catalog *c=&s->list;
    unsigned i=c->index%5;
    return c->names[i].index==c->index && c->names[i].text[0] ? c->names[i].text : 0;
}
void list_input(struct session *s,int delta,int play,int close) {
    struct catalog *c=&s->list;
    if (s->phase!=BROWSING || c->action || !c->count) return;
    if (close) c->action=LIST_CLOSE;
    else if (delta) {
        int next=((int)c->index+delta)%(int)c->count;
        c->index=next<0 ? next+c->count : next;
    } else if (play && list_title(s)) c->action=LIST_LOAD;
    else return;
    c->dirty=1;
}
static unsigned catalog_request(struct session *s,const uint8_t *q,unsigned n,uint8_t *r,unsigned *len) {
    struct catalog *c=&s->list;
    if (q[0]==LIST_POLL && n==1) {
        wr16(r,c->index); r[2]=c->action; r[3]=list_title(s)!=0; *len=4;
        return OK;
    }
    if (q[0]!=LIST_TITLE) return WRONG_STATE;
    if (n<4 || n>19 || rd16(q+1)>=c->count) return RANGE;
    for (unsigned k=3;k<n;k++) if (q[k]<32 || q[k]>126) return INVALID;
    unsigned idx=rd16(q+1), i=idx%5;
    if (c->action) return OK; /* A prefetch can cross the physical PLAY event. */
    if (idx==c->index || c->names[i].index==c->index) c->dirty=1;
    c->names[i].index=idx;
    memcpy(c->names[i].text,q+3,n-3);
    c->names[i].text[n-3]=0;
    return OK;
}
static unsigned request(struct session *s,const uint8_t *q,unsigned n,uint8_t *r,unsigned *len) {
    uint32_t off,amount;
    if (s->phase==LOCKED || !s->pin) return DENIED;
    if (q[0]==AUTH && n==5 && s->phase==IDLE) {
        if (rd32(q+1)!=s->pin) {
            if (++s->tries>=3) s->phase=LOCKED;
            return DENIED;
        }
        s->phase=READY; r[0]=1; *len=1;
        return OK;
    }
    if (s->phase==IDLE) return DENIED;
    if (q[0]==STATUS && n==1) { r[0]=s->phase; *len=1; return OK; }
    if (s->phase==WRITING) return WRONG_STATE;
    if (q[0]==CANCEL && n==1) { s->phase=READY; return OK; }
    if (s->phase==CONFIRM) return WRONG_STATE;
    if (s->phase==BROWSING) return catalog_request(s,q,n,r,len);
    switch (q[0]) {
    case LIST_OPEN:
        if (n!=3 || !rd16(q+1)) return RANGE;
        if (s->phase!=READY && s->phase!=READING && s->phase!=DONE) return WRONG_STATE;
        memset(&s->list,0,sizeof s->list);
        s->list.count=rd16(q+1);
        s->phase=BROWSING;
        return OK;
    case INFO: {
        if (n!=1) return INVALID;
        unsigned rc=stage(s);
        if (rc) return rc;
        wr16(r,s->length); wr32(r+2,s->crc); *len=6;
        return OK;
    }
    case GET:
        if (n!=3 || s->phase!=READING) return WRONG_STATE;
        off=rd16(q+1);
        if (off>=s->length) return RANGE;
        *len=s->length-off<17 ? s->length-off : 17;
        memcpy(r,file+off,*len); return OK;
    case BEGIN:
        if (n!=7 || rd16(q+1)<16 || rd16(q+1)>sizeof file) return RANGE;
        s->length=rd16(q+1); s->crc=rd32(q+3); s->received=0;
        s->phase=RECEIVING; return OK;
    case PUT:
        if (n<4 || s->phase!=RECEIVING) return WRONG_STATE;
        off=rd16(q+1); amount=n-3;
        if (off!=s->received || amount>s->length-off) return RANGE;
        memcpy(file+off,q+3,amount); s->received+=amount;
        wr16(r,s->received); *len=2; return OK;
    case FINISH:
        if (n!=1 || s->phase!=RECEIVING || s->received!=s->length) return WRONG_STATE;
        s->phase=READY;
        if (crc32_ieee(0,file,s->length)!=s->crc) return BAD_CRC;
        if (project_load_from(0,0,0,fetch,s->length,1)) return BAD_FILE;
        s->phase=CONFIRM; return OK;
    default: return INVALID;
    }
}

unsigned command(struct session *s,const uint8_t *q,unsigned n,uint8_t r[20]) {
    if (n<2 || n>20) return 0;
    /* wire = sequence, opcode, payload. Reply adds status before the payload. */
    unsigned len=0;
    r[0]=q[0]; r[1]=q[1];
    r[2]=request(s,q+1,n-1,r+3,&len);
    return 3+len;
}

void approve(struct session *s) {
    if (s->phase!=CONFIRM) return;
    io_fault=0;
    if (store_proj_begin(s->length,s->crc,1) || io_fault) {
        store_proj_abort(); s->phase=FAILED; return;
    }
    store_proj_give(file,s->length);
    s->phase=WRITING;
}
void write_step(struct session *s) {
    if (s->phase!=WRITING) return;
    int rc=store_step();  /* the only call permitted while XIP is unavailable */
    if (rc==1) return;
    flash_wait_idle();
    if (rc!=2) store_proj_abort();
    s->phase=rc==2 ? DONE : FAILED;
}
