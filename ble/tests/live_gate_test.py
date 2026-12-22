#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Run the BT Gate peer under ASan and UBSan. No radio or firmware build."""
from pathlib import Path
import argparse
import subprocess


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--solo", action="store_const", const="solo", dest="profile",
                      help="Pair before bringing up project storage")
    mode.add_argument("--stages", action="store_const", const="stages", dest="profile",
                      help="Use staged startup with all Solo restrictions")
    mode.add_argument("--break", action="store_const", const="break", dest="profile",
                      help="Use BT Break with all Stages restrictions")
    mode.add_argument("--core", action="store_const", const="core", dest="profile",
                      help="Use BT Core with all Break restrictions")
    profile = parser.parse_args().profile or "gate"
    root = Path(__file__).resolve().parents[2]
    out = root / "build/studio" / f"bt-{profile}" / "peer"
    out.mkdir(parents=True, exist_ok=True)
    binary = out / "live_gate_peer"
    command = [
        "gcc", "-std=c11", "-O1", "-g", "-Wall", "-Wextra", "-Wno-unused-parameter",
        "-ffunction-sections", "-fdata-sections", "-Wl,--gc-sections",
        "-fno-omit-frame-pointer", "-no-pie", "-fsanitize=address,undefined",
        "-fno-sanitize-recover=undefined", "-DS3_RF_GATE=1", "-DS3_TRAIN=1",
        *(["-DS3_RF_SOLO=1"] if profile != "gate" else []),
        *(["-DS3_RF_STAGES=1"] if profile in ("stages", "break", "core") else []),
        *(["-DS3_RF_BREAK=1"] if profile in ("break", "core") else []),
        *(["-DS3_RF_CORE=1"] if profile == "core" else []),
        "-DS3_LIVE=1", "-DS3_SET=1", "-Wl,--wrap=train_stop,--wrap=train_pump",
        "ble/tests/live_gate_peer.c", "ble/live_transfer.c", "ble/live_train.c",
        "app/live_store.c", "app/store.c", "-lm", "-o", str(binary),
    ]
    subprocess.run(command, cwd=root, check=True)
    with (out / "test.log").open("w", encoding="utf-8") as log:
        run = subprocess.run([str(binary)], cwd=root, stdout=log,
                             stderr=subprocess.STDOUT, timeout=30)
    print((out / "test.log").read_text(encoding="utf-8"), end="")
    run.check_returncode()


if __name__ == "__main__":
    main()
