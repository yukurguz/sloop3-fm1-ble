/* SPDX-License-Identifier: GPL-3.0-only
 * PC-only S3M3/S3M4 conformance vectors and binary PCM16 test adapter.
 * Running without parameters writes 17 deterministic blocks.
 * With input/output paths, transcode 14-channel PCM16LE to S3M3.
 */
#include <assert.h>
#include <math.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include "../../engine/engine.h"

static const uint8_t st_pos[5]={0,1,2,4,3};
#include "../../hal/fm1/usb_lossless.h"

enum { CH=14, N=64, SIZE=29*64 };
typedef int16_t samples[N][CH];
static gb_bus bus;
static _Alignas(4) uint8_t bytes[SIZE+8];
static uint8_t *const encoded=bytes+4;
static uint32_t seed=17901;
static uint32_t rnd(void) { seed=1664525u*seed+1013904223u; return seed>>8; }

static unsigned encode(samples raw, uint32_t first, unsigned side)
{
    static const int tracks[7]={0,1,2,4,3,5,6};
    for (int ch=0;ch<CH;ch++) {
        float *src=(ch&1?bus.r:bus.l)[tracks[ch/2]];
        for (int n=0;n<N;n++) src[n]=raw[n][ch]*(1.f/32768.f);
    }
    memset(bytes,0xa5,sizeof bytes);
    unsigned packets=usb_lossless_encode(encoded,&bus,first,side);
    assert(packets>=1 && packets<=29 && encoded[8]==packets);
    for (int i=0;i<4;i++) assert(bytes[i]==0xa5 && bytes[4+SIZE+i]==0xa5);
    return packets*N;
}

static void vectors(void)
{
    FILE *wire=fopen("fixture.bin","wb"), *pcm=fopen("fixture.pcm","wb");
    FILE *stereo=fopen("fixture-side.bin","wb");
    assert(wire && pcm && stereo);
    unsigned widths=0;
    for (int i=0;i<17;i++) {
        samples raw;
        for (int ch=0;ch<CH;ch++) {
            unsigned w=i==0?0:i==1?16:(i-2+ch)%17;
            int x=i==0?0:ch&1?32767:-32768;
            raw[0][ch]=(int16_t)x;
            for (int n=1;n<N;n++) {
                unsigned z=i==1?65535:n==1?(1u<<w)-1u:rnd()&((1u<<w)-1u);
                int d=z&1?-1-(int)(z/2):(int)(z/2);
                x=(int16_t)(x+d);
                raw[n][ch]=(int16_t)x;
            }
        }
        unsigned count=encode(raw,i*N,0);
        if (i==0) assert(count==N);
        if (i==1) assert(count==SIZE);
        for (int ch=0;ch<CH;ch++) {
            int width=i==0?0:i==1?16:(i-2+ch)%17;
            assert(encoded[10+ch]==width);
            widths|=1u<<width;
        }
        assert(fwrite(encoded,1,count,wire)==count);
        assert(fwrite(raw,1,sizeof raw,pcm)==sizeof raw);
        unsigned compact=encode(raw,i*N,1);
        assert(compact<=count);
        assert(fwrite(encoded,1,compact,stereo)==compact);
    }
    assert(widths==0x1ffffu);
    assert(!fclose(wire) && !fclose(pcm) && !fclose(stereo));
    /* The original stress fixture is deliberately decorrelated. Include a
     * separate pan sequence that requires all five prediction coefficients,
     * negative samples, nonzero low bits and the FX channels as-is. */
    FILE *pan=fopen("pan-side.bin","wb"), *src=fopen("pan.pcm","wb");
    assert(pan && src);
    samples correlated;
    for (int n=0;n<N;n++) {
        for (int t=0;t<5;t++) {
            int l=n ? (int16_t)rnd() : -16384;
            int v=l*(t+1)*23;
            correlated[n][2*t]=(int16_t)l;
            correlated[n][2*t+1]=(int16_t)((v<0 ? -((-v+127)/128) : v/128)+(n%3));
        }
        for (int ch=10;ch<14;ch++) correlated[n][ch]=(int16_t)rnd();
    }
    unsigned count=encode(correlated,0,1);
    assert(fwrite(encoded,1,count,pan)==count);
    assert(fwrite(correlated,1,sizeof correlated,src)==sizeof correlated);
    assert(!fclose(pan) && !fclose(src));
    puts("PASS S3M3 fixture: 17 independent blocks, all widths 0..16, 1..29 packet extremes, bounds");
}

int main(int argc,char **argv)
{
    if (argc==1) { vectors(); return 0; }
    assert(argc==3 || (argc==4 && !strcmp(argv[3],"--side")));
    FILE *in=fopen(argv[1],"rb"), *out=fopen(argv[2],"wb");
    assert(in && out);
    samples raw;
    size_t n;
    uint32_t first=0;
    while ((n=fread(raw,1,sizeof raw,in))) {
        assert(n==sizeof raw);
        unsigned count=encode(raw,first,argc==4);
        assert(fwrite(encoded,1,count,out)==count);
        first+=N;
    }
    assert(feof(in) && !ferror(in));
    assert(!fclose(in) && !fclose(out));
    printf("PASS encoded %u PCM frames from %s\n",first,argv[1]);
    return 0;
}
