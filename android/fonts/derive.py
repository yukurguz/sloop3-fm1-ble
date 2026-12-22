# SPDX-License-Identifier: GPL-3.0-only
"""Rebuild Sloop Circuit from the original Google Fonts variable font, offline."""
from hashlib import sha256
from pathlib import Path
from sys import argv

from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont

SOURCE = '9ba86cd010a4de309d263ceff8e8044092c9db7efda869620cb9ff1c4389e8a5'
LICENSE = '921ba087e40693958a9b2519d489b8872a894a6f5b1a9bfae37639146c1effe9'

if len(argv) != 3:
    raise SystemExit('Usage: python android/fonts/derive.py SOURCE_TTF OUTPUT_TTF')
source, target = map(Path, argv[1:])
if source.resolve() == target.resolve():
    raise SystemExit('Use a separate output path.')
if sha256(source.read_bytes()).hexdigest() != SOURCE:
    raise SystemExit('Unexpected source file. Review its license and mappings first.')
license_file = Path(__file__).resolve().parents[1] / 'src/main/res/raw/pixel_license.txt'
if sha256(license_file.read_bytes().replace(b'\r\n', b'\n')).hexdigest() != LICENSE:
    raise SystemExit('Check the bundled license.')

font = instantiateVariableFont(TTFont(source, recalcTimestamp=False), {'wght': 600})
# Each subtable can share the same dict, so use explicit idempotent assignments.
for table in font['cmap'].tables:
    if table.isUnicode():
        table.cmap.update({0x041E: 'O', 0x041F: 'Pi', 0x041A: 'uni040C', 0x040C: 'uni041A'})

name = font['name']
for code, value in {
        1: 'Sloop Circuit SemiBold', 2: 'Regular', 3: '1.001;NONE;SloopCircuit-SemiBold',
        4: 'Sloop Circuit SemiBold', 5: 'Version 1.001', 6: 'SloopCircuit-SemiBold',
        10: 'Static 600 instance derived from Pixelify Sans 1.000. Corrected Cyrillic O, Pe, Ka and Kje mappings.',
        16: 'Sloop Circuit', 17: 'SemiBold'}.items():
    name.setName(value, code, 3, 1, 0x409)
name.removeNames(nameID=25)
font['head'].fontRevision = 1.001
font.recalcTimestamp = False
target.parent.mkdir(parents=True, exist_ok=True)
font.save(target)
print(sha256(target.read_bytes()).hexdigest(), target)

