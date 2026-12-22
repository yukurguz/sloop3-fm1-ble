/* SPDX-License-Identifier: GPL-3.0-only
 * Panel controls for the lesson wire tests. These commands live only in
 * the host process, never on the BLE wire. All arguments are decimal. */
#include "../live_train.h"

static uint32_t held_mask;
static uint8_t mix[17];
unsigned train_mix(uint8_t *reply) {
    memcpy(reply,mix,sizeof mix);
    return sizeof mix;
}
static uint8_t enabled=1,base_note=53,track_id;
int train_context(uint8_t *base,uint8_t *track,uint32_t *held) {
    *held=held_mask;
    *base=base_note;
    *track=track_id;
    return enabled;
}

static void keys(unsigned d,unsigned u) {
    held_mask=(held_mask|(d&~u))&~(u&~d);
    train_edges(d,u);
}
static int lesson_control(const char *s) {
    unsigned a,b,c,d;
    if (!strncmp(s,"!mix ",5)) {
        assert(strcspn(s+5,"\r\n")==sizeof mix*2);
        for (unsigned i=0;i<sizeof mix;i++) assert(sscanf(s+5+2*i,"%2hhx",mix+i)==1);
    } else if (!strncmp(s,"!quick",6)) { printf("%d\n",live_quick()); return 1; }
    else if (!strncmp(s,"!ms",3)) { printf("%u\n",train_clock()); return 1; }
    else if (sscanf(s,"!advance %u",&a)==1) {
        while (a>=1000u) { ticks+=lsb*1000000u; pump(); a-=1000u; }
        ticks+=lsb*a*1000u;
    } else if (sscanf(s,"!ticks %u",&a)==1) ticks+=a;
    else if (sscanf(s,"!keys %u %u",&a,&b)==2) keys(a,b);
    else if (!strncmp(s,"!overflow",9)) {
        for (unsigned i=0;i<34;i++) keys(1,1);
    } else if (!strncmp(s,"!lights",7)) {
        uint32_t x,y;
        uint8_t o;
        train_lights(&x,&y,&o);
        printf("%d %u %u %u\n",train_active(),x,y,o);
        return 1;
    } else if (sscanf(s,"!context %u %u %u %u",&a,&b,&c,&d)==4) {
        assert(a<=1 && b<=255 && c<5);
        enabled=a; base_note=b; track_id=c; held_mask=d;
    } else return 0;
    pump();
    printf("%d\n",ops);
    return 1;
}
