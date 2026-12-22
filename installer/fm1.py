# SPDX-License-Identifier: GPL-3.0-only
"""One reviewed FM-1 build. No caller-supplied offsets or executable code."""
from dataclasses import dataclass, field
from hashlib import sha256
from pathlib import Path
import json
import re
import zlib
import quickjs

FLASH, PAGE = 0x100000, 0x1000
APP, AREA_SIZE, SAMPLES = 0x4000, 474838, 0x49400
SLOT, END = 0x97000, 0x9F000
# Only these sectors differ in this particular pair of application images.
HEADER = (APP,)
BODY = tuple(range(0x05000, 0x4A000, PAGE))
RADIO = tuple(range(SLOT, END, PAGE))
PROFILE = {
    'model': 'FM-1',
    'bootloader': 'm-bootloader 3.1-f71b87f (fm1)',
    'flash': '0x856014',
}
IDENTITY = (*PROFILE, 'unit id', 'chip key')
HASH = {
    'original.area': '8c6e4344ed76a22bca27de8ac4a51e4489d840eb33542c7a7a48f839232df828',
    'fw.area': '8e6029451afba57b464d270f3c3d62421e4ab7703fbd7c8990850cd8bd64d187',
    'projects.slot': 'a387aef3d5a1979686ab404a0e5753e696e8dacc2859b2fc1d3aef8561a10e11',
    'fwpkg.js': '9259170b36f0d25ea28ffe1c6ccd8d7f96cf667d02dbd1c7c85a49e606ffc216',
    'M-Flasher.exe': 'e268adff8826748231ef34db2b1bca7940e6b247f74a0082851abe21cf7c8b22',
}

# Preserve the published test.2 input profile for older tools. The new
# installer can recognize test.2 with the packager for this specific unit.
CORE_HASH = {
    **HASH,
    'test2.area': HASH['fw.area'],
    'fw.area': 'ac18eeb777464615f75fca26de70c0ebe3859ebd14ad03315ecf50efd1b1d33b',
    'projects.slot': '53d20e0e69a5c1382823fb006fc0868901db88407b414696a577bd8ccf9429ac',
}

# Original laboratory build. The area hash covers only the stored application,
# with no user data, serial number, bootloader or device-specific calibration.
PREVIOUS_BUILD = '81e61821f4f9ab119c264d4311c604bf14079e115ba37f152ed53182db53b794'
PREVIOUS_AREA = '2ed895d54afb94bdbd1f0d0ecdc8b23cea514ef918609cebfae8315f4a2efe79'
PREVIOUS_SLOT = '32acabdc44a7f8aaefb08a7b2cd8f5d2b21dd1606eb6b4a2c4c9bd00b56f8f2e'
BLE1_BUILD = 'ed41c39710276d97581f949efd0652d87bd792f0810bbda846e247730784a243'
BLE1_AREA = '57402fc994bab5069100c81e2e175f029506b63473fc76a5b4f591aba4d82222'
BLE1_SLOT = 'd088a86b820811f169a0e419ea20b58eb16d6cf4cf5bd79f5dc454453d2465d2'


class Refused(Exception):
    """Do not continue with this plan."""


def require(ok, message):
    if not ok:
        raise Refused(message)


def digest(data):
    return sha256(data).hexdigest()


def checked(path, profile=None):
    if profile is None:
        profile = HASH
    data = path.read_bytes()
    require(digest(data) == profile[path.name], f'Изменён компонент {path.name}. Запуск отменён.')
    return data


@dataclass(frozen=True)
class Snapshot:
    raw: bytes
    meta: dict

    def __post_init__(self):
        m = self.meta
        require(isinstance(m, dict) and m.get('tool') == 'm-flasher 0.12.1',
                'Неизвестный формат копии M-Flasher.')
        for k, v in PROFILE.items():
            require(m.get(k) == v, f'Неподдерживаемое устройство. Требуется {k} = {v}.')
        uid = str(m.get('unit id', ''))
        require(re.fullmatch('[a-fA-F0-9]{16}', uid) and int(uid, 16) not in (0, 2**64-1),
                'Нет надёжного идентификатора синтезатора.')
        require(re.fullmatch('0x[A-Fa-f0-9]{4}', str(m.get('chip key', ''))), 'Нет данных чипа.')
        require(len(self.raw) == FLASH and digest(self.raw) == m.get('sha256'),
                'Неверный размер или SHA-256 копии.')
        require(self.raw[:APP] not in (bytes(APP), b'\xff'*APP), 'Область загрузчика пуста.')

    @property
    def unit(self):
        return tuple(self.meta[k] for k in IDENTITY)

    def match(self, other):
        require(self.unit == other.unit and self.raw[:APP] == other.raw[:APP],
                'Копия принадлежит другому FM-1 или изменился загрузчик.')

    def verify(self, other):
        self.match(other)
        require(self.raw == other.raw, 'Повторное чтение всей памяти не совпало. Запись остановлена.')

    def replace(self, image):
        data = bytes(image)
        return Snapshot(data, dict(self.meta, sha256=digest(data)))

    @classmethod
    def load(cls, directory):
        files = list(directory.glob('*.bin'))
        require(len(files) == 1, 'Ожидался один полный образ флеш-памяти.')
        f = files[0]
        info = f.with_suffix('.json')
        require(f.stat().st_size == FLASH and info.stat().st_size < 16384,
                'Повреждена копия или её описание.')
        return cls(f.read_bytes(), json.loads(info.read_text(encoding='utf8')))


def changed(left, right):
    require(len(left) == len(right) == FLASH, 'Размер образа отличается от 1 МиБ.')
    return tuple(i for i in range(0, FLASH, PAGE) if left[i:i+PAGE] != right[i:i+PAGE])


