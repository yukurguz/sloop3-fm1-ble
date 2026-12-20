# SPDX-License-Identifier: GPL-3.0-only
"""Offline acceptance test. No USB imports or subprocess calls."""
import json
from pathlib import Path
import tempfile
from fm1 import (APP, AREA_SIZE, FLASH, BODY, HEADER, RADIO, SLOT, END, PAGE, PROFILE,
                 Snapshot, Refused, check_plan, digest, load_images, require, HASH, checked)
from fm1_transaction import Transaction, open_copy

FAKE_KEY = '0x1234'


def stock(images):
    raw = bytearray(bytes(range(256))*(FLASH//256))
    raw[APP:APP+AREA_SIZE] = images.stock
    return Snapshot(bytes(raw), {**PROFILE, 'unit id': '0123456789ABCDEF', 'chip key': FAKE_KEY,
                                 'tool': 'm-flasher 0.12.1', 'sha256': digest(raw)})


def save(folder, image):
    folder.mkdir(exist_ok=True)
    (folder/'sim.bin').write_bytes(image.raw)
    (folder/'sim.json').write_text(json.dumps(image.meta, indent=2), encoding='utf8')


class PowerLoss(Exception):
    pass


class VirtualFM1:
    def __init__(self, image, cut=0):
        self.image, self.cut, self.writes = image, cut, []

    def read(self, dest):
        save(dest, self.image)
        return Snapshot.load(dest)

    def write(self, folder, original, final, allowed):
        original.verify(self.image)
        pages = check_plan(original, final, allowed)
        self.writes.append(allowed)
        if self.cut == len(self.writes):
            # Simulate a run erase and a torn page, including the shared sample sector.
            buf = bytearray(original.raw)
            for p in pages:
                buf[p:p+PAGE] = b'\xff'*PAGE
            p = pages[0]
            buf[p:p+137] = final.raw[p:p+137]
            self.image = original.replace(buf)
            raise PowerLoss
        self.image = final


def allow(*args):
    return True


def exercise(data, log):
    for name in HASH:
        checked(data/name)
    images = load_images(data, FAKE_KEY)
    first = stock(images)
    log('PASS pinned assets, package CRC, BLE binding and sector map')
    with tempfile.TemporaryDirectory(prefix='fm1-offline-') as tmp:
        def job(sim):
            return Transaction(Path(tmp), sim, lambda _: images, lambda s: None)

        card = VirtualFM1(first)
        start = job(card)
        require(start.run('install', allow) == 'done', 'install')
        first.verify(open_copy(start.ticket))
        require(card.writes == [RADIO, BODY, HEADER], 'order')
        installed = card.image
        require(installed.raw[APP:APP+AREA_SIZE] == images.ble
                and installed.raw[SLOT:END] == images.slot, 'pair')
        require(job(card).run('install', allow) == 'unchanged' and len(card.writes) == 3, 'repeat')
        log('PASS full double backup, install, readback and no-op re-install')
        buf = bytearray(installed.raw)
        buf[0x88000:0x88008] = b'new song'
        card.image = installed.replace(buf)
        job(card).run('rollback', allow, start.ticket)
        expected = bytearray(first.raw)
        expected[0x88000:0x88008] = b'new song'
        require(card.image.raw == expected and card.writes[3:] == [BODY, HEADER, RADIO], 'rollback')
        log('PASS rollback retained new project bytes and restored legacy area')
        for action in ['install', 'rollback']:
            for n in (1, 2, 3):
                sim = VirtualFM1(first if action == 'install' else installed, cut=n)
                tr = job(sim)
                try:
                    tr.run(action, allow, None if action == 'install' else start.ticket)
                except PowerLoss:
                    pass
                else:
                    raise Refused('missing interruption')
                sim.cut = 0
                job(sim).run('rollback', allow, tr.recovery)
                first.verify(sim.image)
                log(f'PASS power loss, {action} phase {n}, exact 1 MiB recovery')
        (start.folder/'before'/'sim.bin').write_bytes(bytes(FLASH))
        card = VirtualFM1(installed)
        try:
            job(card).run('rollback', allow, start.ticket)
        except Refused:
            require(not card.writes, 'unsafe rollback')
        else:
            raise Refused('damaged backup accepted')
        log('PASS damaged backup rejected before write')
    log('PASS offline simulation complete. Physical devices accessed: 0.')
