#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Compare every engine object and the audio driver before relocation.

    python3 tools/live_dsp.py build/live/base build/ble/base
"""
import argparse
from hashlib import sha256
from pathlib import Path
import sys


def compare(candidate, reference):
    root = Path(__file__).resolve().parents[1]
    engines = sorted((root / "engine").glob("*.c"))
    if len(engines) != 24:
        raise ValueError(f"expected 24 engine sources, found {len(engines)}")
    if (candidate / "o").resolve() == (reference / "o").resolve():
        raise ValueError("candidate and reference must be different object directories")
    mismatches = []
    signature = sha256()
    for src in engines + [root / "hal/fm1/audio.c"]:
        obj = src.stem + ".o"
        before = (reference / "o" / obj).read_bytes()
        after = (candidate / "o" / obj).read_bytes()
        if not before.startswith(b"\x7fELF") or before != after:
            mismatches.append(f"{src.relative_to(root)} -> {obj}: "
                              f"{sha256(before).hexdigest()} vs {sha256(after).hexdigest()}")
        signature.update(obj.encode("ascii") + b"\0" + sha256(after).digest())
    if mismatches:
        raise ValueError("invalid or different audio objects:\n" + "\n".join(mismatches))
    print(f"PASS {candidate}/o vs {reference}/o: {len(engines)} engine objects "
          "and hal/fm1/audio.o byte-identical")
    print("SHA-256 of named object digests:", signature.hexdigest())


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("candidate", type=Path)
    parser.add_argument("reference", type=Path)
    args = parser.parse_args()
    try:
        compare(args.candidate, args.reference)
    except (OSError, ValueError) as error:
        print("FAIL:", error, file=sys.stderr)
        sys.exit(1)
