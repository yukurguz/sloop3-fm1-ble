# SPDX-License-Identifier: GPL-3.0-only
"""Stage only pinned release inputs, never a user's backup."""
import json
from pathlib import Path
import sys
import zipfile
from fm1 import HASH, APP, AREA_SIZE, SLOT, END, checked, digest, require

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT/'build'/'installer'
DATA = OUT/'data'


def prepare(flasher_dir, lab=ROOT/'build/ble/sloop3-ble-lab.zip', data=DATA):
    assets = {
        'original.area': (ROOT/'build/fw/fw.area').read_bytes(),
        'fwpkg.js': (ROOT/'web/fwpkg.js').read_bytes(),
        'M-Flasher.exe': checked(flasher_dir/'M-Flasher.exe'),
    }
    with zipfile.ZipFile(lab) as archive:
        require(sorted(archive.namelist()) == sorted(['fw.area', 'projects.slot',
                'projects-android.html', 'manifest.json']), 'Неожиданный состав ZIP.')
        segments = []
        for start, name, size, kind in [(APP, 'fw.area', AREA_SIZE, 'application-plain'),
                                        (SLOT, 'projects.slot', END-SLOT, 'raw-data')]:
            require(archive.getinfo(name).file_size == size, 'Длина раздела не совпала.')
            assets[name] = archive.read(name)
            segments.append(dict(offset=start, name=name, length=size, type=kind, sha256=HASH[name]))
        require(archive.getinfo('manifest.json').file_size < 4096 and
                json.loads(archive.read('manifest.json')) == dict(
                    format='s3-ble-lab-1', device='FM-1', base='3.4.4-beta', segments=segments),
                'Неожиданная карта памяти в манифесте.')
    for name, content in assets.items():
        require(digest(content) == HASH[name], 'SHA-256 mismatch in '+name)
    data.mkdir(parents=True, exist_ok=True)
    for name, content in assets.items():
        (data/name).write_bytes(content)
    require(sorted(f.name for f in data.iterdir()) == sorted(HASH), 'Unexpected staging files.')


if __name__ == '__main__':
    prepare(Path(sys.argv[1]))
    print('Pinned FM-1 package OK:', DATA)
