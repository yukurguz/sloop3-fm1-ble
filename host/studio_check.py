#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Compare every output sample with a matching clean HOST twin capture."""
from array import array
import argparse
from contextlib import ExitStack
from pathlib import Path
import sys
import wave


def check(out, twin, prefix):
    def require(ok, why):
        if not ok:
            raise ValueError(why)

    require(prefix >= 0, "invalid preroll")
    files = sorted(out.glob("*.wav"))
    require(len(files) == 8, "expected eight stereo WAVs")
    require((out / "manifest.txt").exists(), "unfinished render")
    with ExitStack() as handles:
        waves = [handles.enter_context(wave.open(str(f), "rb")) for f in files]
        n = waves[0].getnframes()
        require(n and n % 64 == 0, "blocks incomplete")
        for w in waves:
            require((w.getnchannels(), w.getsampwidth(), w.getframerate(), w.getnframes()) ==
                    (2, 2, 44118, n), "inconsistent format or length")
        stems = handles.enter_context((twin / "reference.pcm").open("rb"))
        master = handles.enter_context((twin / "master.pcm").open("rb"))
        require(stems.seek(0, 2) == (prefix + n) * 28, "stem duration")
        require(master.seek(0, 2) == n * 8, "master duration")
        stems.seek(prefix * 28)
        master.seek(0)
        for start in range(0, n, 16384):
            frames = min(n - start, 16384)
            # 14 channels already quantised by st_pcm in the USB tap.
            raw = stems.read(frames * 28)
            for i in range(7):
                got = waves[i].readframes(frames)
                require(len(got) == frames * 4, "short WAV")
                for j in range(4):
                    require(got[j::4] == raw[4*i+j::28], f"stem {i+1}, block {start}")
            # USB MASTER before DAC attenuation, signed 24-bit in int32.
            pcm = array("i", master.read(frames * 8))
            if sys.byteorder != "little":
                pcm.byteswap()
            packed = array("h", (min(32767, max(-32768, (s + 128) >> 8)) for s in pcm))
            if sys.byteorder != "little":
                packed.byteswap()
            require(waves[7].readframes(frames) == packed.tobytes(), f"master, block {start}")
    print(f"PASS {out.name}: {n} frames, {n*16} PCM16 values, 14 stem + 2 master channels")
    return n


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("render", type=Path)
    parser.add_argument("twin", type=Path)
    parser.add_argument("--preroll", type=int, required=True,
                        help="number of frames captured before PLAY in reference.pcm")
    args = parser.parse_args()
    check(args.render, args.twin, args.preroll)
