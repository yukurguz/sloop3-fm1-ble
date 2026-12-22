/* SPDX-License-Identifier: GPL-3.0-only
 * PC-only SIE/DMA model. Nothing enumerates or opens a real USB device.
 * The USB register bank, interrupt entry, barriers and time are simulated.
 * USB requests, setup, audio packer, DMA ownership and timeout are firmware. */
#include <assert.h>
#include <math.h>
#include <stdio.h>
#include <string.h>
#include "../../hal/fm1/fm1.h"
#undef REG32
#undef CSYNC
#define REG32(a) (*reg(a))
#define CSYNC() ((void)0)
#define USB_SSYNC() ((void)0)
#define S3_CAPTURE
#define S3_STEM_SIM
static uint32_t *reg(uint32_t a);
static uint32_t sie_rd(uint32_t r);
static void sie_wr(uint32_t r, uint32_t v);
static void isr_stem(void);
#include "../../hal/fm1/usb.c"

static uint32_t regs[16], clk, pins, vector, icfg;
static uint32_t *reg(uint32_t a)
{
    if (a == 0x10010) return &clk;
    if (a == 0x51000) return &pins;
    if (a == 0x01C7FE24) return &vector;
    if (a == 0x1EEF104) return &icfg;
    assert(a >= 0x11800 && a < 0x11840 && !(a & 3u));
    return &regs[(a - 0x11800) / 4];
}
static unsigned usec, frozen, masked;
static uint8_t sie[5][24];
uint32_t irq_ticks(void) { return usec / 250; }
uint32_t time_mhz(void) { return 60; }
uint32_t time_ticks(void) { return usec * 60u; }
void time_wait_us(uint32_t us) { usec += us; }
void irq_on(void) { assert(masked); masked--; }
#ifdef S3_LOSSLESS
static void (*before_mask)(void);
#endif
void irq_off(void)
{
#ifdef S3_LOSSLESS
    if (before_mask) before_mask();
#endif
    assert(!masked);
    masked++;
}
static void isr_stem(void) { assert(!masked); usb_tick(); }
static uint32_t sie_rd(uint32_t r)
{
    if (r == S_FRAME1 || r == S_FRAME2) {
        unsigned frame = (frozen ? 0 : usec / 1000) & 2047u;
        return r == S_FRAME1 ? frame & 255u : frame >> 8;
    }
    uint8_t *s = sie[r >= 16 ? sie[0][S_INDEX] : 0], v = s[r];
    if (r == S_INT_TX1 || r == S_INT_RX1 || r == S_INT_USB) s[r] = 0;
    return v;
}
static void sie_wr(uint32_t r, uint32_t v)
{
    unsigned i = r >= 16 ? sie[0][S_INDEX] : 0;
    if (i && r == S_TX_CSR1 && (v & 8)) v = 0;
    sie[i][r] = (uint8_t)v;
}
static int setup(unsigned type, unsigned op, unsigned value, unsigned index, unsigned n)
{
    const uint8_t req[8] = {type, op, value, value >> 8, index, index >> 8, n, n >> 8};
    memcpy(ep0, req, 8);
    sie[0][S_CSR0] = C0_RXRDY;
    sie[0][S_INT_TX1] = 1;
    usb_tick();
    return !(sie[0][S_CSR0] & C0_STALL);
}
static void config(void)
{
    assert(setup(0, 9, 1, 0, 0));
    assert(usb_midi_ready());
    assert(!stem_active() && !ua.alt);
}
static void dump(const char *name, const void *p, size_t n)
{
    FILE *f = fopen(name, "wb");
    assert(f && fwrite(p, 1, n, f) == n && !fclose(f));
}
static uint32_t le32(const uint8_t *p)
{
    return (uint32_t)p[0] | (uint32_t)p[1] << 8 | (uint32_t)p[2] << 16 | (uint32_t)p[3] << 24;
}
static uint32_t ctrl(unsigned command, unsigned expected)
{
    assert(setup(0xc1, 0x53, command, 3, 20));
    assert(U_EP_CNT(0) == 20 && !memcmp(ep0,"S3M1",4));
    assert(ep0[4] == expected && le32(ep0+16) == 44117647u);
    return le32(ep0+12);
}
static gb_bus bus;
static gb_sound synth;
static _Alignas(4) uint8_t scratch[8192];
static void start(void)
{
    assert(!stem_active());
    assert(!ctrl(1, ST_WAIT));
    assert(stem_requested());
    stem_start(scratch,&synth,96.f);
    assert(stem_active() && !stem_requested());
    assert(icfg == 0x30 && vector && (U_CON0 & (1u << 11)) && sie[0][S_INT_TX1E] == 5);
    assert(!ctrl(0,ST_RUN));
}
static void done(void)
{
    assert(!stem_active() && !stem_requested() && !(icfg & 0x10u));
    assert(!(U_CON0 & (1u << 11)) && sie[0][S_INT_TX1E] == 1 && !(sie[2][S_TX_CSR1] & 1));
}
static int ready(void) { return sie[2][S_TX_CSR1] & 1u; }
static const uint8_t *packet(void)
{
    assert(ready() && U_EP_CNT(2) == 64 && (icfg & 0x10u));
    unsigned off = U_EP2_TADR - (uint32_t)(uintptr_t)scratch;
    assert(!(off & 63u) && off < sizeof scratch);
    return &scratch[off];
}
static void ack(void)
{
    assert(ready());
    sie[2][S_TX_CSR1] = 0;
    sie[0][S_INT_TX1] |= 4;
    isr_stem();
}
static void zlp(void)
{
    assert(ready() && !U_EP_CNT(2));
    ack();
    done();
}
static void descriptors(void)
{
    usb_midi_open(); usb_by_tick();
    assert(setup(0x80,6,1u<<8,0,18) && U_EP_CNT(0)==18);
    assert(le32(ep0+8)==0x00011209u && ep0[12]==0x20 && ep0[13]==3);
    uint8_t cfg[194];
    assert(setup(0x80,6,2u<<8,0,sizeof cfg));
    unsigned n = 0;
    for (;;) {
        unsigned len = U_EP_CNT(0);
        assert(len && len<=64 && n+len<=sizeof cfg);
        memcpy(cfg+n,ep0,len); n+=len;
        if (!e0_sending) break;
        sie[0][S_CSR0] = 0; sie[0][S_INT_TX1] = 1; usb_tick();
    }
    assert(n==sizeof cfg && cfg[2]==n && cfg[4]==4);
    unsigned eps=0;
    for (unsigned i=0; i<n; i+=cfg[i]) {
        assert(cfg[i]>=2 && i+cfg[i]<=n);
        if (cfg[i+1] == 5) {
            switch (cfg[i+2]) {
            case 1: eps|=1; break;
            case 0x81: eps|=2; break;
            case 0x84: eps|=4; assert(cfg[i+3]==5 && cfg[i+4]==196); break;
            case 0x82: eps|=8; assert(cfg[i+3]==2 && cfg[i+4]==64); break;
            default: assert(0);
            }
        }
    }
    assert(eps==15 && !memcmp(cfg+178,(uint8_t[]){9,4,3,0,1,255,83,1,0},9));
    assert(!setup(0xc1,0x53,1,3,20)); /* not configured */
    config();
    assert(!setup(0xc1,0x53,1,2,20));
    assert(!setup(0xc1,0x53,1,3,19));
    assert(!setup(0xc1,0x53,3,3,20));
    assert(!setup(0x41,0x53,1,3,20));
#ifndef S3_WET
    assert(!setup(0xc1,0x54,1,3,20));
#endif
#ifndef S3_LOSSLESS
    assert(!setup(0xc1,0x55,1,3,20));
#endif
    puts("PASS descriptors: MIDI, UAC1, vendor IN EP2, invalid command/interface/length");
}
static void fixture(void)
{
    unsigned pos[] = {0,1,2,4,3};
    uint8_t eng[] = {0,2,4,7,1};
    for (int i=0; i<5; i++) synth.trk[pos[i]].patch.engine=eng[i];
    ctrl(1,ST_WAIT); dump("start.bin",ep0,20);
    stem_start(scratch,&synth,96.f);
    assert(!ctrl(0,ST_RUN));
    assert(!memcmp(ep0+5,eng,5) && ep0[10]+256*ep0[11]==960);
    dump("status.bin",ep0,20);
    for (int b=0;b<3;b++) {
        for (int t=0;t<5;t++) for (int j=0;j<64;j++) {
            bus.l[pos[t]][j]=(1000*(2*t+1)+b*64+j)/32768.f;
            bus.r[pos[t]][j]=-(1000*(2*t+2)+b*64+j)/32768.f;
        }
        gb_bus snapshot=bus;
        stem_audio(&bus);
        assert(!memcmp(&snapshot,&bus,sizeof bus));
    }
    assert(ctrl(2,ST_DRAIN)==192); dump("stop.bin",ep0,20);
    uint8_t data[4096];
    for (unsigned i=0; i<64; i++) {
        const uint8_t *p=packet();
        assert(le32(p)==3*i);
        for (int j=0;j<3;j++) for (int t=0;t<10;t++) {
            unsigned k=4+20*j+2*t;
            int expected=1000*(t+1)+(int)i*3+j;
            assert((int16_t)(p[k]+256*p[k+1])==((t&1)?-expected:expected));
        }
        memcpy(data+i*64,p,64); ack();
    }
    zlp(); dump("packets.bin",data,sizeof data);
    puts("PASS S3M1 START/STATUS/STOP, engine IDs + BPM, 192 frames/10 PCM channels in panel order, one ZLP");
}
static void arbitration(void)
{
    /* The existing audio streamer remains intact. A second application
     * cannot take over its EP4 or start it during a multitrack session. */
    assert(setup(1,11,1,2,0) && ua.alt);
    assert(U_EP4_CNT==44*4 && (sie[4][S_TX_CSR1]&1u));
    sie[4][S_TX_CSR1]=0; usb_tick();
    assert(ua.feed);
    ctrl(1,ST_BUSY); assert(!stem_requested());
    int32_t stereo[128]={ 0x123400, -0x123400 };
    usb_audio_put(stereo,64);
    assert(ua.go && ua_ring[UA_PRIME]==0xedcc1234u);
    assert(setup(1,11,0,2,0) && !ua.alt && !ua.go);
    ctrl(1,ST_WAIT);
    assert(!setup(1,11,1,2,0) && !ua.alt);
    stem_start(NULL,&synth,96.f); ctrl(0,ST_BUSY);
    start();
    assert(!setup(1,11,1,2,0) && !ua.alt);
    stem_audio(&bus);
    assert(ctrl(1,ST_RUN)==63); /* duplicate START does not restart or erase */
    const uint8_t midi[4]={9,0x90,60,100};
    uint8_t rx[4];
    assert(usb_midi_put(midi));
    memcpy(ep1_out,midi,4);
    sie[1][S_RX_CSR1]=1; sie[1][S_RX_CNT1]=4; sie[1][S_RX_CNT2]=0;
    sie[0][S_INT_RX1]=2;
    ack(); /* EP1 RX/TX and EP2 completion during one interrupt */
    assert(usb_midi_take(rx) && !memcmp(rx,midi,4));
    assert(U_EP_CNT(1)==4 && !memcmp(ep1_in,midi,4) && !usb_midi_lost());
    assert(le32(packet())==3);
    assert(ctrl(2,ST_DRAIN)==63);
    assert(!setup(1,11,1,2,0) && !ua.alt);
    stem_audio(&bus); assert(st_info.frames==63); /* STOP froze the producer */
    ctrl(2,ST_IDLE); done(); /* abort outstanding DMA */
    assert(setup(1,11,1,2,0) && ua.alt);
    assert(setup(1,11,0,2,0));
    puts("PASS UAC1 stereo exclusion and restart, simultaneous MIDI RX/TX, duplicate START, frozen STOP and abort");
}
static void overrun(void)
{
    start();
    memset(&bus,0,sizeof bus);
    bus.l[0][0]=1.0f; bus.r[0][0]=-2.0f; bus.l[1][0]=NAN;
    bus.l[0][1]=0.999999f; bus.r[0][1]=-1.0f;
    stem_audio(&bus); usb_tick();
    const uint8_t *p=packet();
    assert(le32(p)==0 && le32(p+4)==0x80007fffu && le32(p+8)==0 && le32(p+24)==0x80007fffu);
    uint8_t first[64]; memcpy(first,p,64);
    memset(&bus,0,sizeof bus);
    for (int i=1;i<12;i++) { stem_audio(&bus); usb_tick(); }
    assert(!memcmp(first,packet(),64)); /* no overwrite of DMA slot */
    assert(st.w-st.r==127 && st_info.frames==768);
    for (unsigned i=0;i<127;i++) { assert(le32(packet())==i*3); ack(); }
    assert(!ready());
    stem_audio(&bus); usb_tick();
    assert(le32(packet())==768 && ctrl(2,ST_DRAIN)==831);
    for (unsigned i=0;i<21;i++) {
        p=packet(); assert(le32(p)==768+i*3);
        for (int j=4;j<64;j++) assert(!p[j]); /* silence, no old frames after wrap */
        ack();
    }
    zlp();
    start();
    for (int i=0;i<9;i++) stem_audio(&bus);
    assert(ctrl(2,ST_DRAIN)==576);
    for (unsigned i=0;i<127;i++) { assert(le32(packet())==i*3); ack(); }
    zlp();
    assert(ctrl(0,ST_IDLE)==576); /* 195 trailing missing frames stay countable */
    puts("PASS bounded queue, saturation/NaN, partial 3-frame tails, DMA ownership, silence and gaps incl. STOP");
}
static void disconnects(void)
{
    start(); stem_audio(&bus); usb_tick();
    assert(ready()); usec+=510000; usb_tick(); done();
    ctrl(1,ST_WAIT); usec+=510000; usb_tick(); done();
    start(); stem_audio(&bus); ctrl(2,ST_DRAIN);
    usec+=510000; usb_tick(); done();
    start(); stem_audio(&bus);
    sie[0][S_INT_USB]=1; usb_tick(); done();
    sie[0][S_INT_USB]=2; usb_tick(); assert(usb_host_live());
    start(); stem_audio(&bus);
    frozen=1;
    for (int i=0;i<12;i++) { usec+=10000; usb_tick(); }
    done(); assert(!usb_host_live());
    frozen=0; usec+=11000; usb_tick(); assert(usb_host_live());
    start(); stem_audio(&bus);
    assert(setup(2,1,0,0x82,0)); done(); /* CLEAR_FEATURE */
    start(); stem_audio(&bus);
    assert(setup(1,11,0,3,0)); done(); /* SET_INTERFACE */
    start(); stem_audio(&bus);
    assert(setup(0,9,0,0,0)); done(); assert(!usb_midi_ready()); config();
    start(); stem_audio(&bus);
    sie[0][S_INT_USB]=4; usb_tick(); done(); assert(!usb_midi_ready()); config();
    start(); stem_audio(&bus); usb_midi_close(); done(); assert(!usb_midi_ready());
    usb_midi_open(); config();
    start(); ctrl(2,ST_DRAIN); zlp();
    puts("PASS host timeout (pending/running/drain), suspend, frozen SOF, clear halt, reconfigure, reset and unplug");
}
#ifdef S3_WET
static uint32_t wet_ctrl(unsigned command, unsigned expected)
{
    assert(setup(0xc1,0x54,command,3,20));
    assert(U_EP_CNT(0)==20 && !memcmp(ep0,"S3M2",4));
    assert(ep0[4]==expected && le32(ep0+16)==44117647u);
    return le32(ep0+12);
}
static void wet_start(void)
{
    assert(!stem_wet() && !stem_active());
    assert(!wet_ctrl(1,ST_WAIT));
    assert(!stem_wet() && stem_requested());
    stem_start(scratch,&synth,96.f);
    assert(!wet_ctrl(0,ST_RUN) && stem_wet());
}
static void wet_fixture(void)
{
    enum { N=306, G=9 };
    uint8_t raw[G*768], hdr[G][12], pairs[N][2];
    int16_t expected[N][14];
    _Alignas(4) uint8_t ref[USB_IMA_SCRATCH];
    usb_ima_init(ref);
    /* An S3M1 control request must never modify a wet take. */
    assert(setup(1,11,1,2,0));
    wet_ctrl(1,ST_BUSY); assert(!stem_wet());
    assert(setup(1,11,0,2,0));
    assert(!wet_ctrl(1,ST_WAIT)); dump("wet-start.bin",ep0,20);
    assert(!setup(0xc1,0x53,1,3,20));
    stem_start(scratch,&synth,96.f);
    ctrl(0,ST_RUN); /* capability probe on legacy request */
    assert(!setup(0xc1,0x53,2,3,20));
    assert(!wet_ctrl(0,ST_RUN) && stem_wet());
    dump("wet-status.bin",ep0,20);
    for (int b=0; b<5; b++) {
        for (int n=0;n<64;n++) {
            int f=b*64+n;
            int16_t x[4]={(f*173+2103)%40000-20000, 15000-(f*59)%30000,
                          (f*347+139)%20000-10000, (f*3137+371)%60000-30000};
            bus.l[5][n]=x[0]/32768.f; bus.r[5][n]=x[1]/32768.f;
            bus.l[6][n]=x[2]/32768.f; bus.r[6][n]=x[3]/32768.f;
            for (int t=0;t<5;t++) {
                const int index[]={0,1,2,4,3};
                bus.l[index[t]][n]=(1000*(2*t+1)+f)/32768.f;
                bus.r[index[t]][n]=-(1000*(2*t+2)+f)/32768.f;
            }
            if (f>=N) continue;
            if (!(f%34)) usb_ima_header(ref,hdr[f/34]);
            usb_ima_frame(ref,pairs[f],x[0],x[1],x[2],x[3]);
            for (int t=0;t<10;t++) expected[f][t]=(int16_t)(((t&1)?-1:1)*(1000*(t+1)+f));
            for (int t=0;t<4;t++) expected[f][10+t]=usb_ima_predictor(ref,t);
        }
        gb_bus before=bus;
        stem_audio(&bus);
        assert(!memcmp(&before,&bus,sizeof bus));
    }
    assert(wet_ctrl(2,ST_DRAIN)==N && !stem_wet() && stem_active());
    dump("wet-stop.bin",ep0,20);
    for (unsigned i=0;i<sizeof raw;i+=64) { memcpy(raw+i,packet(),64); ack(); }
    zlp();
    for (int g=0;g<G;g++) {
        const uint8_t *p=raw+g*768;
        assert(le32(p)==(unsigned)g*34 && !le32(p+764));
        assert(!memcmp(p+4,hdr[g],12));
        for (int j=0;j<34;j++) {
            int f=g*34+j;
            assert(!memcmp(p+16+22*j,expected[f],20));
            assert(!memcmp(p+36+22*j,pairs[f],2));
        }
    }
    dump("wet-packets.bin",raw,sizeof raw);
    dump("wet-expected.pcm",expected,sizeof expected);
    puts("PASS S3M2: 9 independent groups, 306 frames, 10 PCM channels + stereo DLY and REV IMA4, padding and STOP");
}
static void wet_overrun(void)
{
    wet_start();
    memset(&bus,0,sizeof bus);
    for (int i=0;i<6;i++) stem_audio(&bus);
    usb_tick();
    assert(st.w==10 && st.r==0 && st_info.frames==374);
    for (int i=0;i<11;i++) ack();
    assert(st.r==0 && st.piece==11);
    uint8_t pending[64]; memcpy(pending,packet(),64);
    memset(&bus,0x3d,sizeof bus);
    stem_audio(&bus);
    assert(!memcmp(pending,packet(),64)); /* no overwrite before final ACK */
    for (int i=11;i<120;i++) ack();
    assert(!ready() && st.w==st.r && st.r==10);
    /* One dropped group was only partially rendered before the ACK.
     * It must stay dropped even when the consumer catches up. */
    stem_audio(&bus); usb_tick();
    assert(le32(packet())==476 && wet_ctrl(2,ST_DRAIN)==510);
    for (int i=0;i<12;i++) ack();
    zlp();
    wet_start(); stem_audio(&bus); usb_tick();
    assert(!le32(packet()));
    for (int i=4;i<16;i++) assert(!packet()[i]); /* new session, predictors reset */
    ack(); ack();
    usec+=510000; usb_tick(); done(); /* abort partial group */
    start(); assert(!stem_wet() && !setup(0xc1,0x54,2,3,20));
    ctrl(2,ST_DRAIN); zlp();
    memset(&bus,0,sizeof bus);
    puts("PASS S3M2: 12-packet atomic overflow, missing groups after wrap, timeout mid-group and S3M1 restart");
}
#endif
static void pressure(unsigned offers, unsigned hold_ms, int expect_loss, int wet)
{
    /* Pure schedule model, NOT a USB speed benchmark. Bursts of four
     * 64-frame blocks match audio_half. Time integer in us, 64-byte slots
     * evenly distributed in each 1 ms frame. Idle and NAK slots are lost. */
    unsigned group=wet ? 34u:3u, packets=wet ? 12u:1u, piece=0, limit=wet ? 10u:127u;
    uint32_t (*command)(unsigned,unsigned)=ctrl;
#ifdef S3_WET
    if (wet) { wet_start(); command=wet_ctrl; }
    else
#endif
    start();
    unsigned base=usec, slot=0, halves=0, tick=0, emitted=0, received=0, skipped=0, high=0;
    unsigned stop=0, total=0;
    for (unsigned us=0; us<2100000 && stem_active(); us++) {
        usec=base+us;
        if (us==tick) { usb_tick(); tick+=500; }
        if (us>=2000000 && !stop) {
            total=command(2,ST_DRAIN); stop=1;
            assert(total==halves*256/group*group);
        }
        if (!stop && (uint64_t)us*24 >= (uint64_t)halves*256*544) {
            for (int j=0;j<4;j++) stem_audio(&bus);
            halves++;
            if (st.w-st.r>high) high=st.w-st.r;
        }
        if (us*offers>=slot*1000) {
            slot++;
            if (us>=1000000 && us<1000000+hold_ms*1000) continue;
            if (!ready()) continue;
            if (!U_EP_CNT(2)) { zlp(); break; }
            const uint8_t *p=packet();
            if (!piece) {
                unsigned pos=le32(p);
                assert(pos>=emitted && !(pos%group));
                skipped+=pos-emitted; emitted=pos+group; received+=group;
            }
            piece=(piece+1)%packets;
            ack();
        }
    }
    done();
    assert(emitted<=total);
    skipped+=total-emitted;
    assert(!piece && received+skipped==total && (!!skipped)==expect_loss && high<=limit);
    printf("PASS S3M%d model only: %u bulk slots/ms, %u ms stall; %u frames, %u missing, %u/%u groups high\n",
           wet+1,offers,hold_ms,total,skipped,high,limit);
}
#ifdef S3_LOSSLESS
#include "usb_lossless.inc"
int main(int argc, char **argv)
#else
int main(void)
#endif
{
    descriptors();
#ifdef S3_LOSSLESS
    if (argc>1) {
        assert(argc==4);
        ll_replay(argv[1],(unsigned)atoi(argv[2]),atoi(argv[3]));
        return 0;
    }
#endif
    fixture();
    arbitration();
    overrun();
    disconnects();
    pressure(17,0,0,0);
    pressure(16,0,0,0);
    pressure(15,0,0,0);
    pressure(14,0,1,0);
    pressure(16,2,0,0);
    pressure(16,10,1,0);
#ifdef S3_WET
    wet_fixture();
    wet_overrun();
    pressure(17,0,0,1);
    pressure(16,0,0,1);
    pressure(15,0,1,1);
    pressure(17,10,1,1);
#endif
#ifdef S3_LOSSLESS
    lossless_tests();
#endif
    assert(!masked);
    return 0;
}
