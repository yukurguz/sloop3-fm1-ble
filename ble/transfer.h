/* SPDX-License-Identifier: GPL-3.0-only */
#pragma once
#include <stdint.h>
enum phase { IDLE, READY, READING, RECEIVING, CONFIRM, WRITING, DONE, FAILED, LOCKED, BROWSING };
enum cmd { AUTH=1, INFO, GET, BEGIN, PUT, FINISH, STATUS, CANCEL, LIST_OPEN, LIST_TITLE, LIST_POLL };
enum list_action { LIST_WAIT, LIST_LOAD, LIST_CLOSE };
struct catalog {
    uint16_t count, index;
    uint8_t action, dirty;
    struct { uint16_t index; char text[17]; } names[5];
};
enum result { OK, DENIED, INVALID, WRONG_STATE, EMPTY, RANGE, BAD_CRC, BAD_FILE, IO_ERROR };
struct session {
    enum phase phase;
    uint32_t pin, crc, length, received;
    unsigned tries;
    struct catalog list;
};
const char *list_title(const struct session *s);
void list_input(struct session *s, int delta, int play, int close);
void project_storage(void);
void reset_session(struct session *s, uint32_t pin);
unsigned command(struct session *s, const uint8_t *q, unsigned n, uint8_t reply[20]);
void approve(struct session *s);
void write_step(struct session *s);
