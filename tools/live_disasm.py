# SPDX-License-Identifier: GPL-3.0-only
"""Keep pi32v2 branch destinations distinct in LIVE static checks."""
from collections import defaultdict
import re


def normalize(dis):
    # Both checks operate on function names. Local jump-table labels are
    # repeated (notably inside ui_round) and must not end the active frame.
    # Also distinguish identically named static helpers in separate files,
    # e.g. flash.c's xfer calls wait_done and sys.c's xfer is a leaf.
    label = re.compile(r'^([0-9a-f]+) <([^>]+)>:', re.M)
    branch = re.compile(r'^\s*([0-9a-f]+):.*?\b(?:call|callns|goto)\s+(-?\d+) '
                        r'<([^+>]+)(?:\+0x([0-9a-f]+))?>')
    addresses = defaultdict(set)
    for pc, name in label.findall(dis):
        if not name.startswith('.L'):
            addresses[name].add(int(pc, 16))
    duplicate = {name: addrs for name, addrs in addresses.items() if len(addrs) > 1}
    result = []
    for line in dis.splitlines():
        m = label.match(line)
        if m:
            pc, name = m.groups()
            if name.startswith('.L'):
                continue
            if name in duplicate:
                line = f'{pc} <{name}@{int(pc, 16):x}>:'
        else:
            m = branch.match(line)
            if m and m[3] in duplicate:
                pc, delta, name, offset = m.groups()
                # Displacements are relative to the next instruction.
                base = int(pc, 16) + int(delta) - int(offset or '0', 16)
                targets = duplicate[name].intersection((base + 2, base + 4, base + 6))
                if len(targets) != 1:
                    raise ValueError(f'cannot resolve duplicate symbol in {line.strip()}')
                line = line[:m.end(3)] + f'@{targets.pop():x}' + line[m.end(3):]
        result.append(line)
    return '\n'.join(result)
