# SPDX-License-Identifier: GPL-3.0-only
"""Independent PC decoder and corruption checks for S3M3 and S3M4."""
from array import array
from pathlib import Path
from struct import pack_into, unpack_from
from zlib import crc32
import sys


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def packet_crc(b):
    return crc32(b[32:], crc32(b'\0\0\0\0', crc32(b[:28])))


def decode(b):
    require(64 <= len(b) <= 29*64 and b[8]*64 == len(b), "length")
    side = b[4:8] == b'S3M4'
    require(side or (b[4:8] == b'S3M3' and b[9] == 0 and not any(b[24:28])), "header")
    require(packet_crc(b) == unpack_from('<I', b, 28)[0], "CRC32")
    out = array('H', [0])*896
    pos = 32
    for ch, width in enumerate(b[10:24]):
        require(width <= 16, "width")
        size = 128 if width == 16 else 2+(width*63+7)//8
        require(pos+size <= len(b), "truncated channel")
        end = pos+size
        if width == 16:
            v = array('H')
            v.frombytes(b[pos:end])
            if sys.byteorder != 'little':
                v.byteswap()
        else:
            prev = unpack_from('<H', b, pos)[0]
            v = array('H', [prev])
            if width == 0:
                v *= 64
            else:
                bits = int.from_bytes(b[pos+2:end], 'little')
                mask = (1 << width)-1
                for _ in range(63):
                    z = bits & mask
                    bits >>= width
                    delta = -((z+1)//2) if z & 1 else z//2
                    prev = (prev+delta) % 65536
                    v.append(prev)
                require(not bits, "unused bits")
        if side and ch < 10 and ch % 2:
            gain = b[9 if ch == 1 else 23 + ch//2]
            for i, left in enumerate(out[ch-1::14]):
                if left >= 32768:
                    left -= 65536
                v[i] = (v[i] + (gain*left)//128) % 65536
        out[ch::14] = v
        pos = end
    require((pos+63)//64 == b[8] and not any(b[pos:]), "padding")
    if sys.byteorder != 'little':
        out.byteswap()
    return unpack_from('<I', b)[0], out.tobytes()


def blocks(data):
    off = 0
    while off < len(data):
        require(len(data)-off >= 64, "truncated header")
        size = data[off+8]*64
        require(0 < size <= len(data)-off, "invalid block size")
        yield data[off:off+size]
        off += size


def stream(data):
    total = 0
    for block in blocks(data):
        require(block[4:8] == data[4:8], "format switch")
        first, pcm = decode(block)
        require(first == total, "gap, duplicate or reorder")
        yield pcm
        total = (total+64) & 0xffffffff


def reject(b, reason=None):
    try:
        decode(b)
    except ValueError as e:
        require(reason is None or str(e) == reason, "unexpected rejection: "+str(e))
        return
    raise AssertionError("accepted invalid block")


def update_crc(b):
    pack_into('<I', b, 28, packet_crc(b))


def selftest():
    data = Path("fixture.bin").read_bytes()
    pcm = Path("fixture.pcm").read_bytes()
    packets = list(blocks(data))
    require(len(packets) == 17 and b''.join(stream(data)) == pcm, "PCM mismatch")
    compact = Path("fixture-side.bin").read_bytes()
    sides = list(blocks(compact))
    require(len(sides) == len(packets) and all(b[4:8] == b'S3M4' and len(b) <= len(a)
            for a,b in zip(packets,sides)), "S3M4 size or signature")
    require(b''.join(stream(compact)) == pcm, "S3M4 reconstruction")
    pan = Path("pan-side.bin").read_bytes()
    require([pan[9],*pan[24:28]] == [23,46,69,92,115], "pan coefficients")
    require(b''.join(stream(pan)) == Path("pan.pcm").read_bytes(), "pan reconstruction")
    for block in sides:
        for index in (9,24,25,26,27):
            damaged = bytearray(block)
            damaged[index] ^= 1
            reject(damaged, "CRC32")
    for a, b in ((sides, packets), (packets, sides)):
        try:
            list(stream(a[0] + b[1]))
        except ValueError as e:
            require(str(e) == "format switch", "format diagnostic")
        else:
            raise AssertionError("accepted format switch")
    print("PASS S3M4 signed Q7 prediction, size, CRC and stream negotiation")
    for b in reversed(packets):
        first, raw = decode(b)
        require(raw == pcm[first*28:(first+64)*28], "restart mismatch")
    for damaged in (packets[1:], packets[0:2]+packets[1:], packets[:3]+packets[4:]):
        try:
            list(stream(b''.join(damaged)))
        except ValueError as e:
            require(str(e) == "gap, duplicate or reorder", "gap diagnostic")
        else:
            raise AssertionError("accepted discontinuous stream")
    print(f"PASS {len(pcm)//2} exact PCM16 values, all 17 independent restarts, explicit gap/duplicate rejection")
    flips = 0
    for block in packets:
        b = bytearray(block)
        for n in range(len(b)):
            reject(b[:n])
            for bit in range(8):
                b[n] ^= 1 << bit
                reject(b)
                b[n] ^= 1 << bit
                flips += 1
    print(f"PASS rejected {flips} one-bit corruptions and {len(data)} truncated blocks")
    # Forged valid CRC must not mask malformed framing or padding.
    for which, offset, value, why in (
            (0, 4, 0, "header"), (0, 9, 1, "header"), (0, 26, 1, "header"),
            (0, 10, 17, "width"), (0, 63, 1, "padding"),
            (0, 10, 16, "truncated channel"), (2, 43, 128, "unused bits")):
        b = bytearray(packets[which])
        b[offset] = value
        update_crc(b)
        reject(b, why)
    b = bytearray(packets[0])+bytearray(64)
    b[8] = 2
    update_crc(b)
    reject(b, "padding")
    print("PASS malformed headers, overlong blocks, unused bits and nonzero padding with recomputed CRC")


if __name__ == "__main__":
    if len(sys.argv) == 1:
        selftest()
    elif len(sys.argv) == 3:
        with Path(sys.argv[2]).open("wb") as dst:
            for frame in stream(Path(sys.argv[1]).read_bytes()):
                dst.write(frame)
    else:
        sys.exit("usage: usb_lossless.py [stream.usb output.pcm]")
