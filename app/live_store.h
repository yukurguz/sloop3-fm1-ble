/* SPDX-License-Identifier: GPL-3.0-only
 * LIVE transfer, single owner in the music application's main loop. Never
 * call this API from an IRQ. The caller excludes the editor, saves and use
 * of the 512 bytes of scratch for as long as live_store_active() is true.
 * Except for step(), call with the flash window on. */
#pragma once
#include "store.h"

#define LIVE_STORE_SCRATCH 512u

/* Snapshot of the last complete project, for the phone's backup. A new
 * project write invalidates it. INFO: 0 OK, 1 empty, -1 busy/read failure.
 * GET: 0 OK, -1 error. Read at most one page (256 bytes) per request. */
int live_store_info(uint32_t *len, uint32_t *crc);
int live_store_get(uint32_t off, void *dst, uint32_t n);

/* Begin with an idle store. 0 OK, -3 no blank space while playing (stop
 * first), -1 busy/error. No erase or program starts here. */
int live_store_begin(void *scratch, uint32_t len, uint32_t crc, int playing);
/* Strictly sequential, 1..256 bytes. 0 accepted, 1 retry the same packet, -1 error. */
int live_store_write(uint32_t off, const void *data, uint32_t n);
int live_store_active(void);

/* RAM only. Run instead of store_step at a safe time between audio halves.
 * 1 busy, 3 waiting for data, 4 written and CRC verified, 2 committed.
 * -1 flash error, -2 bad CRC. Only 1 may leave the flash window off.
 * After 2, store_proj_target() and store_proj_given() are the verified
 * address/length until the next write. They avoid a second full scan. */
int live_store_step(void);
/* At 4, call check once with the window on. 0 valid, -1 invalid (abort).
 * Commit only after approval AND a final check for unsaved changes.
 * After commit returns 0 keep pumping step to completion despite disconnect.
 * The only irreversible write is the header. */
int live_store_check(void);
int live_store_commit(void);
void live_store_abort(void);
