#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
# (3.4.1) The stacks' worst case, from the built firmware: each function's frame (its pushes and its sp += -N),
# along every call path from a root. Calls through a pointer (call rN) are counted as the deepest of the functions
# whose address is taken (a table, a pointer: the engines, the sequencer's hooks, the store's flash steps), which
# over-estimates. Recursion is reported. Exit 1 when a root's worst case passes its stack.
#   tools/stackcheck.py build/fw/ram.elf LLVM_BIN
import re, struct, subprocess, sys

elf, tc = sys.argv[1], sys.argv[2]
dis = subprocess.check_output([f"{tc}/llvm-objdump", "-d", "--no-show-raw-insn", elf], text=True)
symbols, sizes = {}, {}
for line in subprocess.check_output([f"{tc}/llvm-nm", "-S", elf], text=True).splitlines():
    fields = line.split()
    if len(fields) == 4 and re.fullmatch("[0-9a-fA-F]+", fields[0]):
        addr, size = int(fields[0], 16), int(fields[1], 16)
        symbols[fields[3]] = addr
        sizes[addr] = max(sizes.get(addr, 0), size)
live = "__live_lo" in symbols
img = open(elf, "rb").read()
sh = subprocess.check_output([f"{tc}/llvm-readelf", "-SW", elf], text=True)
tables = set()
if live:
    from live_disasm import normalize
    # pi32v2 can place a switch table *inside* a function. A relocated
    # case address can appear to be e.g. "sp += -224". Recognise only
    # a bounded word-indexed jump with an exact span between local
    # labels. Validate every address against this function's symbol and
    # the real instruction boundaries. Unknown patterns stay counted.
    local = {int(x,16) for x in re.findall(r"^([0-9a-f]+) <\.L[^>]*>:", dis, re.M)}
    pcs = {int(x,16) for x in re.findall(r"^\s*([0-9a-f]+):", dis, re.M)}
    sections = [tuple(int(x,16) for x in m) for m in re.findall(
        r"\]\s+\S+\s+PROGBITS\s+([0-9a-f]+)\s+([0-9a-f]+)\s+([0-9a-f]+)", sh)]
    dispatch = re.compile(
        r"^\s*([0-9a-f]+):\s+if \((r\d+) > (\d+)\) goto [^\n]+\n"
        r"\s*[0-9a-f]+:\s+(r\d+) = (\d+)\n"
        r"\s*[0-9a-f]+:\s+(\w+) = \[\4\+\2<<2\]\n"
        r"\s*([0-9a-f]+):\s+goto \6\n(?:\s*[0-9a-f]+:\s+nop\n)?"
        r"\s*([0-9a-f]+) <\.L[^>]*>:", re.M)
    for jump in dispatch.finditer(dis):
        first, start, n = int(jump[1],16), int(jump[5]), int(jump[3])+1
        end = start + n*4
        if start != int(jump[8],16) or start % 4 or end not in local or start-int(jump[7],16) not in (2,4):
            continue
        owner = next((a for a, size in sizes.items() if a <= first and end < a+size), None)
        if owner is None: continue
        for addr, off, size in sections:
            if not (addr <= start < end <= addr+size): continue
            words = struct.unpack_from(f"<{n}I", img, off+start-addr)
            if all(owner <= w < owner+sizes[owner] and not start <= w < end and w in pcs for w in words):
                tables.update(range(start, end, 2))
            break
    dis = normalize(dis)
capture = "__capture_lo" in symbols
F, cur = {}, None
REGS = re.compile(r"r(\d+)(?:-r(\d+))?|rets|reti|psr|rete|retx")
def nregs(s):
    n = 0
    for m in REGS.finditer(s):
        if m.group(1) is not None:
            a, b = int(m.group(1)), int(m.group(2) or m.group(1)); n += abs(a - b) + 1
        else: n += 1
    return n
