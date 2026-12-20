# SPDX-License-Identifier: GPL-3.0-only
"""Commit the checksum of this exact radio module to the unused tail of the entry stub."""
from pathlib import Path
import struct,sys,zlib
base=Path(sys.argv[1])
slot=(base.parent/'slot.bin').read_bytes()
if not 0<len(slot)<=32768: raise ValueError('slot overflow')
slot=slot.ljust(32768,b'\xff')
crc=zlib.crc32(slot)
if not crc: raise ValueError('reserved zero checksum')
(base.parent/'projects.slot').write_bytes(slot)
app=bytearray((base/'app.bin').read_bytes())
if len(app)+0x120>0x45400: raise ValueError('application crosses factory samples')
where=0x3fc-0x120
if any(app[where:where+4]) and app[where:where+4]!=struct.pack('<I',crc):
    raise ValueError('unexpected stub data; rebuild the base firmware before rebinding')
struct.pack_into('<I',app,where,crc)
(base/'app.bin').write_bytes(app)
print(f'Application spare before samples {0x45400-0x120-len(app)}. Slot CRC32 {crc:08x}')
