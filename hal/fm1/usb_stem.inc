/* SPDX-License-Identifier: GPL-3.0-only
 * USB S3M1/S3M2/S3M3. The renderer publishes only whole packets (S3M1)
 * or groups (S3M2/S3M3). Slots remain owned by the producer until publication
 * and by DMA until ACK. One S3M1 slot is reserved for a partial packet. */
#include "usb_stem.h"

enum { ST_IDLE, ST_WAIT, ST_RUN, ST_BUSY, ST_DRAIN };
/* fw/main.c POS, in RAM here because the render must also run with XIP off. */
static const uint8_t st_pos[5] = { 0, 1, 2, 4, 3 };
typedef struct __attribute__((may_alias)) {
    uint32_t first;
    int16_t frame[3][10];
} stem_packet;
enum { ST_N = STEM_SCRATCH / sizeof(stem_packet) };
_Static_assert(sizeof(stem_packet) == 64 && ST_N == 128, "S3M1: 3 frames per FS bulk packet");
#ifdef S3_WET
#include "usb_ima.h"
/* S3M2. Keep a whole 12-packet group until its final USB ACK. A missing
 * group cannot affect the ADPCM state at the start of the next one. */
enum { WET_FRAMES = 34, WET_PACKETS = 12, WET_GROUPS = 10 };
typedef struct __attribute__((may_alias)) {
    uint32_t first;
    uint8_t initial[12];               /* DL, DR, RL, RR: LE16 predictor, index */
    struct { int16_t dry[10]; uint8_t wet[2]; } frame[WET_FRAMES];
    uint32_t reserved;
} wet_group;
_Static_assert(sizeof(wet_group) == WET_PACKETS * 64, "S3M2: 34 frames in 12 FS packets");
_Static_assert(WET_GROUPS * sizeof(wet_group) + USB_IMA_SCRATCH <= STEM_SCRATCH, "S3M2 ring");
#endif
static struct {
    uint32_t signature;
    volatile uint8_t state;
    uint8_t eng[5];
    uint16_t bpm10;
    volatile uint32_t frames;
    uint32_t rate_millihz;
} st_info = { .signature = 0x314D3353u, .rate_millihz = 44117647u };
_Static_assert(sizeof st_info == 20, "S3M1 status");
static struct {
    stem_packet *ring;
    volatile uint32_t r, w;
    uint32_t since;
    uint8_t partial, tx;
#ifdef S3_WET
    volatile uint8_t wet;               /* 0 dry, 1 wet IMA, 2 PCM, 3 PCM + stereo predictor */
    uint8_t piece, drop;
#ifdef S3_LOSSLESS
    uint16_t serviced;                 /* low TIMER0 ticks at end of the last EP2 service */
#endif
#endif
} st;
#ifdef S3_WET
static inline void *st_ima(void) { return &st.ring[WET_GROUPS * WET_PACKETS]; }
int stem_wet(void) { return st.wet && st_info.state == ST_RUN; }
#ifdef S3_LOSSLESS
#define ST_IMA (st.wet == 1)
#else
#define ST_IMA st.wet
#endif
#endif
static inline const stem_packet *st_next_packet(void)
{
#ifdef S3_WET
    if (ST_IMA) return &st.ring[(st.r % WET_GROUPS) * WET_PACKETS + st.piece];
#endif
    return &st.ring[st.r & (ST_N - 1u)];
}
static inline void st_next_ack(void)
{
#ifdef S3_WET
    if (ST_IMA) {
        if (++st.piece < WET_PACKETS) return;
        st.piece = 0;
    }
#endif
    st.r++;
}

