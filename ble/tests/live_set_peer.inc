/* SPDX-License-Identifier: GPL-3.0-only
 * PC-only host adapters for live_transfer.c. A full project roundtrip below
 * models a synth's canonical snapshot after activation. The scratch and
 * snapshot are separate here so rejected candidates cannot replace a take. */
uint8_t live_set_active;
static uint8_t set_scratch[LIVE_SET_MAX],set_snapshot[STORE_PMAX];
static unsigned snapshot_size;
static int drop_between_passes;
uint8_t *live_set_data(void) { return set_scratch; }
int live_set_info(uint32_t *len,uint32_t *crc) {
    if (!live_set_active) return live_store_info(len,crc);
    *len=snapshot_size; *crc=crc_of(set_snapshot,snapshot_size);
    return 0;
}
int live_set_get(uint32_t off,void *dst,uint32_t n) {
    if (!live_set_active) return live_store_get(off,dst,n);
    if (off>=snapshot_size || n>snapshot_size-off) return -1;
    memcpy(dst,set_snapshot+off,n);
    return 0;
}
static int set_finish(void) {
    if (live.length>sizeof set_scratch || crc_of(set_scratch,live.length)!=live.crc) return LK_CRC;
    return project_set_prepare(set_scratch,live.length) ? LK_FILE : LK_OK;
}
/* A valid, full-size v17 project. The song and saved patterns cannot be
 * reconstructed from the five playing patterns after the first pass. */
