/* SPDX-License-Identifier: GPL-3.0-only
 * Offline SLOOP 3 project to eight stereo WAVs. Writes a new directory. */
#include "studio_render.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <errno.h>

typedef struct {
    const char *dir;
    FILE *f[8];
    studio_info info;
    unsigned frames;
    int created;
} output;
static const char *const stems[]={"01_Track","02_Track","03_Track","04_Track","05_Track",
                                  "06_Delay_Wet","07_Reverb_Wet","08_Master"};
static void put32(unsigned char *b,unsigned value)
{
    b[0]=value; b[1]=value>>8; b[2]=value>>16; b[3]=value>>24;
}
static void put16(unsigned char *b,int16_t value)
{
    b[0]=(uint16_t)value; b[1]=(uint16_t)value>>8;
}
static int header(FILE *f,unsigned frames)
{
    unsigned char h[44]="RIFF....WAVEfmt ";
    put32(h+4,36u+4u*frames);
    put32(h+16,16); put16(h+20,1); put16(h+22,2);
    put32(h+24,STUDIO_RATE); put32(h+28,STUDIO_RATE*4);
    put16(h+32,4); put16(h+34,16); memcpy(h+36,"data",4);
    put32(h+40,4u*frames);
    return fwrite(h,1,sizeof h,f)!=sizeof h;
}
static FILE *new_file(output *o,const char *name,const char *ext)
{
    char path[4096];
    int n=snprintf(path,sizeof path,"%s/%s.%s",o->dir,name,ext);
    return n>0 && (size_t)n<sizeof path ? fopen(path,"wbx") : NULL;
}
static int sink(void *context,const int16_t *p,unsigned frames)
{
    output *o=context;
    if (!p) {
        if (mkdir(o->dir,0755)) { perror(o->dir); return 1; }
        o->created=1;
        for (unsigned i=0;i<8;i++) {
            if (!(o->f[i]=new_file(o,stems[i],"wav")) || header(o->f[i],0)) return 1;
        }
        return 0;
    }
    if (frames>STUDIO_BLOCK) return 1;
    for (unsigned t=0;t<8;t++) {
        unsigned char row[STUDIO_BLOCK*4];
        for (unsigned n=0;n<frames;n++) {
            put16(row+4*n,p[n*16+t*2]);
            put16(row+4*n+2,p[n*16+t*2+1]);
        }
        if (fwrite(row,4,frames,o->f[t])!=frames) return 1;
    }
    o->frames+=frames;
    return 0;
}
static size_t read_input(const char *name,uint8_t *data,size_t max)
{
    FILE *f=fopen(name,"rb");
    if (!f) { perror(name); return 0; }
    size_t n=fread(data,1,max,f);
    if (fgetc(f)!=EOF || ferror(f)) n=0;
    fclose(f);
    return n;
}
static unsigned number(const char *s,unsigned limit)
{
    char *end;
    errno=0;
    unsigned long value=strtoul(s,&end,10);
    if (s==end || *end || errno || value>limit) {
        fprintf(stderr,"Invalid number: %s\n",s);
        exit(2);
    }
    return (unsigned)value;
}
int main(int argc,char **argv)
{
    if (argc<3) {
        fprintf(stderr,"studio PROJECT.s3p NEW_DIRECTORY [--song | --loop BARS] [--tail-ms MS] [--bank assets/samples.bin]\n");
        return 2;
    }
    static uint8_t project[52992],bank[191190];
    unsigned bars=0,tail_ms=8000;
    for (int i=3;i<argc;i++) {
        if (!strcmp(argv[i],"--loop") && i+1<argc && !bars) {
            bars=number(argv[++i],STUDIO_MAX_BARS);
            if (!bars) return 2;
        } else if (!strcmp(argv[i],"--song") && !bars) bars=STUDIO_SONG;
        else if (!strcmp(argv[i],"--tail-ms") && i+1<argc) tail_ms=number(argv[++i],30000);
        else if (!strcmp(argv[i],"--bank") && i+1<argc) {
            size_t n=read_input(argv[++i],bank,sizeof bank);
            if (!n || studio_samples(bank,(unsigned)n)) { fprintf(stderr,"Invalid factory sample bank\n"); return 2; }
        } else { fprintf(stderr,"Unexpected argument: %s\n",argv[i]); return 2; }
    }
    size_t n=read_input(argv[1],project,sizeof project);
    if (!n) { fprintf(stderr,"Input is missing, empty or too large\n"); return 2; }
    output o={.dir=argv[2]};
    unsigned tail=(tail_ms*24000u+272u)/544u;
    int rc=studio_render(project,(unsigned)n,bars,tail,sink,&o,&o.info);
    int fail=rc || o.frames!=o.info.total_frames;
    for (unsigned t=0;t<8;t++) if (o.f[t]) {
        if (fseek(o.f[t],0,SEEK_SET) || header(o.f[t],o.frames)) fail=1;
        if (fclose(o.f[t])) fail=1;
    }
    if (fail) {
        static const char *const reasons[]={"I/O failure","invalid SLOOP project or missing SONG",
             "duration out of range","missing sample or external instrument bank",
             "output failed or cancelled","renderer in use"};
        fprintf(stderr,"%s%s\n",reasons[rc],o.created?" (incomplete directory, do not use)":"");
        return 1;
    }
    FILE *m=new_file(&o,"manifest","txt");
    if (!m) return 1;
    int written=fprintf(m,"SLOOP 3 offline\n%s %u bars\n%u.%u BPM\n"
        "PCM16 stereo 44118 Hz (clock 24000000/544)\n"
        "music %u frames, tail %u frames, total %u frames\n"
        "initial engines %u %u %u %u %u\n"
        "01-05 track buses, 06-07 shared wet returns, 08 USB MASTER reference (512/1023).\n"
        "Master includes common processing. Do not sum it with the stems.\n",
        o.info.song?"SONG":"LOOP",o.info.bars,o.info.bpm10/10,o.info.bpm10%10,
        o.info.music_frames,o.frames-o.info.music_frames,o.frames,
        o.info.engine[0],o.info.engine[1],o.info.engine[2],o.info.engine[3],o.info.engine[4]);
    if (fclose(m) || written<0) return 1;
    printf("%s %u bars %u frames -> %s\n",o.info.song?"SONG":"LOOP",o.info.bars,o.frames,o.dir);
    return 0;
}
