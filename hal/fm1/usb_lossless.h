/* SPDX-License-Identifier: GPL-3.0-only
 * S3M3/S3M4. 64 frames of 14 channels of PCM16. Groups are independent.
 * Include after st_pos in usb_stem.inc. side=0 preserves S3M3, side=1
 * selects S3M4 (only with a matching receiver). Always process dry L/R
 * pairs together, in order. R may be stored as the residual from L, then
 * reconstructed as int16(residual + ((signed16(L)*gain)>>7)). Five Q7
 * gains occupy bytes 9,24,25,26,27. Both FX returns use ordinary S3M3
 * coding. The receiver verifies the entire group including gains and mode.
 * One producer at a time owns all 29 packets (4-byte aligned) until
 * finish. Start with offset 32 and pass each returned offset to the next
 * channel range in order, then write the frame metadata and CRC once.
 */
#pragma once
#include "../../app/store.h"

_Static_assert(GB_BLOCK==64 && GB_NTRACK>=7,"S3M3 bus layout");

_Static_assert(sizeof(float)==4 && __FLT_MANT_DIG__==24 && __FLT_MAX_EXP__==128,
               "S3M3 requires binary32");
_Static_assert(__BYTE_ORDER__==__ORDER_LITTLE_ENDIAN__, "S3M3 little-endian packing");

typedef uint32_t usb_ll_dword __attribute__((may_alias));
typedef uint16_t usb_ll_word __attribute__((may_alias));

static inline void usb_ll_le32(uint8_t *p,uint32_t x)
{
    *(usb_ll_dword *)(void *)p=x;
}

/* Work in unsigned registers and narrow only at the store and after the OR.
 * The low half is the zigzag of the delta modulo 65536, including wraps. */
static inline uint32_t usb_ll_zig(uint32_t x,uint32_t prev)
{
    uint32_t d=x-prev;
    return (d<<1)^(0u-((d>>15)&1u));
}

/* Fast path for finite |x| < 1. Preserve the existing clipping and NaN
 * rules, including both signs of infinity. A one-bit shift drops the
 * binary32 sign bit. The bounds are the shifted encodings of 1 and inf. */
static inline uint32_t usb_ll_pcm(float x)
{
    union { float f; uint32_t u; } bits={x};
    if (__builtin_expect((bits.u<<1)<0x7f000000u,1))
        return (uint32_t)(int)(x*32768.f);
    return (bits.u<<1)>0xff000000u ? 0 : (uint16_t)(32767+(bits.u>>31));
}

/* Channel-major, little endian, LSB first. Each channel begins at the next
 * byte. Width 0 stores one constant, 1..15 store a seed + 63 zigzag deltas,
 * 16 stores the original 64 PCM words. Header, payload and padding use the
 * same CRC as SLOOP projects, with bytes 28..31 zero during calculation. */
