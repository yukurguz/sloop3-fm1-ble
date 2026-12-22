#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
# The flash window's rule, checked on the built firmware: while a save has the window off, only RAM code runs.
# From the functions that may run then (the audio block, the second core's job, the save's steps, the panel's scan,
# the USB poll), every function reachable by a call or a jump must be in RAM, and none may read an address in the
# window (code or tables). Edges that run only once the window is back are listed in ALLOWED (a runtime check guards
# them). Exit 1 and the path on a breach.     tools/xipcheck.py build/fw/ram.elf LLVM_BIN
import re, subprocess, sys

elf, tc = sys.argv[1], sys.argv[2]
sh = subprocess.check_output([f"{tc}/llvm-readelf", "-SW", elf], text=True)
live = bool(re.search(r"\]\s+\.live\s+PROGBITS", sh))
capture = bool(re.search(r"\]\s+\.capture\s+PROGBITS", sh))
wet = bool(re.search(r"\]\s+\.wet_low\s+NOBITS", sh))
ROOTS = ["render_block", "job_voices", "store_step", "flash_busy", "flash_wait_idle", "panel_step", "usb_midi_poll",
         "time_wait_us", "cpu1_main", "isr_tick", "irq_tick", "usb_tick", "tick", "panel_tick", "trs_midi_byte",
         "sq_on", "sq_off", "sq_locks",            # (the sequencer's calls into fw/main.c, through pointers)
         "flash_read", "flash_erase_start", "flash_program_start"]   # (the store's steps call these through SF: 3.1.1)
LIVE_ROOTS = ["isr_ble_rx", "isr_ble_event", "ble_wl82_rx_irq", "ble_wl82_event_irq", "fm1_rf_burst_run",
              "live_store_step", "audio_half", "midi_poll", "sq_switched", "store_erasing", "sys_wdt_feed", "seq_queue"]
if capture:
    LIVE_ROOTS += ["capture_push", "stem_audio", "isr_stem"]
if wet:
    LIVE_ROOTS += ["__wrap_fx_render", "fx_render"]
if live:
    ROOTS += LIVE_ROOTS
ALLOWED = {("midi_poll", "midi_in")}          # (midi_poll returns before parsing while the window is off)
GUARDED = {"kit_cached"}                      # (reads the window's tables only while gb_flash_ok says it is on)
WIN_LO, WIN_HI = 0x02000000, 0x02100000 if live else 0x02080000  # includes the separate LIVE slot

dis = subprocess.check_output([f"{tc}/llvm-objdump", "-d", "--no-show-raw-insn", elf], text=True)
if live:
    from live_disasm import normalize
    dis = normalize(dis)
funcs, cur = {}, None
for line in dis.splitlines():
    m = re.match(r"^([0-9a-f]+) <([^>]+)>:", line)
    if m:
        cur = m.group(2); funcs[cur] = {"addr": int(m.group(1), 16), "calls": set(), "win": set()}
        continue
    if cur is None or not line.strip():
        continue
    for t in re.findall(r"<([^>+]+)(?:\+0x[0-9a-f]+)?>", line):
        if t != cur:
            funcs[cur]["calls"].add(t)
    if re.search(r"[|&^]=", line):           # (a bit mask, not an address: the soft float's 1 << 25)
        continue
    vals = [int(h, 16) for h in re.findall(r"0x([0-9a-f]{7,8})\b", line)]
    vals += [int(d) for d in re.findall(r"(?<![0-9a-fx])(\d{8})(?!\d)", line)]   # (addresses show as decimals)
    for v in vals:
        if WIN_LO <= v < WIN_HI:
            funcs[cur]["win"].add(v)

for job in ("job_dry", "job_wet"):
    if job in funcs:
        LIVE_ROOTS.append(job)
        ROOTS.append(job)

def in_window(f):
    return f in funcs and WIN_LO <= funcs[f]["addr"] < WIN_HI

