# SPDX-License-Identifier: GPL-3.0-only
"""Build-only substitutions for the pinned Optimist ATT server; do not expose a MIDI UUID."""
import sys, re, uuid, shutil
from pathlib import Path
src,out=map(Path,sys.argv[1:])
out.mkdir(parents=True,exist_ok=True)
for f in src.glob('*.[ch]'):
    shutil.copyfile(f,out/f.name)
def octets(n):
    return ','.join('0x%02x'%v for v in uuid.UUID(f'fa13e0{n:02x}-2a54-49d6-91c7-8c11aa35f458').bytes[::-1])
def replace(s,pattern,to):
    s,count=re.subn(pattern,to,s,count=1)
    if count!=1: raise ValueError(pattern)
    return s
p=out/'ble_host.h'
p.write_text(replace(p.read_text(),r'BLE_UUID_MIDI_SVC\[16\] = \{[^}]+\}', 'BLE_UUID_MIDI_SVC[16] = {'+octets(1)+'}'))
p=out/'ble_att.c'
s=replace(p.read_text(), r'ATT_UUID_MIDI_IO\[16\] = \{[^}]+\}', 'ATT_UUID_MIDI_IO[16] = {'+octets(2)+'}')
s=replace(s,r'V_MIDI_D\[\] = \{[^}]+\}', 'V_MIDI_D[] = {0x0a,H_MIDI_IO,0,'+octets(2)+'}')
s=replace(s,r'if \(ATT_DB\[h\].val \|\|', 'if (h==H_MIDI_IO) return slot_read(v);\n    if (ATT_DB[h].val ||')
s=replace(s,r'ble_att_midi_packet\(v, n\);\s*return 0;', 'return slot_write(v,n) ? 0 : ATT_ERR_PDU;')
# A request/response mailbox does not have a CCCD.
s=replace(s, r'H_LAST = H_MIDI_CCC','H_LAST = H_MIDI_IO')
s=replace(s,r'(\{0, A_R \| A_W \| A_128, 0, 0\},)\s*\{0x2902, A_R \| A_W, 2, 0\},',r'\1')
p.write_text(s)
