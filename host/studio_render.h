/* SPDX-License-Identifier: GPL-3.0-only */
#pragma once
#include <stdint.h>
#ifdef __cplusplus
extern "C" {
#endif

/* Samples of 24 MHz / 544, 16 channels per frame (panel tracks 1-5,
 * wet delay, wet reverb and the full stereo reference, in this order).
 * Round only the WAV header rate to the nearest integer. */
enum { STUDIO_RATE=44118, STUDIO_CHANNELS=16, STUDIO_MAX_BARS=1024,
       STUDIO_MAX_TAIL=1323529, STUDIO_BLOCK=64 };
enum { STUDIO_OK, STUDIO_INVALID, STUDIO_RANGE, STUDIO_EXTERNAL_BANK,
       STUDIO_CANCELLED, STUDIO_BUSY, STUDIO_EMPTY };
#define STUDIO_SONG 0x80000000u
typedef struct {
    unsigned bpm10, bars, song, music_frames, total_frames, engine[5];
} studio_info;
/* Zero continues. Nonzero aborts. The first call has pcm==NULL and
 * frames==0 and allows the caller to inspect the populated studio_info. */
typedef int (*studio_emit)(void *ctx, const int16_t *pcm, unsigned frames);
/* Optional for synth-only projects. Accept only the
 * known factory image, copied on success. Passing NULL,0 clears it. */
int studio_samples(const uint8_t *bank, unsigned bytes);
/* One saved melodic pattern, 1-based FM-1 panel track (1..4), as an
 * SMF type 0 file. No sample bank is needed. Output and source must be
 * separate. On success *written contains the complete file length. */
#define STUDIO_CLIP_MAX 4096u
int studio_clip(const uint8_t *src, unsigned len, unsigned track,
                uint8_t *midi, unsigned capacity, unsigned *written);
/* bars==0: SONG when available, otherwise one complete lead loop rounded
 * to bars. 1..1024 forces LOOP. STUDIO_SONG | count selects SONG explicitly.
 * tail_frames rounds up to a whole block. One active renderer per process. */
int studio_render(const uint8_t *src, unsigned len, unsigned bars, unsigned tail_frames,
                  studio_emit emit, void *ctx, studio_info *info);
#ifdef __cplusplus
}
#endif