# the engines' parts, called through their table (engine/engines.c): every one is a root too
BOOT = {"_start", "irq_start", "cpu1_start", "audio_start", "cal_start", "mclk_start", "store_save_begin", "app_main"}
ROOTS += [f for f in funcs if re.search(r"_(render|start|block|release|spread)$", f) and not in_window(f) and f not in ROOTS and f not in BOOT]
bad, seen, stack = [], set(), [(r, [r]) for r in ROOTS if r in funcs]
if wet:
    if "__wrap_fx_render" not in funcs["snd_mix"]["calls"] or "fx_render" in funcs["snd_mix"]["calls"]:
        bad.append("snd_mix must enter the WET tap via --wrap=fx_render")
    if "fx_render" not in funcs.get("__wrap_fx_render", {}).get("calls", set()):
        bad.append("the WET tap must forward to fx_render")
missing = [r for r in ROOTS if r not in funcs]
if live:
    for r in LIVE_ROOTS + ["isr_tick", "irq_tick", "tick", "render_block", "store_step", "job_voices"]:
        if r not in funcs:
            bad.append("LIVE root missing: " + r)
while stack:
    f, path = stack.pop()
    if f in seen:
        continue
    seen.add(f)
    if in_window(f):
        bad.append(" -> ".join(path)); continue
    if funcs[f]["win"] and f not in GUARDED:
        bad.append(" -> ".join(path) + "  reads the window at " + ", ".join(hex(v) for v in sorted(funcs[f]["win"])))
    for c in funcs[f]["calls"]:
        if c in funcs and (f, c) not in ALLOWED:
            stack.append((c, path + [c]))
if "usb_lossless_encode" in funcs:
    # Accept both the original single-pass S3M3 and the split S3M3/4.
    edges = {"usb_lossless_encode": {"crc32_ieee"}}
    if "usb_ll_channels" in funcs:
        edges = {"usb_lossless_encode": {"usb_ll_channels", "usb_ll_finish"},
                 "usb_ll_finish": {"crc32_table"}, "crc32_table": {"crc32_ieee"},
                 "job_dry": {"stem_dry_encode"}, "stem_dry_encode": {"usb_ll_channels"}}
        if "stem_wet_encode" in funcs:
            edges["job_wet"] = {"stem_wet_encode"}
    if not wet or any(f not in seen or not dest <= (funcs[f]["calls"] & seen) for f, dest in edges.items()):
        bad.append("S3M3 must be checked as part of the RAM-resident WET audio path")


