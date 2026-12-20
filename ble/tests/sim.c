/* SPDX-License-Identifier: GPL-3.0-only
 * Line-based host bridge. Use the real ATT server, file protocol, SLOOP
 * serializer and dual-bank store. Only the physical link, screen and NOR are fake. */
#include <assert.h>
#include <stdlib.h>
#include "../mailbox.h"
#include "../transfer.h"
#define main original_store_tests
#include "../../tests/store_test.c"
#undef main
#define FELUCCA_BLE_STUB 1
#define BLE_API static
#define BLE_DIAG 0
#define BLE_CENTRAL 0
#include "ble_stack.c"
BLE_API void ble_app_state(void) { connection(ble_connected()); }
BLE_API void ble_app_midi_in(uint32_t p,uint16_t t,uint16_t l) {}
BLE_API int ble_app_midi_peek(uint32_t *p,uint32_t *t) { return 0; }
BLE_API void ble_app_midi_pop(void) {}
static int fail_read;
int flash_read(uint32_t a,void *d,uint32_t n) {
    assert(a>=STORE_BASE && a+n<=STORE_SOUNDS_AT);
    if (fail_read) { fail_read=0; return -1; }
    return f_read(a,d,n);
}
void flash_wait_idle(void) { while (f_busy()) {} }
int flash_erase_start(uint32_t a) {
    assert(a>=STORE_BASE && !(a&4095) && a+4096<=STORE_SOUNDS_AT);
    return f_erase(a);
}
int flash_program_start(uint32_t a,const void *d,uint32_t n) {
    assert(a>=STORE_BASE && (a&255)+n<=256 && a+n<=STORE_SOUNDS_AT);
    return f_prog(a,d,n);
}
int flash_busy(void) { return f_busy(); }

static void att(uint8_t *p,int n) {
    bll.wr=bll.rd=0;
    ble_att_rx(p,n);
    assert(bll.wr>=5 && bll.wr<=27 && ble_rd16(bll.ring+2)==4);
    assert(bll.wr==4+ble_rd16(bll.ring));
}
static void open_link(struct session *s) {
    uint8_t addr[6]={1,2,3,4,5,0xc0};
    ble_init(addr,1); bll.state=LL_CONN;
    ble_host_connected();
    assert(linked && !pending && !available);
    reset_session(s,123456);
}
int main(void) {
    memset(fl,255,sizeof fl);
    project_storage();
    struct session s;
    open_link(&s);
    setbuf(stdout,NULL);
    char line[96];
    while (fgets(line,sizeof line,stdin)) {
        uint8_t p[23]={0x12,H_MIDI_IO,0},r[20];
        if(line[0]=='!') {
            if(line[1]=='e') fail_read=1;
            else if(line[1]=='m') list_input(&s,atoi(line+2),0,0);
            else if(line[1]=='l') list_input(&s,0,1,0);
            else if(line[1]=='c') list_input(&s,0,0,1);
            else if(line[1]=='t') { puts(list_title(&s) ? list_title(&s) : "-"); continue; }
            else if(line[1]=='d') {
                bll.state=0; ble_host_disconnected(0);
                assert(!linked && !available && !pending);
                open_link(&s);
            } else if(line[1]=='s' || line[1]=='f') {
                if(line[1]=='f') cut_at=ops+2;
                approve(&s);
                int limit=20000;
                while(s.phase==WRITING && limit-- > 0) write_step(&s);
                assert(limit>0); cut_at=-1;
            } else if(line[1]=='r') {
                /* Read the latest NOR copy through the normal project loader,
                 * with a fresh musical state rather than the check-only parser. */
                static seq_hist restored_history;
                static seq_pat restored_keep[SEQ_NTRK];
                project_storage();
                int n=load_proj(buf,sizeof buf);
                assert(n>0);
                seq_init(&Q2,44100,90,&restored_history);
                snd_init(&S2,fx2,0);
                memset(&X2,0,sizeof X2);
                X2.ps=&PS2; X2.keep=restored_keep;
                assert(!project_load(&Q2,&S2,&X2,buf,(uint32_t)n));
                printf("%d\n",n); continue;
            } else if(line[1]=='p') {
                static seq_hist hist;
                seq_init(&Q1,44100,115,&hist); snd_init(&S1,fx1,0);
                seq_step_toggle(&Q1,0,1,45,88);
                int n=project_save(&Q1,&S1,0,buf,sizeof buf);
                assert(n>0 && save_proj(buf,n,crc_of(buf,n),1024)==0);
            } else if(line[1]=='u') {
                for(int i=0;i<16;i++) printf("%02x",BLE_UUID_MIDI_SVC[i]);
                for(int i=0;i<16;i++) printf("%02x",ATT_UUID_MIDI_IO[i]);
                assert(V_MIDI_D[0]==0x0a && !memcmp(V_MIDI_D+3,ATT_UUID_MIDI_IO,16));
                puts(""); continue;
            }
            printf("%d\n",ops); continue;
        }
        size_t n=strcspn(line,"\r\n")/2;
        assert(n<=20 && n>=2);
        for(unsigned i=0;i<n;i++) assert(sscanf(line+2*i,"%2hhx",&p[i+3])==1);
        att(p,n+3); assert(bll.ring[4]==0x13 && pending==n);
        p[0]=0x0a; att(p,3); assert(bll.ring[4]==0x0b && bll.wr==5);
        unsigned size=command(&s,inbox,pending,r);
        publish_reply(r,size,generation);
        att(p,3); assert(bll.ring[4]==0x0b && bll.wr==5+size);
        for(unsigned i=5;i<bll.wr;i++) printf("%02x",bll.ring[i]);
        puts("");
    }
    return 0;
}