/* Only the foreground and its USB interrupt share this queue. */
#if defined(HOST)
#define ST_ENTER()
#define ST_LEAVE()
#define ST_COLD
#define st_irq(on) ((void)0)
#define ST_NOW() 0u
#else
#define ST_ENTER() irq_off()
#define ST_LEAVE() irq_on()
#define ST_COLD __attribute__((section(".xtext.usb")))
#define ST_NOW() irq_ticks()
#endif
int stem_active(void) { unsigned s = st_info.state; return s == ST_RUN || s == ST_DRAIN; }
ST_COLD int stem_requested(void) { return st_info.state == ST_WAIT; }
ST_COLD void stem_start(void *scratch, const gb_sound *s, float bpm)
{
    if (st_info.state != ST_WAIT) return;
    ST_ENTER();
    if (st_info.state == ST_WAIT) {
        if (!scratch) st_info.state = ST_BUSY;
        else {
            st.ring = scratch;
            st.w = st.r = st.partial = st.tx = 0;
#ifdef S3_WET
            st.piece = st.drop = 0;
            if (ST_IMA) usb_ima_init(st_ima());
#endif
            st_info.bpm10 = (uint16_t)(bpm * 10.0f + 0.5f);
            for (int t = 0; t < 5; t++) st_info.eng[t] = (uint8_t)s->trk[st_pos[t]].patch.engine;
            st.since = ST_NOW();
            st_info.state = ST_RUN;
            st_irq(1);
#if defined(S3_LOSSLESS) && !defined(HOST)
            st.serviced = (uint16_t)time_ticks();
#endif
        }
    }
    ST_LEAVE();
}
static void st_reset(void)
{
    if (stem_active()) st_irq(0);
    st_info.state = ST_IDLE;
}
void stem_stop(void)
{
    ST_ENTER();
    st_reset();
    ST_LEAVE();
}
static int st_control(unsigned command, int stereo, int wet)
{
#ifdef S3_WET
    /* A probe on either request ID may observe a busy interface. Never
     * let a legacy STOP abort an ongoing seven-pair take or vice versa. */
    if (command && (stem_active() || st_info.state == ST_WAIT) && wet != st.wet) return 0;
#ifdef S3_LOSSLESS
    st_info.signature = 0x314D3353u + ((uint32_t)wet << 24);
#else
    st_info.signature = wet ? 0x324D3353u : 0x314D3353u;
#endif
    if (command == 1 && !stem_active()) st.wet = (uint8_t)wet;
#else
    (void)wet;
#endif
    if (command == 1 && !stem_active()) {
        st.since = ST_NOW();
        /* A pending take has no accepted frames, even after a format change. */
        st_info.frames = 0;
        st_info.state = stereo ? ST_BUSY : ST_WAIT;
    } else if (command == 2) {
        if (st_info.state == ST_RUN) st_info.state = ST_DRAIN;
        else st_reset();
    }
    return 1;
}
static inline int16_t st_pcm(float x)
{
    if (x >= 1.f) return 32767;
    if (x <= -1.f) return -32768;
    return x == x ? (int16_t)(x * 32768.f) : 0;
}
#ifdef S3_LOSSLESS
#include "usb_lossless.h"
/* USB stereo alt 1 and multitrack exclude one another. This fallback area
 * belongs to the foreground. Even if a reset arrives during encoding,
 * EP4 will not read its ring until the next foreground usb_audio_put()
 * re-primes it and sets ua.go. EP2 DMA reads only complete groups in sbuf. */
#ifdef HOST
static uint32_t st_stage[512];   /* twin has no UAC driver */
#else
#define st_stage ua_ring
#endif
enum { ST_MAX_PACKETS = 29 };
_Static_assert(GB_BLOCK == 64 && sizeof st_stage >= ST_MAX_PACKETS * 64u, "S3M3 staging");
static uint8_t *st_target(uint32_t w)
{
    uint32_t slot = w & (ST_N - 1u), end = ST_N - slot;
    /* Reserve space for the encoder's entire working extent, including
     * its temporary codes, not just the eventual packet count. An ACK
     * can only grow this free range. No byte becomes DMA-visible until
     * stem_audio publishes st.w after the completed group's CRC. */
    if (end >= ST_MAX_PACKETS && w - st.r <= ST_N - ST_MAX_PACKETS)
        return (uint8_t *)(void *)&st.ring[slot];
    return (uint8_t *)(void *)st_stage;
}
static uint8_t *st_dst;
/* A mailbox request is the ownership handoff. Freeze all input from USB
 * on CPU0. st_end is either 0 (serial), 52..1312 (dry prefix length) or
 * 1..29 (whole group, including wet and CRC). No packet published yet. */
