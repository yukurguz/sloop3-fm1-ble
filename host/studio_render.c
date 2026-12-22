/* SPDX-License-Identifier: GPL-3.0-only
 * Private, headless instance of the SLOOP instrument. No hardware HAL or
 * flash image, no MIDI, no real-time deadline, no editing of the input.
 * Compile this TU with function/data sections and hidden visibility.
 * Keep the two voice partitions in the same order as the FM-1. */
#include "studio_render.h"
#include <stdatomic.h>
#include <string.h>
#include <math.h>
#include "../engine/drum.h"
static int tw_quiet_half;
#include "../fw/main.c"

_Static_assert(GB_BLOCK==STUDIO_BLOCK && SEQ_NTRK==5, "studio format");
static atomic_flag studio_busy=ATOMIC_FLAG_INIT;
static _Alignas(8) uint8_t bank_data[191190];
static int16_t frame_data[GB_BLOCK][STUDIO_CHANNELS];
static int bank_missing;
void studio_reset_voice(void);
void studio_reset_wheel(void);
void studio_reset_phys(void);
void studio_reset_grain(void);
void studio_reset_fm6(void);

/* Synchronous substitutes for the platform services used by render_block. */
static uint64_t tw_ns_now(void) { return 0; }
uint32_t time_ticks(void) { return blk_t; }
int flash_xip_on(void) { return 1; }
/* load_after never applies HOME settings when midi_kept is set. Keep
 * these unreachable platform references local to the renderer target. */
void ui_theme(int i) { (void)i; }
void ui_theme_own(const uint16_t c[5],uint16_t bg) { (void)c; (void)bg; }
const uint8_t vis_from12[12]={0};
int panel_map(const uint8_t b[14],const uint8_t e[7],const int8_t d[7])
{ (void)b; (void)e; (void)d; return 0; }
void usb_audio_rate(int mode) { (void)mode; }
int flash_read(uint32_t a,void *d,uint32_t n) { (void)a; (void)d; (void)n; return -1; }
int flash_erase_start(uint32_t a) { (void)a; return -1; }
int flash_program_start(uint32_t a,const void *s,uint32_t n)
{ (void)a; (void)s; (void)n; return -1; }
int flash_busy(void) { return 0; }
int usb_midi_ready(void) { return 0; }
int usb_midi_put(const uint8_t p[4]) { (void)p; return 0; }
void capture_push(const int32_t *samples) { (void)samples; }
int cpu1_run(cpu1_fn fn, uint32_t arg) { fn(arg); return 1; }
int cpu1_wait(uint32_t us) { (void)us; return 0; }
void cpu1_stop(void) {}
int stem_wet(void) { return 1; }

static int16_t pcm16(float x)
{
    if (x>=1.f) return 32767;
    if (x<=-1.f) return -32768;
    return x==x ? (int16_t)(x*32768.f) : 0;
}
static int external(const gb_patch *patch)
{
    int k=gb_ev(patch,0);
    switch (patch->engine) {
        case ENG_DRUM: return k>=GB_KIT_USR || (k<GB_KIT_SAMPLED && !smp_bank_ok());
        case ENG_SAMPLE: case ENG_GRAIN: return k>=smp_nsets() || !smp_bank_ok();
        case ENG_SLICE: return k!=0 || !smp_bank_ok();
        case ENG_FM6: return gb_ev(patch,7)>=FM6_NFACTORY;
        default: return 0;
    }
}
void stem_audio(const gb_bus *b)
{
    for (int i=0;i<7;i++) {
        int t=i<5 ? POS[i] : i;
        if (i<5 && external(&S.trk[t].patch)) bank_missing=1;
        for (int n=0;n<GB_BLOCK;n++) {
            frame_data[n][2*i]=pcm16(b->l[t][n]);
            frame_data[n][2*i+1]=pcm16(b->r[t][n]);
        }
    }
}
void usb_audio_put(const int32_t *lr, uint32_t frames)
{
    for (unsigned n=0;n<frames;n++) for(int ch=0;ch<2;ch++) {
        int v=(lr[2*n+ch]+128)>>8; /* same rounding as UAC pk16 */
        frame_data[n][14+ch]=(int16_t)(v>32767 ? 32767 : v< -32768 ? -32768 : v);
    }
}

