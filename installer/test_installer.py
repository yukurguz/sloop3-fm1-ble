# SPDX-License-Identifier: GPL-3.0-only
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import time
import tkinter as tk
import unittest
from unittest.mock import patch
import zipfile

from fm1 import (APP, BODY, PAGE, RADIO, HEADER, SLOT, END, SAMPLES,
                 Snapshot, Refused, check_plan, load_images)
from prepare import DATA, ROOT, prepare
from simulator import VirtualFM1, FAKE_KEY, stock, save, exercise, allow, PowerLoss
from fm1_transport import MFlasher, FLAGS
from fm1_transaction import Transaction, open_copy, plan, interrupted, record_pending
import main as gui


class FakeProcess(MFlasher):
    def __init__(self, card, mode='ok'):
        self.card, self.mode = card, mode

    def command(self):
        return [sys.executable, str(Path(__file__).with_name('mock_cli.py')), str(self.card), self.mode]


class Tests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.images = load_images(DATA, FAKE_KEY)
        cls.base = stock(cls.images)
        cls.installed = cls.images.target(cls.base)

    def setUp(self):
        work = tempfile.TemporaryDirectory(prefix='FM1 тест ')
        self.addCleanup(work.cleanup)
        self.root = Path(work.name)
        self.sim = VirtualFM1(self.base)

    def transaction(self, dev=None):
        return Transaction(self.root, dev or self.sim, lambda key: self.images, lambda m: None)

    def test_simulated_install_rollback_powercuts(self):
        exercise(DATA, lambda msg: None)

    def test_power_cut_at_every_sector_both_directions(self):
        ticket = self.root/'rollback.json'
        count = 0
        for src, dest, to_ble in ((self.base, self.installed, True), (self.installed, self.base, False)):
            for stage in plan(src, dest, to_ble):
                record_pending(ticket, self.base, stage)
                for index, page in enumerate(stage.pages):
                    with self.subTest(to_ble=to_ble, sector=hex(page)):
                        torn = bytearray(stage.original.raw)
                        for pos in stage.pages:
                            torn[pos:pos+PAGE] = b'\xff'*PAGE
                        for pos in stage.pages[:index]:
                            torn[pos:pos+PAGE] = stage.target.raw[pos:pos+PAGE]
                        torn[page:page+631] = stage.target.raw[page:page+631]
                        current = self.base.replace(torn)
                        recovery = interrupted(ticket, self.base, current)
                        target = self.images.target(current, self.base, recovery)
                        self.base.verify(target)
                        for step in plan(current, target, False):
                            step.original.verify(current)
                            current = step.target
                        self.base.verify(current)
                        count += 1
        self.assertEqual(count, 156)

    def test_interruption_with_unrelated_damage_refused(self):
        self.sim.cut = 2
        tr = self.transaction()
        with self.assertRaises(PowerLoss):
            tr.run('install', allow)
        buf = bytearray(self.sim.image.raw)
        buf[APP+5] ^= 1
        self.sim.image = self.sim.image.replace(buf)
        with self.assertRaises(Refused):
            self.transaction().run('rollback', self.fail, tr.ticket)
        self.assertEqual(self.sim.writes, [RADIO, BODY])

    @unittest.skipUnless(os.name == 'nt', 'Windows GUI')
    def test_gui_no_usb_and_confirmations(self):
        root = tk.Tk()
        root.withdraw()
        self.addCleanup(root.destroy)
        def click(index):
            window.buttons[index].invoke()
            timeout = time.monotonic()+15
            while window.busy and time.monotonic() < timeout:
                root.update()
                time.sleep(.01)
            self.assertFalse(window.busy)
        with patch.object(gui, 'BACKUPS', self.root), patch.object(gui, 'MFlasher',
                return_value=self.sim) as make_device, patch.object(gui, 'load_images', return_value=self.images), \
                patch.object(gui.messagebox, 'showerror') as error, \
                patch.object(gui.simpledialog, 'askstring', side_effect=[None, 'XXXX', 'CDEF', 'CDEF']):
            window = gui.Window(root)
            click(0)
            make_device.assert_not_called()
            self.assertEqual(window.status['text'], gui.RESULTS['test'])
            click(1)
            ticket = next(self.root.glob('*/rollback.json'))
            click(2)
            click(2)
            self.assertFalse(self.sim.writes)
            click(2)
            self.installed.verify(self.sim.image)
            with patch.object(gui.filedialog, 'askopenfilename', return_value=str(ticket)):
                click(3)
            self.base.verify(self.sim.image)
            error.assert_not_called()

    def test_cli_subprocess_complete_install_and_rollback(self):
        card = self.root/'sim'
        save(card, self.base)
        cli = FakeProcess(card)
        start = self.transaction(cli)
        self.assertEqual('done', start.run('install', allow))
        self.installed.verify(Snapshot.load(card))
        self.assertEqual('done', self.transaction(cli).run('rollback', allow, start.ticket))
        self.base.verify(Snapshot.load(card))
        self.assertFalse(list(self.root.rglob('planned.bin')))

    def test_refuse_cli_before_consent(self):
        for mode in ('swap', 'bad-sector', 'warn', 'exit'):
            with self.subTest(mode=mode):
                card = self.root/mode
                save(card, self.base)
                with self.assertRaises(Refused):
                    self.transaction(FakeProcess(card, mode)).run('install', allow)
                self.assertFalse((card/'consent').exists())
                self.base.verify(Snapshot.load(card))

    def test_claimed_success_without_writing_and_cli_failure(self):
        for mode in ('lie', 'fail'):
            card = self.root/mode
            save(card, self.base)
            tr = self.transaction(FakeProcess(card, mode))
            with self.assertRaises(Refused):
                tr.run('install', allow)
            self.assertTrue((card/'consent').exists())
            self.base.verify(open_copy(tr.ticket))
            self.assertTrue((tr.folder/'pending.json').exists())

    def test_metadata_required(self):
        for k, v in [('unit id', '–'), ('unit id', 'F'*16), ('model','SMK-37'), ('model','FM-1 (probably)'),
                     ('flash','0xB36014'), ('bootloader','stock (M-VAVE)'), ('tool','m-flasher 0.9'),
                     ('chip key','?'), ('sha256','0'*64)]:
            with self.subTest(key=k), self.assertRaises(Refused):
                Snapshot(self.base.raw, {**self.base.meta, k:v})
        with self.assertRaises(Refused):
            self.base.replace(self.base.raw[:-1])

    def test_each_sector_protection(self):
        allowed = set(HEADER + BODY + RADIO)
        for i in range(0, len(self.base.raw), PAGE):
            if i in allowed:
                continue
            self.assertEqual(self.base.raw[i:i+PAGE], self.installed.raw[i:i+PAGE])
            buf = bytearray(self.base.raw)
            buf[i] ^= 1
            with self.assertRaises(Refused):
                check_plan(self.base, self.base.replace(buf), RADIO)
        self.assertEqual(self.base.raw[SAMPLES:SLOT], self.installed.raw[SAMPLES:SLOT])
        self.assertEqual(self.base.raw[END:], self.installed.raw[END:])

    def test_cancel_and_backup(self):
        tr = self.transaction()
        self.assertEqual('cancelled', tr.run('install', lambda *_: False))
        self.base.verify(open_copy(tr.ticket))
        self.assertEqual('backup', self.transaction().run('backup', self.fail))
        self.assertFalse(self.sim.writes)

    def test_unknown_firmware(self):
        buf = bytearray(self.base.raw)
        buf[APP+36] ^= 2
        self.sim.image = self.base.replace(buf)
        with self.assertRaises(Refused):
            self.transaction().run('install', self.fail)
        tr = self.transaction()
        self.assertEqual('dump', tr.run('backup', self.fail))
        self.assertFalse(tr.ticket.exists())
        self.assertFalse(self.sim.writes)

    def test_other_device_or_stale_bootloader(self):
        tr = self.transaction()
        tr.run('backup', self.fail)
        for image in (Snapshot(self.base.raw, {**self.base.meta, 'unit id':'ABCDEF0123456789'}),
                      self.base.replace(b'!'+self.base.raw[1:])):
            self.sim.image = image
            with self.assertRaises(Refused):
                self.transaction().run('rollback', self.fail, tr.ticket)
        self.assertFalse(self.sim.writes)

    def test_flash_changed_before_second_read_or_after_confirmation(self):
        for at in (2, 3):
            sim = VirtualFM1(self.base)
            read = sim.read
            def replace(folder):
                if sim.read.call_count == at:
                    sim.image = self.base.replace(self.base.raw[:-1] + b'!')
                return read(folder)
            with patch.object(sim, 'read', side_effect=replace), self.assertRaises(Refused):
                self.transaction(sim).run('install', allow)
            self.assertFalse(sim.writes)

    def test_modified_backup_during_confirmation(self):
        tr = self.transaction()
        def consent(*args):
            (tr.folder/'repeat'/'sim.bin').write_bytes(self.installed.raw)
            return True
        with self.assertRaises(Refused):
            tr.run('install', consent)
        self.assertFalse(self.sim.writes)

    def test_no_disk_space(self):
        with patch('fm1_transaction.shutil.disk_usage') as space:
            space.return_value.free = 100
            with self.assertRaises(Refused):
                self.transaction()
        self.assertFalse(self.sim.writes)

    def test_discontinuous_sectors(self):
        raw = bytearray(self.base.raw)
        for p in RADIO[::2]:
            raw[p:p+PAGE] = self.installed.raw[p:p+PAGE]
        card = self.root/'sim'
        save(card, self.base.replace(raw))
        self.transaction(FakeProcess(card)).run('install', allow)
        self.installed.verify(Snapshot.load(card))

    def test_modified_manifest_or_payload(self):
        with zipfile.ZipFile(ROOT/'build/ble/sloop3-ble-lab.zip') as z:
            packed = {n:z.read(n) for n in z.namelist()}
        manifest = json.loads(packed['manifest.json'])
        manifest['segments'][1]['offset'] = 0x7a000
        for name, value in [('manifest.json',json.dumps(manifest)), ('fw.area', b'0'*len(self.images.ble)),
                            ('projects.slot', bytes(32768)), ('extra.bin', b'?')]:
            lab = self.root/'modified.zip'
            with zipfile.ZipFile(lab, 'w') as z:
                for k,v in {**packed, name:value}.items():
                    z.writestr(k,v)
            with self.assertRaises(Refused):
                prepare(DATA, lab, self.root/'output')
        self.assertFalse((self.root/'output').exists())

    def test_executable_hash_required(self):
        (self.root/'M-Flasher.exe').write_bytes(b'not the approved CLI')
        with self.assertRaises(Refused):
            MFlasher(self.root).command()

    @unittest.skipUnless(os.name == 'nt', 'Windows release')
    def test_pinned_cli_version_and_help_only(self):
        cmd = MFlasher(DATA).command()
        def output(flag):
            return subprocess.run(cmd+[flag], stdin=subprocess.DEVNULL, capture_output=True,
                                  check=True, timeout=10, creationflags=FLAGS).stdout
        self.assertEqual(output('--version').strip(), b'0.12.1')
        self.assertIn(b'--keep-bootloader', output('--help'))


if __name__ == '__main__':
    unittest.main(verbosity=2)
