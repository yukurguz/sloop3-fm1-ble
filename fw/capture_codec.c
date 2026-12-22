/* SPDX-License-Identifier: GPL-3.0-only
 * Wireless scratch recording. Fixed work per stereo sample, no waiting or
 * allocation on the audio path. Keep the live sound and master untouched.
 */
#include "capture_codec.h"

/* scipy.signal.ellip(6, .20, 50, .72/3, output='sos'), rounded to float.
 * Rows are b0 b1 b2 a1 a2. Filter before the 3:1 decimator. */
struct codec_tables {
    float sos[3][5];
    int16_t step[89];
    int8_t change[8];
};
static const struct codec_tables capture_map = {
    {
        { 0x1.3ce510p-7f, 0x1.219b28p-7f, 0x1.3ce510p-7f,-0x1.5a3148p+0f,0x1.003f0cp-1f },
        { 1.0f,-0x1.92d6bap-1f,1.0f,-0x1.59bd32p+0f,0x1.742e44p-1f },
        { 1.0f,-0x1.21a066p+0f,1.0f,-0x1.60d7bep+0f,0x1.d8b1a8p-1f }
    },
    {
        7,8,9,10,11,12,13,14,16,17,19,21,23,25,28,31,34,37,41,45,50,55,60,66,73,80,88,
        97,107,118,130,143,157,173,190,209,230,253,279,307,337,371,408,449,494,544,598,658,724,
        796,876,963,1060,1166,1282,1411,1552,1707,1878,2066,2272,2499,2749,3024,3327,3660,4026,
        4428,4871,5358,5894,6484,7132,7845,8630,9493,10442,11487,12635,13899,15289,16818,
        18500,20350,22385,24623,27086,29794,32767
    },
    { -1,-1,-1,-1,2,4,6,8 }
};

union packet { uint32_t ordinal; uint8_t data[CAPTURE_PACKET_BYTES]; };
struct capture_state {
    float z[3][2];
    uint32_t count;
    int16_t pred;
    uint8_t index, phase, n;
    uint8_t rd, wr, used, drop, gap, checked;
    struct codec_tables table;
    union packet q[CAPTURE_QUEUE_SLOTS];
};
_Static_assert(sizeof(struct capture_state) <= CAPTURE_SCRATCH, "capture scratch");
_Static_assert(10 + (CAPTURE_PACKET_FRAMES-1)/2 + 2 == CAPTURE_PACKET_BYTES, "IMA packet");
static struct capture_state *active;

void capture_init(void *scratch)
{
    active = 0;
    if (!scratch || ((uintptr_t)scratch & 3u)) return;
    struct capture_state *s = scratch;
    /* The packet data will be fully written before first use. No need
     * to zero the queue or let an XIP lookup escape onto the audio path. */
    for (unsigned i=0; i<__builtin_offsetof(struct capture_state,table); i++)
        ((uint8_t *)s)[i] = 0;
    for (unsigned i=0; i<sizeof capture_map; i++)
        ((uint8_t *)&s->table)[i] = ((const uint8_t *)&capture_map)[i];
    active = s;
}

static int16_t clip(int v) { return v>32767 ? 32767 : v< -32768 ? -32768 : (int16_t)v; }
static void wr16(uint8_t *p, uint32_t v) { p[0]=(uint8_t)v; p[1]=(uint8_t)(v>>8); }

/* The IMA predictor and index are independent of queue availability.
 * A stalled receiver loses its missing interval, never any later samples. */
static unsigned ima(struct capture_state *s, int sample)
{
    int d = sample - s->pred;
    unsigned code=0;
    if (d<0) { code=8; d=-d; }
    int step=s->table.step[s->index], inc=step>>3;
    if (d>=step) { code|=4; d-=step; inc+=step; }
    step>>=1;
    if (d>=step) { code|=2; d-=step; inc+=step; }
    step>>=1;
    if (d>=step) { code|=1; inc+=step; }
    s->pred=clip(s->pred + (code&8 ? -inc : inc));
    int i=s->index + s->table.change[code&7];
    s->index=(uint8_t)(i<0 ? 0 : i>88 ? 88 : i);
    return code;
}

void capture_push(const int32_t *pcm)
{
    struct capture_state *s=active;
    if (!s) return;
    for (int i=0; i<64; i++,pcm+=2) {
        float x=(float)(((pcm[0]>>8)+(pcm[1]>>8))/2);
        for (int k=0; k<3; k++) {
            const float *p=s->table.sos[k];
            float *a=s->z[k];
            float w=p[0]*x + a[0];
            a[0]=p[1]*x - p[3]*w + a[1];
            a[1]=p[2]*x - p[4]*w;
            x=w;
        }
        if (s->phase) { s->phase--; continue; }
        s->phase=2;
        int sample=clip((int)x);
        union packet *pkt=s->q+s->wr;
        if (!s->n) {
            s->pred=(int16_t)sample;
            s->drop=s->used==CAPTURE_QUEUE_SLOTS;
            if (!s->drop) {
                pkt->ordinal=s->count;
                wr16(pkt->data+6,(uint16_t)sample);
                pkt->data[8]=s->index;
                pkt->data[9]=s->gap;
                s->gap=0;
            }
        } else {
            unsigned code=ima(s,sample);
            if (!s->drop) {
                unsigned j=s->n-1;
                uint8_t *p=pkt->data+10+j/2;
                if (j&1) *p|=(uint8_t)(code<<4);
                else *p=(uint8_t)code;
            }
        }
        if (++s->n==CAPTURE_PACKET_FRAMES) {
            s->n=0;
            s->count++;
            if (s->drop) s->gap=1;
            else {
                if (++s->wr==CAPTURE_QUEUE_SLOTS) s->wr=0;
                s->used++;
            }
        }
    }
}

/* Format the timestamp and checksum once on the consumer side. */
const uint8_t *capture_peek(void)
{
    struct capture_state *s=active;
    if (!s || !s->used) return 0;
    union packet *pkt=s->q+s->rd;
    uint8_t *p=pkt->data;
    if (!s->checked) {
        uint32_t seq=pkt->ordinal, first=seq*CAPTURE_PACKET_FRAMES;
        wr16(p,seq); wr16(p+2,first); wr16(p+4,first>>16);
        uint16_t check=65535;
        for (unsigned j=0; j<CAPTURE_PACKET_BYTES-2; j++) {
            check^=(uint16_t)(p[j]<<8);
            for (int k=0; k<8; k++)
                check=(uint16_t)((check<<1)^((check&0x8000)?0x1021:0));
        }
        wr16(p+CAPTURE_PACKET_BYTES-2,check);
        s->checked=1;
    }
    return p;
}
void capture_pop(void)
{
    struct capture_state *s=active;
    if (s && s->used) {
        if (++s->rd==CAPTURE_QUEUE_SLOTS) s->rd=0;
        s->used--;
        s->checked=0;
    }
}
uint32_t capture_count(void) { return active ? active->count : 0; }
