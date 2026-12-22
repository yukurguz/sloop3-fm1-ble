/* SPDX-License-Identifier: GPL-3.0-only
 * Format 17: prepare the five active patterns before the hand-off. The
 * ordinary reader consumes a compact prologue without the song or other
 * patterns. The complete file in NOR remains the source of truth.
 *
 * All constants below describe fields written by save_body(), not C
 * structure sizes. Keep newer formats on the ordinary load path until
 * their full-vs-staged roundtrip has been checked.
 */
enum {
    LOAD_REST = -1, LOAD_SCENE = -2, LOAD_SET = -3,
    SCENE_TRACK = 4 + 4 * GB_NPARAM + 16 + 3,
    SCENE_TRACKS = 9 + PRJ_NTRK * SCENE_TRACK,
    SCENE_MIX = 9 + PRJ_NTRK + 1 + PRJ_NTRK + 5 * PRJ_NTRK + 4 + PRJ_NTRK
              + 11 * PRJ_NTRK + 1 + 34 * PRJ_NTRK + 2 * PRJ_NTRK + 8,
    SCENE_HOME = PRJ_HOME + 2 * PRJ_NTRK + 8 + 4,
    SCENE_BYTES = SCENE_TRACKS + 6 + SCENE_MIX + 2 * SEQ_NTRK + SCENE_HOME + SEQ_NTRK
};
_Static_assert(SCENE_BYTES <= sizeof(((project_scene *)0)->sound), "LIVE header room");
static int scene_copy(rd *r, uint8_t *dst, uint32_t n)
{
    for (uint32_t i=0; i<n; i++) {
        if (!(i & 127u)) PY();
        dst[i] = (uint8_t)r8(r);
        if (r->bad) return -1;
    }
    return 0;
}

static void scene_clamp(uint8_t *hdr)
{
    /* Decode and clamp the 384 patch parameters while the old loop
     * plays. The prologue is private RAM, never written to the bank. */
    _Static_assert(sizeof(float) == 4, "project float size");
    for (int t=0; t<PRJ_NTRK; t++) {
        rd f = {hdr, 9u + t*SCENE_TRACK + 4u, SCENE_TRACKS, 0, 0, 0, 0, 0};
        PY();
        for (int i=0; i<GB_NPARAM; i++) {
            uint32_t pos = f.n;
            float value = clamp01(rf(&f));
            memcpy(hdr+pos,&value,sizeof value);
        }
    }
}

int project_live_prepare(project_scene *sc, project_fetch fetch, uint32_t len)
{
    uint8_t cache[256] __attribute__((aligned(4))); uint32_t cat = 0xFFFFFF00u;
    if (!sc || !fetch || len < 16 || len > STORE_PMAX) return -1;
    rd r = { 0, 0, len, 0, 0, fetch, cache, &cat };
    uint8_t *hdr = sc->sound;
    if (scene_copy(&r,hdr,9) || project_check(hdr,len)) return -1;
    if (hdr[4] != 17u) return 1;
    if (scene_copy(&r,hdr+9,SCENE_TRACKS-9)) return -1;
    scene_clamp(hdr);
    for (int t=0; t<SEQ_NTRK; t++) {
        sc->pat[t].steps = 16; sc->pat[t].n = 0; sc->pat[t].nlock = 0;
    }
    unsigned count = r16(&r);
    for (unsigned j=0; j<count; j++) {
        uint32_t t = r8(&r), i = r8(&r);
        if (r.bad || t >= PRJ_NTRK || i >= PRJ_NPAT) return -1;
        uint32_t cur = hdr[9u + (t+1u)*SCENE_TRACK - 1u];
        if (t < SEQ_NTRK && i == (cur < SEQ_NPAT ? cur : 0)) {
            if (read_pattern(&r,&sc->pat[t],17u)) return -1;
        } else {
            r.n += 4; uint32_t nl = r8(&r);
            r.n++; uint32_t nb = r16(&r);
            r.n += nb + nl*3;
            if (r.bad || r.n > len) return -1;
        }
    }
    uint32_t nsong = r16(&r);
    if (nsong > SEQ_SONG) return -1;
    r.n += 2 + nsong*(3+PRJ_NTRK);
    /* Empty patterns and song, then the complete track/mix controls. */
    memset(hdr + SCENE_TRACKS,0,SCENE_BYTES - SCENE_TRACKS);
    if (scene_copy(&r,hdr+SCENE_TRACKS+6,SCENE_MIX)) return -1;
    for (int t=0; t<SEQ_NTRK; t++) {
        uint32_t mask = r16(&r);
        for (; mask; mask >>= 1) if (mask & 1u)
            r.n += PS_BYTES + (t == PS_DRUM ? PS_DRUM_BYTES : 0u);
    }
    if (scene_copy(&r,hdr+SCENE_TRACKS+6+SCENE_MIX+2*SEQ_NTRK,SCENE_HOME)) return -1;
    return 0;
}
