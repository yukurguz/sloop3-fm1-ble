/* SPDX-License-Identifier: GPL-3.0-only */
#pragma once
#include <stdint.h>

/* Stop and wait, one request per ATT write, at most 20 bytes each way.
 * Request [serial, op, body...], response [serial, op, result, body...].
 * All multibyte fields are little-endian. Commands 1..11 keep PHONE's wire
 * values. After AUTH(1), probe HEARTBEAT(12) without a body. A LIVE peer
 * returns [1, phase, error]. LK_INVALID selects the legacy PHONE path.
 *
 * Flow: LIST_OPEN(9, count16 [,cursor16]), LIST_TITLE(10, index16, ASCII),
 * LIST_POLL(11) -> [index16, action, has_title]. Use CANCEL(8) to exit.
 * Read INFO(2) -> [length16, CRC32], then GET(3, offset16) in 17-byte
 * increments. Release a read-only snapshot with CANCEL. To replace, retain
 * the snapshot until BEGIN(4, length16, CRC32), PUT(5, offset16, 1..16
 * bytes) -> [nextOffset16], FINISH(6). Only retry a definite LK_BUSY.
 * Use STATUS(7) or HEARTBEAT while awaiting the panel and bar. A cancel
 * racing the commit returns LK_STATE. Read the terminal result before
 * starting another operation. A disconnect invalidates the session. */
enum live_phase {
    LIVE_IDLE, LIVE_READY, LIVE_READING, LIVE_RECEIVING, LIVE_CONFIRM,
    LIVE_WRITING, LIVE_DONE, LIVE_FAILED, LIVE_LOCKED, LIVE_BROWSING, LIVE_ARMED
};
enum live_result {
    LK_OK, LK_DENIED, LK_INVALID, LK_STATE, LK_EMPTY, LK_RANGE, LK_CRC,
    LK_FILE, LK_IO, LK_BUSY, LK_DIRTY, LK_STOP
};
enum live_action { LIVE_WAIT, LIVE_LOAD, LIVE_CLOSE };
struct live_session {
    uint32_t pin, crc;
    uint16_t length, received, index, count;
    uint8_t phase, dirty, error, action;
#ifdef S3_SET
    uint16_t echoed;
    uint8_t temporary;
#endif
};
#ifdef S3_SET
/* OP18() -> [version, limit LE16, RAM active]. BEGIN with a trailing
 * byte 1 requests a volatile project. Read it back BEFORE FINISH with
 * OP18(offset LE16), in order, as for GET. No change to ordinary BEGIN. */
#define LIVE_SET_MAX 8704u
extern uint8_t live_set_active;
uint8_t *live_set_data(void);
int live_set_info(uint32_t *len, uint32_t *crc);
int live_set_get(uint32_t off, void *dst, uint32_t n);
#endif
extern struct live_session live;       /* dirty = redraw requested; clear after drawing */
#ifdef S3_RF_GATE
/* During cold pairing only the PIN, link status and capability probes
 * are available. Only a local panel gesture can leave this state. */
extern uint8_t live_pair_only;
int live_pair_ready(void);
#endif
const char *live_title(void);          /* selected item or NULL; never a phone path */
void live_input(int delta, int play, int close, int save);
void live_transfer_pump(uint32_t now, uint32_t lsb); /* time_ticks(), ticks per us */
void live_leave(void);                 /* panel left LIVE; cancel any reversible work */
int live_committing(void);             /* ARMED -> WRITING at boundary; 1 iff permitted */
void live_complete(int error);         /* main calls on failure, or after loading, LK_OK */

/* Implemented in main.c. Return LK_*. All called with the flash window open;
 * store_step is driven separately by the RAM-resident main loop. */
int live_begin(uint32_t length, uint32_t crc);
int live_finish(void);                 /* LK_BUSY until final validation */
int live_can_arm(void);                /* guard source at INFO, SAVE and commit */

#ifdef S3_TRAIN
/* Opcode 14, explicit one-tap authorization for the next INFO only.
 * It expires before INFO or on cancellation, fault, list, or link reset. */
int live_quick(void);
#endif

#ifdef S3_CAPTURE
int capture_active(void);
void capture_drop(void);
int capture_request(unsigned op,const uint8_t *q,unsigned n,uint8_t *r,unsigned *len);
#endif
