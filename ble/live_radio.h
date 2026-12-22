/* SPDX-License-Identifier: GPL-3.0-only */
#pragma once
#include <stdint.h>

/* CPU0 main loop only, with XIP on and interrupts enabled. First start:
 * after irq_start(), except Solo which enables only BLE from CLI. Subsequent
 * project changes leave the link up. */
void live_radio_start(void);
#ifdef S3_RF_BOOT
/* One-shot only, after the verified copy, while IRQ, USB, CPU1 and ALNK
 * are off. The music UI can resume advertising, never calibrate. */
int live_radio_prepare(void);
int live_radio_events(void);
int live_radio_established(void);
int live_radio_prepared(void);
#ifdef S3_RF_SOLO
int live_radio_pending(void);
#endif
#elif defined(S3_RF_CHECK)
int live_radio_needs_boot(void);
#endif
/* Retained bootstrap stage, RF group and operation for a watchdog report. */
uint32_t live_radio_boot_trace(void);
#ifdef S3_RF_GATE
uint32_t live_irq_trace(void); /* interrupted handler and low 16 bits of IRQ count */
#endif
void live_radio_stop(void);
int live_radio_up(void);       /* RF advertising or connected */
int live_radio_linked(void);
uint32_t live_radio_epoch(void);
uint32_t live_radio_pin(void); /* fresh six-digit application code */

/* One outstanding ATT request. The owner must reply before taking another.
 * Both operations reject a stale connection generation. */
unsigned live_radio_take(uint8_t q[20], uint32_t epoch);
void live_radio_reply(const uint8_t r[20], unsigned n, uint32_t epoch);

#ifdef S3_CAPTURE
/* Foreground only. Call ready once on a fresh START. During capture and
 * drain, valid stays false after *any* subscription or transport loss,
 * including a quick disconnect/re-enable between foreground polls. */
int live_audio_ready(void);     /* validate and arm a new capture */
int live_audio_valid(void);     /* single load, does not rearm */
/* Each notification is a 116-byte copy.
 * 1 queued, 0 backpressure, -1 unavailable/invalid. */
int live_audio_notify(const uint8_t *packet);
int live_audio_drained(void);   /* no queued or LL-unacknowledged audio PDU */
void live_audio_clear(void);    /* discard queued audio, leave DMA ownership intact */
#endif
