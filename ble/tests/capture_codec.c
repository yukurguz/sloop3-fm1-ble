/* SPDX-License-Identifier: GPL-3.0-only
 * Offline producer/consumer test for the actual encoder. Synthetic signals
 * only. A pair of arguments emits interoperable packet and PCM fixtures.
 */
#include <assert.h>
#include <math.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include "../../fw/capture_codec.h"

enum { BYTES=116, FRAMES=209, SLOTS=50, EXAMPLES=256 };
static struct {
    uint32_t lo;
    _Alignas(4) uint8_t data[6100];
    uint32_t hi;
} memory;
static uint32_t clock_in;
static uint8_t reference[EXAMPLES][BYTES];

static uint16_t le16(const uint8_t *p) { return p[0]+256u*p[1]; }
static uint32_t le32(const uint8_t *p) { return le16(p)+65536u*le16(p+2); }
static uint16_t crc(const uint8_t *p)
{
    uint32_t v=65535;
    for (int i=0;i<BYTES-2;i++)
        for (int j=7;j>=0;j--) {
            uint32_t feedback=((v>>15)^(p[i]>>j))&1;
            v=(v<<1)^(0x1021u*feedback);
        }
    return (uint16_t)v;
}
static const uint8_t *packet(uint32_t id,int gap)
{
    const uint8_t *p=capture_peek();
    assert(p && le16(p)==(id&65535u) && le32(p+2)==(uint32_t)(id*FRAMES));
    assert(p[8]<=88 && p[9]==gap);
    assert(le16(p+114)==crc(p));
    assert(capture_peek()==p && crc(p)==le16(p+114));
    return p;
}
static void init(void)
{
    memory.lo=0x18027ad4u; memory.hi=0x324d1eb3u;
    memset(memory.data,0xa5,sizeof memory.data);
    capture_init(memory.data);
    clock_in=0;
    assert(!capture_count() && !capture_peek());
    capture_pop();
}
static void push(int32_t *x)
{
    int32_t orig[128]; memcpy(orig,x,sizeof orig);
    capture_push(x); clock_in+=64;
    assert(!memcmp(x,orig,sizeof orig));
    assert(memory.lo==0x18027ad4u && memory.hi==0x324d1eb3u);
    assert(capture_count()==(clock_in+2)/3/FRAMES);
}
static void push_music(void)
{
    int32_t x[128];
    for (int i=0;i<64;i++) {
        double t=(clock_in+i)*(6.283185307179586/44100.);
        x[2*i]=(int32_t)(4200000.*sin(196.*t)+2700000.*sin(1300.*t));
        x[2*i+1]=(int32_t)(5200000.*sin(131.*t)+950000.*sin(8003.*t));
        if ((clock_in+i)%511==0) x[2*i]=x[2*i+1]=-8388608;
        if ((clock_in+i)%631==0) x[2*i]=x[2*i+1]=8388607;
    }
    push(x);
}
static void pcm_fixture(const uint8_t *p,FILE *f)
{
    /* Reference IMA decoder independent of producer state. */
    static const int16_t step[]={
      7,8,9,10,11,12,13,14,16,17,19,21,23,25,28,31,34,37,41,45,50,55,60,66,73,80,88,
      97,107,118,130,143,157,173,190,209,230,253,279,307,337,371,408,449,494,544,598,658,724,
      796,876,963,1060,1166,1282,1411,1552,1707,1878,2066,2272,2499,2749,3024,3327,3660,4026,
      4428,4871,5358,5894,6484,7132,7845,8630,9493,10442,11487,12635,13899,15289,16818,
      18500,20350,22385,24623,27086,29794,32767
    };
    int index=p[8], sample=(int16_t)le16(p+6);
    for (int j=0;j<FRAMES;j++) {
        if (j) {
            int n=(p[10+(j-1)/2] >> (4*((j-1)%2))) & 15;
            int h=step[index];
            int diff=h/8 + ((n>>2)&1)*h + ((n>>1)&1)*(h/2) + (n&1)*(h/4);
            sample+=(n&8) ? -diff : diff;
            if (sample>32767) sample=32767;
            if (sample< -32768) sample=-32768;
            index+=(n&4) ? ((n&3)+1)*2 : -1;
            if (index>88) index=88;
            if (index<0) index=0;
        }
        if (f) {
            assert(fputc((uint16_t)sample&255,f)!=EOF);
            assert(fputc((uint16_t)sample>>8,f)!=EOF);
        }
    }
}
static void make_examples(FILE *packets,FILE *pcm)
{
    init();
    for (unsigned i=0;i<EXAMPLES;i++) {
        while (capture_count()==i) push_music();
        const uint8_t *p=packet(i,0);
        memcpy(reference[i],p,BYTES);
        if (packets) assert(fwrite(p,1,BYTES,packets)==BYTES);
        pcm_fixture(p,pcm);
        capture_pop(); assert(!capture_peek());
    }
    puts("PASS 256 synthetic stereo blocks encoded to 29696 bytes, decoded 53504 mono samples");
}
static void test_stall(unsigned ms)
{
    init();
    while (!capture_count()) push_music();
    const uint8_t *first=packet(0,0);
    int calls=(int)ceil(ms*(24000000./544.)/64000.);
    for (int i=0;i<calls;i++) {
        push_music();
        assert(capture_peek()==first && !memcmp(first,reference[0],BYTES));
    }
    unsigned n=capture_count(), head=n>SLOTS?SLOTS:n;
    assert((ms>710)==(n>SLOTS));
    for (unsigned i=0;i<head;i++) {
        assert(!memcmp(packet(i,0),reference[i],BYTES));
        capture_pop();
    }
    assert(!capture_peek());
    unsigned received=head;
    while (capture_count()<EXAMPLES) {
        push_music();
        if (!capture_peek()) continue;
        unsigned id=capture_count()-1;
        int gap=id>received;
        const uint8_t *p=packet(id,gap);
        assert(!memcmp(p,reference[id],9) && !memcmp(p+10,reference[id]+10,104));
        if (gap) printf("GAP after %u ms stall: %u blocks missed, recovered on #%u\n",ms,id-received,id);
        received=id+1;
        capture_pop();
    }
    assert(received==EXAMPLES);
    printf("PASS %u ms stall, output aligned through block 255, no overwrite or predictor drift\n",ms);
}
static double response(int hz,int channel)
{
    init();
    double energy=0;
    for (unsigned j=0;j<72;j++) {
        while (capture_count()==j) {
            int32_t x[128];
            for (int i=0;i<64;i++) {
                double t=(clock_in+i)*(6.283185307179586/44100.);
                int32_t v=(int32_t)(19000.*sin(hz*t))*256;
                x[2*i]=channel==1?0:v;
                x[2*i+1]=channel==2?-v:(channel==0?0:v);
            }
            push(x);
        }
        const uint8_t *p=packet(j,0);
        double sample=(int16_t)le16(p+6);
        if (j>=8) energy+=sample*sample;
        if (channel==2) {
            for (int k=6;k<114;k++) assert(!p[k]);
        }
        capture_pop();
    }
    return sqrt(energy/64.);
}
static void test_clock(void)
{
    init();
    int32_t x[128]={0};
    for (unsigned j=0;j<65539;j++) {
        while (capture_count()==j) push(x);
        const uint8_t *p=packet(j,0);
        for (int k=6;k<114;k++) assert(!p[k]);
        capture_pop();
    }
    puts("PASS 65539 silent blocks including 16-bit sequence wrap and 32-bit frame offsets");
}
int main(int argc,char **argv)
{
    assert(argc==1 || argc==3);
    FILE *a=0,*b=0;
    if (argc==3) {
        a=fopen(argv[1],"wb"); b=fopen(argv[2],"wb");
        assert(a && b);
    }
    int32_t zeros[128]={0};
    assert(CAPTURE_PACKET_BYTES==(int)BYTES && CAPTURE_PACKET_FRAMES==(int)FRAMES &&
           CAPTURE_QUEUE_SLOTS==(int)SLOTS && CAPTURE_SCRATCH<=sizeof memory.data);
    capture_init(memory.data+1);
    capture_push(zeros); capture_pop();
    assert(!capture_count() && !capture_peek());
    make_examples(a,b);
    if (a) { assert(!fclose(a)); assert(!fclose(b)); }
    test_stall(90); test_stall(405); test_stall(900);
    double l=response(1000,0),r=response(1000,1),anti=response(1000,2);
    double alias=response(9700,0),db=20*log10(alias/l);
    printf("Mono mix 1 kHz: left only %.1f, right only %.1f, antiphase %.1f, 9.7 kHz alias %.1f dB\n",l,r,anti,db);
    assert(l==r && l>5800 && l<7500 && anti==0 && db< -46);
    test_clock();
    capture_init(0);
    capture_push(zeros); capture_pop();
    assert(!capture_count() && !capture_peek());
    puts("PASS no hardware, transport, or DSP state used by encoder test");
    return 0;
}