int studio_samples(const uint8_t *bank,unsigned bytes)
{
    if (atomic_flag_test_and_set(&studio_busy)) return STUDIO_BUSY;
    int status=STUDIO_OK;
    if (!bank && !bytes) smp_bank_set(0);
    else if (!bank || bytes!=sizeof bank_data || crc32_ieee(0,bank,bytes)!=0xc8b143dau)
        status=STUDIO_EXTERNAL_BANK;
    else {
        memcpy(bank_data,bank,bytes);
        smp_bank_set(bank_data);
        if (!smp_bank_ok()) status=STUDIO_EXTERNAL_BANK;
    }
    atomic_flag_clear(&studio_busy);
    return status;
}

static int prepare(const uint8_t *src,unsigned length, unsigned bars, unsigned tail, studio_info *info)
{
    if (!src || !length || length>STORE_PMAX || project_check(src,length)) return STUDIO_INVALID;
    unsigned song=bars>>31;
    bars &= ~STUDIO_SONG;
    if (bars>STUDIO_MAX_BARS || tail>STUDIO_MAX_TAIL) return STUDIO_RANGE;
    /* A previous interrupted render may have held parameter locks. */
    memset(mix_held,0,sizeof mix_held);
    memset(&PS,0,sizeof PS);
    memset(&Q,0,sizeof Q);
    memset(&lb,0,sizeof lb);
    memset(&A,0,sizeof A); A.trk=-1; A.rnd=0x9e3779b9u;
    memset(&MC,0,sizeof MC); MC.out=MIDI_OUT_OFF; MC.sync=MIDI_SYNC_INT;
    midi_kept=1; live_loading=1; live_on=0;
    capture_mode=CAP_STEMS; two=1; hs[HS_CORE2]=1;
    gb_blocks=0; gb_flash_ok=1; dly_div=6; blk_t=0; bank_missing=0;
    lsb=60; rate_hz=(float)AUDIO_RATE_NUM/AUDIO_RATE_DEN;
    studio_reset_voice(); studio_reset_wheel(); studio_reset_phys(); studio_reset_grain(); studio_reset_fm6();
    snd_init(&S,fxmem,pmem);
    S.mix_gain=2.f;
    seq_init(&Q,rate_hz,92.f,&HIST);
    Q.note_on=sq_on; Q.note_off=sq_off; Q.locks=sq_locks; Q.switched=sq_switched;
    project_extra x={.ps=&PS,.keep=keep};
    if (project_load(&Q,&S,&x,src,length)) return STUDIO_INVALID;
    if (x.tex[0]>=7 && x.tex[0]!=255 && x.tex[1]) return STUDIO_EXTERNAL_BANK;
    for (int t=0;t<NTRK;t++)
        if (x.preset16[t]!=0xffff && (x.preset16[t]&0x7fff)>=US_BASE) return STUDIO_EXTERNAL_BANK;
    load_after(&x);
    float gain=512.f*(1.f/1023.f);
    sm_jump(&S.master,.5f*gain*gain);
    sm_jump(&S.dly_time,rate_hz*60.f/Q.bpm*(float)DIV[dly_div].b24*(1.f/24.f));
    S.usb_full=0; S.lowcut=0;
    if (!bars && Q.song_n && Q.song_len) song=1;
    if (song && (!Q.song_n || !Q.song_len)) return STUDIO_INVALID;
    seq_song_play_from(&Q,song,0);
    if (!bars) bars=song ? Q.song_len : (seq_loop_ticks(&Q)+SEQ_BAR-1)/SEQ_BAR;
    if (!bars || bars>STUDIO_MAX_BARS) return STUDIO_RANGE;
    float ticks=Q.bpm*4.f*(float)SEQ_TPS/60.f/rate_hz;
    unsigned inc=(uint32_t)(ticks*65536.f+.5f)*GB_BLOCK;
    if (!inc) return STUDIO_INVALID;
    uint64_t blocks=(((uint64_t)bars*SEQ_BAR<<16)+inc-1u)/inc;
    uint64_t full=blocks+(tail+GB_BLOCK-1)/GB_BLOCK;
    if (full*GB_BLOCK>UINT32_MAX/4u-16u) return STUDIO_RANGE;
    info->song=song; info->bars=bars; info->bpm10=(unsigned)(Q.bpm*10.f+.5f);
    info->music_frames=(unsigned)(blocks*GB_BLOCK);
    info->total_frames=(unsigned)(full*GB_BLOCK);
    /* Let smoothing and the feedback graph settle with no transport.
     * Preroll is never reported or written to the user's tracks. */
    int32_t scratch[GB_BLOCK*2];
    for (int n=0;n<80;n++) render_block(scratch);
    seq_play(&Q,1);
    ps_follow();
    for (int i=0;i<5;i++) {
        const gb_patch *patch=&S.trk[POS[i]].patch;
        if (external(patch)) return STUDIO_EXTERNAL_BANK;
        info->engine[i]=patch->engine;
    }
    return STUDIO_OK;
}
int studio_render(const uint8_t *src,unsigned length,unsigned bars,unsigned tail,
                  studio_emit emit,void *ctx,studio_info *info)
{
    if (!emit || !info) return STUDIO_INVALID;
    if (atomic_flag_test_and_set(&studio_busy)) return STUDIO_BUSY;
    memset(info,0,sizeof *info);
    int rc=prepare(src,length,bars,tail,info);
    if (!rc && emit(ctx,0,0)) rc=STUDIO_CANCELLED;
    for (uint32_t f=0; !rc && f<info->total_frames; f+=GB_BLOCK) {
        if (f==info->music_frames) {
            live_bar_cancel(&lb);
            seq_play(&Q,0);
        }
        if (Q.playing && !lb.left && Q.tick/SEQ_BAR+1==info->bars) live_bar_arm(&lb,&Q);
        int32_t mix[GB_BLOCK*2];
        render_block(mix);
        if (bank_missing) rc=STUDIO_EXTERNAL_BANK;
        else if (emit(ctx,&frame_data[0][0],GB_BLOCK)) rc=STUDIO_CANCELLED;
    }
    atomic_flag_clear(&studio_busy);
    return rc;
}

