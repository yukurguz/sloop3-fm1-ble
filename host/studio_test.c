/* SPDX-License-Identifier: GPL-3.0-only
 * Synthetic saved projects, no firmware flash image or personal data. */
#include "studio_render.h"
#include "../app/project.h"
#include "../engine/drum.h"
#include "../engine/fm6.h"
#include "../engine/sample.h"
#include <assert.h>
#include <stdio.h>
#include <string.h>

static uint8_t bank[191190],file[52992];
static int16_t first[65536*STUDIO_CHANNELS];
static seq_t seq;
static seq_hist hist;
static gb_sound snd;
static int16_t mem[GB_FX_MEM],punch[GB_PUNCH_MEM];
static studio_info info;
static unsigned pos,audible,retry,cancel;

static int collect(void *ctx,const int16_t *p,unsigned count)
{
    (void)ctx;
    if (!p) {
        assert(!info.song && info.bars==1 && info.bpm10==2000);
        assert(info.total_frames==info.music_frames+STUDIO_BLOCK);
        assert(!count && info.total_frames<=65536);
        assert(studio_samples(NULL,0)==STUDIO_BUSY);
        unsigned size;
        uint8_t midi[STUDIO_CLIP_MAX];
        assert(studio_clip(file,sizeof file,1,midi,sizeof midi,&size)==STUDIO_BUSY && !size);
        pos=audible=0;
        return 0;
    }
    assert(count==STUDIO_BLOCK && pos+count<=info.total_frames);
    int16_t *ref=first+pos*STUDIO_CHANNELS;
    size_t bytes=count*STUDIO_CHANNELS*sizeof *p;
    if (retry) assert(!memcmp(p,ref,bytes));
    else memcpy(ref,p,bytes);
    for (unsigned i=0;i<count;i++) audible+=p[STUDIO_CHANNELS*i]!=0;
    pos+=count;
    return cancel && pos>=32000;
}

static int compose(int engine,int external)
{
    snd_init(&snd,mem,punch);
    seq_init(&seq,24000000.f/544.f,200.f,&hist);
    gb_patch *p=&snd.trk[0].patch;
    gb_patch_default(p,engine);
    if (external) {
        if (engine==ENG_FM6) gb_patch_set(p,SP_E7,FM6_NFACTORY);
        else gb_patch_set(p,SP_E0,engine==ENG_DRUM ? GB_KIT_USR :
                          engine==ENG_SLICE ? 1 : smp_nsets());
    }
    seq_pat *pat=&seq.t[0].pat[0];
    pat->n=4;
    for(int i=0;i<4;i++)
        pat->ev[i]=(seq_ev){.tick=i*4*SEQ_TPS,.len=3*SEQ_TPS,.note=engine==ENG_DRUM ? 36 : 60+i,.vel=110,.ratchet=1};
    int n=project_save(&seq,&snd,NULL,file,sizeof file);
    assert(n>0);
    return n;
}

