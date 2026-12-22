#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Validate the S3_LIVE or S3_CAPTURE firmware pair on the host; no device I/O.

    python3 tools/live_layout.py build/live/base ../toolchain/bin
"""
from binascii import crc32
import lzma
from pathlib import Path
import re
import struct
import subprocess
import sys

from mkfw import AREA_END, BANK_AT, crc16, record

WINDOW = 0x02000000
SLOT = 0x97000
SLOT_SIZE = 0x8000
LIVE_XIP = WINDOW + SLOT - 0x4000


def require(condition, message):
    if not condition:
        raise ValueError(message)


def core_layout(base, sections, syms, dis, start):
    # Validate both paths in the actual pi32v2 code. A call list alone
    # cannot tell whether the authenticated path skips the worker.
    addr, size = syms['bt_core']
    require(size == 96 and addr % 4 == 0 and
            sections['.noinit'][0] <= addr < addr + size <= sections['.noinit'][1],
            'invalid retained core trace')
    for name in ('cancel', 'check_arm', 'live_quick', 'live_complete', 'live_committing'):
        a, n = syms[name]
        require(sections['.live'][0] <= a < a + n <= sections['.live'][1],
                f'{name} outside the CRC-protected slot')
    cfg = start.split('<rf_power_on>', 1)[1].split('<snd_init>', 1)[0]
    branch = re.search(r'if \(r0 == 0\) goto \d+ <start\+0x([0-9a-f]+)>', cfg)
    require(branch and '<rf_advertise>' in cfg[branch.end():], 'missing ordinary boot branch')
    def position(offset):
        target = syms['start'][0] + int(offset, 16)
        label = re.search(rf'^\s*{target:x}:', cfg, re.M)
        require(label, 'missing core branch destination')
        return label.start()
    normal = position(branch[1])
    auth = cfg[branch.end():normal]
    require('<rf_pair_gate>' in auth and '<cpu1_start>' not in auth and
            cfg.count('<cpu1_start>') == cfg.count('<cpu1_core_id>') == 1 and
            '<cpu1_start>' in cfg[normal:], 'bad CPU1 start or identity check')
    require(len(re.findall(r'call -?\d+ <cpu1_start>', dis)) == 1 and
            len(re.findall(r'call -?\d+ <cpu1_run>', dis)) == 1, 'unexpected CPU1 entry')
    jump = re.search(r'^\s*[0-9a-f]+:\s+goto \d+ <start\+0x([0-9a-f]+)>', auth, re.M)
    single = bool(jump)
    if single:
        require('<adc_init>' in auth and '<keys_map>' in auth and
                '<cpu1_core_id>' in cfg[normal:position(jump[1])] and
                '<' not in auth[jump.end():], 'BT path must bypass CPU1 start and probe')
    else:
        require('goto' not in auth, 'dual control must reach CPU1 start')
    profile = base.parent.parent.name
    if profile in ('bt-core', 'bt-core-dual'):
        require(single == (profile == 'bt-core'), 'wrong CPU policy for build directory')
    worker = dis.split('<job_voices>:', 1)[-1].split('\n\n', 1)[0]
    require(re.search(r'\[r\d+\+48\] = .*?<snd_render_voices>.*?\[r\d+\+48\] = ', worker, re.S)
            and str(addr) in worker, 'worker marks must bracket the renderer')
    print('BT Core: ' + ('CPU1 bypassed after PIN' if single else 'dual-core control after PIN')
          + ', ordinary CPU1 path present, independent retained worker trace')


def wet_layout(base, tc, sections, syms):
    # fx.o stays local and unmodified. Only accept its single 8 x 64 float
    # array at offset zero. Also check both symbol identities after linking.
    obj = subprocess.check_output([tc / 'llvm-readelf', '-SW', '-sW', base / 'o/fx.o'], text=True)
    low = re.search(r'\[\s*(\d+)\]\s+\.lowbss\s+\w+\s+\w+\s+\w+\s+([0-9a-f]+)\s', obj)
    rev = re.search(r'\d+:\s+([0-9a-f]+)\s+(\d+)\s+OBJECT\s+LOCAL\s+DEFAULT\s+(\d+)\s+rev_y$', obj, re.M)
    require(low and rev and low[1] == rev[3] and int(low[2], 16) == int(rev[2]) == 0x800 and
            int(rev[1], 16) == 0, 'unexpected fx.o rev_y object or section')
    start, end = sections['.wet_low']
    require(syms['__sstack_low'][0] == start and syms['__sstack_top'][0] == start + 0x400,
            'wet IRQ stack bounds')
    if 'render_block.u' in syms:
        require(syms['render_block.u'] == (start + 0x400, 0x200), 'wet USB scratch bounds')
    else:
        require(syms['line'] == (start + 0x400, 0x1e0), 'wet LCD scratch bounds')
    require(syms['rev_y'] == (start + 0x600, 0x800) and syms['__wet_rev_y'][0] == start + 0x600 and
            syms['__wet_rev_end'][0] == end == start + 0xe00, 'wet effect tap aliases the wrong storage')
    require(sections['.capture'][0] <= syms['course_read'][0] < sections['.capture'][1],
            'wet course reader outside the protected extension')
    print(f'WET: rev_y and __wet_rev_y at {start + 0x600:#010x}, unchanged fx.o layout (2048 B)')


def section_layout(base, tc):
    dump = subprocess.check_output([tc / 'llvm-readelf', '-SW', base / 'ram.elf'], text=True)
    sections = {}
    for name, addr, size, flags in re.findall(
            r'\]\s+(\S+)\s+\w+\s+([0-9a-f]+)\s+[0-9a-f]+\s+([0-9a-f]+)\s+\w+\s+(\S*A\S*)\s', dump):
        start = int(addr, 16)
        require(start < WINDOW or 'W' not in flags, f'writable XIP section {name}')
        sections[name] = (start, start + int(size, 16))
    capture = '.capture' in sections
    wet = '.wet_low' in sections
    boot = ('.capture_zero', '.live_zero', '.bootbss') if capture else ('.live_zero', '.bootbss')
    rf = '.rfboot' in sections
    slot_start = LIVE_XIP
    if rf:
        require(not capture, 'RF diagnostics require the Light layout')
        boot = ('.live_zero', '.rfboot', '.rfpad', '.bootbss')
        slot_start += sections['.rfboot'][1] - sections['.rfboot'][0]
    extension = ('.capture', '.live') if capture else ('.live',)
    low = ('.wet_low', '.lowbss', '.stack') if wet else ('.lowbss', '.stack')
    main = ('.entry', '.text', '.data', '.bss', '.noinit')
    if wet:
        # Symbols still defined in .live_ssp may leave an empty ELF section.
        a, b = sections.pop('.live_ssp', (0, 0))
        require(capture and a == b, 'wet build requires capture and one IRQ stack')
    else:
        main += ('.live_ssp',)
    remain = {}
    checked = set()
    for bank, start, end, names in (
            ('boot', 0x01c02000, 0x01c0b000, boot),
            ('low', 0x01c0b000, 0x01c30000, low),
            ('main', 0x01c30000, 0x01c7fd80, main),
            ('near', WINDOW + 0x400, WINDOW + BANK_AT, ('.cold', '.xtext')),
            ('slot', slot_start, LIVE_XIP + SLOT_SIZE, extension)):
        last = start
        for name in names:
            require(name in sections, f'missing section {name}')
            checked.add(name)
            a, b = sections[name]
            require(last <= a < b <= end, f'{name} overlaps reserved memory')
            if name == names[0]:
                require(a == start, f'{name} base moved')
            last = b
        remain[bank] = end - last
    require(checked == sections.keys(), f'unexpected sections {sections.keys() - checked}')

    syms = {}
    for line in subprocess.check_output([tc / 'llvm-nm', '-S', base / 'ram.elf'], text=True).splitlines():
        fields = line.split()
        if len(fields) == 4:
            syms[fields[3]] = (int(fields[0], 16), int(fields[1], 16))
    if 'bt_stage' in syms or 'bt_tick' in syms:
        require(rf and 'rf_handoff_check' in syms, 'BT Stages requires the Solo gate')
        for name in ('bt_stage', 'bt_tick', 'pair_mark', 'crumb'):
            addr, size = syms[name]
            require(sections['.noinit'][0] <= addr < addr + size <= sections['.noinit'][1]
                    and addr % 4 == 0, f'{name} not retained or unaligned')
        for name in ('staged', 'phase', 'can_select', 'live_title', 'live_leave', 'live_input'):
            addr, size = syms[name]
            require(sections['.live'][0] <= addr < addr + size <= sections['.live'][1],
                    f'{name} outside the CRC-protected LIVE slot')
        print('BT Stages: retained stage, TIMER5 and fault words, six post-CRC helpers placed in .live')
        if 'bt_prepare_break' in syms or 'bt_diag' in syms:
            addr, size = syms['bt_diag']
            require(sections['.noinit'][0] <= addr < addr + size <= sections['.noinit'][1]
                    and size == 32 and addr % 4 == 0, 'invalid retained BT Break record')
            for name in ('live_begin', 'live_view', 'live_set_info', 'live_set_data', 'set_snapshot'):
                addr, size = syms[name]
                require(sections['.live'][0] <= addr < addr + size <= sections['.live'][1],
                        f'{name} outside the CRC-protected LIVE slot')
            print('BT Break: retained stop reason and scan index, five post-CRC helpers in .live')
        # Check the branch in the *target* separately from the host startup
        # scenarios. A linear call list includes ui_flush on the regular path.
        dis = subprocess.check_output([tc / 'llvm-objdump', '-d', '--no-show-raw-insn',
                                       base / 'ram.elf'], text=True)
        start = dis.split('<start>:', 1)[-1].split('\n\n', 1)[0]
        if 'bt_core' in syms or base.parent.parent.name in ('bt-core', 'bt-core-dual'):
            core_layout(base, sections, syms, dis, start)
        before = start.split('<audio_start>', 1)[0]
        handoff = before.split('<rf_handoff_check>')
        require(len(handoff) == 3 and '<rf_pair_gate>' in handoff[0]
                and '<irq_start_with_radio>' in handoff[1]
                and '<ui_flush>' not in ''.join(handoff[:2]), 'unexpected BT startup order')
        jump = re.search(r'^\s*([0-9a-f]+):\s+goto \d+ <start\+0x([0-9a-f]+)>', handoff[2], re.M)
        require(jump and 'call ' not in handoff[2][:jump.start()], 'missing direct BT splash bypass')
        dest = syms['start'][0] + int(jump[2], 16)
        landing = re.search(rf'^\s*{dest:x}:', handoff[2], re.M)
        require(landing and '<ui_flush>' in handoff[2][jump.end():landing.start()]
                and '<' not in handoff[2][landing.start():], 'BT branch must bypass splash and reach audio_start')
        print(f'BT Stages: 0x{jump[1]} -> 0x{dest:x} bypasses ordinary ui_flush before audio_start')
    a, b = syms['__live_lo'][0], syms['__live_hi'][0]
    require(sections[boot[0]][0] == a < b <= sections['.live_zero'][1] and ((a | b) & 3) == 0,
            'unsafe startup zero range')
    for name in ('bb', 'bll', 'fm1_ble_pll_tbl') + (('ed_rx', 'ed_tx', 'ed_raw') if capture else ()):
        address, size = syms[name]
        require(a <= address < address + size <= b, f'{name} not cleared before radio start')
    if wet:
        wet_layout(base, tc, sections, syms)
    else:
        require(sections['.live_ssp'] == (syms['__sstack_low'][0], syms['__sstack_top'][0]), 'bad IRQ bounds')
    aligned = (sections['.stack'][0] + 7) & ~7
    require((aligned, sections['.stack'][1]) == (syms['__stack_low'][0], syms['__stack_top'][0])
            and sections['.stack'][1] - aligned == 8192, 'bad main stack bounds')
    require(all(syms[name][0] % 8 == 0 for name in ('__sstack_top', '__stack_top', 'cpu1_sstack_top',
                                                   'cpu1_ustack_top')), 'stack alignment')
    require(not syms['abuf'][0] % 32, 'DMA buffer misaligned')
    resident = ('isr_ble_event', 'isr_ble_rx', 'isr_tick', 'fm1_rf_burst_run', 'live_store_step', 'job_voices')
    if capture:
        resident += ('capture_push', 'stem_audio', 'isr_stem')
    if 'usb_lossless_encode' in syms:
        require(wet, 'S3M3 requires all seven stereo pairs')
        resident += ('usb_lossless_encode', 'crc32_ieee')
        if 'job_dry' in syms:
            resident += ('job_dry', 'stem_dry_encode', 'usb_ll_channels', 'usb_ll_finish')
        if 'job_wet' in syms:
            resident += ('job_wet', 'stem_wet_encode')
        for name, needed in (('ua_ring', 29 * 64), ('CRC_T', 256 * 4)):
            address, size = syms[name]
            require(address % 4 == 0 and size >= needed and
                    sections['.bss'][0] <= address < address + size <= sections['.bss'][1],
                    f'S3M3 {name} alignment, capacity or RAM placement')
        print('S3M3: RAM encoder, CRC table and 29-packet USB staging area checked')
    for name in resident:
        require(sections['.text'][0] <= syms[name][0] < sections['.text'][1], f'{name} outside RAM')
    if 'project_set_prepare' in syms:
        scene = '.capture' if capture else '.xtext'
        for section, names in (
                (scene, ('project_set_prepare', 'project_set_start', 'project_set_rest',
                         'project_live_prepare', 'project_live_activate', 'project_live_rest',
                         'scene_copy', 'scene_clamp')),
                ('.xtext', ('project_load', 'project_load_from', 'project_part', 'load_body')),
                (extension[0], ('train_pump', 'train_command'))):
            for name in names:
                address, size = syms[name]
                require(sections[section][0] <= address < address + size <= sections[section][1],
                        f'{name} outside {section}')
        print(f'SET: scene reader in {scene}, boot and USB project readers in near XIP')
    if capture:
        require(syms['live_work'][0] % 4 == 0, 'unaligned capture scratch')
        require(syms['ed_tx'][1] >= 6 + (syms['ed_raw'][1] * 8 + 6) // 7, 'editor reply can overflow')
        for name in ('capture_map', 'capture_init', 'live_transfer_pump', 'train_pump'):
            address, size = syms[name]
            require(sections['.capture'][0] <= address < address + size <= sections['.capture'][1],
                    f'{name} outside the protected capture slot')
        print(f'Capture extension {sections[".capture"][1] - LIVE_XIP} B, editor frames in boot RAM '
              f'{sections[".capture_zero"][1] - a} B')
    elf = (base / 'ram.elf').read_bytes()
    raw = (base.parent / 'slot.bin').read_bytes()
    if rf:
        lo, end = sections['.rfboot']
        require(lo == syms['live_work'][0] == sections['.live_zero'][1] and lo % 32 == 0 and
                end == syms['__rf_end'][0] and sections['.rfpad'] == (end, lo + 0x4248) and
                syms['__rf_load'][0] == LIVE_XIP, 'RF execution or load range')
        offset = re.search(r'\]\s+\.rfboot\s+PROGBITS\s+\w+\s+([0-9a-f]+)', dump)
        require(offset, 'RF bootstrap missing from ELF')
        pos = int(offset[1], 16)
        require(elf[pos:pos + end-lo] == raw[:end-lo], 'RF bootstrap differs from linked bytes')
        for name in ('fm1_ble_rf_exec', 'fm1_rfc_before_187', 'fm1_rfc_txlo_i', 'fm1_rfc_txlo_q',
                     'ble_rf_prog', 'ble_rf_addr', 'ble_rf_agc', 'ble_rf_fields'):
            address, size = syms[name]
            require(lo <= address < address + size <= end, f'{name} outside RF scratch')
        require(not lo <= syms['fm1_ble_irqs_hold'][0] < end, 'IRQ hold in temporary storage')
        if 'live_radio_prepare' in syms:
            for name in ('live_radio_start', 'live_radio_prepared', 'rf_boot_gate', 'rf_advertise',
                         'live_radio_events', 'live_radio_established', 'rf_power_on', 'rf_halt'):
                addr, size = syms[name]
                require(WINDOW <= addr < addr + size <= WINDOW + BANK_AT,
                        f'{name} must survive workspace reuse and be in the primary image')
            addr, size = syms['live_radio_prepare']
            require(lo <= addr < addr + size <= end, 'early RF entry outside temporary RAM')
            require(syms['abuf'][0] >= syms['__work_end'][0], 'DMA overlap with early RF')
            print(f'RF boot: single-use entry {addr:#x}, scratch headroom {lo + 0x4248 - end} B')
        print(f'RF: {end-lo} bytes linked for {lo:#x}, verified against CRC-bound slot at {LIVE_XIP:#x}')
    for name, addr, pos, length in re.findall(
            r'\]\s+(\.capture|\.live)\s+PROGBITS\s+([0-9a-f]+)\s+([0-9a-f]+)\s+([0-9a-f]+)', dump):
        first, off, size = int(addr, 16) - LIVE_XIP, int(pos, 16), int(length, 16)
        require(elf[off:off+size] == raw[first:first+size], f'{name} differs from linked extension')
    require(syms['_start'][0] == 0x01c30000, 'entry moved')
    require(syms['__image_end'][0] == 0x01c30000 + (base / 'ram.bin').stat().st_size, 'partial RAM image')
    require(sections['.xtext'][1] == WINDOW + 0x400 + (base / 'xcode.bin').stat().st_size, 'partial XIP image')
    print('RAM free after placement:', ', '.join(f'{k} {remain[k]} B' for k in ('boot', 'low', 'main')))
    return remain['slot']


def pair_matches(area, slot):
    return (len(slot) == SLOT_SIZE and len(area) >= 0x400 and
            crc32(slot) != 0 and struct.unpack_from('<I', area, 0x3fc)[0] == crc32(slot))


def main(base, tc):
    spare = section_layout(base, tc)
    app = (base / 'app.bin').read_bytes()
    area = (base / 'fw.area').read_bytes()
    slot = (base.parent / 'projects.slot').read_bytes()
    rawslot = (base.parent / 'slot.bin').read_bytes()
    require(len(rawslot) == SLOT_SIZE - spare and slot == rawslot.ljust(SLOT_SIZE, b'\xff'), 'wrong slot length')
    require(pair_matches(area, slot), 'wrong LIVE slot')
    require(not pair_matches(area, slot[:-1]) and not pair_matches(area, b'\xff' * SLOT_SIZE), 'missing slot accepted')
    for off in (0, len(rawslot) // 2, SLOT_SIZE - 1):
        damaged = bytearray(slot)
        damaged[off] ^= 1
        require(not pair_matches(area, damaged), 'damaged slot accepted')

    samples = (Path(__file__).resolve().parents[1] / 'assets/samples.bin').read_bytes()
    require(0x120 + len(app) <= BANK_AT, 'application overlaps samples')
    require(len(area) <= AREA_END, 'application reaches user data')
    require(area[BANK_AT:] == samples, 'factory samples changed')
    require(area[0x120:BANK_AT] == app.ljust(BANK_AT - 0x120, b'\xff'), 'fw.area application differs')
    crc = crc16(area[0x120:])
    require(area[:32] == record(crc, WINDOW + 0x120, len(area), 0x83, 'app_area_head') and
            area[32:64] == record(crc, 0x120, len(area) - 0x120, 0x82, 'app.bin', 1),
            'application record mismatch')
    xcode = (base / 'xcode.bin').read_bytes()
    require(area[0x400:0x400+len(xcode)] == xcode, 'XIP image differs')
    pk = (base / 'ram.pk').read_bytes()
    require(app.endswith(pk), 'packed program differs')
    length, packed = struct.unpack_from('<II', pk)
    dec = lzma.LZMADecompressor(format=lzma.FORMAT_RAW, filters=[
        dict(id=lzma.FILTER_LZMA1, lc=3, lp=1, pb=1, dict_size=1 << 19)])
    ram = dec.decompress(pk[24:24+packed], max_length=0x4fd81)
    require(dec.eof and not dec.unused_data and len(ram) == length and ram == (base / 'ram.bin').read_bytes(),
            'packed RAM mismatch')
    print(f'Flash free before samples {BANK_AT - 0x120 - len(app)} B; radio slot spare {spare} B')
    print('LIVE: linker ranges, RAM, XIP, paired slot, corruption checks and unchanged samples OK (PC only)')


if __name__ == '__main__':
    main(*map(Path, sys.argv[1:]))
