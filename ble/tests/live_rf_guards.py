#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Exercise production callbacks before and after DMA ownership on the PC."""
from pathlib import Path
import subprocess
import tempfile


def body(path, name):
    src = Path(path).read_text()
    start = src.index('static void ' + name + '\n{')
    return src[start:src.index('\n}', start) + 2] + '\n'


source = r'''
#include <stdint.h>
#include <assert.h>
#include <stdio.h>
#define HALF_FRAMES 256
#define S3_RF_BOOT
#ifdef S3_RF_GATE
#define S3_LIVE
#include <string.h>
#define PK_N 1
static const char *const PK_NAME[]={"TEST"};
static volatile struct { uint32_t magic,where,fx,blocks,load,voices; } crumb;
static uint32_t pair_mark,reset,trace;
static char crash_msg[96];
static uint32_t sys_reset_bits(void) { return reset; }
static uint32_t live_irq_trace(void) { return trace; }
static uint32_t live_radio_boot_trace(void) { return 0; }
static char *put_s(char *p,const char *s) { while (*s) *p++=*s++; return p; }
static char *put_u(char *p,uint32_t n) { return p+sprintf(p,"%u",n); }
#endif
static unsigned half_ticks,ay_busy,t_half,reads,mixes,done;
static int32_t pcm[512];
static int audio_half_free(void) { ++reads; return 1; }
static void audio_half(void) { ++mixes; }
static void audio_half_done(void) { ++done; }
static int32_t *audio_free_half(void) { return pcm; }
static unsigned time_ticks(void) { return 7; }
static struct { int recording, song_rec; } Q;
static int recording_armed,ft_on,countin,hold_step=-1,pat_key=-1,safe_hold,flash_ok=1;
static int live_on,live_page,ready,starts,bad;
static int t_home,t_rec_down,t_octup,held_btn,locked,menu_on,vis_on,home_eat,home_fired,home_sec,sticky;
#define PG_TRACKS 1
static int vis_busy(void) { return 0; }
static void say_bad(const char *s) { assert(s); ++bad; }
static int live_radio_prepared(void) { return ready; }
static void live_radio_start(void) { assert(ready); ++starts; }
static int live_radio_up(void) { return ready && starts; }
'''
main = Path('fw/main.c').read_text()
source += '#ifdef S3_RF_GATE\n'
source += main[main.index('enum { W_NONE, W_MIDI'):main.index('#ifdef S3_BLE', main.index('enum { W_NONE, W_MIDI'))]
pair = next(line for line in main.splitlines() if line.startswith('#define PAIR_MAGIC '))
source += pair + '\n' + body('fw/main.c', 'crumb_report(void)') + '#endif\n'
source += body('fw/main.c', 'audio_yield(void)')
source += body('fw/main.c', 'audio_quiet(void)')
source += body('fw/live.inc', 'live_open(int again)')
source += r'''
int main(void) {
#ifdef S3_RF_GATE
    crumb.magic=CRUMB_MAGIC; pair_mark=PAIR_MAGIC;
    reset=0x40; crumb.where=W_PAIR; trace=3;
    crumb_report(); assert(!strcmp(crash_msg,"R40 PAIR I3B0"));
    crumb.where=W_LIVE; trace=0x10042; crumb.blocks=80;
    crumb_report(); assert(!strcmp(crash_msg,"R40 LIVE X66B80"));
    crumb.where=W_MIDI; trace=0x20007;
    crumb_report(); assert(!strcmp(crash_msg,"R40 MIDI E7B80"));
    reset=4; crumb.where=W_POLL; trace=0x2ffff; crumb.blocks=65535;
    crumb_report(); assert(!strcmp(crash_msg,"R04 POLL E65535B65535"));
#ifdef S3_RF_SOLO
    crumb.where=W_PAIR; crumb.blocks=0;
    for (unsigned i=0;i<8;i++) {
        char expected[32];
        trace=(i<<16)|69;
        snprintf(expected,sizeof expected,"R04 PAIR %c69B0","IXEACDFT"[i]);
        crumb_report(); assert(!strcmp(crash_msg,expected));
    }
    puts("PASS Solo retained reset trace: all 8 IRQ stages including R04 PAIR E69B0");
#endif
    crumb.where=W_N; crumb_report(); assert(!crash_msg[0]);
    pair_mark=0; reset=0x40; crumb.where=W_MIDI; crumb.blocks=80;
    crumb_report(); assert(strstr(crash_msg,"RESTART IN MIDI") && strstr(crash_msg,"R40"));
    puts("PASS reset report: R40 before first block, LIVE, MIDI, RX/event IRQ, R04, counter bounds, standard boot");
#endif
    pcm[0]=pcm[511]=321;
    for (int i=0;i<256;i++) { audio_yield(); audio_quiet(); }
    assert(!reads && !mixes && !done && pcm[0]==321 && pcm[511]==321);
    half_ticks=348160;
    audio_yield(); audio_quiet();
    assert(reads==2 && mixes==1 && done==1 && !pcm[0] && !pcm[511]);
    for (int i=0;i<100;i++) live_open(i&1);
    assert(bad==100 && !starts && !live_on && !live_page);
    ready=1;
    for (int i=0;i<100;i++) {
        live_open(0); live_open(1);
        assert(live_on && live_page && starts==i+1);
        live_page=live_on=0;
    }
    puts("PASS: 512 stale audio callbacks ignored, runtime callbacks active, "
         "100 unprepared LIVE attempts blocked, 100 prepared starts without RF calibration");
}
'''
with tempfile.TemporaryDirectory() as tmp:
    exe = str(Path(tmp) / 'guards')
    for extra in ([], ['-DS3_RF_GATE'], ['-DS3_RF_GATE', '-DS3_RF_SOLO']):
        subprocess.run(['cc', *extra, '-std=c11', '-O1', '-Wall', '-Wextra', '-Werror', '-fno-pie', '-no-pie',
                        '-fsanitize=address,undefined', '-fno-sanitize-recover=undefined', '-x', 'c',
                        '-', '-o', exe], input=source, text=True, check=True)
        subprocess.run([exe], check=True)