def check_plan(before, after, allowed):
    before.match(after)
    pages = changed(before.raw, after.raw)
    require(allowed in (HEADER, BODY, RADIO) and pages and set(pages) <= set(allowed),
            'Запись выходит за пределы выбранного этапа.')
    return pages


def ranges(pages):
    runs = []
    for p in pages:
        if runs and runs[-1][1] == p:
            runs[-1][1] += PAGE
        else:
            runs.append([p, p + PAGE])
    return ', '.join(f'0x{a:05X}-0x{b-1:05X}' for a, b in runs)


@dataclass(frozen=True)
class Images:
    stock: bytes
    ble: bytes
    slot: bytes
    test2: bytes = field(default=b'', kw_only=True)

    def __post_init__(self):
        require(len(self.stock) == len(self.ble) == AREA_SIZE and len(self.slot) == END-SLOT,
                'Некорректные размеры образов.')
        require(self.stock[SAMPLES-APP:] == self.ble[SAMPLES-APP:], 'Изменены заводские сэмплы.')
        if self.test2:
            require(len(self.test2) == AREA_SIZE and
                    self.stock[SAMPLES-APP:] == self.test2[SAMPLES-APP:],
                    'Не совпадает эталон test.2.')
        pages = tuple(APP+i for i in range(0, AREA_SIZE, PAGE)
                      if self.stock[i:i+PAGE] != self.ble[i:i+PAGE])
        require(pages == HEADER + BODY, 'Неожиданная карта различий прошивки.')

    def previous(self, raw):
        if self.test2 and raw[APP:APP+AREA_SIZE] == self.test2:
            return digest(raw[SLOT:END]) == HASH['projects.slot']
        return ((digest(raw[APP:APP+AREA_SIZE]), digest(raw[SLOT:END]))
                in ((PREVIOUS_AREA, PREVIOUS_SLOT), (BLE1_AREA, BLE1_SLOT))
                and raw[SAMPLES:APP+AREA_SIZE] == self.stock[SAMPLES-APP:])

    def healthy(self, raw):
        area = raw[APP:APP+AREA_SIZE]
        return (area == self.stock or (area == self.ble and raw[SLOT:END] == self.slot)
                or self.previous(raw))

    def version(self, raw):
        area = raw[APP:APP+AREA_SIZE]
        if area == self.stock:
            return 'SLOOP 3.4.4 beta без BLE'
        if area == self.ble and raw[SLOT:END] == self.slot:
            return 'BT Core 1C · CRC 39AD' if self.test2 else 'BLE test.2'
        if self.previous(raw):
            if area == self.test2:
                return 'BLE test.2'
            return 'BLE test.1' if digest(area) == BLE1_AREA else 'BLE lab'
        return 'Неизвестная или повреждённая прошивка'

    def target(self, current, backup=None, recovery=False):
        raw = current.raw
        new = bytearray(raw)
        if backup is None:
            require(self.healthy(raw),
                    'Сборка не распознана. Нужна поддерживаемая версия SLOOP 3.4.4 beta. '
                    'После прерванной установки выберите «Откат».')
            new[APP:APP+AREA_SIZE] = self.ble
            new[SLOT:END] = self.slot
        else:
            current.match(backup)
            old = backup.raw
            require(self.healthy(old),
                    'В копии нет целой поддерживаемой прошивки.')
            # Never accept a different app. For a recorded interrupted operation
            # only its mutable sectors may be torn, even the sector sharing samples.
            if not self.healthy(raw):
                require(recovery, 'Неизвестная прошивка. Нужна запись прерванной установки.')
                require(raw[BODY[-1]+PAGE:APP+AREA_SIZE] == old[BODY[-1]+PAGE:APP+AREA_SIZE],
                        'Изменились постоянные участки приложения.')
            for p in HEADER + BODY + RADIO:
                new[p:p+PAGE] = old[p:p+PAGE]
        require(set(changed(raw, new)) <= set(HEADER + BODY + RADIO),
                'Обнаружено изменение защищённой области.')
        return current.replace(new)


def load_images(data_dir: Path, chip_key: str, *, core=False):
    profile = CORE_HASH if core else HASH
    original, custom, slot, script = (checked(data_dir / name, profile) for name in
                                      ('original.area', 'fw.area', 'projects.slot', 'fwpkg.js'))
    require(zlib.crc32(slot) == int.from_bytes(custom[0x3fc:0x400], 'little'),
            'Контрольная сумма BLE не соответствует прошивке.')
    # Run the exact project packager with the value provided by M-Flasher.
    ctx = quickjs.Context()
    ctx.eval(script.decode('utf8'))
    pack = ctx.eval("""
    (hex, key) => {
      const area = new Uint8Array(hex.length/2);
      for(let i=0;i<area.length;i++) area[i]=parseInt(hex.slice(2*i,2*i+2),16);
      const p = buildPackage(area, key);
      const error = checkPackage(p, key);
      if(error) throw Error('Invalid SLOOP package: '+error);
      const start = p.flashAt+0x4000;
      const b = p.pkg.subarray(start,start+area.length);
      const table = Array.from({length:256},(_,i)=>i.toString(16).padStart(2,'0'));
      const out=[];
      for(let i=0;i<b.length;i+=4096)
        out.push(Array.from(b.subarray(i,i+4096),x=>table[x]).join(''));
      return out.join('');
    }
    """)

    def encode(area):
        return bytes.fromhex(pack(area.hex(), int(chip_key, 16)))

    test2 = encode(checked(data_dir/'test2.area', profile)) if core else b''
    return Images(encode(original), encode(custom), slot, test2=test2)


def load_core(data_dir: Path, chip_key: str):
    return load_images(data_dir, chip_key, core=True)
