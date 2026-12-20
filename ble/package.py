# SPDX-License-Identifier: GPL-3.0-only
"""Offline pair, deliberately not a linear flash image. Never pad over user data."""
from pathlib import Path
import json,hashlib,zlib,sys,zipfile,struct
b=Path(sys.argv[1])
o=b.parent
area=(b/'fw.area').read_bytes()
slot=(o/'projects.slot').read_bytes()
if area[0x45400:]!=Path('assets/samples.bin').read_bytes(): raise ValueError('sample mismatch')
if len(slot)!=32768 or struct.unpack_from('<I',area,0x3fc)[0]!=zlib.crc32(slot):
    raise ValueError('unmatched application/slot')
if len(area)>0x74000: raise ValueError('overlap with user data')
phone=Path("web/projects.html").read_text().replace('<script src="projects.js"></script>','<script>\n'+Path("web/projects.js").read_text()+'\n</script>')
(o/'projects-android.html').write_text(phone)
manifest={'format':'s3-ble-lab-1','device':'FM-1','base':'3.4.4-beta','segments':[]}
with zipfile.ZipFile(o/'sloop3-ble-lab.zip','w',zipfile.ZIP_DEFLATED) as z:
    for addr,name,data,kind in [(0x4000,'fw.area',area,'application-plain'),(0x97000,'projects.slot',slot,'raw-data')]:
        z.writestr(name,data)
        manifest['segments'].append(dict(offset=addr,name=name,length=len(data),type=kind,sha256=hashlib.sha256(data).hexdigest()))
    z.writestr('projects-android.html',phone)
    z.writestr('manifest.json',json.dumps(manifest,indent=2))
print('Offline two-segment package only. No installer or device I/O.')
