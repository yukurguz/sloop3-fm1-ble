/* SPDX-License-Identifier: GPL-3.0-only
 * Included by usb_stems.c. The reference below does not call the firmware
 * encoder, width estimator, packing routines, channel map, or CRC. */
#include <stdlib.h>
enum { LL_GROUPS=32, LL_MAX=29*64, LL_SAMPLES=64*14 };
static unsigned ll_status(unsigned command, unsigned state)
{
    assert(setup(0xc1,0x55,command,3,20));
    assert(U_EP_CNT(0)==20 && !memcmp(ep0,"S3M3",4));
    assert(ep0[4]==state && le32(ep0+16)==44117647u);
    return le32(ep0+12);
}
static void ll_start(void)
{
    assert(!stem_active() && !stem_wet() && !ll_status(1,ST_WAIT));
    assert(stem_requested());
    stem_start(scratch,&synth,96.f);
    assert(stem_active() && stem_wet() && !ll_status(0,ST_RUN));
}
static uint32_t ll_crc(const uint8_t *src, unsigned bytes)
{
    uint32_t crc=0xffffffffu;
    for (unsigned i=0;i<bytes;i++) {
        if (i<28 || i>=32) crc^=src[i];
        for (int k=0;k<8;k++) crc=(crc>>1)^((crc&1) ? 0xedb88320u : 0u);
    }
    return ~crc;
}
static unsigned ll_verify(const uint8_t *src, unsigned pos, const int16_t *expected)
{
    assert(le32(src)==pos && !memcmp(src+4,"S3M3",4) && !src[9] && !le32(src+24));
    unsigned packets=src[8], bytes=packets*64, off=32;
    assert(packets && packets<=29 && ll_crc(src,bytes)==le32(src+28));
    unsigned seen=0;
    for (unsigned ch=0;ch<14;ch++) {
        unsigned width=src[10+ch], bit=0;
        assert(width<=16 && off+2<=bytes);
        seen|=1u<<width;
        uint16_t x=src[off] | (unsigned)src[off+1]<<8;
        off+=2;
        assert((int16_t)x==expected[ch]);
        for (unsigned i=1;i<64;i++) {
            unsigned value=0;
            for (unsigned j=0;j<width;j++,bit++) {
                assert(off+bit/8<bytes);
                value|=((src[off+bit/8]>>(bit%8))&1u)<<j;
            }
            if (width==16) x=(uint16_t)value;
            else x=(uint16_t)(x+(value&1 ? -((int)value+1)/2 : (int)value/2));
            assert((int16_t)x==expected[14*i+ch]);
        }
        if (bit%8) assert(!(src[off+bit/8]>>(bit%8)));
        off+=(bit+7)/8;
    }
    assert((off+63)/64==packets);
    for (;off<bytes;off++) assert(!src[off]);
    return seen;
}
static unsigned ll_read(uint8_t *dst)
{
    unsigned count=packet()[8];
    assert(count && count<=29);
    for (unsigned i=0;i<count;i++) { memcpy(dst+64*i,packet(),64); ack(); }
    return count*64;
}
/* profile 0..16 forces one width across all channels. Profile 17 is
 * pseudo-random PCM, 18 is an impulse pattern and 19 uses mixed widths. */
