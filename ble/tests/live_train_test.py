#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""TRAIN v1 over the real LIVE dispatcher. Synthetic clock, panel and NOR only."""
import random
import struct
import subprocess
import sys
import zlib

AUTH, INFO, GET, BEGIN, PUT, FINISH, STATUS, CANCEL, OPEN, TITLE, POLL, BEAT, TRAIN, QUICK, MIX = range(1, 16)
OK, DENIED, INVALID, STATE, EMPTY, RANGE, CRC, FILE, IO, BUSY, DIRTY, STOP = range(12)
IDLE, READY, READING, RECEIVING, CONFIRM, WRITING, DONE, FAILED, LOCKED, BROWSING, ARMED = range(11)
MASK = (1 << 27)-1
peer = subprocess.Popen([sys.argv[1]], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
serial = 0
pin = struct.pack('<I', 123456)
meter = bytes(range(17))


def line(s):
    peer.stdin.write(s+'\n')
    peer.stdin.flush()
    r = peer.stdout.readline()
    assert r, ('peer exited after', s)
    return r.strip()


def call(op, body=b'', error=OK):
    global serial
    serial += 1
    q = bytes([serial & 255, op])+body
    assert 2 <= len(q) <= 20
    r = bytes.fromhex(line(q.hex()))
    assert 3 <= len(r) <= 20 and r[:2] == q[:2] and r[2] == error, (serial, q, r, error, line('!v'))
    if error:
        assert len(r) == 3
    return r[3:]


def phase(p, error=0):
    assert call(STATUS) == bytes([p])
    assert call(BEAT) == bytes([1, p, error])
    assert call(MIX) == meter


def lights(on=0, bright=0, dim=0, octv=0):
    got = tuple(map(int, line('!lights').split()))
    assert got == (on, bright, dim, octv), got


def keys(down, up):
    line(f'!keys {down} {up}')


def context(enabled=1, base=53, track=0, held=0):
    line(f'!context {enabled} {base} {track} {held}')


def advance(ms):
    line(f'!advance {ms}')


def now():
    return int(line('!ms'))


def snap(data=None, held=0, base=53, track=0):
    if data is None:
        data = call(TRAIN, b'\x01')
    tag, seq, when, mask, b, tr = struct.unpack('<BHHIBB', data)
    assert (tag, when, mask, b, tr) == (128, now(), held, base, track), data
    lights(1)
    return seq


def stop():
    assert not call(TRAIN, b'\x03')
    lights()


def tick(ack, cue=0, at=0, a=0, b=0, octv=0, error=OK):
    body = struct.pack('<BHBHIIB', 2, ack & 65535, cue & 255, at & 65535, a, b, octv)
    return call(TRAIN, body, error)


def events(data, ack, ms, expected):
    count, first, when = struct.unpack_from('<BHH', data)
    got = list(struct.iter_unpack('<BH', data[5:]))
    assert count <= 4 and len(got) == count and first == (ack & 65535) and when == (ms & 65535)
    assert got == expected, (got, expected)
    return (first+count) & 65535


def auth():
    assert call(AUTH, pin) == b'\x01'
    phase(READY)


def start_checks():
    line('!mix '+meter.hex())
    for op in [TRAIN, QUICK, MIX]:
        call(op, error=DENIED)
        call(op, b'\x00', DENIED)
    auth()
    assert call(TRAIN, b'\x00') == b'\x01\x1b\x04'
    assert call(QUICK, b'\x00') == b'\x01'
    call(MIX, b'\x00', INVALID)
    stop()
    stop()
    tick(0, error=STATE)
    context(0)
    call(TRAIN, b'\x01', BUSY)
    context(1, 255, 4, MASK | (1 << 31))
    seq = snap(held=MASK, base=255, track=4)
    phase(READY)
    for op in [INFO, GET, BEGIN, PUT, FINISH, CANCEL, OPEN, TITLE, POLL]:
        call(op, error=BUSY)
    call(QUICK, b'\x01', BUSY)
    events(tick(seq, a=MASK, b=MASK), seq, now(), [])
    lights(1, MASK)
    context(1, 255, 3)
    lights()
    tick(seq, error=STATE)
    snap(base=255, track=3)
    context()
    lights()
    snap()
    context(0)
    lights()
    tick(seq, error=STATE)
    context()
    call(OPEN, b'\x04\x00')
    call(TRAIN, b'\x01', BUSY)
    phase(BROWSING)
    call(CANCEL)
    print('PASS authentication, probe, exclusive lesson, drum/track/base changes, held mask, 17-byte mix status')


def timing():
    seq = snap()
    assert now() == 0
    # Preserve a sub-ms remainder over many foreground calls.
    for _ in range(61):
        line('!ticks 983')
    assert now() == 0
    line('!ticks 37')
    assert now() == 1
    events(tick(seq, 255, 0, 3, 7, 2), seq, 1, [])
    lights(1, 3, 4, 2)
    tick(seq, 0, 1001, 5, 6, 1)
    tick(seq, 0, 0, 9, 0)
    advance(999)
    lights(1, 3, 4, 2)
    advance(1)
    lights(1, 5, 2, 1)
    tick(seq, 1, now()-50, 9, 3)
    lights(1, 9, 2)
    tick(seq, 2, now()+100, 16)
    tick(seq, 3, now()+125, 8, 12, 2)
    advance(100)
    lights(1, 9, 2)
    advance(25)
    lights(1, 8, 4, 2)
    tick(seq, 4, now()+1001, 1, error=RANGE)
    tick(seq, 4, a=1 << 27, error=RANGE)
    tick(seq, 4, b=1 << 31, error=RANGE)
    tick(seq, 4, octv=3, error=RANGE)
    lights(1, 8, 4, 2)
    advance(1374)
    phase(READY)
    lights(1, 8, 4, 2)
    advance(1)
    lights()
    tick(seq, error=STATE)
    # Cross both local millisecond rollover and the 32-bit hardware timer.
    advance(30000)
    phase(READY)
    advance(65520-now())
    seq = snap()
    keys(1, 0)
    events(tick(seq, 1, 20, 4, 8), seq, 65520, [(128, 65520)])
    advance(35)
    lights(1)
    advance(1)
    lights(1, 4, 8)
    keys(0, 1)
    seq = events(tick(seq, 1, 20), seq, 20, [(128, 65520), (0, 20)])
    tick(seq, 2, 0, 1)
    advance(1499)
    tick(seq, 2, 0, 0)
    advance(1499)
    lights(1, 1)
    advance(1)
    lights()
    print('PASS timer remainder, raw clock wrap, ms16 and cue wrap, scheduled/replaced/late hints, exact 1500 ms TTL')


def queue():
    context()
    seq = snap()
    stamp = now()
    keys(7, 0)
    advance(13)
    keys(0, 7)
    a = [(128+i, stamp) for i in range(3)] + [(i, stamp+13) for i in range(3)]
    events(tick(seq), seq, stamp+13, a[:4])
    events(tick(seq), seq, stamp+13, a[:4])
    events(tick(seq+1), seq+1, stamp+13, a[1:5])
    seq = events(tick(seq+4), seq+4, stamp+13, a[4:])
    tick(seq, 1, a=MASK)
    keys(1 << 26, 0)
    # Reject an ACK for a queued but as-yet-unreported edge.
    seq = snap(tick(seq+1, 2, a=MASK), held=1 << 26)
    tick(seq, 3, now()+150, 1)
    keys(1 << 26, 1 << 26)
    seq = events(tick(seq, 3), seq, now(), [(26, now()), (154, now())])
    tick(seq)
    seq = snap(tick(seq-1), held=1 << 26)
    advance(160)
    lights(1)
    line('!overflow')
    lights(1)
    seq = snap(tick(seq, 200, a=MASK), held=1 << 26)
    events(tick(seq, 200, a=1), seq, now(), [])
    lights(1, 1)
    keys(0, 1 << 26)
    seq = snap()
    events(tick(seq), seq, now(), [])
    tick(seq, 2, a=5)
    line('!d')
    lights()
    call(TRAIN, b'\x01', DENIED)
    auth()
    tick(seq, error=STATE)
    print('PASS partial/repeated ACK, lost reply, invalid ACK and overflow SNAP, fast retrigger, refresh and link loss')


def stress():
    context()
    seq = snap()
    current = now()
    initial = seq
    writes = line('!m0')
    burst = [(128+i) for i in range(27)] + list(range(27)) + [v for i in range(5) for v in (128+i, i)]
    for i in range(1050):
        # Exactly 64 events simultaneously in flight. Exercise both ring
        # slots and 16-bit wire sequence rollover, including ACK retries.
        advance(107)
        current=(current+107)&65535
        keys(MASK, 0)
        keys(0, MASK)
        keys(31, 31)
        for k in range(0, 64, 4):
            data = tick(seq, i, 0, 1 << (i % 27), MASK, i % 3)
            if k == 4:
                assert tick(seq, i) == data
            seq = events(data, seq, current, [(v, current) for v in burst[k:k+4]])
        events(tick(seq, i), seq, current, [])
        lights(1, 1 << (i % 27), MASK ^ (1 << (i % 27)), i % 3)
    assert seq == (initial+67200)&65535
    assert line('!m0') == writes
    stop()
    print('PASS 67200 physical edges, full 64-slot FIFO, wire sequence and timestamp wraps, replay, zero writes')


def malformed():
    rng = random.Random(1301)
    seq = snap()
    for n in range(19):
        for op in range(5):
            if (op in (0, 1, 3) and n == 1) or (op == 2 and n == 15):
                continue
            body = (bytes([op])+rng.randbytes(n))[:n]
            call(TRAIN, body, INVALID)
    for _ in range(500):
        bad = 1 << rng.randrange(27, 32)
        tick(seq, rng.randrange(256), a=bad, error=RANGE)
    lights(1)
    stop()
    print('PASS all malformed command lengths, high-mask rejection and no stale LEDs')


def u16(n):
    return struct.pack('<H', n)


def header(data):
    return u16(len(data))+struct.pack('<I',zlib.crc32(data))


def download():
    h = call(INFO)
    n = struct.unpack('<HI', h)[0]
    data = b''.join(call(GET, u16(i)) for i in range(0, n, 17))
    assert h == header(data)
    return data


def quick(on):
    assert int(line('!quick')) == on


def arm():
    assert not call(QUICK, b'\x01')
    quick(1)


def upload(data, bad_crc=False, pause=False):
    hdr=header(data)
    if bad_crc:
        hdr=hdr[:-1]+bytes([hdr[-1]^1])
    call(BEGIN, hdr)
    for i in range(0,len(data),16):
        if pause and i+16 >= len(data):
            line('!h1')
        chunk=data[i:i+16]
        assert call(PUT,u16(i)+chunk) == u16(i+len(chunk))


def quick_cases():
    arm()
    call(INFO,error=EMPTY)
    quick(0)
    call(CANCEL)
    line('!p45')
    a = download()
    call(CANCEL)
    line('!p55')
    b = download()
    call(CANCEL)
    assert a != b
    arm()
    call(QUICK,b'\x02')
    quick(0)
    # Simulate a lost reply to a one-tap selection. An explicit revoke
    # before a later manual replacement must force physical confirmation.
    call(QUICK, b'\x01')
    call(QUICK, b'\x02')
    assert download()==b
    upload(a)
    call(FINISH)
    phase(CONFIRM)
    line('!b')
    phase(CONFIRM)
    call(CANCEL)
    arm()
    advance(10000)
    quick(0)
    arm()
    call(OPEN,u16(3))
    quick(0)
    call(QUICK,b'\x01',STATE)
    call(CANCEL)
    arm()
    line('!d')
    quick(0)
    auth()
    arm()
    line('!g9')
    call(INFO,error=BUSY)
    line('!g0')
    quick(0)
    arm()
    call(INFO)
    call(BEGIN,header(a),STATE)
    quick(0)
    call(CANCEL)
    arm()
    call(INFO)
    quick(1)
    call(INFO)
    quick(0)
    call(CANCEL)
    arm()
    assert download()==b
    line('!g9')
    call(BEGIN,header(a),BUSY)
    line('!g0')
    quick(0)
    call(CANCEL)
    arm()
    assert download()==b
    call(BEGIN,header(a))
    line('!h1')
    for i in range(0,512,16):
        call(PUT, u16(i)+a[i:i+16])
    call(PUT,u16(512)+a[512:528],BUSY)
    quick(1)
    line('!h0')
    assert call(PUT,u16(512)+a[512:528])==u16(528)
    quick(1)
    call(CANCEL)
    quick(0)
    arm()
    assert download()==b
    upload(a,bad_crc=True)
    call(FINISH,error=CRC)
    quick(0)
    phase(FAILED,CRC)
    snap()
    stop()
    arm()
    assert download()==b
    upload(a)
    call(FINISH)
    phase(ARMED)
    line('!d')
    quick(0)
    line('!b')
    auth()
    arm()
    assert download()==b
    upload(a)
    call(FINISH)
    phase(ARMED)
    line('!f')
    phase(FAILED,IO)
    quick(0)
    arm()
    assert download()==b
    upload(a,pause=True)
    call(FINISH,error=BUSY)
    quick(1)
    line('!h0')
    call(FINISH)
    phase(ARMED)
    quick(1)
    call(CANCEL)
    quick(0)
    arm()
    assert download()==b
    upload(a)
    line('!g10')
    call(FINISH)
    phase(FAILED,DIRTY)
    quick(0)
    line('!g0')
    arm()
    assert download()==b
    upload(a)
    call(FINISH)
    phase(ARMED)
    quick(1)
    line('!b')
    phase(DONE)
    quick(0)
    snap()
    phase(DONE)
    stop()
    assert download()==a
    upload(b)
    call(FINISH)
    phase(CONFIRM)
    quick(0)
    call(TRAIN,b'\x01',BUSY)
    line('!b')
    phase(CONFIRM)
    line('!s')
    phase(ARMED)
    line('!b')
    phase(DONE)
    assert download()==b
    call(CANCEL)
    print('PASS one-tap explicitly armed once, backup guard, PUT/FINISH retry, SAVE fallback and stale authorization')
    print('PASS explicit revoke after lost selection reply, snapshot refresh, disconnect before bar, failed header write')


try:
    start_checks()
    timing()
    queue()
    stress()
    malformed()
    quick_cases()
    print('PASS',serial,'real LIVE dispatcher transactions, TRAIN v1, one-tap and meter framing')
finally:
    peer.stdin.close()
    assert peer.wait(timeout=5)==0
