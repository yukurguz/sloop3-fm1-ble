# SPDX-License-Identifier: GPL-3.0-only
"""Mirror the production LIVE linker's *partial* XIP function lists in the
host twin. Whole-app XIP objects already come from Makefile's TWINWIN.
Host COLD/XT declarations use tw_xt. GCC's function instrumentation reports
a forbidden call even when the simulated flash window was off for one page.
This checks CPU0 call paths; target code, constants and IRQs are also checked
against the actual device ELF by tools/xipcheck.py.
"""
from pathlib import Path
import re
import sys

layout = re.sub(r"/\*.*?\*/", "", "\n".join(
    Path(p).read_text() for p in ["fw/live.ld", *sys.argv[1:]]), flags=re.S)
# The PC twin includes main.c and replaces the various HAL files with hal.c.
hal = {s.stem for s in Path("hal/fm1").glob("*.c")}
print("SECTIONS { tw_xt : { __start_tw_xt = .; *(tw_xt)")
count = 0
for obj, spec in re.findall(r"\*/(\w+)\.o\(([^()]*)\)", layout):
    patterns = [s for s in spec.split() if s.startswith(".text.")]
    if not patterns:
        continue
    name = "hal" if obj in hal else "twin" if obj == "main" else obj
    print(f"  */{name}.o({' '.join(patterns)})")
    count += len(patterns)
if count == 0:
    raise SystemExit("Missing LIVE XIP selectors in fw/live.ld")
print("__stop_tw_xt = .; } } INSERT BEFORE .text;")