static void ll_signal(unsigned group, unsigned profile, int16_t *expected)
{
    static const int order[7]={0,1,2,4,3,5,6};
    uint32_t rng=group+1;
    for (int i=0;i<64;i++) for (unsigned ch=0;ch<14;ch++) {
        unsigned w=profile==19 ? (group*13+ch*7)%17 : profile;
        uint32_t a=2609u*ch+181u*group;
        if (w==17) {
            rng^=rng<<13; rng^=rng>>17; rng^=rng<<5;
            a=rng;
        } else if (w==18) a=(i==33 ? 32767u : 0u);
        else if (w) a-=(unsigned)i<<(w-1);
        int16_t sample=(int16_t)a;
        if (expected) expected[i*14+ch]=sample;
        (ch&1 ? bus.r : bus.l)[order[ch/2]][i]=sample/32768.f;
    }
}
static void ll_fixture(void)
{
    static int16_t expected[LL_GROUPS][LL_SAMPLES];
    static uint8_t data[LL_MAX*LL_GROUPS];
    unsigned total=0, seen=0;
    assert(setup(1,11,1,2,0));
    ll_status(1,ST_BUSY);
    assert(!stem_requested() && setup(1,11,0,2,0));
    assert(!ll_status(1,ST_WAIT)); dump("lossless-start.bin",ep0,20);
    assert(!setup(1,11,1,2,0) && !setup(0xc1,0x53,1,3,20));
    stem_start(scratch,&synth,96.f);
    assert(!ll_status(0,ST_RUN) && stem_wet());
    assert(!memcmp(ep0+5,(uint8_t[]){0,2,4,7,1},5));
    dump("lossless-status.bin",ep0,20);
    assert(!setup(0xc1,0x54,2,3,20) && !setup(0xc1,0x53,2,3,20));
    assert(!setup(1,11,1,2,0) && !ua.feed && !ua.go);
    for (unsigned g=0;g<LL_GROUPS;g+=4) {
        for (unsigned j=g;j<g+4;j++) {
            ll_signal(j,j<19 ? j : j%3 ? 19 : 17,expected[j]);
            gb_bus before=bus;
            stem_audio(&bus);
            assert(!memcmp(&before,&bus,sizeof bus));
            usb_audio_put((int32_t[128]){0},64);
        }
        usb_tick();
        if (g+4==LL_GROUPS) {
            assert(ll_status(2,ST_DRAIN)==LL_GROUPS*64 && !stem_wet());
            dump("lossless-stop.bin",ep0,20);
        }
        for (unsigned j=g;j<g+4;j++) {
            uint8_t *p=&data[total];
            total+=ll_read(p);
            seen|=ll_verify(p,j*64,expected[j]);
            if (!j) assert(p[8]==1);
            if (j==16 || j==17) assert(p[8]==29);
        }
    }
    zlp();
    assert(seen==0x1ffffu && total<=sizeof data);
    dump("lossless-packets.bin",data,total);
    dump("lossless-expected.pcm",expected,sizeof expected);
    printf("PASS S3M3 %d exact PCM16 values, all widths 0..16, pulse, noise, CRC, zero padding, %u USB bytes\n",
           LL_GROUPS*LL_SAMPLES,total);
    /* Stereo re-primes its own ring after use as a temporary encoder. */
    assert(setup(1,11,1,2,0));
    for (int i=0;i<2 && !ua.feed;i++) {
        assert(sie[4][S_TX_CSR1]&1u);
        sie[4][S_TX_CSR1]=0; usb_tick();
    }
    assert(ua.feed && !ua.go);
    usb_audio_put((int32_t[128]){0x123400,0x567800},64);
    assert(ua.go && ua_ring[(ua_r+UA_PRIME)&511u]==0x56781234u);
    for (unsigned i=0;i<UA_PRIME;i++) assert(!ua_ring[(ua_r+i)&511u]);
    assert(setup(1,11,0,2,0));
}
static void ll_stop_interrupt(void)
{
    before_mask=0;
    assert(ll_status(2,ST_DRAIN)==64);
}
static void ll_overflow(void)
{
    int16_t ref[7][LL_SAMPLES];
    uint8_t data[LL_MAX];
    ll_start();
    for (int i=0;i<4;i++) { ll_signal(i,16,ref[i]); stem_audio(&bus); }
    usb_tick();
    assert(st.w==116 && !st.r);
    for (int i=0;i<16;i++) { memcpy(data+64*i,packet(),64); ack(); }
    uint8_t inflight[64]; memcpy(inflight,packet(),64);
    ll_signal(4,16,ref[4]); stem_audio(&bus); /* 28 free, cannot admit 29 */
    assert(st.w==116 && !memcmp(inflight,packet(),64));
    memcpy(data+16*64,packet(),64); ack();
    ll_signal(5,16,ref[5]); stem_audio(&bus); /* exactly 29 free, crosses ring end */
    assert(st.w-st.r==128);
    ll_signal(6,0,ref[6]); stem_audio(&bus); /* no room, even for one */
    assert(st.w-st.r==128);
    for (int i=17;i<29;i++) { memcpy(data+64*i,packet(),64); ack(); }
    ll_verify(data,0,ref[0]);
    for (int i=1;i<6;i++) if (i!=4) {
        assert(ll_read(data)==29*64);
        ll_verify(data,64*i,ref[i]);
    }
    assert(!ready() && ll_status(2,ST_DRAIN)==448); /* final missing block accounted for */
    zlp();
    ll_start();
    ll_signal(0,0,ref[0]); stem_audio(&bus);
    ll_signal(1,16,ref[1]); before_mask=ll_stop_interrupt; stem_audio(&bus);
    assert(!before_mask && st.w==1 && st_info.frames==64);
    assert(ll_read(data)==64); ll_verify(data,0,ref[0]); zlp();
    ll_start(); stem_audio(&bus); usb_tick(); ack();
    usec+=510000; usb_tick(); done();
    wet_start(); wet_ctrl(2,ST_DRAIN); zlp();
    start(); ctrl(2,ST_DRAIN); zlp();
    puts("PASS S3M3 DMA wrap, full queue, no partial publication, lost tail count, racing STOP, timeout and mode reuse");
}
static void ll_pressure(unsigned offers, unsigned width, unsigned pause_ms, int loss)
{
    ll_start();
    ll_signal(0,width,0);
    unsigned base=usec, slots=0, halves=0, tick=0, high=0, packets=0, piece=0;
    unsigned next=0, received=0, missing=0, total=0, count=0, crc=0;
    uint8_t data[LL_MAX];
    for (unsigned us=0;us<2100000 && stem_active();us++) {
        usec=base+us;
        if (us==tick) { usb_tick(); tick+=500; }
        if (us>=2000000 && !total) {
            total=ll_status(2,ST_DRAIN);
            assert(total==halves*256);
        }
        if (!total && (uint64_t)us*24 >= (uint64_t)halves*256*544) {
            for (int i=0;i<4;i++) stem_audio(&bus);
            halves++;
            if (st.w-st.r>high) high=st.w-st.r;
        }
        if (us*offers<slots*1000) continue;
        slots++;
        if (us>=1000000 && us<1000000+pause_ms*1000) continue;
        if (!ready()) continue;
        if (!U_EP_CNT(2)) { zlp(); break; }
        const uint8_t *p=packet();
        if (!piece) {
            unsigned pos=le32(p);
            assert(pos>=next && !(pos%64));
            missing+=pos-next; next=pos+64;
            packets=p[8]; assert(packets && packets<=29);
            crc=le32(p+28);
        }
        memcpy(data+piece*64,p,64); ack(); count++;
        if (++piece==packets) {
            assert(ll_crc(data,packets*64)==crc);
            piece=0; received+=64;
        }
    }
    done();
    assert(!piece && total>=next && high<=128);
    missing+=total-next;
    assert(received+missing==total && (!!missing)==loss);
    printf("PASS S3M3 model only: %u slots/ms, %u-bit profile (%u packets/block), %u ms stall; "
           "%u frames, %u missing, %u packets sent, %u/128 high\n",
           offers,width,packets,pause_ms,total,missing,count,high);
}
static void lossless_tests(void)
{
    ll_fixture();
    ll_overflow();
    ll_pressure(16,12,0,0);
    ll_pressure(15,12,0,1);
    ll_pressure(17,13,0,0);
    ll_pressure(19,16,0,1);
    ll_pressure(17,12,10,1);
}