static __attribute__((noinline)) unsigned usb_ll_channels(uint8_t *dst,const gb_bus *b,unsigned start,unsigned end,unsigned off,unsigned side)
{
    /* Reuse the tail as one channel of staging, including for the last
     * channel. Its latest output start is 32+13*128=1696, safely behind
     * the staging area at 1728. Each iteration reads before it writes. */
    /* For dry pairs offset after channel 9 is <=32+10*128=1312.
     * Therefore 1472..1599 is free for 64 left words, 1600..1727 for right
     * residual codes, and 1728..1855 for the current channel. Once wet,
     * left and right scratch are dead. Start/end always at pair boundaries. */
    typedef int16_t left_word __attribute__((may_alias));
    left_word *left=(left_word *)(void *)(dst+1472);
    usb_ll_word *aux=(usb_ll_word *)(void *)(dst+1600);
    uint8_t *p=dst+off;
    for (unsigned ch=start; ch<end; ch++) {
        int t=ch/2;
        if (t<5) t=st_pos[t];
        const float *in=(ch&1?b->r:b->l)[t];
        usb_ll_word *codes=(usb_ll_word *)(void *)(dst+1728);
        uint32_t prev=usb_ll_pcm(in[0]);
        codes[0]=(uint16_t)prev;
        unsigned mask=0;
        if (side && ch<10 && (ch&1u)) {
            /* Positive gains in Q7. Division is truncation toward zero.
             * Logical >> after modulo-2^32 product is identical to SAR
             * modulo 2^16. No signed overflow at -32768 or 32767. */
            int l=left[0],r=(int16_t)prev;
            int q=l?(r*128+l/2)/l:0;
            unsigned g=(unsigned)(q<0?0:q>255?255:q);
            uint32_t last=prev-(((unsigned)l*g)>>7);
            aux[0]=(uint16_t)last;
            unsigned m=0;
            for (int n=1; n<64; n++) {
                uint32_t x=usb_ll_pcm(in[n]);
                unsigned z=usb_ll_zig(x,prev);
                codes[n]=(uint16_t)z;
                mask|=z;
                prev=x;
                uint32_t y=x-(((unsigned)left[n]*g)>>7);
                unsigned v=usb_ll_zig(y,last);
                aux[n]=(uint16_t)v;
                m|=v;
                last=y;
            }
            /* OR masks compare monotonically by width. A tie on actual
             * width can also use residual, never more bits than dry PCM. */
            if ((uint16_t)m < (uint16_t)mask) {
                codes=aux; mask=m;
            } else g=0;
            dst[ch==1?9:23+(ch>>1)]=(uint8_t)g;
        } else if (side && ch<10) {
            /* Cache exact PCM16 before the delta, not the source float.
             * Keep this store out of the loop for legacy and wet channels. */
            left[0]=(int16_t)prev;
#if defined(__clang__)
#pragma clang loop unroll_count(2)
#endif
            for (int n=1; n<64; n++) {
                uint32_t x=usb_ll_pcm(in[n]);
                left[n]=(int16_t)x;
                unsigned z=usb_ll_zig(x,prev);
                codes[n]=(uint16_t)z;
                mask|=z;
                prev=x;
            }
        } else {
#if defined(__clang__)
#pragma clang loop unroll_count(2)
#endif
            for (int n=1; n<64; n++) {
                uint32_t x=usb_ll_pcm(in[n]);
                unsigned z=usb_ll_zig(x,prev);
                codes[n]=(uint16_t)z;
                mask|=z;
                prev=x;
            }
        }
        mask&=65535u;
        unsigned width=mask ? 32u-(unsigned)__builtin_clz(mask) : 0;
        dst[10+ch]=(uint8_t)width;
        prev=codes[0];
        *p++=(uint8_t)prev;
        *p++=(uint8_t)(prev>>8);
        if (!width) continue;
        /* Only an incompressible stream must undo the deltas. Staging
         * each zigzag code once keeps the more common pack loop small. */
        if (width==16) {
            for (int n=1; n<64; n++) {
                unsigned z=codes[n];
                prev+=((z>>1)^(0u-(z&1u)));
                *p++=(uint8_t)prev;
                *p++=(uint8_t)(prev>>8);
            }
            continue;
        }
        unsigned bits=0,avail=0;
        /* Fold the high seed byte back into the accumulator for odd p.
         * This aligns every 16-bit store. At most 15 pending bits plus
         * a 15-bit delta fit in one register and need at most one store. */
        if ((uintptr_t)p&1u) {
            p--;
            bits=*p;
            avail=8;
        }
        const usb_ll_word *q=codes+1;
        usb_ll_word *out=(usb_ll_word *)(void *)p;
        /* 63 deltas make nine groups of seven. Keep the dependent
         * shifts in order and amortize the counted branch on AC791N. */
#if defined(__clang__)
#pragma clang loop unroll_count(7)
#endif
        for (int n=63; n; --n) {
            bits|=(unsigned)*q++<<avail;
            avail+=width;
            if (avail>=16) {
                *out++=(uint16_t)bits;
                bits>>=16;
                avail-=16;
            }
        }
        p=(uint8_t *)(void *)out;
        if (avail) *p++=(uint8_t)bits;
        if (avail>8) *p++=(uint8_t)(bits>>8);
    }
    return (unsigned)(p-dst);
}

static __attribute__((noinline)) unsigned usb_ll_finish(uint8_t *dst,uint32_t first_frame,unsigned off,unsigned side)
{
    usb_ll_le32(dst,first_frame);
    usb_ll_le32(dst+4,side?0x344d3353u:0x334d3353u);
    if (!side) { dst[9]=0; usb_ll_le32(dst+24,0); }
    usb_ll_le32(dst+28,0);
    uint8_t *p=dst+off;
    unsigned packets=(off+63u)/64u;
    dst[8]=(uint8_t)packets;
    /* The packet end is word-aligned. At most three byte stores
     * precede the aligned part, including the zero-padding case. */
    while ((uintptr_t)p&3u) *p++=0;
    while (p<dst+packets*64u) { usb_ll_le32(p,0); p+=4; }
    /* Exactly crc32_ieee(0,dst,packets*64). XOR four bytes into the
     * reflected CRC before taking four steps with the existing table. */
    const uint32_t *table=crc32_table();
    const usb_ll_dword *words=(const usb_ll_dword *)(const void *)dst;
    uint32_t crc=~0u;
    /* Two words per iteration, without extra lookup tables. */
#if defined(__clang__)
#pragma clang loop unroll_count(2)
#endif
    for (unsigned i=0;i<packets*16u;i++) {
        crc^=words[i];
        crc=table[crc&255]^(crc>>8);
        crc=table[crc&255]^(crc>>8);
        crc=table[crc&255]^(crc>>8);
        crc=table[crc&255]^(crc>>8);
    }
    usb_ll_le32(dst+28,~crc);
    return packets;
}

static __attribute__((noinline)) unsigned usb_lossless_encode(uint8_t *dst,const gb_bus *b,uint32_t first_frame,unsigned side)
{
    return usb_ll_finish(dst,first_frame,usb_ll_channels(dst,b,0,14,32,side),side);
}
