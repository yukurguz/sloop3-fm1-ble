/* SPDX-License-Identifier: GPL-3.0-only
 * Offline S3M4 endpoint and two-stage encoder tests. Uses only simulated
 * registers and the same virtual DMA as usb_stems.c. From the repo root:
 * cc -O2 -std=c11 -DS3_LOSSLESS -DS3_WET -ffunction-sections -fdata-sections \
 *    -Wl,--gc-sections ble/tests/usb_side.c app/store.c -o build/test-side
 * build/test-side
 */
#define main usb_prior_suite
#include "usb_stems.c"
#undef main

static unsigned side_status(unsigned command, unsigned state)
{
    assert(setup(0xc1,0x56,command,3,20));
    assert(U_EP_CNT(0)==20 && !memcmp(ep0,"S3M4",4));
    assert(ep0[4]==state && le32(ep0+16)==44117647u);
    return le32(ep0+12);
}
static void side_start(void)
{
    assert(!stem_active() && !stem_wet() && !side_status(1,ST_WAIT));
    assert(stem_requested());
    stem_start(scratch,&synth,96.f);
    assert(stem_active() && stem_wet() && !side_status(0,ST_RUN));
}
/* Independent scalar decoder, including a signed floor division for Q7
 * prediction, unsigned wrapping, full-block CRC and padding validation.
 * Only the first five stereo pairs can use the left channel predictor. */
static unsigned side_verify(const uint8_t *p, unsigned first, const int16_t *samples)
{
    assert(le32(p)==first && !memcmp(p+4,"S3M4",4));
    unsigned bytes=64*p[8], offset=32, predicted=0;
    assert(bytes && bytes<=LL_MAX && ll_crc(p,bytes)==le32(p+28));
    int16_t left[64];
    for (int ch=0; ch<14; ch++) {
        unsigned width=p[10+ch], n=2+(63*width+7)/8;
        assert(width<=16 && offset+n<=bytes);
        int gain=(ch<10 && ch%2) ? p[ch==1 ? 9 : 23+ch/2] : 0;
        if (gain) predicted++;
        uint16_t code=(uint16_t)(p[offset]+256*p[offset+1]);
        unsigned bit=0;
        for (int i=0; i<64; i++) {
            if (i) {
                unsigned z=0;
                for (unsigned j=0; j<width; j++,bit++)
                    z|=(unsigned)((p[offset+2+bit/8]>>(bit%8))&1)<<j;
                if (width==16) code=(uint16_t)z;
                else code=(uint16_t)(code+((z&1) ? -(int)((z+1)/2) : (int)(z/2)));
            }
            int product=(ch%2 ? left[i]*gain : 0);
            int estimate=product<0 ? -((-product+127)/128) : product/128;
            uint16_t raw=(uint16_t)(code+estimate);
            assert(raw==(uint16_t)samples[14*i+ch]);
            if (!(ch%2)) left[i]=(int16_t)raw;
        }
        if (bit%8) assert(!(p[offset+n-1]>>(bit%8)));
        offset+=n;
    }
    assert((offset+63)/64==p[8]);
    while (offset<bytes) assert(!p[offset++]);
    return predicted;
}
#ifndef S3_SIDE_REPLAY
static void side_take(int side)
{
    unsigned (*status)(unsigned,unsigned)=side ? side_status : ll_status;
    uint8_t data[LL_MAX];
    int16_t expect[LL_SAMPLES];
    unsigned predicted=0;
    if (side) side_start();
    else ll_start();
    /* A start or stop from another format cannot change queue ownership. */
    for (unsigned op=1; op<=2; op++) {
        assert(!setup(0xc1,side?0x55:0x56,op,3,20));
        assert(!status(0,ST_RUN));
    }
    for (unsigned k=0; k<1024; k++) {
        ll_signal(k,k%20,expect);
        if (k%3==0) {
            /* Equal dry L/R gives useful prediction even for random PCM. */
            static const int track[5]={0,1,2,4,3};
            for (int t=0; t<5; t++) for (int i=0; i<64; i++) {
                bus.r[track[t]][i]=bus.l[track[t]][i];
                expect[i*14+2*t+1]=expect[i*14+2*t];
            }
        }
        if (k%4) {
            uint8_t *dst=stem_dry_target();
            assert(dst);
            stem_dry_encode(dst,&bus);
            if (k%4==2) stem_wet_encode(dst,&bus);
            if (k%4==3) stem_dry_abort();
            usb_tick();
            assert(!ready());            /* ACK cannot see unfinished data */
        }
        stem_audio(&bus);
        usb_tick();
        assert(ready());
        ll_read(data);
        if (side) predicted+=side_verify(data,k*64,expect);
        else ll_verify(data,k*64,expect);
    }
    if (side) assert(predicted>1000);
    uint8_t *dst=stem_dry_target();
    assert(dst);
    stem_dry_encode(dst,&bus);
    assert(status(2,ST_DRAIN)==1024*64);
    stem_wet_encode(dst,&bus);
    stem_audio(&bus);                    /* STOP froze the published count */
    assert(ready() && !U_EP_CNT(2));
    zlp();
    printf("S3M%d: 1024 groups, %u predicted channels, no false publication\n",
           side?4:3,predicted);
}
int main(void)
{
    usb_midi_open();
    usb_by_tick();
    config();
    side_take(1);
    side_take(0);
    side_take(1);
    puts("PASS 2752512 PCM16 values, serial / dry / dry+wet / abort, cross-format START/STOP");
    return 0;
}
#endif
