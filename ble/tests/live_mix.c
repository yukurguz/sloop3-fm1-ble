/* SPDX-License-Identifier: GPL-3.0-only
 * Standalone host exercise for the 17-byte authenticated LIVE mix reply.
 * Uses the actual engine and sequencer structs, no simulated BLE or device.
 * cc -O1 -g -std=c11 -fsanitize=address,undefined -fno-pie -no-pie \
 *   ble/tests/live_mix.c -o build/live/lessons/mix/test
 * Optional --tsv emits deterministic input to the phone's animation tests.
 */
#include <assert.h>
#include <stdio.h>
#include <string.h>
#include "../../engine/engine.h"
#include "../../seq/seq.h"
#include "../live_train.h"
#include "../live_transfer.h"
#define NTRK 5
#define LIVE_CODE
static gb_sound S;
static seq_t Q;
static uint8_t solo[NTRK];
static const uint8_t POS[NTRK] = {0,1,2,4,3};
static int is_drum(int t) { return S.trk[t].patch.engine == ENG_DRUM; }
static int solo_any(void) {
    for (int t = 0; t < NTRK; t++) if (solo[t]) return 1;
    return 0;
}
static uint16_t clock_ms;
struct live_session live;
static int live_busy(void) {
    return (live.phase>=LIVE_READING && live.phase<=LIVE_WRITING) || live.phase==LIVE_ARMED;
}
uint16_t train_clock(void) { return clock_ms; }

#include "../../fw/live_mix.inc"

static int32_t pcm[GB_BLOCK*2];
static uint8_t frame[19];
static uint8_t *read_frame(void) {
    memset(frame, 0xa5, sizeof frame);
    assert(train_mix(frame+1)==17 && frame[0]==0xa5 && frame[18]==0xa5);
    assert((frame[1] | frame[2]<<8)==clock_ms);
    return frame+1;
}

static void test_clock(void) {
    Q.playing=1;
    Q.bpm=99.7f;
    clock_ms=65530;
    for (unsigned t=0; t<SEQ_BAR*3; ++t) {
        Q.tick=t;
        ++clock_ms;
        uint8_t *r=read_frame();
        assert(r[2]==100 && r[3]==(256u*(t%SEQ_BAR))/SEQ_BAR && (r[4]&1));
    }
    Q.bpm=300.0f;
    Q.playing=0;
    assert(read_frame()[2]==255 && !(frame[5]&1));
    Q.bpm=96.0f;
}

static void test_peaks(void) {
    static gb_sound before;
    static seq_t prior;
    int32_t samples[GB_BLOCK*2];
    Q.playing=0; /* keys still work while stopped */
    S.vis_hit[3]=S.vis_kick=255;
    train_mix_reset();
    S.vis_kick++;
    S.vis_hit[3]++; S.vis_vel[3]=111;
    S.vis_hit[4]++; S.vis_vel[4]=56;
    S.trk[3].meter=0.5f; S.trk[4].meter=0.25f;
    pcm[0]=-2097152; pcm[2*GB_BLOCK-1]=4194303;
    before=S; prior=Q; memcpy(samples,pcm,sizeof samples);
    train_audio(pcm);
    assert(!memcmp(&S,&before,sizeof S) && !memcmp(&Q,&prior,sizeof Q));
    assert(!memcmp(samples,pcm,sizeof samples));
    memset(pcm,0,sizeof pcm);
    S.vis_hit[3]++; S.vis_vel[3]=42;
    S.vis_hit[4]++; S.vis_vel[4]=121;
    S.trk[3].meter=0.1f; S.trk[4].meter=0.125f;
    train_audio(pcm);
    uint8_t *r=read_frame();
    assert((r[4]&3)==2 && r[5]==128 && r[6]==255);
    assert(r[10]==64 && r[11]==128 && r[15]==121 && r[16]==111);
    train_audio(pcm); r=read_frame();
    assert(!r[5] && !r[6] && !(r[4]&2) && !r[15] && !r[16]);
    for (int i=0; i<GB_BLOCK; ++i) {
        pcm[2*i]=INT32_MIN; pcm[2*i+1]=INT32_MAX;
        train_audio(pcm); r=read_frame();
        assert(r[5]==255 && r[6]==255);
        pcm[2*i]=pcm[2*i+1]=0;
    }
}

static void test_masks(void) {
    for (unsigned solos=0; solos<32; solos++)
    for (unsigned mute=0; mute<32; mute++)
    for (unsigned zero=0; zero<32; zero++) {
        for (int p=0; p<NTRK; ++p) {
            int t=POS[p];
            solo[t]=(solos>>p)&1;
            Q.t[t].mute=(mute>>p)&1;
            S.trk[t].level.tgt=(zero>>p)&1 ? 0.0f : 0.7f;
            S.trk[t].meter=1.5f;
            S.vis_hit[t]++; S.vis_vel[t]=(uint8_t)(100+p);
        }
        S.vis_kick++;
        train_audio(pcm);
        unsigned mask=(solos?solos:31) & ~(mute|zero);
        uint8_t *r=read_frame();
        assert((r[4]>>3)==mask);
        assert(!!(r[4]&2)==!!(mask&16));
        for (int p=0; p<NTRK; ++p) {
            assert(r[7+p]==((mask>>p)&1?255:0));
            assert(r[12+p]==((mask>>p)&1?100+p:0));
        }
    }
}