def check_slot_gate():
    """A partial update must leave boot, USB MIDI and the editor usable.

    This is separate from the window-off rule: these paths can use near XIP
    but cannot assume the extra image is present. Follow the final CPU0
    calls, both IRQ sets and callbacks up to the reviewed session guards.
    """
    lo, hi = 0x02093000, 0x0209b000
    early = "live_radio_prepare" in funcs or "rf_boot_gate" in funcs
    menu = "live_open" if "live_open" in funcs else "home_do"
    entry = "rf_boot_gate" if early else menu
    gates = {
        menu: {"live_radio_start", "train_stop"},    # CRC checked, or already live
        "app_main": {"live_pump", "capture_send"},   # live_on / active BLE recording
        "leds": {"train_active", "train_lights"},    # live_on
        "ui_round": {"train_active", "train_edges", "live_controls"},  # live_on / live_page
        "encoders": {"live_input"}, "fill_view": {"live_view"},        # live_page
        "capture_reserve": {"train_active", "live_quick"},             # live_on
    }
    # Check the actual link for the expected word, full slot, comparison
    # and failure branch before the first radio call. live_open may inline.
    body = dis.split(f"<{entry}>:", 1)[-1].split("\n\n", 1)[0]
    check = (rf"<flash_plain_from>.*?= {WIN_LO + 0x3fc}\b.*?if \((r\d+) == 0\) goto .*?"
             rf"r1 = {lo}\b.*?r2 = (?:0x8000|32768)\b.*?r0 = 0\b.*?<crc32_ieee>.*?"
             r"if \(r0 != \1\) goto .*?")
    if early:
        gates[entry] = {"live_radio_prepare"}
        gates["rf_advertise"] = {"live_radio_start"}
        check += (r"<memcpy>.*?csync.*?<memcmp>.*?if \(r0 != 0\) goto .*?"
                  r"<live_radio_prepare>.*?<memset>.*?csync")
        def ordered(name, sequence):
            calls = dis.split(f"<{name}>:", 1)[-1].split("\n\n", 1)[0]
            if name not in funcs or not re.search(".*?".join(f"<{x}>" for x in sequence), calls, re.S):
                bad.append("unexpected boot order in " + name + ": " + " -> ".join(sequence))
        pair = ("rf_pair_gate",) if "rf_pair_gate" in funcs else ()
        if "live_pair_ready" in funcs and not pair:
            bad.append("missing silent connection gate")
        if pair:
            gates["rf_pair_gate"] = {"live_transfer_pump"}
            ordered("rf_pair_gate", ("live_transfer_pump", "live_pair_ready", "panel_buttons"))
            print("xipcheck: checking PIN and physical panel gate before audio")
        if "irq_start_with_radio" in funcs or "rf_handoff_check" in funcs:
            gates["rf_handoff_check"] = {"live_transfer_pump"}
            ordered("start", ("rf_power_on", "rf_advertise", "rf_pair_gate", "cpu1_start",
                              "adc_init", "snd_init", "boot_flash", "rf_handoff_check",
                              "usb_midi_open", "trs_midi_open", "irq_start_with_radio",
                              "panel_ticking", "rf_handoff_check", "audio_start",
                              "audio_half_free", "audio_playing_half", "audio_half_done", "rf_handoff_check"))
            ordered("rf_pair_gate", ("live_transfer_pump", "live_pair_ready", "panel_step", "panel_buttons"))
            auth = ("live_pair_ready", "live_radio_epoch")
            if "bt_prepare_break" in funcs:
                auth = ("live_radio_epoch", "live_pair_ready")
                ordered("rf_power_on", ("sys_wdt_feed", "bt_prepare_break", "sys_wdt_feed", entry))
                ordered("bt_prepare_break", ("smp_bank_set", "bt_scan_slices"))
                ordered("bt_scan_slices", ("slice_scan_poll",))
                print("xipcheck: factory BREAK scanned before radio preparation")
            ordered("rf_handoff_check", ("live_transfer_pump", "irq_off", *auth,
                                         "live_radio_pending", "irq_on"))
            # IRQ attachment and silent DMA validation are inlined at -Oz.
            ordered("live_radio_prepare", ("irq_reset_sources", "fm1_ble_irqs_hold",
                                           "ble_ll_set_adv_data", "fm1_ble_rf_exec"))
            ordered("live_radio_start", ("ble_enable", "radio_hold", "irq_on"))
            boot = dis.split("<live_radio_prepare>:", 1)[-1].split("\n\n", 1)[0]
            attach = boot.split("<irq_reset_sources>", 1)[-1].split("<fm1_ble_irqs_hold>", 1)[0]
            for vector in ("isr_ble_rx", "isr_ble_event"):
                if vector not in funcs or str(funcs[vector]["addr"]) not in attach:
                    bad.append("missing early BLE vector " + vector)
            before_login = dis.split("<start>:", 1)[-1].split("\n\n", 1)[0].split("<rf_pair_gate>", 1)[0]
            for name in ("cpu1_start", "adc_init", "snd_init", "boot_flash", "usb_midi_open",
                         "trs_midi_open", "irq_start", "panel_ticking", "audio_start"):
                if "<" + name + ">" in before_login:
                    bad.append("subsystem started before PIN gate: " + name)
            if "irq_reset_sources" in funcs.get("irq_start_with_radio", {}).get("calls", set()):
                bad.append("music handoff clears radio IRQ masks")
            print("xipcheck: BLE-only login before CPU1, ADC, synth, flash, USB, TIMER5 and audio")
        else:
            ordered("start", ("rf_power_on", "cpu1_start", "adc_init", "boot_flash", "usb_midi_open",
                              "irq_start", "panel_ticking", "rf_advertise", *pair, "audio_start"))
        ordered("rf_power_on", ("irq_off", "sys_wdt_arm", "panel_dark", "sys_wdt_feed", entry))
        ordered("rf_advertise", ("live_radio_start", "live_radio_events", "live_radio_established", "live_radio_up"))
        ordered(menu, ("live_radio_prepared", "live_radio_start"))
        # The workspace is reused for project reads after this one call.
        # Reject an edge back into its executable range from any other code.
        rf = re.search(r"\]\s+\.rfboot\s+PROGBITS\s+([0-9a-f]+)\s+\w+\s+([0-9a-f]+)", sh)
        if not rf:
            bad.append("missing RF workspace")
        else:
            addr, size = (int(v, 16) for v in rf.groups())
            scratch = {n for n, f in funcs.items() if addr <= f["addr"] < addr + size}
            for caller, f in funcs.items():
                if caller in scratch:
                    continue
                for dest in f["calls"] & scratch:
                    if (caller, dest) != (entry, "live_radio_prepare"):
                        bad.append("unsafe RF workspace reference: " + caller + " -> " + dest)
            if "live_radio_prepare" not in scratch:
                bad.append("RF entry outside scratch")
        for dest, allowed_callers in {entry: {"rf_power_on"}, "rf_power_on": {"start"},
                                      "rf_advertise": {"start"},
                                      "live_radio_start": {"rf_advertise", menu}}.items():
            if {n for n,f in funcs.items() if dest in f["calls"]} != allowed_callers:
                bad.append("unexpected callers of " + dest)
        print("xipcheck: checking early RF gate, one-shot scratch, advertising and I2S order")
    else:
        check += r"<live_radio_start>"
    if entry not in funcs or not re.search(check, body, re.S):
        bad.append("missing LIVE slot CRC gate before radio startup")
    # SET and the persistent staged reader may only be reached via the
    # active session, never via project_load[_from] or the editor.
    allowed = {
        "project_set_prepare": {"live_finish"}, "project_live_prepare": {"live_finish"},
        "project_set_start": {"live_activate"}, "project_set_rest": {"live_activate"},
        "project_live_activate": {"live_activate"}, "project_live_rest": {"live_activate"},
        "scene_copy": {"project_live_prepare"}, "scene_clamp": {"project_live_prepare", "project_set_prepare"},
        "live_finish": {"live_transfer_pump"}, "live_activate": {"live_pump"},
        "live_transfer_pump": {"live_pump"}, "live_pump": {"app_main"},
    }
    if early and "rf_pair_gate" in funcs:
        allowed["rf_pair_gate"] = {"start"}
        allowed["live_transfer_pump"].add("rf_pair_gate")
        if "rf_handoff_check" in funcs:
            allowed["rf_handoff_check"] = {"start"}
            allowed["live_transfer_pump"].add("rf_handoff_check")
    for caller, info in funcs.items():
        for dest in info["calls"] & allowed.keys():
            if caller not in allowed[dest]:
                bad.append(f"unguarded LIVE call: {caller} -> {dest}")
    roots = ROOTS + ["_start", "app_main", "boot_flash", "home_do", "ui_round", "midi_in",
                     "ed_proj_pump", "project_load", "project_load_from", "project_part",
                     "proj_fetch", "stage_read", "audio_yield", "audio_quiet"]
    visited, paths = set(), [(r, [r]) for r in roots if r in funcs]
    while paths:
        name, path = paths.pop()
        if name in visited:
            continue
        visited.add(name)
        info = funcs[name]
        if lo <= info["addr"] < hi or any(lo <= v < hi and (name != entry or v != lo) for v in info["win"]):
            bad.append("slot before LIVE CRC: " + " -> ".join(path))
            continue
        for dest in info["calls"] - gates.get(name, set()):
            if dest in funcs:
                paths.append((dest, path + [dest]))
    print(f"xipcheck: {len(visited)} functions checked before LIVE slot verification (boot and USB MIDI)")