for line in dis.splitlines():
    m = re.match(r"^([0-9a-f]+) <([^>]+)>:", line)
    if m:
        cur = m.group(2); F[cur] = {"addr": int(m.group(1), 16), "frame": 0, "calls": set(), "ind": False}
        continue
    if cur is None: continue
    if live:
        # The mixed code/data window includes literal pools after C functions.
        # E.g. UI font bytes beyond rec_rows can disassemble as a call r2.
        m = re.match(r"^\s*([0-9a-f]+):", line)
        if m and int(m.group(1), 16) in tables: continue
        first = F[cur]["addr"]
        if m and sizes.get(first) and int(m.group(1), 16) >= first + sizes[first]:
            continue
    ins = re.sub(r"^\s*[0-9a-f]+:\s*", "", line).strip()
    m = re.match(r"\[--sp\] = \{(.*)\}", ins) or re.match(r"\[--sp\] = (\S+)$", ins)
    if m: F[cur]["frame"] += 4 * nregs(m.group(1)); continue
    m = re.match(r"sp \+= -(\d+)", ins)
    if m: F[cur]["frame"] += int(m.group(1)); continue
    m = re.match(r"(?:call|callns|goto)\s+.*<([^>+]+)(?:\+0x[0-9a-f]+)?>", ins)
    if m and m.group(1) != cur: F[cur]["calls"].add(m.group(1)); continue
    if re.match(r"(?:tbh|tbb)\b", ins): F[cur]["table"] = True
    if re.match(r"(?:call|callns)\s+r\d+", ins) and not F[cur].get("table"): F[cur]["ind"] = True
# the functions whose address sits in data or code as a word (a table) or is loaded into a register (a pointer)
byaddr = {v["addr"]: k for k, v in F.items()}
taken = set()
for line in dis.splitlines():
    for v in re.findall(r"= (\d{8})\b", line):
        if int(v) in byaddr: taken.add(byaddr[int(v)])
for m in re.finditer(r"\]\s+(\S+)\s+PROGBITS\s+([0-9a-f]+)\s+([0-9a-f]+)\s+([0-9a-f]+)", sh):
    off, size = int(m.group(3), 16), int(m.group(4), 16)
    for i in range(0, size - 3, 2):
        v = struct.unpack_from("<I", img, off + i)[0]
        if v in byaddr: taken.add(byaddr[v])

# what a call through a pointer reaches, by who makes it (the sources: the tick's callback, the second core's job,
# the engines' table, the sequencer's hooks, the store's flash steps); any other is listed, its targets unknown
ENG = sorted(f for f in taken if re.search(r"_(render|start|release|block|spread|stop|tick|on|off)$", f))
if live:
    # Resolve the five callback pointers in each gb_engine. An arbitrary
    # suffix match also selected sequencer hooks and made artificial cycles.
    m = re.search(r"\]\s+\.text\s+PROGBITS\s+([0-9a-f]+)\s+([0-9a-f]+)\s+([0-9a-f]+)", sh)
    addr, offset, size = (int(x, 16) for x in m.groups())
    eng_callbacks = set()
    for name, start in symbols.items():
        if name.startswith("gb_eng_"):
            if sizes[start] != 32 or not addr <= start <= addr + size - 32:
                sys.exit(f"unexpected engine ABI: {name}")
            for ptr in struct.unpack_from("<5I", img, offset + start - addr + 12):
                if ptr:
                    eng_callbacks.add(byaddr[ptr])
    if not eng_callbacks:
        sys.exit("missing engine callbacks")
    ENG = sorted(eng_callbacks)
FAM = {"irq_tick": ["tick"], "cpu1_main": ["job_voices"],
       "seq_play": ["sq_on", "sq_off", "sq_locks"], "play_range": ["sq_on", "sq_off", "sq_locks"],
       "seq_advance_by": ["sq_switched"]}                       # (3.4.2: a pattern changed, its sound before its notes)
# (3.4.3) the project's writer and reader serve the sound from inside (app/project.c project_yield)
FAM["cpu1_main"] += [j for j in ("job_dry", "job_wet") if j in F]
for f in ("ev_pack", "save_body", "pwhole"): FAM[f] = ["audio_yield"]
for f in ("ev_unpack", "load_body"): FAM[f] = ["audio_quiet"]   # (a load: the halves given silence, fw/main.c quiet_begin)
if live:
    # Scan/validation can happen during playback. The reader may fetch from
    # either bank while preparing the handoff. Account for the longer path.
    FAM["r8"] = ["stage_read", "proj_fetch", "live_fetch"]
    for f in ("ev_unpack", "load_body", "stage_read", "prepare_sector", "store_proj_begin",
              "read_pattern", "scene_copy", "scene_clamp", "project_live_prepare", "project_live_rest",
              "project_set_prepare", "project_set_start"):
        FAM[f] = ["audio_yield", "audio_quiet", "flash_read"]
    for f in ("live_store_info", "live_store_get", "scan_read", "sloop_favs", "sloop_obj", "sloop_read", "sloop_theme"):
        FAM[f] = ["flash_read", "flash_busy"]
    FAM["fm1_rfc_txlo_search"] = ["fm1_rfc_txlo_i", "fm1_rfc_txlo_q"]
    FAM["fm1_ble_rf_exec"] = ["fm1_rf_burst_run"]
