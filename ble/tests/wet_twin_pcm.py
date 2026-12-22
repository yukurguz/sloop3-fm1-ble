# SPDX-License-Identifier: GPL-3.0-only
"""Decode S3M2 on the PC and compare against two isolated FX renders.
The first 10 channels are lossless. Each wet channel has an independent IMA
state at every group. Check the stream before writing seven aligned WAVs.
"""
from array import array
from math import log10
from pathlib import Path
from struct import iter_unpack, unpack_from
import sys
import wave

sys.dont_write_bytecode = True
from capture_twin_pcm import STEPS, check, write_wav

DELTAS = (-1, -1, -1, -1, 2, 4, 6, 8)


def unpack(folder):
    status = list(iter_unpack("<4sB5BHII", (folder / "status.bin").read_bytes()))
    check([s[1] for s in status] == [2, 4, 0], "S3M2 START/DRAIN/IDLE")
    check(all(s[0] == b"S3M2" and s[-1] == 44117647 for s in status), "S3M2 status")
    total = status[-1][-2]
    dry, lanes = bytearray(), [array("h") for _ in range(4)]
    states = [(0, 0)] * 4
    raw = (folder / "stems.usb").read_bytes()
    check(total == status[1][-2] and total*768 == len(raw)*34, "incomplete S3M2 stream")
    for (group,) in iter_unpack("<768s", raw):
        check(unpack_from("<I", group)[0] == len(dry)//20, "S3M2 missing or duplicate group")
        check(group[-4:] == bytes(4), "reserved S3M2 bytes")
        for k in range(4):
            predictor, index = unpack_from("<hB", group, 4 + 3*k)
            check((predictor, index) == states[k], "S3M2 lost IMA state")
        for pos in range(16, 764, 22):
            dry.extend(group[pos:pos+20])
            for k in range(4):
                value, index = states[k]
                code = (group[pos+20+k//2] >> (4*(k&1))) & 15
                step = STEPS[index]
                delta = (step >> 3) + (step if code & 4 else 0)
                delta += (step >> 1 if code & 2 else 0) + (step >> 2 if code & 1 else 0)
                value = min(32767, max(-32768, value + (-delta if code & 8 else delta)))
                states[k] = value, min(88, max(0, index + DELTAS[code & 7]))
                lanes[k].append(value)
    ref = (folder / "reference.pcm").read_bytes()
    check(len(ref)//20//34*34 == total and dry == ref[:20*total], "different dry frames")
    wet = array("h", (folder / "wet.pcm").read_bytes())
    check(len(wet)*5 == len(ref), "wet reference length")
    return total, dry, lanes, [wet[k:4*total:4] for k in range(4)]


def measure(folder):
    total, dry, lanes, references = unpack(folder)
    pairs = [array("h") for _ in range(7)]
    for i, samples in enumerate(iter_unpack("<10h", dry)):
        for p in range(5):
            pairs[p].extend(samples[2*p:2*p+2])
        for p in range(2):
            pairs[5+p].extend((lanes[2*p][i],lanes[2*p+1][i]))
    for p, pair in enumerate(pairs):
        path = folder / f"track-{p+1}.wav"
        write_wav(path, 2, 44118, pair.tobytes())
        with wave.open(str(path), "rb") as f:
            check((f.getnchannels(), f.getsampwidth(), f.getnframes()) == (2, 2, total),
                  "S3M2 WAVs differ in length or format")
    origin = int((folder / "origin.txt").read_text())
    dry_start = next(i//2 for i, x in enumerate(pairs[4]) if x)
    check(dry_start - origin == 3075, "unexpected dry attack")
    measurements = []
    for k, (lane, ref) in enumerate(zip(lanes, references)):
        if not any(ref):
            check(not any(lane), "silence gained a signal")
            measurements.append("silent")
            continue
        first = next(i for i, v in enumerate(ref) if v)
        check(next(i for i, v in enumerate(lane) if v) == first, "wet onset shifted")
        check(first > dry_start, "dry leaked into an effect return")
        # Find the least squared error with the codec already accounted for.
        def error(lag):
            return sum((a-b)**2 for a, b in zip(lane[2+lag:total-2+lag], ref[2:total-2]))
        residual, lag = min((error(i),i) for i in (-2,-1,0,1,2))
        snr = 10*log10(sum(x*x for x in ref)/max(1, residual))
        check(lag == 0 and snr > 25, f"{folder} lane {k}, lag {lag}, SNR {snr:.2f}")
        measurements.append(f"{snr:.2f}")
        if folder.name.startswith("iso-"):
            check(any(lane[origin+48*256:]), "tail after STOP was cut")
            if k < 2:
                check(first-dry_start == 4096, "wrong delay time")
    print(f"{folder.name}  {total} frames x 7 stereo WAVs, SNR dB DL/DR/RL/RR "
          + " ".join(measurements))
    return pairs


def main(root):
    for cores in (1, 2):
        folder = root / f"wet-{cores}"
        plain = root / f"reference-{cores}"
        for pcm in ("master.pcm", "audio.pcm"):
            check((folder/pcm).read_bytes() == (plain/pcm).read_bytes(), "wet changed MASTER or DAC")
        pairs = measure(folder)
        check(all(any(lane) for lane in pairs), "missing track in S3M2")
    fx = {k: measure(root / f"iso-{k}") for k in ("off", "chorus", "delay", "reverb", "both")}
    for key, pairs in fx.items():
        check(pairs[:5] == fx["off"][:5], "return affected dry tracks")
        check(any(pairs[5]) == (key in {"both","delay"}), "delay isolation")
        check(any(pairs[6]) == (key in {"both","reverb"}), "reverb isolation")
    check((root / "iso-off/master.pcm").read_bytes() != (root / "iso-chorus/master.pcm").read_bytes(),
          "chorus was not audible in MASTER")
    print("PASS  S3M2, zero lag, independent effects, chorus exclusion, tails after STOP")


if __name__ == "__main__":
    main(Path(sys.argv[1]))
