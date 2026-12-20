# SPDX-License-Identifier: GPL-3.0-only
"""Test-only subprocess. All I/O targets a temporary synthetic flash directory."""
import json
from pathlib import Path
import sys
from fm1 import PAGE, FLASH, Snapshot, digest
from simulator import save


def main(directory, mode, cmd, path, *args):
    card = Path(directory)
    original = Snapshot.load(card)
    if cmd == 'backup' and not args:
        save(Path(path), original)
        return 0
    if cmd != 'restore' or args[:2] != ('--keep-bootloader', '--backup-dir') or len(args) != 3:
        return 2
    f = Path(path)
    target = original.replace(f.read_bytes())
    if json.loads(f.with_suffix('.json').read_text()) != {
            'unit id': original.meta['unit id'], 'sha256': digest(target.raw)}:
        return 3
    meta = original.meta.copy()
    if mode == 'swap':
        meta['unit id'] = 'AAAAAAAAAAAAAAAA'
    for k in ('model', 'bootloader', 'firmware', 'app', 'chip key', 'flash', 'unit id', 'loader'):
        print(f'  {k:11} {meta.get(k, "sim")}')
    print('\nRestore a backup')
    starts = [i for i in range(0, FLASH, PAGE) if
              original.raw[i:i+PAGE] != target.raw[i:i+PAGE]]
    if mode == 'bad-sector':
        starts.insert(0, 0)
    groups = []
    for pos in starts:
        if groups and groups[-1][1] == pos - 1:
            groups[-1][1] += PAGE
        else:
            groups.append([pos, pos + PAGE - 1])
    runs = ', '.join(f'0x{a:05X}-0x{b:05X}' for a, b in groups)
    print(f'Writes {len(starts)} sectors ({4*len(starts)} KiB): {runs}')
    print("This unit keeps its bootloader (m-bootloader 3.1-f71b87f (fm1)): the boot area "
          "(0x00000-0x03FFF) is not restored.")
    if mode == 'warn':
        print('WARNING: unexpected change')
    if mode == 'exit':
        return 5
    print('Type "yes" to write: ', end='', flush=True)
    if sys.stdin.readline().strip() != 'yes':
        return 4
    (card/'consent').touch()
    save(Path(args[-1]), original)
    print('Backup saved: TEST')
    print('Writing '+runs)
    if mode == 'fail':
        return 1
    if mode != 'lie':
        save(card, target)
    return 0


if __name__ == '__main__':
    sys.exit(main(*sys.argv[1:]))