/* A written clip for practice. Read the current pattern directly, without
 * replaying the song or asking the synth to generate any samples. */
typedef struct { uint32_t at,end; uint8_t pitch,velocity; } studio_note;

static uint8_t *clip_delta(uint8_t *p,uint32_t ticks)
{
    /* SMF variable-length quantities are big endian, high bit = more. */
    if (ticks>=0x200000u) *p++=(uint8_t)(128u|(ticks>>21));
    if (ticks>=0x4000u) *p++=(uint8_t)(128u|(ticks>>14));
    if (ticks>=0x80u) *p++=(uint8_t)(128u|(ticks>>7));
    *p++=(uint8_t)(ticks&127u);
    return p;
}

static int clip_write(unsigned t,uint8_t *dst,unsigned capacity,unsigned *written)
{
    const seq_track *k=&Q.t[t];
    const seq_pat *pat=&k->pat[k->cur];
    const uint32_t span=(uint32_t)pat->steps*SEQ_TPS;
    /* Every DIV maps 96 global ticks to an integer number of local
     * ticks. Invert with the same round-up as the sequencer's global_of. */
    const uint32_t step=seq_local(&Q,t,SEQ_TPS);
    if (!step || !span || pat->n>SEQ_PATEV) return STUDIO_INVALID;
    uint32_t end=(span*SEQ_TPS+step-1)/step;
    studio_note notes[SEQ_PATEV];
    unsigned n=0;
    for (unsigned i=0;i<pat->n;i++) {
        const seq_ev *e=&pat->ev[i];
        if (e->tick>=span || !e->vel) continue; /* hidden after shortening */
        uint32_t at=(e->tick*SEQ_TPS+step-1)/step;
        uint32_t off=((e->tick+e->len)*SEQ_TPS+step-1)/step;
        if (off<=at) off=at+1;
        /* MIDI 1.0 has no note IDs. Merge simultaneous duplicates and
         * release a sustained note before the next attack of that pitch. */
        unsigned j=0;
        for (;j<n;j++) if (notes[j].pitch==e->note && notes[j].end>at) {
            if (notes[j].at==at) {
                if (e->vel>notes[j].velocity) notes[j].velocity=e->vel;
                if (off>notes[j].end) notes[j].end=off;
                break;
            }
            notes[j].end=at;
        }
        if (j==n) notes[n++]=(studio_note){at,off,e->note,e->vel};
    }
    if (!n) return STUDIO_EMPTY;
    /* At most 128 pairs, each with a four-byte delta and three data bytes. */
    _Static_assert(2*SEQ_PATEV*7+64<=STUDIO_CLIP_MAX,"clip size");
    enum { PPQ=4*SEQ_TPS };
    uint8_t data[STUDIO_CLIP_MAX]={'M','T','h','d',0,0,0,6,0,0,0,1,PPQ>>8,PPQ&255,
        'M','T','r','k',0,0,0,0,0,0xff,0x51,3,0,0,0,0,0xff,0x58,4,4,2,24,8};
    uint32_t us=(uint32_t)(60000000.0/Q.bpm+.5);
    data[26]=(uint8_t)(us>>16); data[27]=(uint8_t)(us>>8); data[28]=(uint8_t)us;
    uint8_t *p=data+37;
    uint32_t prev=0;
    /* Emit releases before attacks on a shared tick. No heap allocation. */
    for (unsigned left=2*n;left;left--) {
        uint32_t time=UINT32_MAX;
        unsigned which=0,on=0;
        for (unsigned j=0;j<n;j++) {
            if (notes[j].at<time) { time=notes[j].at; which=j; on=1; }
            if (notes[j].end<=time) { time=notes[j].end; which=j; on=0; }
        }
        studio_note *e=&notes[which];
        p=clip_delta(p,time-prev);
        *p++=on ? 0x90 : 0x80;
        *p++=e->pitch;
        *p++=on ? e->velocity : 0;
        if (on) e->at=UINT32_MAX; else e->end=UINT32_MAX;
        prev=time;
    }
    p=clip_delta(p,end>prev ? end-prev : 0);
    *p++=0xff; *p++=0x2f; *p++=0;
    unsigned bytes=(unsigned)(p-data);
    if (capacity<bytes) return STUDIO_RANGE;
    data[20]=(uint8_t)((bytes-22)>>8); data[21]=(uint8_t)(bytes-22);
    memcpy(dst,data,bytes);
    *written=bytes;
    return STUDIO_OK;
}

int studio_clip(const uint8_t *src,unsigned len,unsigned track,
                uint8_t *midi,unsigned capacity,unsigned *written)
{
    if (!written) return STUDIO_INVALID;
    *written=0;
    if (!src || !midi || !len || len>STORE_PMAX) return STUDIO_INVALID;
    if (track<1 || track>4 || !capacity) return STUDIO_RANGE;
    uintptr_t a=(uintptr_t)src,b=(uintptr_t)midi;
    if (a<=b ? b-a<len : a-b<capacity) return STUDIO_INVALID;
    if (atomic_flag_test_and_set(&studio_busy)) return STUDIO_BUSY;
    int rc=STUDIO_INVALID;
    if (!project_check(src,len)) {
        /* Same checked loader and locked scratch objects as studio_render.
         * No sound initialisation, project edits, callbacks or playback. */
        memset(&S,0,sizeof S);
        seq_init(&Q,(float)AUDIO_RATE_NUM/AUDIO_RATE_DEN,92.f,NULL);
        if (!project_load(&Q,&S,NULL,src,len))
            rc=clip_write(POS[track-1],midi,capacity,written);
    }
    atomic_flag_clear(&studio_busy);
    return rc;
}

