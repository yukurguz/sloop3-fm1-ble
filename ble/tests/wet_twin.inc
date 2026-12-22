/* SPDX-License-Identifier: GPL-3.0-only
 * Test side only. Measure the two returns independently of fw/wet.inc.
 * Both delay lines are strictly longer than a block, so no new input can
 * affect this block's output. Run the original FX twice on disposable copies
 * of their input state. The first pass has silent reverb lines. The second
 * bypasses delay via lend=2. The unmodified mixer still runs once on S.
 */
static FILE *ct_wet;
static unsigned ct_piece,ct_wet_frames;
static float ct_residual[2];
static void ct_ref_fx(const gb_sound *s,float ref[4][GB_BLOCK])
{
    static gb_sound test;
    static int16_t echo[2*GB_DLY_FRAMES],hall[GB_REV_SAMPLES];
    static const float zero[GB_BLOCK];
    test=*s;
    test.dly=echo; memcpy(echo,s->dly,sizeof echo);
    memset(hall,0,sizeof hall);
    memset(test.rev_lp,0,sizeof test.rev_lp);
    for (int i=0,k=0;i<8;k+=s->rev_n[i],i++) test.rev_line[i]=hall+k;
    __real_fx_render(&test,zero,zero,zero,zero,ref[0],ref[1]);
    test=*s;
    test.dly=echo; test.pk.lend=2;
    for (int i=0,k=0;i<8;k+=s->rev_n[i],i++) {
        test.rev_line[i]=hall+k;
        memcpy(hall+k,s->rev_line[i],s->rev_n[i]*sizeof *hall);
    }
    __real_fx_render(&test,zero,zero,zero,zero,ref[2],ref[3]);
}

void __real_snd_mix(gb_sound *s,gb_bus *b,const gb_bus *other,int32_t *out);
void __wrap_snd_mix(gb_sound *s,gb_bus *b,const gb_bus *other,int32_t *out)
{
    if (!ct_wet || !stem_wet()) { __real_snd_mix(s,b,other,out); return; }
    float ref[4][GB_BLOCK]={{0}};
    int16_t samples[GB_BLOCK][4];
    ct_ref_fx(s,ref);
    __real_snd_mix(s,b,other,out);
    for (int n=0;n<GB_BLOCK;n++) for (int p=0;p<4;p++) {
        float value=(p&1?b->r:b->l)[5+p/2][n];
        float error=fabsf(value-ref[p][n]);
        if (!isfinite(value) || !isfinite(error)) twin_end(1);
        if (error>ct_residual[p/2]) ct_residual[p/2]=error;
        samples[n][p]=st_pcm(ref[p][n]);
    }
    ct_wet_frames+=GB_BLOCK;
    ct_write(ct_wet,samples,sizeof samples);
}
