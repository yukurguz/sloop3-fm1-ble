/* SPDX-License-Identifier: GPL-3.0-only
 * Dedicated transfer boot. Interrupts service the radio, never the project store. */
#include "mailbox.h"
#include "transfer.h"
#include "../hal/fm1/flash.h"
#include "../hal/fm1/panel.h"
#include "../hal/fm1/irq.h"
#include "../hal/fm1/board.h"
#include "../app/gfx.h"

#define BLE_API static
#include "ble_stack.c"
#include "ble_vm.c"
#include "../hal/fm1/fm1.h"

static void screen(const char *title,const char *number,const char *action);
static void progress(const char *step) { screen("STARTING",step,"PLEASE WAIT"); }

BLE_API void ble_app_state(void) { connection(ble_connected()); }
BLE_API void ble_app_midi_in(uint32_t p,uint16_t t,uint16_t l) { (void)p;(void)t;(void)l; }
BLE_API int ble_app_midi_peek(uint32_t *p,uint32_t *t) { (void)p;(void)t;return 0; }
BLE_API void ble_app_midi_pop(void) {}

void fble2_irq_attach(uint32_t n,void (*handler)(void),uint32_t priority) {
    volatile uint32_t *vec=(volatile uint32_t *)0x01c7fe00;
    unsigned shift=(n&7)*4;
    vec[n]=(uint32_t)(uintptr_t)handler;
    FM1_ICFG(n)=(FM1_ICFG(n)&~(15u<<shift)) | ((priority*2u+1u)<<shift);
}
static int trim_read(void *ctx,uint32_t a,uint8_t *out,uint32_t n) {
    (void)ctx;
    uint32_t scratch[32];
    if (n>sizeof scratch || flash_read(a,scratch,n)) return -1;
    memcpy(out,scratch,n);
    return 0;
}
static void radio_start(void) {
    progress("TRIMS");
    struct ble_vm_info info;
    struct ble_rf_trims trims={0};
    if (!ble_vm_scan(trim_read,0,&info,&trims,0,0)) {
        /* Live calibration, as in fble2. No writes to the factory VM. */
        static const struct ble_rf_trims board={{11,11},{1,7,4,7,11,1,7},{0},{0}};
        trims=board;
        fm1_rf_cal_on=1;
    } else fm1_rf_cal_on=0;
    progress("ADDRESS");
    uint8_t addr[6];
    ble_hw_rand(addr,6);
    addr[5]|=0xc0;
    progress("VECTORS");
    /* Enable only the two BLE sources. TIMER5 belongs to the music panel ISR.
     * Here the panel is polled, and the timer is unnecessary. */
    irq_off();
    for (unsigned i=0;i<32;i++) FM1_ICFG(i*8u)=0;
    REG32(0x1eef1a4u)=0xff;
    ble_hw_wl82_attach();
    progress("GATT");
    ble_init(addr,1);
    progress("RADIO");
    ble_hw_wl82_start(&trims);
    progress("ADVERTISE");
    ble_enable(1);
    progress("INTERRUPTS");
    uint32_t cfg=fm1_icfg()|0x100u;
    __asm__ volatile("icfg = %0" :: "r"(cfg) : "memory");
    fm1_ble_irqs_hold(0);
    irq_on();
}