if live and "project_set_prepare" in funcs:
    check_slot_gate()
# (3.3.8) what starts flash work goes on once the window is off: it, and what it returns into, must be in RAM
# (3.3.8's store_proj_prep was in the window: the FM-1 froze at the logo). In the sources, a function that calls
# erase_start or program_start must not be XT/COLD; in the binary, these and app_main must be in RAM
STARTERS = ["store_step", "store_proj_prep", "ram_erase", "app_main",
            # (3.4.1, from STOOP 0.1.1's black screen) hal/fm1/flash.c's own: they turn the window off and on, or
            # change how it deciphers
            "flash_open", "flash_jedec", "flash_plain_from", "flash_read", "flash_erase_start", "flash_program_start",
            "flash_busy", "flash_wait_idle", "flash_xip_forget"]
for s in STARTERS:
    if s in funcs and in_window(s):
        bad.append(f"{s} starts flash work (or runs on after it) but is in the window")
import os
src_root = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
for rel in ["app/store.c", "fw/main.c"] + (["app/live_store.c", "fw/live.inc", "ble/live_transfer.c"] if live else []):
    lines = open(os.path.join(src_root, rel)).read().split("\n")
    for i, l in enumerate(lines):
        if re.match(r"^(XT|COLD)\b[^;]*\(", l):
            body = []
            for l2 in lines[i:]:
                body.append(l2)
                if l2.startswith("}") or (l2.rstrip().endswith("}") and l2 is l): break
            if re.search(r"\b(erase_start|program_start|flash_erase_start|flash_program_start)\s*\(", "\n".join(body)):
                bad.append(f"{rel}:{i + 1}: a window function starts flash work: {l.strip()[:80]}")
