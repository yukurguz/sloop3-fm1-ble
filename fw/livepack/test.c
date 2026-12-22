/* SPDX-License-Identifier: GPL-3.0-only
 * Host checks for the exact LIVE decoder compiled into the entry image.
 * Exercise the decoder itself as well as the checksums that guard it.
 */
#include <assert.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
static uint8_t ram[LIVE_LEN];
static void *scratch;
#define LIVE_OUT ram
#define LIVE_MODEL ((Model *)scratch)
#include "unpack.c"

static uint8_t *read_file(const char *path, size_t *size)
{
    FILE *f = fopen(path, "rb");
    assert(f && !fseek(f, 0, SEEK_END));
    long n = ftell(f);
    assert(n > 0 && !fseek(f, 0, SEEK_SET));
    uint8_t *p = malloc((size_t)n);
    assert(p && fread(p, 1, (size_t)n, f) == (size_t)n);
    fclose(f);
    *size = (size_t)n;
    return p;
}

static uint32_t rng = 12345;
static uint32_t rnd(void)
{
    rng = rng * 1664525u + 1013904223u;
    return rng >> 4;
}

int main(int argc, char **argv)
{
    assert(argc == 4);
    unsigned trials = (unsigned)atoi(argv[3]);
    size_t n, raw;
    uint8_t *pk = read_file(argv[1], &n);
    uint8_t *bin = read_file(argv[2], &raw);
    assert(raw == LIVE_LEN && n >= 36 && n % 4 == 0);
    scratch = malloc(sizeof(Model));
    assert(scratch);
    memset(scratch, 0xa5, sizeof(Model));
    assert(!xip_unpack(pk, pk + n) && !memcmp(ram, bin, raw));
    for (size_t cut = 0; cut < n; cut++) assert(xip_unpack(pk, pk + cut));
    for (unsigned i = 0; i < trials; i++) {
        size_t index = i < 24 ? i : rnd() % n;
        uint8_t saved = pk[index];
        pk[index] ^= (uint8_t)(1 << (rnd() & 7));
        int rc = xip_unpack(pk, pk + n);
        assert(rc != 0);
        pk[index] = saved;
    }
    /* Bypass the outer check. The inner decoder must reject overrun, bad
     * offsets, missing end marker and a different decoded image itself. */
    unsigned deep = 64, refused = 0;
    for (unsigned i = 0; i < deep; i++) {
        size_t index = 24 + rnd() % word(pk + 4);
        uint8_t saved = pk[index];
        pk[index] ^= (uint8_t)(1 << (rnd() & 7));
        uint32_t a = 0, b = 0;
        for (size_t j = 24; j < n; j += 4) {
            a = a * 0x01000193u + word(pk + j);
            a ^= a >> 15;
            b = (b ^ a) * 0x9e3779b1u;
        }
        for (int j = 0; j < 4; j++) {
            pk[16 + j] = (uint8_t)(a >> (8 * j));
            pk[20 + j] = (uint8_t)(b >> (8 * j));
        }
        memset(ram, 0x5a, sizeof(ram));
        int rc = xip_unpack(pk, pk + n);
        if (rc) refused++;
        else assert(!memcmp(ram, bin, raw));
        pk[index] = saved;
    }
    printf("LIVE unpack: %zu bytes identical, %zu truncations, %u damaged, "
           "%u inner trials (%u rejected, %u unchanged), all OK\n",
           raw, n, trials, deep, refused, deep - refused);
    free(scratch);
    free(bin);
    free(pk);
    return 0;
}
