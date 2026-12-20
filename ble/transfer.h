/* SPDX-License-Identifier: GPL-3.0-only */
#pragma once
#include <stdint.h>
enum phase { IDLE, READY, READING, RECEIVING, CONFIRM, WRITING, DONE, FAILED, LOCKED };
enum cmd { AUTH=1, INFO, GET, BEGIN, PUT, FINISH, STATUS, CANCEL };
enum result { OK, DENIED, INVALID, WRONG_STATE, EMPTY, RANGE, BAD_CRC, BAD_FILE, IO_ERROR };
struct session {
    enum phase phase;
    uint32_t pin, crc, length, received;
    unsigned tries;
};
void project_storage(void);
void reset_session(struct session *s, uint32_t pin);
unsigned command(struct session *s, const uint8_t *q, unsigned n, uint8_t reply[20]);
void approve(struct session *s);
void write_step(struct session *s);
