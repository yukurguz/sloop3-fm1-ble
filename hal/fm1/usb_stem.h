/* SPDX-License-Identifier: GPL-3.0-only
 * Optional five-pair vendor USB recording. Control and completion live in
 * usb.c. The foreground alone lends and reuses the shared project buffer. */
#pragma once
#include "../../engine/engine.h"

#define STEM_SCRATCH 8192u
int stem_requested(void);       /* pending START, answer once from the foreground */
void stem_start(void *scratch, const gb_sound *s, float bpm); /* NULL scratch rejects a busy request */
int stem_active(void);          /* hold the scratch while recording OR draining */
void stem_stop(void);           /* abort from the foreground; ordinary STOP comes from USB */
void stem_audio(const gb_bus *b); /* one GB_BLOCK after snd_mix; clear absent inputs before mix */
#ifdef S3_LOSSLESS
/* CPU0 reserves the destination and joins the worker before stem_audio.
 * Only the worker writes the dry payload. No IRQ touches this reservation. */
uint8_t *stem_dry_target(void);
void stem_dry_encode(uint8_t *dst, const gb_bus *b);
void stem_wet_encode(uint8_t *dst, const gb_bus *b);
void stem_dry_abort(void);
#endif
#ifdef S3_WET
int stem_wet(void);             /* render DLY and REV into busA tracks 5 and 6 in S3M2/S3M3 */
#endif
#ifdef HOST
void stem_host_request(void);
#ifdef S3_WET
void stem_host_wet_request(void);
#endif
#ifdef S3_LOSSLESS
void stem_host_lossless_request(void);
void stem_host_side_request(void);
#endif
void stem_host_stop(void);
int stem_host_packet(uint8_t dst[64]);
#endif
