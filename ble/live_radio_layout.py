# SPDX-License-Identifier: GPL-3.0-only
"""Keep the radio interrupt closures, including their data, in memory.

The pinned stack compiles as one translation unit with a section per symbol.
Follow the actual ELF32 relocations (including data-to-data references such as
the ATT attribute table). Only move code and constants unreachable from either
interrupt or the timing-critical RF burst. The linked program is also checked
by xipcheck.py. No changes to the vendor checkout.
"""
import os
import struct
import subprocess
import sys
from pathlib import Path


def place(toolchain, src, dst):
    image = Path(src).read_bytes()
    if image[:6] != b'\x7fELF\x01\x01':
        raise ValueError('expected little-endian ELF32')

    def get(fmt, offset):
        return struct.unpack_from('<' + fmt, image, offset)

    def string(table, pos):
        return image[table + pos:image.index(0, table + pos)].decode('ascii')

    off, = get('I', 32)
    stride, count, nt = get('HHH', 46)
    sections = [get('10I', off + i * stride) for i in range(count)]
    names = [string(sections[nt][4], s[0]) for s in sections]
    edges = [set() for s in sections]
    externs = [set() for s in sections]
    for _, kind, _, _, off, size, sym, target, _, stride in sections:
        if kind not in (4, 9):  # SHT_RELA or SHT_REL
            continue
        for at in range(off, off + size, stride):
            idx = get('I', at + 4)[0] >> 8
            symbol = sections[sym][4] + sections[sym][9] * idx
            dest = get('H', symbol + 14)[0]
            if dest:
                edges[target].add(dest)
            else:
                strings = sections[sections[sym][6]][4]
                externs[target].add(string(strings, get('I', symbol)[0]))

    roots = ('.text.isr_ble_event', '.text.isr_ble_rx', '.ram_text')
    queue = [names.index(s) for s in roots]
    keep = set()
    while queue:
        i = queue.pop()
        if i in keep:
            continue
        keep.add(i)
        queue.extend(edges[i])
        if names[i].startswith('.xtext'):
            raise ValueError('IRQ refers to flash: ' + names[i])
        unexpected = externs[i] - {'memcpy', 'memset'}
        if unexpected:
            raise ValueError('IRQ dependency to review: ' + str(unexpected))

    if os.environ.get('S3_RF_CHECK') == '1':
        rf = {i for i, n in enumerate(names) if n.startswith((
            '.text.fm1_ble_rf_', '.text.fm1_delay_us', '.text.fm1_rf', '.text.fm1_bbp',
            '.rodata.ble_rf_', '.rodata.fm1_rfc_'))}
        callers = {names[i] for i in range(count) if i not in rf and edges[i] & rf}
        owner = '.rfinit' if os.environ.get('S3_RF_BOOT') == '1' else '.xtext.radio.start'
        if callers != {owner} or rf & keep:
            raise ValueError(f'RF scratch reachable after start: {callers}')
        if any(externs[i] for i in rf):
            raise ValueError('unexpected external RF dependency')
        other = {names[j] for i in rf for j in edges[i] - rf}
        if any(not n.startswith(('.bss.', '.noinit.ble', '.ram_text')) for n in other):
            raise ValueError(f'RF replay reads outside RAM: {other}')
        if owner == '.rfinit':
            idx = names.index(owner)
            if idx in keep or any(idx in e for e in edges):
                raise ValueError('radio or IRQ can re-enter boot calibration')
            print(f'RF: {len(rf)} replay sections in RAM, called only by one-shot .rfinit')
        else:
            print(f'RF: {len(rf)} temporary sections, only live_radio_start refers to them, no XIP edges')

    renames = []
    ram = xip = bss = 0
    for i, (name, s) in enumerate(zip(names, sections)):
        if not s[2] & 2 or not s[5]:  # SHF_ALLOC
            continue
        if i not in keep and name.startswith(('.text.', '.rodata.')):
            # Solo attaches before RF trim, from the temporary RAM entry.
            # Keep the mask helper within the 4 MiB branch range and alive
            # after that scratch space is reused by the music project.
            near = os.environ.get('S3_RF_SOLO') == '1' and name == '.text.fm1_ble_irqs_hold'
            renames += ['--rename-section', name + '=.xtext.radio' + ('.near' if near else '') + name]
            xip += s[5]
        elif name.startswith('.xtext'):
            xip += s[5]
        elif s[1] == 8 or name.startswith('.noinit'):
            bss += s[5]
        else:
            ram += s[5]
    print('BLE pre-link: IRQ code/data', ram, 'BSS + noinit', bss, 'XIP', xip)
    subprocess.run([toolchain + '/llvm-objcopy', *renames, src, dst], check=True)


if __name__ == '__main__':
    place(*sys.argv[1:])
