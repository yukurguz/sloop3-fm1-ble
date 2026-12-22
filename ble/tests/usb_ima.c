/* SPDX-License-Identifier: GPL-3.0-only
 * Synthetic S3M2 vectors. Every block reconstructs from its own 4x3-byte
 * snapshot; no extra sample may be emitted from the snapshot itself.
 */
#include "../../hal/fm1/usb_ima.h"
#include <assert.h>
#include <math.h>
#include <stdio.h>
#include <string.h>

enum { N=34, BLOCK=768, DRY=10, WET=4, STRIDE=22, CASES=17 };
static uint8_t wire[CASES][BLOCK], pcm[CASES][N][WET*2];
static _Alignas(4) uint8_t scratch[512];

static void put16(uint8_t *p,int v) { p[0]=(uint8_t)v; p[1]=(uint8_t)((uint16_t)v>>8); }
static uint16_t get16(const uint8_t *p) { return (uint16_t)(p[0]+256u*p[1]); }
static uint32_t first(const uint8_t *p) { return get16(p)+65536u*get16(p+2); }

static int decode(int *value,int *index,int n)
{
    static const int16_t step[89]={
        7,8,9,10,11,12,13,14,16,17,19,21,23,25,28,31,34,37,41,45,50,55,60,66,73,80,88,
        97,107,118,130,143,157,173,190,209,230,253,279,307,337,371,408,449,494,544,598,658,724,
        796,876,963,1060,1166,1282,1411,1552,1707,1878,2066,2272,2499,2749,3024,3327,3660,4026,
        4428,4871,5358,5894,6484,7132,7845,8630,9493,10442,11487,12635,13899,15289,16818,
        18500,20350,22385,24623,27086,29794,32767
    };
    assert(*index>=0 && *index<=88);
    int h=step[*index], change=h/8+(n&1)*(h/4)+((n/2)&1)*(h/2)+((n/4)&1)*h;
    int sample=*value+((n&8)?-change:change);
    *value=sample>32767?32767:sample< -32768?-32768:sample;
    int next=*index+((n&4)?2*((n&3)+1):-1);
    *index=next>88?88:next<0?0:next;
    return *value;
}

