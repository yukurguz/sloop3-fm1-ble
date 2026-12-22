# SPDX-License-Identifier: GPL-3.0-only
"""Stage only pinned release inputs, never a user's backup."""
import json
from pathlib import Path
import sys
import zipfile
import zlib
from fm1 import CORE_HASH, HASH, APP, AREA_SIZE, SLOT, END, checked, digest, require

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT/'build'/'publish'/'installer'
DATA = OUT/'data'
CORE = ROOT/'build'/'studio'/'bt-core'/'target'
TEST2 = ROOT/'build'/'ble'/'sloop3-ble-lab.zip'


def prepare(flasher_dir, lab=TEST2, data=DATA, core=CORE):
    assets = {
        'original.area': (ROOT/'build/fw/fw.area').read_bytes(),
        'fw.area': checked(core/'base/fw.area', CORE_HASH),
        'projects.slot': checked(core/'projects.slot', CORE_HASH),
        'fwpkg.js': (ROOT/'web/fwpkg.js').read_bytes(),
        'M-Flasher.exe': checked(flasher_dir/'M-Flasher.exe'),
    }
    # The exact public test.2 application is a read-only reference for
    # identifying this upgrade path. Never bundle the legacy radio or HTML.
    with zipfile.ZipFile(lab) as archive:
        require(sorted(archive.namelist()) == sorted(['fw.area', 'projects.slot',
                'projects-android.html', 'manifest.json']), 'Неожиданный состав ZIP.')
        segments = []
        for start, name, size, kind in [(APP, 'fw.area', AREA_SIZE, 'application-plain'),
                                        (SLOT, 'projects.slot', END-SLOT, 'raw-data')]:
            require(archive.getinfo(name).file_size == size, 'Длина раздела не совпала.')
            old = archive.read(name)
            require(digest(old) == HASH[name], 'SHA-256 mismatch in test.2 '+name)
            if name == 'fw.area':
                assets['test2.area'] = old
            else:
                require(zlib.crc32(old) == int.from_bytes(assets['test2.area'][0x3fc:0x400], 'little'),
                        'У test.2 не совпадает контрольная сумма модуля.')
            segments.append(dict(offset=start, name=name, length=size, type=kind, sha256=HASH[name]))
        require(archive.getinfo('manifest.json').file_size < 4096 and
                json.loads(archive.read('manifest.json')) == dict(
                    format='s3-ble-lab-1', device='FM-1', base='3.4.4-beta', segments=segments),
                'Неожиданная карта памяти в манифесте.')
    for name, content in assets.items():
        require(digest(content) == CORE_HASH[name], 'SHA-256 mismatch in '+name)
    data.mkdir(parents=True, exist_ok=True)
    for name, content in assets.items():
        (data/name).write_bytes(content)
    require(sorted(f.name for f in data.iterdir()) == sorted(CORE_HASH), 'Unexpected staging files.')


if __name__ == '__main__':
    prepare(Path(sys.argv[1]))
    print('Pinned FM-1 package OK:', DATA)
