/* SPDX-License-Identifier: GPL-3.0-only
 * The one-shot radio module is decoded in scratch RAM, never over the DSP image.
 * The complete 32 KiB slot is checked by the launcher before entering this code. */
#include <stdint.h>
#include "LzmaDec.h"

#ifdef TEST_DECODER
static uint32_t workspace[3072];
#else
#define workspace ((uint32_t *)(uintptr_t)0x01c66000)
#endif
static void *allocate(ISzAllocPtr a, size_t n) {
    (void)a;
    return n <= 12288 ? workspace : 0; /* one probability table; dictionary = output */
}
static void release(ISzAllocPtr a, void *p) { (void)a; (void)p; }

int expand_module(uint8_t *dst, const uint8_t *src, size_t n, size_t expected) {
    static const ISzAlloc alloc = { allocate, release };
    /* raw LZMA1, lc=2, lp=0, pb=1, 32 KiB dictionary */
    static const unsigned char props[5] = {47,0,128,0,0};
    if (!expected || expected > 0xd000 || !n || n > 32768) return 0;
    ELzmaStatus status;
    SizeT out=expected, in=n;
    int rc=LzmaDecode(dst,&out,src,&in,props,5,LZMA_FINISH_END,&status,&alloc);
    return rc==SZ_OK && status==LZMA_STATUS_FINISHED_WITH_MARK && out==expected && in==n;
}
#ifndef TEST_DECODER
#include "../app/store.h"
#include "sizes.h"
extern const uint8_t packed_start[];
__attribute__((section(".boot"),used))
void launch(void) {
    uint8_t *dst=(uint8_t *)0x01c59000;
    if (expand_module(dst,packed_start,PACKED,RAW) && crc32_ieee(0,dst,RAW)==RAW_CRC) {
        __asm__ volatile("csync" ::: "memory");
        ((void (*)(void))(uintptr_t)dst)();
    }
    /* Never fall through into an audio session with overwritten delay lines. */
    for (;;) {}
}
#endif