# a RAM table holding a window address (a pointer followed while the window is off: 3.1's SF, found by hand)
import struct
img = open(elf, "rb").read()
for m in re.finditer(r"\]\s+(\.data)\s+PROGBITS\s+([0-9a-f]+)\s+([0-9a-f]+)\s+([0-9a-f]+)", sh):
    a0, off, size = int(m.group(2), 16), int(m.group(3), 16), int(m.group(4), 16)
    for i in range(0, size - 3, 4):
        v = struct.unpack_from("<I", img, off + i)[0]
        if WIN_LO <= v < WIN_HI:
            bad.append(f"RAM data at {a0 + i:#x} holds a window address {v:#x}")
# a window table holding RAM code's addresses: what runs while the window is off may be handed it (3.1's SF: the
# store's flash steps, read during a save)
rs = subprocess.check_output([f"{tc}/llvm-readelf", "-sW", elf], text=True)
fn, objs = {}, []
for l in rs.splitlines():
    f = l.split()
    if len(f) >= 8 and f[3] in ("OBJECT", "FUNC"):
        a = int(f[1], 16)
        if f[3] == "FUNC": fn[a] = f[7]
        elif WIN_LO <= a < WIN_HI: objs.append((a, int(f[2]), f[7]))
for m in re.finditer(r"\]\s+\.(?:xtext|cold|live|capture)\s+PROGBITS\s+([0-9a-f]+)\s+([0-9a-f]+)\s+([0-9a-f]+)", sh):
    xa, xo, xn = (int(x, 16) for x in m.groups())
    for a, n, nm in objs:
        if not xa <= a < xa + xn:
            continue
        ram = sorted({fn[v] for i in range(0, n - 3, 4) if (a + i) % 4 == 0
                      for v in [struct.unpack_from("<I", img, xo + a - xa + i)[0]] if v in fn and not WIN_LO <= v < WIN_HI})
        if ram:
            bad.append(f"the window's {nm} holds RAM code's addresses ({', '.join(ram)}): put it in RAM (RAMCONST)")
        if live and "project_set_prepare" in funcs and xa < 0x02093000:
            # Near-window callback tables remain available on a normal boot
            # with a missing or corrupt slot. No links into the latter.
            for i in range(0, n - 3, 4):
                ptr = struct.unpack_from("<I", img, xo + a - xa + i)[0]
                if (a + i) % 4 == 0 and 0x02093000 <= ptr < 0x0209b000:
                    bad.append(f"near XIP data {nm} points into the unchecked slot at {ptr:#x}")
print(f"xipcheck: {len(seen)} functions may run with the window off; {sum(1 for f in funcs if in_window(f))} in the window"
      + (f"; roots not found: {', '.join(missing)}" if missing else ""))
for b in bad:
    print("  BREACH:", b)
sys.exit(1 if bad else 0)
