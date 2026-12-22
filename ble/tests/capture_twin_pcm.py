# SPDX-License-Identifier: GPL-3.0-only
"""Check the bytes emitted by the simulated USB and BLE hardware boundaries.
Only Python's standard library is needed. Run from ble/capture_twin.mk.
"""
from array import array
from binascii import crc_hqx
from hashlib import sha256
from math import sqrt
from pathlib import Path
from struct import iter_unpack, unpack_from
import sys
import wave

HALF, LENGTH = 256, 720 * 256
STEPS = (
    7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41,
    45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143, 157, 173, 190,
    209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724,
    796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272,
    2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484,
    7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818,
    18500, 20350, 22385, 24623, 27086, 29794, 32767
)


def check(ok, note):
    if not ok:
        raise ValueError(note)


def write_wav(path, channels, rate, pcm):
    with wave.open(str(path), "wb") as f:
        f.setparams((channels, 2, rate, 0, "NONE", ""))
        f.writeframes(pcm)


def usb(folder):
    raw = (folder / "stems.usb").read_bytes()
    expected = (folder / "reference.pcm").read_bytes()
    origin = int((folder / "origin.txt").read_text())
    status = list(iter_unpack("<4sB5BHII", (folder / "status.bin").read_bytes()))
    check([s[1] for s in status] == [2, 4, 0], "USB state transition")
    check(all(s[0] == b"S3M1" and s[-3] == 1120 and s[-1] == 44117647
              and s[2:7] == status[0][2:7] and s[6] == 1 for s in status),
          "USB header")
    frames = len(raw) // 64 * 3
    check(frames == status[1][-2] == status[2][-2] == (origin + LENGTH) // 3 * 3,
          "USB STOP count disagreement")
    check(len(expected) == (origin + LENGTH) * 20, "mixer reference length")
    pcm = bytearray()
    for offset, body in iter_unpack("<I60s", raw):
        check(offset == len(pcm) // 20, "USB gap, duplicate or reorder")
        pcm.extend(body)
    check(pcm == expected[:frames * 20], "USB changed a strip or its pan")
    split = [array("i") for _ in range(5)]
    for row in iter_unpack("<5i", pcm[origin * 20:]):
        for p, lr in enumerate(row):
            split[p].append(lr)
    onsets, peaks, tails = [], [], []
    for p, lane in enumerate(split):
        onsets.append(next(i for i, x in enumerate(lane) if x))
        check(lane[12*HALF:40*HALF] == split[0][12*HALF:40*HALF], "kick misalignment")
        for first, last in [(0, 12), (40, 64), (416, 448), (686, 720)]:
            check(not any(lane[first*HALF:last*HALF]), "stale samples while idle")
        for other in range(5):
            start = (64 + 64 * other) * HALF
            phrase = lane[start:start+40*HALF]
            tail = lane[start+40*HALF:start+52*HALF]
            check(any(phrase) == (p == other), "cross-talk or swapped lane")
            check(any(tail) == (p == other), "release tail missing or leaking")
            if p == other:
                peaks.append(max(abs(x) for x in array("h", phrase.tobytes())))
                tails.append(max(abs(x) for x in array("h", tail.tobytes())))
        check(any(lane[384*HALF:416*HALF]), "all-on mix missed a track")
        check(any(lane[448*HALF:516*HALF]) == (p != 1), "sequencer mute")
        check(any(lane[516*HALF:650*HALF]), "sequencer unmute")
        write_wav(folder / f"track-{p+1}.wav", 2, 44118, lane.tobytes())
    check(len(set(onsets)) == 1 and 12*HALF <= onsets[0] < 13*HALF, "kick onset mismatch")
    check(len(set(peaks)) == 5, "fixture does not separate the strips")
    print(f"{folder.name}  {frames} frames × 10 channels, kick {onsets}, peak {peaks}, release {tails}")


def decode(data):
    predictor, index = unpack_from("<hB", data, 6)
    check(index <= 88, "invalid IMA index")
    yield predictor
    for value in data[10:114]:
        for code in (value & 15, value >> 4):
            step = STEPS[index]
            diff = (step >> 3) + sum(step >> shift for shift, bit in enumerate((4, 2, 1)) if code & bit)
            predictor = min(32767, max(-32768, predictor + (-diff if code & 8 else diff)))
            index = min(88, max(0, index + (-1, -1, -1, -1, 2, 4, 6, 8)[code & 7]))
            yield predictor


def wireless(folder, master):
    raw = (folder / "audio.ble").read_bytes()
    source = (folder / "source.pcm").read_bytes()
    total = int((folder / "total.txt").read_text())
    check(total == (len(source)//8 + 2)//3//209, "wireless STOP count")
    count = gaps = 0
    decoded = array("h")
    for (packet,) in iter_unpack("<116s", raw):
        seq, start = unpack_from("<HI", packet)
        check(seq >= count and start == seq * 209, "wireless sample offset")
        check(packet[9] == int(seq > count), "wireless gap flag")
        check(crc_hqx(packet[:114], 65535) == int.from_bytes(packet[114:], "little"), "wireless CRC")
        decoded.extend([0] * (start - len(decoded)))
        decoded.extend(decode(packet))
        gaps += seq - count
        count = seq + 1
    check(total == count and bool(gaps) == (master is None), "unexpected wireless loss")
    check(len(decoded) == total * 209, "partial packet appended")
    write_wav(folder / "wireless.wav", 1, 14706, decoded.tobytes())
    if master is None:
        print(f"{folder.name}  {gaps} missing packets, gap retained, {len(decoded)} mono frames")
        return
    origin = int((folder / "origin.txt").read_text())
    check(source[origin*8:(origin+LENGTH)*8] == master, "BLE input differs from USB MASTER")
    # Compare the independently decoded take with the downmixed source,
    # allowing only a few samples of group delay from the anti-alias filter.
    mono = [(a+b)/512 for a, b in iter_unpack("<ii", source)][::3]
    mono = mono[:len(decoded)-10]
    def correlation(lag):
        y = decoded[lag:lag+len(mono)]
        return sum(a*b for a, b in zip(mono, y)) / sqrt(sum(x*x for x in mono)*sum(x*x for x in y))
    corr, lag = max((correlation(i), i) for i in range(10))
    check(corr > .92, f"decoded waveform correlation {corr}")
    print(f"{folder.name}  {total} intact packets, {len(decoded)} mono frames, r={corr:.5f} at lag {lag}")


def main(root):
    check(sys.byteorder == "little" and array("i").itemsize == 4, "expected a little-endian twin")
    for cores in [1, 2]:
        ref = root / f"reference-{cores}"
        master = (ref / "master.pcm").read_bytes()
        audio = (ref / "audio.pcm").read_bytes()
        check(len(master) == len(audio) == LENGTH*8, "reference PCM length")
        check(all((m >> 1) == d for m, d in zip(array("i", master), array("i", audio))),
              "DAC pad does not match MASTER")
        for mode in ["off", "ble", "full", "stems"]:
            folder = root / f"{mode}-{cores}"
            check((folder / "audio.pcm").read_bytes() == audio, "different DAC output")
            check(((folder / "master.pcm").read_bytes() == master) == (mode != "full"),
                  "unexpected USB stereo output")
            if mode == "stems":
                usb(folder)
            elif mode in {"ble", "full"}:
                wireless(folder, master)
        print(f"core(s)={cores}  unmodified DAC, MASTER sha256 {sha256(master).hexdigest()}")
    wireless(root / "loss", None)
    print("PASS  score, DAC, USB MASTER/FULL, 5 stereo tracks and wireless recording")


if __name__ == "__main__":
    main(Path(sys.argv[1]))
