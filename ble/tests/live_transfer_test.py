#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Run the unmodified LIVE parser + storage with a simulated radio and NOR.
Input files are generated in memory by SLOOP itself. No hardware or Bluetooth.
"""
import random
import struct
import subprocess
import sys
import zlib

AUTH, INFO, GET, BEGIN, PUT, FINISH, STATUS, CANCEL, OPEN, TITLE, POLL, HEARTBEAT = range(1, 13)
IDLE, READY, READING, RECEIVING, CONFIRM, WRITING, DONE, FAILED, LOCKED, BROWSING, ARMED = range(11)
OK, DENIED, INVALID, STATE, EMPTY, RANGE, CRC, FILE, IO, BUSY, DIRTY, STOP = range(12)
peer = subprocess.Popen([sys.argv[1]], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
serial = 0
pin = struct.pack('<I', 123456)


def line(s):
    peer.stdin.write(s+'\n')
    peer.stdin.flush()
    result = peer.stdout.readline()
    assert result, ('peer stopped after', s)
    return result.strip()


def call(op, body=b'', error=OK):
    global serial
    serial += 1
    q = bytes([serial & 255, op]) + body
    assert 2 <= len(q) <= 20
    r = bytes.fromhex(line(q.hex()))
    assert r[:2] == q[:2] and 3 <= len(r) <= 20 and r[2] == error, (q, r, error, serial, line('!v'))
    if error:
        assert len(r) == 3
    return r[3:]


def word(n):
    return struct.pack('<H', n)


def auth():
    assert call(AUTH, pin) == b'\x01'
    state(READY)


def state(expected, code=0):
    assert call(STATUS) == bytes([expected]), (expected, line('!v'))
    assert call(HEARTBEAT) == bytes([1, expected, code]), (expected, code, line('!v'))


def header(data):
    return word(len(data)) + struct.pack('<I', zlib.crc32(data))


def download():
    h = call(INFO)
    n, _ = struct.unpack('<HI', h)
    data = b''.join(call(GET, word(i)) for i in range(0, n, 17))
    assert h == header(data) and data[:4] == b'GBPJ'
    return data


def upload(data, step=16, crc=None):
    call(BEGIN, header(data) if crc is None else word(len(data))+struct.pack('<I', crc))
    for i in range(0, len(data), step):
        piece = data[i:i+step]
        assert call(PUT, word(i)+piece) == word(i+len(piece))


def stage(data):
    upload(data)
    call(FINISH)
    state(CONFIRM)


def auth_and_time():
    for op in range(1, 13):
        call(op, error=DENIED)
    for _ in range(3):
        call(AUTH, pin[::-1], DENIED)
    call(AUTH, pin, DENIED)
    assert line('!v').startswith('8 ')
    line('!d')
    auth()
    call(INFO, error=EMPTY)
    state(READING)
    call(CANCEL)
    for freq in [60, 199]:
        line('!z'+str(freq))
        for _ in range(1920):       # 8h per test clock; many tick wraps
            line('!a15')
            state(READY)
        line('!a45')
        call(HEARTBEAT, error=DENIED)
        line('!d')
        auth()
    line('!z60')
    print('PASS PIN lockout, epoch change, empty project, 16 simulated hours of keepalives at 60/199 MHz and expiry')


def catalog():
    before = line('!m0')
    call(OPEN, word(0), RANGE)
    call(OPEN, word(1)+word(1), RANGE)
    call(OPEN, word(65535)+word(65534))
    line('!l')
    assert call(POLL) == word(65534)+bytes([0, 0])
    call(TITLE, word(65535)+b'x', RANGE)
    call(TITLE, word(65534)+b'\x1f', INVALID)
    call(TITLE, word(65534)+b'X\x80', INVALID)
    call(TITLE, word(65534)+b'ABCDEFGHIJKLMNOP')
    assert line('!t') == 'ABCDEFGHIJKLMNOP'
    line('!m1')
    call(TITLE, word(65534)+b'STALE')
    assert call(POLL) == word(0)+bytes([0, 0])
    line('!m-2')
    assert call(POLL) == word(65533)+bytes([0, 0])
    call(TITLE, word(65533)+b'CURRENT')
    line('!l')
    line('!m5')
    call(TITLE, word(65533)+b'LATE')
    assert call(POLL) == word(65533)+bytes([1, 1]) and line('!t') == 'CURRENT'
    call(INFO, error=STATE)
    call(CANCEL)
    state(READY)
    call(OPEN, word(20)+word(15))
    assert call(POLL) == word(15)+bytes([0, 0])
    line('!c')
    assert call(POLL) == word(15)+bytes([2, 0])
    call(CANCEL)
    call(OPEN, word(10))
    for i in range(5):
        call(TITLE, word(i)+bytes([65+i])*16)
    for i in range(5):
        assert line('!t') == chr(65+i)*16
        if i != 4:
            line('!m1')
    call(TITLE, word(9)+b'COLLISION')
    assert line('!t') == '-'
    line('!l')
    assert call(POLL) == word(4)+bytes([0, 0])
    line('!m5')
    assert line('!t') == 'COLLISION'
    line('!l')
    call(TITLE, word(4)+b'LATE PREFETCH')
    assert line('!t') == 'COLLISION'
    call(CANCEL)
    call(OPEN, word(10)+word(9))
    assert line('!t') == '-'
    call(CANCEL)
    assert line('!m0') == before
    print('PASS 65535-entry catalog, five 16-char titles, collision, prefetch/PLAY race, wrap/resume, REC, zero writes')


def guard_and_backpressure(old, new):
    call(BEGIN, header(new), STATE)
    line('!g10')
    call(INFO, error=DIRTY)
    line('!g0')
    assert call(INFO) == header(old)
    call(GET, word(len(old)), RANGE)
    call(GET, word(17))
    call(BEGIN, header(new), STATE)
    assert download() == old
    line('!g10')
    call(INFO, error=DIRTY)
    line('!g0')
    call(BEGIN, header(new), STATE)
    assert download() == old
    for n in [0, 15, 52993, 65535]:
        call(BEGIN, word(n)+bytes(4), RANGE)
    for err in [DIRTY, STOP, BUSY]:
        line('!g'+str(err))
        call(BEGIN, header(new), err)
        state(READING)
    line('!g0')
    line('!h1')
    call(BEGIN, header(new))
    call(PUT, word(1)+new[:16], RANGE)
    call(PUT, word(0), STATE)
    call(FINISH, error=STATE)
    for i in range(0, 512, 16):
        assert call(PUT, word(i)+new[i:i+16]) == word(i+16)
    call(PUT, word(496)+new[496:512], RANGE)
    call(PUT, word(512)+new[512:528], BUSY)
    assert line('!v') == '3 0 512 1'
    line('!h0')
    assert call(PUT, word(512)+new[512:528]) == word(528)
    line('!x')
    call(PUT, word(528)+new[528:544], STATE)
    call(FINISH, error=STATE)
    state(READY)
    assert download() == old
    call(CANCEL)
    print('PASS mandatory backup, dirty/busy/stop guards, range checks and byte-exact retry at 512-byte backpressure')


def aborts(old, new):
    assert download() == old
    call(BEGIN, header(new))
    call(PUT, word(0)+new[:16])
    line('!a45')
    call(HEARTBEAT, error=DENIED)
    line('!d')
    auth()
    assert download() == old
    for cursor in [READING, RECEIVING, CONFIRM, ARMED]:
        if cursor == RECEIVING:
            call(BEGIN, header(new))
            call(PUT, word(0)+new[:16])
        if cursor in [CONFIRM, ARMED]:
            stage(new)
            if cursor == ARMED:
                line('!s')
        state(cursor)
        line('!d')
        line('!s')
        line('!b')
        call(HEARTBEAT, error=DENIED)
        auth()
        assert download() == old
    for action in ['confirm', 'armed', 'rec', 'phone', 'dirty', 'edited']:
        stage(new)
        if action == 'confirm':
            line('!a29')
            state(CONFIRM)
            line('!a1')
        elif action == 'dirty':
            line('!g10')
            line('!s')
        else:
            line('!s')
            state(ARMED)
            if action == 'armed':
                for _ in range(3):
                    line('!a15')
                    state(ARMED)
                line('!a15')
            elif action == 'rec':
                line('!x')
            elif action == 'phone':
                call(CANCEL)
            else:
                line('!g10')
        line('!b')
        if action in ['dirty', 'edited']:
            state(FAILED, DIRTY)
            line('!g0')
        else:
            state(READY)
        assert download() == old
    print('PASS disconnect at each reversible stage, physical/phone cancel, 30s/60s deadlines and edit races')


def invalid_files(old, new):
    upload(new, crc=zlib.crc32(new)^1)
    state(FAILED, CRC)
    call(FINISH, error=CRC)
    call(PUT, word(0)+new[:16], CRC)
    call(CANCEL, error=STATE)
    assert download() == old
    for bad in [b'X'+new[1:], new[:16], bytes(52992)]:
        upload(bad)
        call(FINISH, error=FILE)
        state(FAILED, FILE)
        line('!s')
        line('!b')
        assert download() == old
    stage(new)
    line('!f')
    state(FAILED, IO)
    assert download() == old
    print('PASS CRC rejection, truncated/invalid projects including full bank, failed header write, old copy retained')


def swap(old, new):
    stage(new)
    call(BEGIN, header(old), STATE)
    line('!b')
    state(CONFIRM)
    line('!s')
    state(ARMED)
    line('!h1')
    line('!b')
    state(WRITING)
    call(CANCEL, error=STATE)
    call(INFO, error=STATE)
    line('!x')
    state(WRITING)
    line('!h0')
    state(DONE)
    call(CANCEL, error=STATE)
    assert download() == new
    stage(old)
    line('!s')
    line('!h1')
    line('!b')
    line('!d')
    line('!h0')
    call(HEARTBEAT, error=DENIED)
    auth()
    assert download() == old
    for i in range(32):
        candidate = new if i % 2 == 0 else old
        upload(candidate, i % 16 + 1)
        call(FINISH)
        state(CONFIRM)
        line('!s')
        state(ARMED)
        line('!b')
        state(DONE)
        assert int(line('!r')) == len(candidate)
        assert download() == candidate
        if i % 5 == 0:
            call(OPEN, word(2)+word(i % 2))
            call(CANCEL)
            assert download() == candidate
    call(CANCEL)
    print('PASS local commit survives disconnect, late cancel rejected and 32 swaps on one link with 1..16-byte chunks')


def invalid_packets():
    rng = random.Random(0x534c)
    first = 13
    if sys.argv[2:] == ['--train-set']:
        # The extended profile implements TRAIN, QUICK, MIX and SET. Verify
        # its capabilities before sending the unknown-operation corpus.
        assert call(13, b'\0') == bytes([1,27,4])
        assert call(14, b'\0') == b'\1'
        assert len(call(15)) == 17
        call(16, error=INVALID)
        call(17, error=INVALID)
        assert call(18) == b'\1' + word(8704) + b'\0'
        call(18, b'x', STATE)
        first = 19
    else:
        assert not sys.argv[2:]
    for _ in range(3000):
        op = rng.randrange(first, 256)
        call(op, rng.randbytes(rng.randrange(19)), INVALID)
    state(READY)
    print('PASS 3000 unrecognized commands, 8-bit sequence wrap and bounded responses')


try:
    auth_and_time()
    catalog()
    line('!p45')
    one = download()
    call(CANCEL)
    line('!p55')
    two = download()
    call(CANCEL)
    assert one != two
    guard_and_backpressure(two, one)
    aborts(two, one)
    invalid_files(two, one)
    swap(two, one)
    invalid_packets()
    print('PASS', serial, 'transactions using LIVE transport, project parser and two-bank store')
finally:
    peer.stdin.close()
    assert peer.wait(timeout=5) == 0
