/* SPDX-License-Identifier: GPL-3.0-only
 * --wrap=fx_render. Keep the original function, arguments and order of
 * operations on the master intact. The linker checks the local rev_y
 * symbol in fx.o and exports a read-only view of that block. */
_Static_assert(NTRK == 5 && GB_NTRACK >= 7 && GB_BLOCK == 64, "S3M2 tap layout");
extern const float __wet_rev_y[8][GB_BLOCK];
void __real_fx_render(gb_sound *, const float *, const float *, const float *, const float *, float *, float *);

#ifdef S3_LOSSLESS
/* The second core's voice job is already joined at this point. Its next
 * voice job cannot start until the mixer returns and dry_join completes.
 * On target the mailbox check word covers the entire destination address. */
static int dry_pending;
#ifdef HOST
static uint8_t *dry_host;  /* 64-bit host pointers do not fit the mailbox */
#endif
static void job_dry(uint32_t arg)
{
#ifdef HOST
    (void)arg;
    stem_dry_encode(dry_host, &busA);
#else
    stem_dry_encode((uint8_t *)(uintptr_t)arg, &busA);
#endif
}
static void job_wet(uint32_t arg)
{
#ifdef HOST
    (void)arg;
    stem_wet_encode(dry_host, &busA);
#else
    stem_wet_encode((uint8_t *)(uintptr_t)arg, &busA);
#endif
}
static void dry_join(void)
{
    if (!dry_pending) return;
    dry_pending = 0;
    if (cpu1_wait(600u)) {
        /* Revoke CPU1's access before the serial path rewrites any bytes.
         * Packing is pure, so a retry does not advance the instrument. */
        cpu1_stop(); two = 0; c1_fail++;
        stem_dry_abort();
    }
}
#endif

void __wrap_fx_render(gb_sound *s, const float *dl, const float *dr,
                      const float *rl, const float *rr, float *l, float *r)
{
    /* CPU1 has finished. Mixer strips are dead after master_pre. Keep
     * only the two pre-FX channels in unused strips, never on the stack. */
    int tap = capture_mode == CAP_STEMS && s == &S && stem_wet();
#ifdef S3_LOSSLESS
    uint8_t *dst = 0;
#endif
    if (tap) {
#ifdef S3_LOSSLESS
        /* Only strips 0..4 have their final samples. Strips 5..6, DSP
         * state, all USB queue indices and the publication stay on CPU0. */
        if (two && hs[HS_CORE2]) {
            dst = stem_dry_target();
#ifdef HOST
            dry_host = dst;
#endif
            if (dst) dry_pending = cpu1_run(job_dry, (uint32_t)(uintptr_t)dst);
        }
#endif
        memcpy(busA.l[5], l, sizeof busA.l[5]);
        memcpy(busA.r[5], r, sizeof busA.r[5]);
    }
    __real_fx_render(s, dl, dr, rl, rr, l, r);
    if (!tap) return;
    /* Reconstruct the actual return from the eight filtered FDN outputs,
     * not the reverb sends. Subtract the pre-FX mix and this return from
     * the post-FX mix. Only the recorded delay has float subtraction
     * roundoff. The following chorus and master processing are downstream. */
    for (int n=0; n<GB_BLOCK; n++) {
        float a = (__wet_rev_y[0][n] + __wet_rev_y[2][n] +
                   __wet_rev_y[4][n] + __wet_rev_y[6][n]) * 0.5f;
        float b = (__wet_rev_y[1][n] + __wet_rev_y[3][n] +
                   __wet_rev_y[5][n] + __wet_rev_y[7][n]) * 0.5f;
        busA.l[5][n] = (l[n] - busA.l[5][n]) - a;
        busA.r[5][n] = (r[n] - busA.r[5][n]) - b;
        busA.l[6][n] = a;
        busA.r[6][n] = b;
    }
#ifdef S3_LOSSLESS
    /* Try once. If CPU1 still owns the dry prefix, dispatch refuses the
     * second job. After the common join CPU0 will then finish the block.
     * If accepted, the master post-processing hides most of the tail. */
    if (dry_pending) (void)cpu1_run(job_wet, (uint32_t)(uintptr_t)dst);
#endif
}
