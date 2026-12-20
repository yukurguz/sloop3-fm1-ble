/* SPDX-License-Identifier: GPL-3.0-only */
#include <assert.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
int expand_module(uint8_t *,const uint8_t *,size_t,size_t);
static unsigned char buf[0xd000], packed[32769], orig[0xd001];
static size_t load(char *p, unsigned char *b, size_t len) {
    FILE *f=fopen(p,"rb"); assert(f);
    size_t n=fread(b,1,len,f); assert(n<len && n>0); fclose(f); return n;
}
int main(int argc,char **argv) {
    assert(argc==3);
    size_t n=load(argv[1],orig,sizeof orig), m=load(argv[2],packed,sizeof packed);
    assert(expand_module(buf,packed,m,n) && !memcmp(buf,orig,n));
    assert(!expand_module(buf,packed,m,n-1));
    assert(!expand_module(buf,packed,m,sizeof buf+1));
    for(size_t k=0;k<m;k+=1+m/128) assert(!expand_module(buf,packed,k,n));
    /* Any undetected corruption of raw bytes is caught by the independent CRC in launch. */
    printf("LZMA SDK: identical %zu bytes, length and truncation checks OK\n",n);
}