static void check_clip(void)
{
    static uint8_t saved[sizeof file];
    uint8_t midi[STUDIO_CLIP_MAX];
    unsigned size=0;
    compose(ENG_VA,0);
    seq_set_bpm(&seq,120.f);
    seq_track *track=&seq.t[4];  /* panel 4, not the drum track at internal index 3 */
    track->cur=2; track->div=SEQ_DIV_8; track->mute=1; track->quant=100;
    track->swing=80; track->gate=30;
    seq_pat *pat=&track->pat[2];
    pat->n=5;
    pat->ev[0]=(seq_ev){37,100,60,99,SEQ_FILL,4};
    pat->ev[1]=(seq_ev){37,20,64,96,SEQ_ALWAYS,1};
    pat->ev[2]=(seq_ev){37,10,64,60,SEQ_ALWAYS,1}; /* unison */
    pat->ev[3]=(seq_ev){67,80,60,110,SEQ_ALWAYS,1}; /* retrigger */
    pat->ev[4]=(seq_ev){1536,23,68,100,SEQ_ALWAYS,1}; /* past end */
    seq.t[1].div=SEQ_DIV_2BAR;
    pat=&seq.t[1].pat[0]; pat->steps=SEQ_MAXSTEPS; pat->n=SEQ_PATEV;
    for (int i=0;i<SEQ_PATEV;i++)
        pat->ev[i]=(seq_ev){i*SEQ_TPS,48,127-i,99,SEQ_ALWAYS,1};
    int n=project_save(&seq,&snd,NULL,file,sizeof file);
    assert(n>0);
    memcpy(saved,file,n);
    assert(studio_clip(file,n,4,midi,sizeof midi,&size)==STUDIO_OK);
    static const uint8_t expect[]={
        'M','T','h','d',0,0,0,6,0,0,0,1,1,128,'M','T','r','k',0,0,0,45,
        0,255,81,3,7,161,32,0,255,88,4,4,2,24,8,
        74,144,60,99,0,144,64,96,40,128,64,0,20,128,60,0,
        0,144,60,110,129,32,128,60,0,149,90,255,47,0};
    assert(size==sizeof expect && !memcmp(expect,midi,size));
    assert(studio_clip(file,n,4,midi,size-1,&size)==STUDIO_RANGE && !size);
    assert(studio_clip(file,n,2,midi,sizeof midi,&size)==STUDIO_OK && size>1024);
    assert(studio_clip(file,n,3,midi,sizeof midi,&size)==STUDIO_EMPTY && !size);
    assert(studio_clip(file,n,1,midi,sizeof midi,&size)==STUDIO_OK && size>0);
    assert(studio_clip(file,n,5,midi,sizeof midi,&size)==STUDIO_RANGE && !size);
    assert(studio_clip(file,n,0,midi,sizeof midi,&size)==STUDIO_RANGE && !size);
    assert(studio_clip(file,n-1,4,midi,sizeof midi,&size)==STUDIO_INVALID && !size);
    assert(studio_clip(file,n,4,file,sizeof file,&size)==STUDIO_INVALID && !size);
    assert(!memcmp(file,saved,n));
    puts("PASS MIDI type 0, saved patterns, panel order, chords, DIV, timing, limits and immutable input");
}

int main(void)
{
    check_clip();
    FILE *f=fopen("assets/samples.bin","rb");
    assert(f && fread(bank,1,sizeof bank,f)==sizeof bank && fgetc(f)==EOF);
    fclose(f);
    assert(studio_samples(bank,sizeof bank)==STUDIO_OK);
    for (int i=0;i<ENG_N;i++) {
        int n=compose(i,0);
        retry=cancel=0;
        assert(studio_render(file,n,0,1,collect,NULL,&info)==STUDIO_OK);
        assert(pos==info.total_frames && info.engine[0]==(unsigned)i);
        printf("engine %2d frames %u active %u\n",i,pos,audible);
        fflush(stdout);
        assert(audible);
        retry=cancel=1;
        assert(studio_render(file,n,1,1,collect,NULL,&info)==STUDIO_CANCELLED);
        cancel=0;
        unsigned size;
        uint8_t midi[STUDIO_CLIP_MAX];
        assert(studio_clip(file,n,1,midi,sizeof midi,&size)==STUDIO_OK && size>0);
        assert(studio_render(file,n,1,1,collect,NULL,&info)==STUDIO_OK);
        assert(pos==info.total_frames);
    }
    int ids[]={ENG_DRUM,ENG_FM6,ENG_SAMPLE,ENG_GRAIN,ENG_SLICE};
    for(unsigned i=0;i<sizeof ids/sizeof ids[0];i++) {
        int n=compose(ids[i],1);
        assert(studio_render(file,n,1,1,collect,NULL,&info)==STUDIO_EXTERNAL_BANK);
    }
    int n=compose(ENG_SLICE,0);
    assert(studio_samples(NULL,0)==STUDIO_OK);
    assert(studio_render(file,n,1,1,collect,NULL,&info)==STUDIO_EXTERNAL_BANK);
    assert(studio_render(file,n,STUDIO_SONG,1,collect,NULL,&info)==STUDIO_INVALID);
    assert(studio_render(file,n,0,STUDIO_MAX_TAIL+1,collect,NULL,&info)==STUDIO_RANGE);
    assert(studio_render(file,n,STUDIO_MAX_BARS+1,1,collect,NULL,&info)==STUDIO_RANGE);
    puts("PASS all engines, cancellation, byte-identical repeat, external banks and limits");
}
