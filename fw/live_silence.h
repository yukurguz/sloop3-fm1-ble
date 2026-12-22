/* SPDX-License-Identifier: GPL-3.0-only
 * Called only after quiet_begin(). ALNK keeps replaying the ring while
 * the synchronous RF bootstrap owns CPU0. A faded half is not silence.
 * Wait for two distinct halves without ever rendering another voice. */
#pragma once
COLD static int live_silence(void)
{
    uint32_t start = time_ticks(), seen = 0;
    while ((uint32_t)(time_ticks() - start) < 25000u * lsb) {
        if (!audio_half_free()) continue;
        int playing = audio_playing_half();
        uint32_t bit = 1u << playing;
        if (seen & bit) return 0;
        t_half = time_ticks();
        int32_t *dst = audio_free_half();
        if (audio_playing_half() != playing) return 0;
        memset(dst, 0, sizeof(*dst) * 2u * HALF_FRAMES);
        if (audio_playing_half() != playing || (uint32_t)(time_ticks() - t_half) >= half_ticks) return 0;
        audio_half_done();
        seen |= bit;
        if (seen == 3u) return 1;
    }
    return 0;
}
