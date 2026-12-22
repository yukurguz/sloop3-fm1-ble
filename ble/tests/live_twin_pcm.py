# SPDX-License-Identifier: GPL-3.0-only
"""After live-twin, live-tour and live-train, compare WAV files with DMA traces.

    python3 ble/tests/live_twin_pcm.py [build/live/lessons/twin]

Rows contain Q16 ticks at the end of each half. Digital zero is measured
before truncation to the 16-bit listening copy. A held tail is distinct
from silence. A stopped activation is outside the musical timing sample.
"""
from array import array
import csv
import math
from pathlib import Path
import sys
import wave

HALF = 256
BAR = 1536 << 16
SHOWS = {"live-show": 3, "live-cost": 3, "live-heavy": 3,
         "live-stress": 1, "live-dense": 1, "live-clock": 1,
         "live-clock-heavy": 1, "live-limits": 1, "live-race": 1,
         "tour/live-tour": 29, "train/quick": 2, "train/quick-heavy": 2}


def db(sample):
    return round(20 * math.log10(max(0.0001, sample) / 32768), 2)


def rms(samples):
    return db(math.sqrt(sum(x*x for x in samples) / len(samples)))


def jump(pcm, frame):
    return max(abs(pcm[2*frame+c] - pcm[2*(frame-1)+c]) for c in (0, 1))


def transitions(folder):
    with (folder / "halves.csv").open() as trace:
        rows = list(csv.DictReader(trace))
    with wave.open(str(folder / "audio.wav"), "rb") as wav:
        if (wav.getnchannels(), wav.getsampwidth(), wav.getnframes()) != (2, 2, len(rows)*HALF):
            raise ValueError(f"{folder}: audio length or format does not match the trace")
        rate = wav.getframerate()
        pcm = array("h", wav.readframes(wav.getnframes()))
        if sys.byteorder == "big":
            pcm.byteswap()

    for i in range(1, len(rows)):
        old, edge = rows[i-1], rows[i]
        if old["handoffs"] == edge["handoffs"] or not int(old["playing"]):
            continue
        if int(old["pos_q16"]) % BAR:
            raise ValueError(f"{folder}: handoff outside bar at {i}")
        j = i
        while j < len(rows) and (not int(rows[j]["playing"]) or not int(rows[j]["peak24"])
                                 or rows[j]["pos_q16"] == old["pos_q16"]):
            j += 1
        if j == len(rows):
            raise ValueError(f"{folder}: no audio after handoff at {i}")
        new = rows[j]
        f, g = int(edge["frame"]), int(new["frame"])
        silent = sum(not int(row["peak24"]) for row in rows[i:j])
        late = int(new["underruns"]) - int(old["underruns"])
        if (f, g) != (i*HALF, j*HALF) or j-i > 2 or silent > 1 or late:
            raise ValueError(f"{folder}: missed audio deadline at {i}")
        local_jump = max(jump(pcm, k) for k in range(f-1024, g+1024))
        yield (edge["handoffs"], int(old["pos_q16"]) >> 16, round(f/rate, 6), old["bpm"],
               new["bpm"], j-i, silent, late, rms(pcm[2*f-2048:2*f]), rms(pcm[2*g:2*g+2048]),
               db(jump(pcm, g)), db(local_jump))


def main(root):
    results = []
    for name, expected in SHOWS.items():
        rows = list(transitions(root / name))
        if len(rows) != expected:
            raise ValueError(f"{name}: found {len(rows)} playing handoffs, expected {expected}")
        results.extend((name, *row) for row in rows)
    with (root / "measurements.tsv").open("w", newline="") as out:
        writer = csv.writer(out, delimiter="\t", lineterminator="\n")
        writer.writerow(("scenario", "change", "target_ticks", "wav_s", "bpm_in", "bpm_out",
                         "delayed_halves", "zero24_halves", "late_halves", "rms_in_db",
                         "rms_out_db", "join_jump_db", "local_max_jump_db"))
        writer.writerows(results)
    print(f"{len(results)} playing handoffs, {sum(row[6] for row in results)} deferred halves,"
          f" {sum(row[7] for row in results)} silent, {sum(row[8] for row in results)} late")


if __name__ == "__main__":
    main(Path(sys.argv[1]) if len(sys.argv) > 1 else Path("build/live/lessons/twin"))
