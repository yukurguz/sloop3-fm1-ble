# SPDX-License-Identifier: GPL-3.0-only
from pathlib import Path
import lzma, zlib, sys
out=Path(sys.argv[1])
raw=(out/'radio.bin').read_bytes()
if not 0<len(raw)<=0xd000: raise ValueError('overlay crosses decoder workspace')
filters=[dict(id=lzma.FILTER_LZMA1,dict_size=32768,preset=9,lc=2,lp=0,pb=1)]
pk=lzma.compress(raw, format=lzma.FORMAT_RAW, filters=filters)
if lzma.decompress(pk, format=lzma.FORMAT_RAW, filters=filters)!=raw: raise ValueError('bad roundtrip')
(out/'radio.lzma').write_bytes(pk)
(out/'sizes.h').write_text(f'#define RAW {len(raw)}u\n#define PACKED {len(pk)}u\n#define RAW_CRC {zlib.crc32(raw)}u\n')
print(f'Radio LZMA1: {len(raw)} -> {len(pk)} bytes')