static void validate(unsigned block)
{
    const uint8_t *p=wire[block];
    int pred[4],ix[4];
    assert(first(p)==block*N);
    for (int c=0;c<WET;c++) {
        pred[c]=(int16_t)get16(p+4+3*c);
        ix[c]=p[6+3*c];
        assert(ix[c]<=88);
        if (!block) assert(!pred[c] && !ix[c]);
        else assert(pred[c]==(int16_t)get16(pcm[block-1][N-1]+2*c));
    }
    for (unsigned j=0;j<N;j++) {
        const uint8_t *f=p+16+STRIDE*j;
        for (unsigned c=0;c<DRY;c++)
            assert(get16(f+2*c)==(uint16_t)((first(p)+j)*31+c*3073));
        for (unsigned c=0;c<WET;c++) {
            int code=(f[20+c/2]>>(4*(c&1)))&15;
            int v=decode(pred+c,ix+c,code);
            assert(v==(int16_t)get16(pcm[block][j]+2*c));
        }
    }
    for (int j=764;j<768;j++) assert(!p[j]);
}
static void examples(void)
{
    memset(scratch,0x55,sizeof scratch);
    usb_ima_init(scratch);
    for (unsigned i=0;i<CASES;i++) {
        uint8_t *pkt=wire[i];
        uint32_t start=i*N;
        put16(pkt,start); put16(pkt+2,start>>16);
        usb_ima_header(scratch,pkt+4);
        for (unsigned j=0;j<N;j++) {
            unsigned t=start+j;
            uint8_t *f=pkt+16+j*STRIDE;
            for (unsigned c=0;c<DRY;c++) put16(f+2*c,t*31+c*3073);
            double x=6.283185307179586*t*544/24000000.;
            int16_t v[4]={(int16_t)(15430*sin(337*x)),(int16_t)(11990*cos(215*x)),
                          (int16_t)(4100*cos(723*x)),(int16_t)(8600*sin(511*x))};
            if (t%73==13) v[(t/73)%4]=(t&1)?-32768:32767;
            usb_ima_frame(scratch,f+20,v[0],v[1],v[2],v[3]);
            for (unsigned c=0;c<WET;c++) put16(pcm[i][j]+2*c,usb_ima_predictor(scratch,c));
        }
        validate(i);
    }
    for (unsigned j=USB_IMA_SCRATCH;j<sizeof scratch;j++) assert(scratch[j]==0x55);
    /* Decode all blocks in a shuffled order, with non-consecutive frame indices. */
    for (unsigned i=0;i<CASES;i++) validate((i*7)%CASES);
    FILE *f=fopen("fixture.bin","wb"); assert(f);
    assert(fwrite(wire,1,sizeof wire,f)==sizeof wire); assert(!fclose(f));
    f=fopen("fixture.pcm","wb"); assert(f);
    assert(fwrite(pcm,1,sizeof pcm,f)==sizeof pcm); assert(!fclose(f));
    printf("PASS %u independent 768-byte blocks, %u frames per channel on 10 dry + 4 wet channels, no offset or channel swap\n",CASES,CASES*N);
}
static void extremes(void)
{
    uint32_t lcg=91;
    uint8_t codes[2];
    int pred[4]={0},ix[4]={0};
    usb_ima_init(scratch);
    for (unsigned i=0;i<80000;i++) {
        int16_t v[4];
        for (int c=0;c<WET;c++) {
            lcg=1664525u*lcg+1013904223u;
            v[c]=i<1000?0:i<4000?(i%2?32767:-32768):(int16_t)(lcg>>16);
        }
        usb_ima_frame(scratch,codes,v[0],v[1],v[2],v[3]);
        for (int c=0;c<WET;c++) {
            int code=(codes[c/2]>>(4*(c&1)))&15;
            assert(decode(pred+c,ix+c,code)==usb_ima_predictor(scratch,c));
            if (i<1000) assert(!pred[c] && !ix[c]);
        }
    }
    usb_ima_init(scratch);
    uint8_t reset[12];
    usb_ima_header(scratch,reset);
    for (unsigned i=0;i<sizeof reset;i++) assert(!reset[i]);
    puts("PASS 320000 IMA codes including silence, full-scale alternation, random PCM and reset");
}

/* Digital regression only. These tones test the time base and the codec,
 * not physical USB performance or SNR on arbitrary music. */
static void tones(void)
{
    static const int freq[WET]={275,667,1103,2769};
    double power[WET]={0}, error[WET]={0}, early[WET]={0}, late[WET]={0};
    int pred[WET],ix[WET],prev_in[WET]={0},prev_out[WET]={0};
    usb_ima_init(scratch);
    for (int i=0;i<1300*N;i++) {
        int16_t v[WET];
        uint8_t codes[2];
        if (i%N==0) {
            uint8_t header[12];
            usb_ima_header(scratch,header);
            for (int c=0;c<WET;c++) {
                pred[c]=(int16_t)get16(header+3*c);
                ix[c]=header[3*c+2];
            }
        }
        double x=6.283185307179586*i*544/24000000.;
        for (int c=0;c<WET;c++)
            v[c]=(int16_t)(11500*sin(freq[c]*x)+4000*sin((freq[c]+73)*x));
        usb_ima_frame(scratch,codes,v[0],v[1],v[2],v[3]);
        for (int c=0;c<WET;c++) {
            int code=(codes[c/2]>>(4*(c&1)))&15;
            int now=decode(pred+c,ix+c,code);
            double d=now-v[c], e=now-prev_in[c], l=prev_out[c]-v[c];
            power[c]+=(double)v[c]*v[c];
            error[c]+=d*d;
            early[c]+=e*e;
            late[c]+=l*l;
            prev_in[c]=v[c];
            prev_out[c]=now;
        }
    }
    for (int c=0;c<WET;c++) {
        double db=10*log10(power[c]/error[c]);
        assert(db>25 && error[c]<early[c] && error[c]<late[c]);
        printf("PASS channel %d tone SNR %.1f dB, lower error at zero lag than +/-1 frame\n",c,db);
    }
}
int main(void) { examples(); extremes(); tones(); return 0; }
