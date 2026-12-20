# SPDX-License-Identifier: GPL-3.0-only
"""Verify the two segments and the model of dispatch before a device is involved."""
import hashlib
import json
import lzma
from pathlib import Path
from struct import unpack_from
from zipfile import ZipFile
import zlib

b=Path('build/ble')
with ZipFile(b/'sloop3-ble-lab.zip') as z:
    manifest=json.loads(z.read('manifest.json'))
    assert manifest['device']=='FM-1'
    assert [(seg['offset'],seg['name']) for seg in manifest['segments']]==[(0x4000,'fw.area'),(0x97000,'projects.slot')]
    for seg in manifest['segments']:
        data=z.read(seg['name'])
        assert len(data)==seg['length'] and hashlib.sha256(data).hexdigest()==seg['sha256']
    area=z.read('fw.area')
    slot=z.read('projects.slot')
    phone=z.read('projects-android.html')
    assert Path('web/projects.js').read_bytes() in phone
assert len(area)<=0x74000 and len(slot)==0x8000
assert area[0x45400:]==Path('assets/samples.bin').read_bytes()
assert area[0x120:][:len((b/'base/app.bin').read_bytes())]==(b/'base/app.bin').read_bytes()
# A disconnected pair must not pass the launcher's CRC.
expected=unpack_from('<I',area,0x3fc)[0]
assert expected and zlib.crc32(slot)==expected
assert zlib.crc32(b'\xff'*32768)!=expected
for i in range(0,len(slot),257):
    damaged=bytearray(slot)
    damaged[i]^=1
    assert zlib.crc32(damaged)!=expected
raw=(b/'radio.bin').read_bytes()
pk=(b/'radio.lzma').read_bytes()
assert slot.startswith((b/'slot.bin').read_bytes()) and (b/'slot.bin').read_bytes().endswith(pk)
assert lzma.decompress(pk,format=lzma.FORMAT_RAW,filters=[dict(id=lzma.FILTER_LZMA1,dict_size=32768,lc=2,lp=0,pb=1)])==raw
# Only model segments in memory, never read or modify a real instrument or backup.
nor=bytearray(b'\xa5'*0x100000)
nor[0x4000:0x4000+len(area)]=area
nor[0x97000:0x97000+len(slot)]=slot
assert len(nor)==0x100000
for lo,hi in [(0,0x4000),(0x78000,0x97000),(0x9f000,0x100000)]:
    assert nor[lo:hi]==b'\xa5'*(hi-lo)
print('PASS: two distinct segments, samples, slot CRC including 128 damaged copies, LZMA and simulated flash boundaries')
print('Slot bytes used/free:',len((b/'slot.bin').read_bytes()),32768-len((b/'slot.bin').read_bytes()))
ref=Path('build/fw')
if (ref/'fw.area').exists():
    assert hashlib.sha256((ref/'fw.area').read_bytes()).hexdigest()=='8c6e4344ed76a22bca27de8ac4a51e4489d840eb33542c7a7a48f839232df828'
    objs=[ref/'o'/(p.stem+'.o') for p in Path('engine').glob('*.c') if (ref/'o'/(p.stem+'.o')).exists()]
    assert len(objs)==24
    for obj in objs:
        assert obj.read_bytes()==(b/'base/o'/obj.name).read_bytes(),obj
    print('PASS: all 24 audio engine objects identical to the release-matching build')
