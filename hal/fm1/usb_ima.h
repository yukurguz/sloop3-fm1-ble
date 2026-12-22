/* SPDX-License-Identifier: GPL-3.0-only
 * S3M2 effect returns: four independent IMA4 streams. The header snapshots
 * the state BEFORE the first encoded frame. It is not an extra PCM sample.
 * All audio calls run on CPU0 and must be safe while flash XIP is off.
 */
#pragma once
#include <stdint.h>

typedef struct __attribute__((may_alias)) {
    int16_t predictor;
    uint8_t index;
} usb_ima_channel;
enum { USB_IMA_SCRATCH = 4 * sizeof(usb_ima_channel) };

static inline void usb_ima_init(void *scratch)
{
    usb_ima_channel *s=scratch;
    for (int i=0; i<4; i++) { s[i].predictor=0; s[i].index=0; }
}

/* LE16 predictor, then unsigned step index for each of DL, DR, RL, RR. */
static inline void usb_ima_header(void *scratch, uint8_t *dst)
{
    const usb_ima_channel *s=scratch;
    for (int i=0; i<4; i++,dst+=3) {
        uint16_t value=(uint16_t)s[i].predictor;
        dst[0]=(uint8_t)value;
        dst[1]=(uint8_t)(value>>8);
        dst[2]=s[i].index;
    }
}

static inline int16_t usb_ima_predictor(const void *scratch, unsigned ch)
{
    const usb_ima_channel *s=scratch;
    return s[ch].predictor;
}

static __attribute__((noinline)) uint8_t usb_ima_put(usb_ima_channel *s, int16_t sample)
{
    static const int16_t steps[89]={
        7,8,9,10,11,12,13,14,16,17,19,21,23,25,28,31,34,37,41,45,50,55,60,66,73,80,88,
        97,107,118,130,143,157,173,190,209,230,253,279,307,337,371,408,449,494,544,598,658,724,
        796,876,963,1060,1166,1282,1411,1552,1707,1878,2066,2272,2499,2749,3024,3327,3660,4026,
        4428,4871,5358,5894,6484,7132,7845,8630,9493,10442,11487,12635,13899,15289,16818,
        18500,20350,22385,24623,27086,29794,32767
    };
    static const int8_t change[8]={-1,-1,-1,-1,2,4,6,8};
    int d=(int)sample-s->predictor;
    unsigned code=0;
    if (d<0) { d=-d; code=8; }
    int step=steps[s->index], inc=step>>3;
    if (d>=step) { code|=4; inc+=step; d-=step; }
    step>>=1;
    if (d>=step) { code|=2; inc+=step; d-=step; }
    step>>=1;
    if (d>=step) { code|=1; inc+=step; }
    int v=s->predictor + ((code&8) ? -inc : inc);
    s->predictor=(int16_t)(v< -32768 ? -32768 : v>32767 ? 32767 : v);
    int index=s->index+change[code&7];
    s->index=(uint8_t)(index<0 ? 0 : index>88 ? 88 : index);
    return (uint8_t)code;
}

static inline void usb_ima_frame(void *scratch, uint8_t *dst,
                                 int16_t dl, int16_t dr, int16_t rl, int16_t rr)
{
    usb_ima_channel *s=scratch;
    dst[0]=(uint8_t)(usb_ima_put(s,dl) | (usb_ima_put(s+1,dr)<<4));
    dst[1]=(uint8_t)(usb_ima_put(s+2,rl) | (usb_ima_put(s+3,rr)<<4));
}
