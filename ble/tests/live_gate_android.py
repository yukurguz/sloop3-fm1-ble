#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Build the stock Java client and a PC-only BT Gate peer. No Android SDK or hardware."""
from pathlib import Path
import argparse
import os
import subprocess


ROOT = Path(__file__).resolve().parents[2]
WSL = ["wsl.exe", "-d", "Ubuntu-22.04", "--"] if os.name == "nt" else []


def peer(out, profile):
    solo = profile != "gate"
    flags = "-DS3_RF_SOLO=1" if solo else ""
    stages = profile in ("stages", "break", "core")
    if stages:
        flags += " -DS3_RF_STAGES=1"
    if profile in ("break", "core"):
        flags += " -DS3_RF_BREAK=1"
    if profile == "core":
        flags += " -DS3_RF_CORE=1"
    # Add local panel controls only to a private build copy of the existing
    # simulator. The parser, actual wire handlers and application stay intact.
    text = Path("ble/tests/live_transfer_peer.c").read_text(encoding="utf-8")
    start = "    connection(1); pump();\n    char line[96];"
    panel = "static void control(const char *s) {"
    if text.count(start) != 1 or text.count(panel) != 1:
        raise RuntimeError("Review updated peer controls")
    setup = "memset(fl,255,sizeof fl); store_init(&F);"
    if solo:
        if text.count(setup) != 1:
            raise RuntimeError("Review updated peer storage setup")
        text = text.replace(setup, "")
        # Compile the firmware's actual critical section against this mailbox.
        # Only the clock, IRQ masking, packet arrival and reset are simulated.
        boot = Path("fw/live_rf_boot.h").read_text(encoding="utf-8")
        at = boot.index("LIVE_CODE static void rf_handoff_check(")
        end = boot.index("\n}", at) + 2
        (out / "handoff.inc").write_text(boot[at:end] + "\n", encoding="utf-8")
        text = text.replace(panel, '#include "live_solo_handoff.inc"\n' + panel)
    if stages:
        # Deliver queued JVM requests through the two non-final checks
        # instead of the normal steady-state music loop.
        dispatch = "pump(); n=slot_read(&r);"
        if text.count(dispatch) != 1:
            raise RuntimeError("Review updated peer mailbox")
        text = text.replace(dispatch, "checkpoint_or_pump(); n=slot_read(&r);")
    text = text.replace(start, "    " + ("" if solo else "seed(49); ") + "live_pair_only=1;\n" + start)
    text = text.replace(panel, panel + r'''
#ifdef S3_RF_SOLO
    /* The boot harness tests the physical HOME gesture and the DMA check.
     * Here the phone can send commands on either side of those checks. */
    static uint32_t accepted;
    static int starting;
#ifdef S3_RF_STAGES
    if (!strncmp(s,"!checks",7)) {
        assert(starting && live_pair_only && !checks_left);
        checkpoint_epoch=accepted;
        checks_left=2;
        puts("waiting"); return;
    }
#endif
    if (!strncmp(s,"!go",3) || !strncmp(s,"!storm",6) || !strncmp(s,"!lost",5)) {
        assert(starting && live_pair_only);
#ifdef S3_RF_STAGES
        assert(!checks_left);
#endif
        disconnect=s[1]=='l';
        const char *fault=transition(accepted,1,disconnect ? 0 : s[1]=='s' ? 3 : 1);
        if (fault) { assert(live_pair_only); puts(fault); return; }
        assert(!live_pair_only && !live_quick());
        starting=0; pump(); puts("music"); return;
    }
#endif
    if (!strncmp(s,"!home",5)) {
        if (!live_pair_only || !live_pair_ready()) { puts("blocked"); return; }
#ifdef S3_RF_SOLO
        if (starting) { puts("blocked"); return; }
        accepted=live_radio_epoch(); starting=1;
        assert(ops==0);
        memset(fl,255,sizeof fl); store_init(&F); seed(49);
#ifndef S3_RF_STAGES
        assert(!transition(accepted,0,0) && live_pair_only);
#endif
        puts("starting"); return;
#else
        live_pair_only=0; pump(); puts("music"); return;
#endif
    }
    if (!strncmp(s,"!epoch",6)) { printf("%u\n",live_radio_epoch()); return; }
''')
    source = out / "gate_peer.c"
    source.write_text(text, encoding="utf-8")
    # Reuse the sanitizer peer build. Keep all objects and dependency files
    # under this test directory, including the generated simulator adapter.
    recipe = f"""override TR_OUT := {out.as_posix()}/c
override TR_SRC := {source.as_posix()} ble/live_transfer.c ble/live_train.c app/live_store.c app/store.c app/project.c app/psound.c app/xbank.c seq/seq.c $(ENGINE)
include ble/tests/live_train.mk
TR_FLAGS += -DS3_RF_GATE=1 -DS3_SET=1 -iquote ble/tests -iquote {out.as_posix()} {flags}
"""
    with (out / "build.log").open("wb") as log:
        subprocess.run(WSL + ["env", "LC_ALL=C", "make", "-j6", "-f", "Makefile",
                             "-f", "-", f"{out.as_posix()}/c/peer"], input=recipe.encode(),
                       stdout=log, stderr=subprocess.STDOUT, check=True, timeout=180)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--solo", action="store_const", const="solo", dest="profile",
                      help="Test a separate connection-only startup")
    mode.add_argument("--stages", action="store_const", const="stages", dest="profile",
                      help="Test staged startup with all Solo restrictions")
    mode.add_argument("--break", action="store_const", const="break", dest="profile",
                      help="Test BT Break with all Stages restrictions")
    mode.add_argument("--core", action="store_const", const="core", dest="profile",
                      help="Test BT Core with all Break restrictions")
    profile = parser.parse_args().profile or "gate"
    os.chdir(ROOT)
    out = Path("build/studio") / f"bt-{profile}" / "android"
    out.mkdir(parents=True, exist_ok=True)
    peer(out, profile)
    package = "io.github.yukurguz.sloopprojects"
    client = Path("android/src/main/java", *package.split("."), "Protocol.java")
    home = os.environ.get("JAVA_HOME")
    if os.name == "nt":
        local = Path(os.environ["LOCALAPPDATA"]) / "Programs/jdk-17"
        if local.is_dir():
            home = local
    java = Path(home, "bin") if home else Path()
    subprocess.run([str(java / "javac"), "--release", "17", "-encoding", "UTF-8",
                    "-d", str(out), str(client), "ble/tests/LiveGateAndroid.java"], check=True)
    with (out / "test.log").open("wb") as log:
        test = subprocess.run([str(java / "java"), "-ea", "-cp", str(out),
                               package + ".LiveGateAndroid", f"{out.as_posix()}/c/peer",
                               *([f"--{profile}"] if profile != "gate" else [])],
                              stdout=log, stderr=subprocess.STDOUT, timeout=45)
    print((out / "test.log").read_text(encoding="utf-8", errors="replace"), end="")
    test.check_returncode()


if __name__ == "__main__":
    main()
