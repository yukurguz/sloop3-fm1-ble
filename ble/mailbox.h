/* SPDX-License-Identifier: GPL-3.0-only */
#pragma once
#include <stdint.h>
#include <string.h>
/* IRQ owns incoming writes and reads. The main loop takes/publishes with
 * interrupts masked. No flash access, allocation or waiting in the IRQ. */
static uint8_t inbox[20],outbox[20];
static volatile uint8_t pending,available,linked;
static volatile uint32_t generation;
static void connection(int live) {
    pending=available=0;
    linked=live!=0;
    generation++;
}
static int slot_write(const uint8_t *p,unsigned n) {
    if (!linked || n<2 || n>20 || pending) return 0;
    available=0;
    memcpy(inbox,p,n);
    pending=n;
    return 1;
}
static uint8_t slot_read(const uint8_t **p) { *p=outbox; return available; }
static void publish_reply(const uint8_t *p,unsigned n,uint32_t epoch) {
    if (generation==epoch && linked && n<=20) {
        memcpy(outbox,p,n);
        available=n;
        pending=0;
    }
}
