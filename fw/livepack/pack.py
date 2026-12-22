#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Pack the LIVE RAM image. The destination itself is the LZMA dictionary."""
import lzma
from pathlib import Path
import struct
import sys

# The AC791N has two-byte instructions. Keep one parity bit for the literal and
# length contexts, and the top three bits of the previous byte for literals.
FILTER = dict(id=lzma.FILTER_LZMA1, preset=9 | lzma.PRESET_EXTREME, lc=3, lp=1,
              pb=1, dict_size=1 << 19)


def sums(data):
    a = b = 0
    for (word,) in struct.iter_unpack("<I", data):
        a = (a * 0x01000193 + word) & 0xffffffff
        a ^= a >> 15
        b = ((b ^ a) * 0x9e3779b1) & 0xffffffff
    return a, b


def pack(src):
    if not src or len(src) % 4:
        raise ValueError("expected a nonempty word-aligned RAM image")
    raw = lzma.compress(src, format=lzma.FORMAT_RAW, filters=[FILTER])
    payload = raw + bytes(-len(raw) % 4)
    return struct.pack("<6I", len(src), len(raw), *sums(src), *sums(payload)) + payload


if __name__ == "__main__":
    source = Path(sys.argv[1]).read_bytes()
    image = pack(source)
    Path(sys.argv[2]).write_bytes(image)
    print("LIVE ram.bin %d bytes -> %d bytes (LZMA1 including header and padding)"
          % (len(source), len(image)))