static unsigned st_end, st_side;
static uint32_t st_first;
uint8_t *stem_dry_target(void)
{
    if (st_info.state != ST_RUN || st.wet < 2) return 0;
    st_first = st_info.frames;
    st_side = st.wet == 3;
    return st_dst = st_target(st.w);
}
/* CPU1: never consult the moving queue pointers or USB state here. */
void stem_dry_encode(uint8_t *dst, const gb_bus *b)
{
    st_end = usb_ll_channels(dst, b, 0, 10, 32, st_side);
}
static unsigned st_tail(uint8_t *dst, const gb_bus *b, unsigned off)
{
    return usb_ll_finish(dst, st_first, usb_ll_channels(dst, b, 10, 14, off, st_side), st_side);
}
void stem_wet_encode(uint8_t *dst, const gb_bus *b)
{
    unsigned off = st_end;
    if (off >= 52 && off <= 1312) st_end = st_tail(dst, b, off);
}
void stem_dry_abort(void) { st_end = 0; }
static uint32_t st_lossless(const gb_bus *b, uint32_t f, uint32_t w, unsigned off, unsigned side)
{
    /* Keep the original reservation even when ACKs have since freed enough
     * room for a direct write. The dry prefix lives only at this address. */
    uint8_t *buf = off ? st_dst : st_target(w);
    uint32_t packets = !off ? usb_lossless_encode(buf, b, f, side)
                            : off <= ST_MAX_PACKETS ? off : st_tail(buf, b, off);
    if (buf != (uint8_t *)(void *)st_stage) return w + packets;
    uint32_t slot = w & (ST_N - 1u), end = ST_N - slot;
    /* The group may still fit after compression or after more ACKs.
     * Stage it first to handle split and nearly-full rings exactly. */
    /* Never publish a prefix. A whole missing 64-frame group is explicit
     * in the next first_frame or STOP count, regardless of its wire size. */
    if (packets > ST_N - (w - st.r)) return w;
    if (packets > end) {
        memcpy(&st.ring[slot],buf,end * 64u);
        memcpy(st.ring,buf + end * 64u,(packets - end) * 64u);
    } else memcpy(&st.ring[slot],buf,packets * 64u);
    return w + packets;
}
#endif
void stem_audio(const gb_bus *b)
{
#ifdef S3_LOSSLESS
    /* Consume once, even on STOP, reset, or a new pending request. */
    unsigned off = st_end;
    st_end = 0;
    if (off > ST_MAX_PACKETS && (off < 52 || off > 1312)) off = 0;
#endif
#ifdef S3_WET
    /* A stop and a new request can arrive while this block is being
     * packed. Only the foreground can grant that next request. */
    int wet = st.wet;
#endif
    if (st_info.state != ST_RUN) return;
    uint32_t w = st.w, f = st_info.frames, part = st.partial;
#ifdef S3_LOSSLESS
    if (wet >= 2) {
        w = st_lossless(b, f, w, off, wet == 3);
        f += GB_BLOCK;
    } else
#endif
    for (unsigned n = 0; n < GB_BLOCK; n++) {
        stem_packet *p = &st.ring[w & (ST_N - 1u)];
        int16_t *d;
#ifdef S3_WET
        if (wet) {
            wet_group *g = &((wet_group *)(void *)st.ring)[w % WET_GROUPS];
            if (!part) {
                st.drop = w - st.r >= WET_GROUPS;
                if (!st.drop) {
                    g->first = f; g->reserved = 0;
                    usb_ima_header(st_ima(),g->initial);
                }
            }
            /* An in-flight group is immutable, even when packets 0..10
             * have already been acknowledged. Skip the entire new group. */
            if (st.drop) goto advance;
            d = g->frame[part].dry;
            usb_ima_frame(st_ima(),g->frame[part].wet,st_pcm(b->l[5][n]),st_pcm(b->r[5][n]),
                          st_pcm(b->l[6][n]),st_pcm(b->r[6][n]));
        } else
#endif
        d = p->frame[part];
        for (int t = 0; t < 5; t++) {
            d[t * 2] = st_pcm(b->l[st_pos[t]][n]);
            d[t * 2 + 1] = st_pcm(b->r[st_pos[t]][n]);
        }
#ifdef S3_WET
advance:
        if (wet) {
            if (++part == WET_FRAMES) {
                part = 0;
                f += WET_FRAMES;
                w += !st.drop;
            }
        } else
#endif
        if (++part == 3) {
            part = 0;
            p->first = f;
            f += 3;
            /* Full: discard just this packet. The gap is visible even
             * at STOP, so a receiver can insert identical silence on all
             * five tracks, never shorten one or replay an old frame. */
            if (w - st.r < ST_N - 1u) w++;
        }
    }
    /* A STOP can have frozen the write pointer during the conversion.
     * Release the queue only here. Foreground reuse cannot race the tail. */
    ST_ENTER();
    if (st_info.state == ST_RUN) { st.partial = (uint8_t)part; st_info.frames = f; st.w = w; }
    ST_LEAVE();
}

#ifdef HOST
void stem_host_request(void) { st_control(1, 0, 0); }
#ifdef S3_LOSSLESS
void stem_host_lossless_request(void) { st_control(1, 0, 2); }
void stem_host_side_request(void) { st_control(1, 0, 3); }
#endif
#ifdef S3_WET
void stem_host_wet_request(void) { st_control(1, 0, 1); }
void stem_host_stop(void) { st_control(2, 0, st.wet); }
#else
void stem_host_stop(void) { st_control(2, 0, 0); }
#endif
int stem_host_packet(uint8_t dst[64])
{
    if (!stem_active()) return 0;
    if (st.r == st.w) {
        if (st_info.state == ST_DRAIN) st_reset();
        return 0;
    }
    memcpy(dst, st_next_packet(), 64);
    st_next_ack();
    return 1;
}
#endif