for f in ("snd_render_voices", "release_voice", "snd_note_off", "voice_go", "mono_play", "start_note", "lofi_start",
          "tracks_tick"): FAM[f] = ENG
for f in ("store_step", "store_proj_prep", "area_good", "blank4k", "hdr_read", "phdr", "pscan"):
    FAM[f] = [g for g in F if g.startswith("flash_")]
FAM = {k: v for k, v in FAM.items()}
for f in list(F):                                      # (a name the compiler gave a suffix: .constprop.0, .part.0)
    b = f.split(".")[0]
    if b != f and b in FAM and f not in FAM: FAM[f] = FAM[b]
unk = sorted(f for f in F if F[f]["ind"] and f not in FAM)
memo, onstack, recur = {}, set(), set()
def depth(f, ind_ok=True):
    if f not in F: return 0, [f + "?"]
    if f in memo: return memo[f]
    if f in onstack: recur.add(f); return 0, [f + " (recursion)"]
    onstack.add(f)
    best, path = 0, []
    for c in sorted(F[f]["calls"]):
        d, p = depth(c)
        if d > best: best, path = d, p
    if F[f]["ind"] and ind_ok:
        for c in FAM.get(f, []):
            if c == f: continue
            d, p = depth(c)
            if d > best: best, path = d, ["*" + p[0]] + p[1:]
    onstack.discard(f)
    memo[f] = (F[f]["frame"] + best, [f"{f}({F[f]['frame']})"] + path)
    return memo[f]

# (the rooms: fw/ram.ld's .stack, 512 bytes for the interrupts (ssp), the rest the main stack; hal/fm1/cpu1_entry.S)
ROOTS = [("app_main", "core 0, main stack", 0x1C00), ("irq_tick", "core 0, the tick's interrupt (+28 its entry)", 0x200),
         ("job_voices", "core 2", 6144)]
if live:
    irq_room = symbols["__sstack_top"] - symbols["__sstack_low"]
    preemptors = ["isr_tick", "isr_stem"] if capture else ["isr_tick"]
    higher = "max(TIMER5,USB0)" if capture else "TIMER5"
    ROOTS = [
        ("app_main", "core 0 main", symbols["__stack_top"] - symbols["__stack_low"]),
        ("cpu1_main", "core 1 minus 256-byte guard", symbols["cpu1_ustack_top"] - symbols["cpu1_ustack"] - 256),
        ("isr_tick", "TIMER5 including entry", irq_room),
        ("isr_ble_rx", "BLE RX + " + higher, irq_room),
        ("isr_ble_event", "BLE event + " + higher, irq_room),
    ]
    if capture:
        ROOTS.append(("isr_stem", "USB0 including entry", irq_room))
    for root, _, _ in ROOTS:
        if root not in F:
            sys.exit(f"LIVE stack root missing: {root}")
bad = 0
for r, what, room in ROOTS:
    d, p = depth(r)
    if r == "irq_tick": d += 28
    if r.startswith("isr_ble_"):
        # Either BLE vector at priority 0 can be preempted by TIMER5 or
        # USB0 at priority 1. Same-priority vectors do not preempt each other.
        extra, tp = max(depth(name) for name in preemptors)
        d += extra
        p = p + ["+"] + tp
    flag = "OVER" if d > room else "ok"
    if d > room: bad = 1
    print(f"{r:12s} {d:6d} of {room:5d} bytes  {flag}  [{what}]")
    print("    " + " > ".join(p[:24]) + (" ..." if len(p) > 24 else ""))
if recur: print("recursion:", ", ".join(sorted(recur)))
print("calls through a pointer not followed (their targets unknown):", ", ".join(unk) or "none")
sys.exit(bad)