static void test_project(void) {
    solo[0]=1; Q.t[0].mute=0; S.trk[0].level.tgt=1;
    uint8_t g=read_frame()[4]&4;
    pcm[11]=1000000;
    S.vis_hit[0]++; S.vis_vel[0]=99;
    train_audio(pcm);
    train_mix_reset(); /* old project has a peak queued */
    uint8_t *r=read_frame();
    assert((r[4]&4)!=g && !r[6] && !r[7] && !r[12]);
    memset(pcm,0,sizeof pcm);
    S.trk[0].meter=0.0f;
    train_audio(pcm);
    assert(!read_frame()[12]); /* a pre-reset vis_hit is not a new note */
    train_mix_reset(); assert((read_frame()[4]&4)==g);
    pcm[3]=INT32_MAX; S.vis_hit[0]++; S.vis_vel[0]=110;
    for (int i=0; i<400; i++) train_audio(pcm);
    r=read_frame(); assert(!r[6] && !r[12]); /* long absence */
    S.vis_hit[0]++; train_audio(pcm);
    r=read_frame(); assert(r[6]==255 && r[12]==110);
}

/* FM-1 renders 24,000,000 / 544 frames per second in 64-frame blocks.
 * Model Android's 400 ms file-transfer poll with up to 180 ms of jitter.
 * An accent near the beginning of each interval must survive to its end. */
static void test_transfer_clock(void) {
    memset(pcm,0,sizeof pcm);
    memset(solo,0,sizeof solo);
    Q.t[0].mute=0;
    S.trk[0].level.tgt=1;
    live.phase=LIVE_BROWSING;
    read_frame();
    uint32_t ms=0, blocks=0;
    for (int i=0; i<1000; ++i) {
        if (i==500) live.phase=LIVE_READING;
        if (i==750) live.phase=LIVE_RECEIVING;
        ms+=400+(i*17)%181;
        clock_ms=(uint16_t)ms;
        S.vis_hit[0]++; S.vis_vel[0]=88;
        pcm[1]=1048576;
        while (blocks<(uint64_t)ms*24000u/(544u*GB_BLOCK)) {
            train_audio(pcm);
            pcm[1]=0;
            ++blocks;
        }
        uint8_t *r=read_frame();
        assert(r[6]==64 && r[12]==88);
    }
    S.vis_hit[0]++;
    for (int i=0;i<480;i++) train_audio(pcm);
    live.phase=LIVE_READY;
    assert(!read_frame()[12]);
    S.vis_hit[0]++;
    for (int i=0;i<180;i++) train_audio(pcm);
    assert(!read_frame()[12]);
}

/* Two 100 BPM bars, project switch on bar two, then STOP. Synthetic engine
 * values exercise the real firmware's polling, masks and byte ordering. */
static void write_frames(void) {
    Q.playing=1;
    Q.bpm=100;
    read_frame();
    for (unsigned f=0; f<=84; ++f) {
        clock_ms=f*60;
        Q.tick=(f%40)*SEQ_BAR/40;
        if (f==40) train_mix_reset();
        if (f==80) Q.playing=0;
        for (int p=0; p<NTRK; ++p) {
            int t=POS[p];
            solo[t]=(f>=30 && f<40 && p==2);
            Q.t[t].mute=(f>=55 && f<70 && p==4);
            if (Q.playing && f%10==(unsigned)(p==4 ? 0 : 1+2*p)) {
                S.vis_hit[t]++; S.vis_vel[t]=77+12*p;
                S.trk[t].meter=0.44f+0.13f*p;
                if (p==4) S.vis_kick++;
            } else S.trk[t].meter*=0.68f;
        }
        float peak=0;
        for (int t=0; t<NTRK; ++t)
            if (mix_audible(t,solo_any()) && S.trk[t].meter>peak)
                peak=S.trk[t].meter;
        pcm[0]=(int32_t)(-4000000*peak); pcm[1]=(int32_t)(3500000*peak);
        train_audio(pcm);
        uint8_t *r=read_frame();
        printf("%u\t",(unsigned)clock_ms);
        for (int j=0; j<17; ++j) printf("%02x", r[j]);
        putchar('\n');
    }
}

int main(int argc, char **argv) {
    for (int t=0; t<NTRK; ++t) S.trk[t].level.tgt=1.0f;
    S.trk[3].patch.engine=ENG_DRUM;
    if (argc==2 && !strcmp(argv[1],"--tsv")) { write_frames(); return 0; }
    test_clock();
    test_peaks();
    test_masks();
    test_project();
    test_transfer_clock();
    puts("LIVE mix PASS: 17 bytes, 4608 ticks, ms/hit/kick wrap, STOP+keys, 64 sample positions,"
         " L/R saturation, 32768 solo/mute/level combinations, 5-track panel order, peak hold,"
         " project reset, 1000 list/file polls (400-580 ms), idle timeouts. Synth and PCM untouched.");
}
