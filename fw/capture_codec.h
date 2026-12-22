/* SPDX-License-Identifier: GPL-3.0-only */
#pragma once
#include <stdint.h>

/* One 116-byte notification per 209 decimated frames. All fields little-endian:
 * 0 sequence16, 2 index32 of first decimated sample, 6 signed predictor16
 * (also first sample), 8 step index, 9 flags (bit 0: queue gap), 10..113
 * 208 IMA codes low nibble first, 114 CRC16 CCITT-FALSE over bytes 0..113.
 * Sample rate is the input clock / 3, i.e. 24000000 / (544 * 3) on FM-1.
 * The sequence skips complete dropped blocks. End at capture_count() * 209
 * samples, never append the uncommitted partial tail.
 */
enum {
    CAPTURE_PACKET_BYTES = 116,
    CAPTURE_PACKET_FRAMES = 209,
    CAPTURE_QUEUE_SLOTS = 50,
    CAPTURE_SCRATCH = 6100
};

/* CPU0 owns both ends. Never pop from an ISR. The caller reserves aligned
 * scratch exclusively until all packets are consumed or the take is aborted.
 * Pass NULL to detach before releasing that storage to the project editor.
 * capture_push alone can run with the flash window off. */
void capture_init(void *scratch);
void capture_push(const int32_t *pcm);       /* 64 frames, signed 24-bit interleaved L,R */
const uint8_t *capture_peek(void);          /* oldest complete packet, stable until pop */
void capture_pop(void);
uint32_t capture_count(void);               /* completed blocks, including dropped blocks */
