/* SPDX-License-Identifier: GPL-3.0-only
 * Two pages in the editor's scratch. Fill the second page while the first
 * is being programmed. Never give the flash a partial page except at EOF.
 * P.state in store.c is the single source of truth about ownership. */
#include "live_store.h"

#if defined(__PI32V2__)
#define XT __attribute__((section(".xtext.store")))
#elif defined(HOST)
#define XT __attribute__((section("tw_xt")))
#else
#define XT
#endif

static uint8_t *buf;
static uint32_t total, received, consumed;

XT int live_store_begin(void *scratch, uint32_t len, uint32_t crc, int playing)
{
    if (!scratch) return -1;
    int saved = store_no_erase;
    store_no_erase = playing || saved;
    int rc = store_proj_begin(len, crc, STORE_STAGE);
    store_no_erase = saved;
    if (rc) return rc;
    buf = scratch;
    total = len;
    received = consumed = 0;
    return 0;
}

XT int live_store_write(uint32_t off, const void *data, uint32_t n)
{
    if (!live_store_active() || off != received || !data || !n ||
        n > total - received || n > 256u) return -1;
    if (received - consumed + n > LIVE_STORE_SCRATCH) return 1;
    const uint8_t *src = data;
    for (uint32_t i = 0; i < n; i++) buf[(received + i) % LIVE_STORE_SCRATCH] = src[i];
    received += n;
    return 0;
}

int live_store_step(void)
{
    if (!live_store_active()) return -1;
    int rc = store_step();
    if (rc != 3) return rc;
    /* Only a request for MORE proves that the driver no longer needs the
     * previous bytes. The next page always begins at offset 0 or 256. */
    consumed = store_proj_given();
    uint32_t n = received - consumed;
    if (n < 256u && received < total) return 3;
    store_proj_give(buf + consumed % LIVE_STORE_SCRATCH, n < 256u ? n : 256u);
    return 1;
}