static void frame(const char *title,const char *number,const char *action,int browse) {
    panel_dark();
    /* Dedicated 3840 bytes below the radio ISR stack; DMA owns it until idle. */
    uint16_t *px=(uint16_t *)0x01c78000;
    for (int y=0;y<240;y+=8) {
        while (lcd_tile_busy()) {}
        gfx_target(px,0,y,240,8);
        gfx_fill(0,0,240,240,0x0843);
        gfx_text_c(&font_m,120,22,browse?"PHONE  /  LIBRARY":"SLOOP 3  /  BLE",0x4fbf);
        gfx_text_c(&font_m,120,72,title,0xffff);
        gfx_text_c(&font_m,120,108,number,0xffac);
        gfx_text_c(&font_m,120,158,action,0xffff);
        gfx_text_c(&font_m,120,204,browse?"PLAY LOAD  REC BACK":linked?"DISCONNECT TO EXIT":"HOME TO EXIT",0x9d16);
        gfx_finish(px,240*8);
        lcd_tile_start(0,y,240,8,px);
    }
    while (lcd_tile_busy()) {}
}
static void screen(const char *title,const char *number,const char *action) {
    frame(title,number,action,0);
}
static char *decimal(char *p,unsigned value) {
    unsigned div=10000;
    while (div>1 && div>value) div/=10;
    for (;div;div/=10) *p++='0'+value/div%10;
    return p;
}
static void draw(struct session *s) {
    char number[14]={0};
    if (!linked) { screen("CONNECT PHONE","S3 PROJECTS","WAITING"); return; }
    if (s->phase==IDLE) {
        uint32_t v=s->pin;
        for (int i=5;i>=0;i--) { number[i]='0'+v%10; v/=10; }
        screen("PHONE CODE",number,"ENTER ON PHONE");
    } else if (s->phase==BROWSING) {
        char *p=decimal(number,s->list.index+1);
        *p++=' '; *p++='/'; *p++=' ';
        decimal(p,s->list.count);
        const char *name=list_title(s);
        frame(number,name?name:"...",s->list.action?"PLEASE WAIT":"OCT +/-  SELECT",1);
    } else if (s->phase==CONFIRM) {
        for (int i=0;i<8;i++) number[i]="0123456789ABCDEF"[(s->crc>>(28-4*i))&15];
        screen("REPLACE SONG?",number,"SAVE YES  REC NO");
    } else if (s->phase==WRITING) screen("SAVING","","DO NOT TURN OFF");
    else if (s->phase==DONE) screen("SAVED","","RESTART TO PLAY");
    else if (s->phase==LOCKED) screen("LOCKED","","RECONNECT PHONE");
    else if (s->phase==FAILED) screen("NOT SAVED","","CHECK ON PHONE");
    else screen("PHONE READY",s->phase==READING?"EXPORT":s->phase==RECEIVING?"IMPORT":"","S3P");
}

extern uint8_t __zero_start[], __zero_end[];
__attribute__((section(".radio_entry"),used,noreturn))
void radio_entry(void) {
    /* Normal SLOOP has a 512-byte ISR stack. While audio is off, use a separate
     * 4 KiB scratch stack for the two radio interrupts. Never return to music. */
    __asm__ volatile("cli\n\tssp = %0" :: "r"(0x01c7a000u) : "memory");
    memset(__zero_start,0,(uintptr_t)__zero_end-(uintptr_t)__zero_start);
    progress("STORAGE");
    project_storage();
    radio_start();
    progress("PANEL");
    static struct session s;
    uint32_t seen=~0u,confirm_at=0,activity=0,rel;
    int shown=-1;
    for (;;) {
        panel_step(); time_wait_us(70);
        unsigned buttons=panel_button_edges(&rel);
        int clicks=panel_enc_take(ENC_SELECT);
        if (!linked && (buttons&(1u<<BTN_HOME)) && s.phase!=WRITING) {
            irq_off();
            CSYNC();
            SYS_RESET();
        }
        uint32_t now=time_ticks();
        if (seen!=generation) {
            seen=generation;
            uint32_t v=0;
            ble_hw_rand((uint8_t *)&v,4);
            reset_session(&s,100000+v%900000);
            shown=-1;
            activity=now;
        }
        if (shown!=(int)s.phase || (s.phase==BROWSING && s.list.dirty)) {
            if (s.phase==CONFIRM) confirm_at=now;
            s.list.dirty=0;
            draw(&s); shown=s.phase;
            (void)panel_button_edges(&rel);
            buttons=0; clicks=0;
        }
        if (!linked || generation!=seen) continue;
        if (s.phase==CONFIRM) {
            if (now-confirm_at>1800000000u || (buttons&(1u<<BTN_REC))) s.phase=READY;
            else if (buttons&(1u<<BTN_SAVE)) {
                /* Physical approval is the commit point. Once started the
                 * write finishes locally even if the radio disconnects. */
                if (seen!=generation) continue;
                approve(&s);
                if (s.phase==WRITING) {
                    draw(&s);
                    while (s.phase==WRITING) write_step(&s);
                }
                activity=time_ticks();
                continue;
            }
        } else if (s.phase!=IDLE && s.phase!=LOCKED && now-activity>2700000000u) {
            s.phase=LOCKED;
        } else if (s.phase==BROWSING) {
            int delta=clicks+!!(buttons&(1u<<BTN_OCT_UP))-!!(buttons&(1u<<BTN_OCT_DOWN));
            list_input(&s,delta,buttons&(1u<<BTN_PLAY),buttons&(1u<<BTN_REC));
        }
        if (pending) {
            uint8_t q[20],r[20];
            irq_off();
            unsigned n=pending;
            memcpy(q,inbox,n);
            irq_on();
            if (n && seen==generation) {
                unsigned len=command(&s,q,n,r);
                irq_off(); publish_reply(r,len,seen); irq_on();
                activity=now;
            }
        }
    }
}