static void set_dense(unsigned variant) {
    static seq_hist history;
    static seq_pat keep[SEQ_NTRK];
    seq_init(&Q1,44100,92+variant,&history); snd_init(&S1,fx1,0);
    memset(&X1,0,sizeof X1); memset(&PS1,0,sizeof PS1);
    X1.ps=&PS1; X1.keep=keep;
    Q1.song_n=8; Q1.song_len=32;
    for (int t=0;t<SEQ_NTRK;t++) {
        int cur=Q1.t[t].cur=(t+variant+2)%SEQ_NPAT;
        gb_patch *patch=&S1.trk[t].patch;
        ps_fill(&PS1,t,cur,patch,patch->p,t);
        PS1.s[t][(cur+1)%SEQ_NPAT].p[6]^=0x30;
        X1.harm[t][4]=64;
        for (int i=0;i<SEQ_NPAT;i++) {
            seq_pat *p=&Q1.t[t].pat[i];
            p->steps=64; p->n=4; p->nlock=2;
            for (int j=0;j<64;j++)
                p->ev[j]=(seq_ev){j*SEQ_TPS,50+j,(t==PS_DRUM?0:45)+(i+j+variant)%12,60+j,SEQ_ALWAYS,1};
            for (int j=0;j<3;j++) p->lk[j]=(seq_lock){j,3+j,2*t+9*i+j};
        }
        keep[t]=Q1.t[t].pat[cur];keep[t].ev[1].vel=11+t;
    }
    for (int i=0;i<12;i++) {
        Q1.song[i].bar=i*2;Q1.song[i].mute=1u<<(i%SEQ_NTRK);
        for (int t=0;t<SEQ_NTRK;t++) Q1.song[i].pat[t]=(t+i)%SEQ_NPAT;
    }
    /* Fill with real notes, then reach the exact limit using 11-byte
     * song records and 3-byte parameter locks, without padding. */
    int n=project_save(&Q1,&S1,&X1,buf,sizeof buf);
    for (int i=0;n>0 && n<(int)LIVE_SET_MAX-100;i++) {
        seq_pat *p=&Q1.t[i%SEQ_NTRK].pat[(i/SEQ_NTRK)%SEQ_NPAT];
        assert(p->n<64);p->n++;
        n=project_save(&Q1,&S1,&X1,buf,sizeof buf);
    }
    assert(n>0 && n<=(int)LIVE_SET_MAX);
    while ((LIVE_SET_MAX-n)%3) { Q1.song_n++; n+=11; }
    int locks=(LIVE_SET_MAX-n)/3;
    assert(locks<=SEQ_NTRK*SEQ_NPAT);
    for (int i=0;i<locks;i++)Q1.t[i%SEQ_NTRK].pat[i/SEQ_NTRK].nlock++;
    n=project_save(&Q1,&S1,&X1,buf,sizeof buf);
    assert(n==LIVE_SET_MAX);
    static char hex[2*LIVE_SET_MAX+1];
    for (int i=0;i<n;i++)sprintf(hex+2*i,"%02x",buf[i]);
    puts(hex);
}
static void set_commit(void) {
    /* Compare the staged path against the ordinary one-pass reader. */
    static seq_hist history,reference;
    static seq_pat keep[SEQ_NTRK],saved[SEQ_NTRK];
    seq_init(&Q1,44100,110,&reference);
    snd_init(&S1,fx1,0);
    memset(&X1,0,sizeof X1); X1.ps=&PS1; X1.keep=saved;
    memset(&PS1,0,sizeof PS1);memset(saved,0,sizeof saved);
    assert(!project_load(&Q1,&S1,&X1,set_scratch,live.length));
    seq_init(&Q2,44100,110,&history);
    snd_init(&S2,fx2,0);
    memset(&X2,0,sizeof X2); X2.ps=&PS2; X2.keep=keep;
    memset(&PS2,0,sizeof PS2);memset(keep,0,sizeof keep);
    assert(!project_set_start(&Q2,&S2,&X2,set_scratch,live.length));
    if (set_scratch[4]==17) {
        assert(!Q2.song_n);
        for (int t=0;t<SEQ_NTRK;t++) {
            int i=Q2.t[t].cur;
            const seq_pat *a=&Q1.t[t].pat[i],*b=&Q2.t[t].pat[i];
            assert(i==Q1.t[t].cur && a->n==b->n && a->steps==b->steps && a->nlock==b->nlock);
            assert(!memcmp(a->ev,b->ev,a->n*sizeof *a->ev) && !memcmp(a->lk,b->lk,a->nlock*sizeof *a->lk));
            for (int j=0;j<SEQ_NPAT;j++)if (j!=i)assert(!Q2.t[t].pat[j].n);
        }
    }
    if (drop_between_passes) {
        connection(0);
        live_transfer_pump(ticks,lsb);
        assert(live.phase==LIVE_WRITING);
    }
    assert(!project_set_rest(&Q2,&S2,&X2,set_scratch,live.length));
    /* Device-local MIDI preferences remain on the synth. A canonical
     * snapshot can therefore differ from all staged wire bytes. */
    X1.midi[0]=X2.midi[0]=1;
    int n=project_save(&Q2,&S2,&X2,set_snapshot,sizeof set_snapshot);
    assert(n>0 && n==project_save(&Q1,&S1,&X1,buf,sizeof buf));
    assert(!memcmp(buf,set_snapshot,n));
    snapshot_size=(unsigned)n;
    live_set_active=1;
    live_complete(LK_OK);
    if (drop_between_passes) { connection(1);drop_between_passes=0; }
}
static int set_control(const char *s) {
    unsigned variant;
    if (sscanf(s,"!dense %u",&variant)==1) { set_dense(variant);return 1; }
    if (!strncmp(s,"!mid",4)) { drop_between_passes=1;puts("ok");return 1; }
    if (!strncmp(s,"!flashcrc",9)) {
        int n=load_proj(buf,sizeof buf);
        printf("%08X\n",n>0?crc_of(buf,(unsigned)n):0);
        return 1;
    }
    if (!strncmp(s,"!nor",4)) { printf("%d\n",ops); return 1; }
    if (!strncmp(s,"!corrupt",8)) {
        assert(live.phase==LIVE_RECEIVING && live.temporary && live.received==live.length);
        set_scratch[live.length-1]^=1;
    } else if (!strncmp(s,"!persist",8)) {
        assert(live_set_active && !live_store_active() && (live.phase==LIVE_READY || live.phase==LIVE_DONE));
        assert(!save_proj(set_snapshot,snapshot_size,crc_of(set_snapshot,snapshot_size),1024));
        live_set_active=0;
    } else return 0;
    printf("%d\n",ops);
    return 1;
}