/* Exercise the whole queue with pre-recorded blocks. The source is the
 * same fourteen PCM channels that were captured on the instrument twin.
 * A slow reader can lose a group, never a channel or part of a group.
 * Keep going after loss to measure the limit; the app stops at the gap. */
static void ll_replay(const char *file, unsigned offers, int loss)
{
    FILE *f=fopen(file,"rb");
    assert(f && !fseek(f,0,SEEK_END));
    long bytes=ftell(f);
    assert(bytes>0 && bytes%(LL_SAMPLES*2)==0 && bytes<200000000 && offers && offers<=19);
    rewind(f);
    int16_t *pcm=malloc((size_t)bytes);
    assert(pcm && fread(pcm,1,(size_t)bytes,f)==(size_t)bytes && !fclose(f));
    unsigned source=(unsigned)bytes/28, base=usec, high=0, slots=0, tick=0;
    unsigned produced=0, stopped=0, read=0, next=0, missing=0, piece=0;
    uint8_t data[LL_MAX];
    ll_start();
    /* Host service opportunities and 2 kHz fallback are independent. */
    for (unsigned us=0;stem_active();us++) {
        assert(us<(uint64_t)source*544/24+100000);
        usec=base+us;
        if (us==tick) { usb_tick(); tick+=500; }
        if (!stopped && (uint64_t)us*24 >= (uint64_t)produced*544) {
            if (produced==source) {
                assert(ll_status(2,ST_DRAIN)==source);
                stopped=1;
            } else for (int j=0;j<4 && produced<source;j++) {
                static const unsigned order[7]={0,1,2,4,3,5,6};
                for (int i=0;i<64;i++) for (unsigned ch=0;ch<14;ch++)
                    (ch&1 ? bus.r : bus.l)[order[ch/2]][i]=pcm[(produced+i)*14+ch]/32768.f;
                stem_audio(&bus);
                produced+=64;
                if (st.w-st.r>high) high=st.w-st.r;
            }
        }
        if (us*offers<slots*1000) continue;
        slots++;
        if (!ready()) continue;
        if (!U_EP_CNT(2)) { zlp(); break; }
        assert(piece<29);
        memcpy(data+piece*64,packet(),64); ack();
        if (++piece==data[8]) {
            unsigned pos=le32(data);
            assert(pos>=next && pos+64<=source && !(pos%64));
            missing+=pos-next;
            ll_verify(data,pos,&pcm[pos*14]);
            read+=64; next=pos+64; piece=0;
        }
    }
    free(pcm);
    done();
    assert(stopped && !piece && read+missing==next && high<=128);
    missing+=source-next;
    assert((!!missing)==loss);
    printf("PASS model %s, %u slots/ms, %u frames, %u missing, %u exact channel samples, %u/128 packets high\n",
           file,offers,source,missing,read*14,high);
}
