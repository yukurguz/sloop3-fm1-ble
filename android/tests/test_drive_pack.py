#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""python -B android/tests/test_drive_pack.py -v  (synthetic data only)."""
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
from zipfile import BadZipFile, ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
import drive_pack as pack


class DrivePackTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.home = Path(temp.name)
        self.src = self.home / "midi"
        self.src.mkdir()
        self.dst = self.home / "private" / "music.zip"
        self.apk = self.home / "test.apk"
        song = bytes.fromhex("4d546864 00000006 0000 0001 0180 4d54726b 00000004 00ff2f00")
        self.files = {k: self.src / (k + ".mid") for k in ("a", "b")}
        for i, f in enumerate(self.files.values()):
            f.write_bytes(song[:13] + bytes([i + 1]) + song[14:])
        index = '[{"id":"b","name":"Мелодия"},{"id":"a"}]\n'.encode()
        digests = {k: pack.digest(f.read_bytes()) for k, f in self.files.items()}
        self.source = (self.files, digests, index)
        stub = patch.object(pack.catalog, "sources", return_value=self.source)
        stub.start()
        self.addCleanup(stub.stop)
        with ZipFile(self.apk, "x") as apk:
            apk.writestr("classes.dex", "not portable data")
            for name, data in pack.entries(*self.source):
                apk.writestr("assets/private_smk/" + name, data)

    def test_order_bytes_determinism_and_read_only_recheck(self):
        self.assertEqual(pack.build(self.src, self.dst, self.apk)[0], 2)
        with ZipFile(self.dst) as archive:
            self.assertEqual(archive.namelist(), ["index.json", "b.mid", "a.mid"])
            self.assertEqual(archive.read("index.json"), self.source[2])
        another = self.home / "same.zip"
        pack.build(self.src, another)
        self.assertEqual(self.dst.read_bytes(), another.read_bytes())
        changed = self.dst.stat().st_mtime_ns
        pack.build(self.src, self.dst, self.apk, check=True)
        self.assertEqual(changed, self.dst.stat().st_mtime_ns)

    def test_no_overwrite_or_traversal(self):
        pack.build(self.src, self.dst)
        with ZipFile(self.dst, "a") as archive:
            archive.writestr("../extra", b"x")
        old = self.dst.read_bytes()
        with self.assertRaises(SystemExit):
            pack.build(self.src, self.dst)
        self.assertEqual(old, self.dst.read_bytes())
        self.assertFalse((self.home / "extra").exists())

    def test_bad_local_size_truncation_and_extra_bytes(self):
        pack.build(self.src, self.dst)
        clean = self.dst.read_bytes()
        for data in (clean[:18] + bytes([clean[18] ^ 1]) + clean[19:], clean[:-10], clean + b"extra"):
            self.dst.write_bytes(data)
            with self.assertRaises((SystemExit, BadZipFile)):
                pack.build(self.src, self.dst, check=True)

    def test_no_publication_on_digest_or_apk_mismatch(self):
        with ZipFile(self.apk, "a") as apk:
            apk.writestr("assets/private_smk/unexpected.mid", b"x")
        with self.assertRaises(SystemExit):
            pack.build(self.src, self.dst, self.apk)
        self.assertFalse(self.dst.exists())
        self.files["b"].write_bytes(b"MThd changed")
        with self.assertRaises(SystemExit):
            pack.build(self.src, self.dst)
        self.assertFalse(self.dst.exists())

    def test_exclude_source_and_git_and_check_only(self):
        repo = self.home / "repo"
        repo.mkdir()
        (repo / ".git").write_text("synthetic worktree")
        for output in (self.src / "x.zip", repo / "out" / "x.zip", self.home / "x.apk"):
            with self.assertRaises(SystemExit):
                pack.build(self.src, output)
            self.assertFalse(output.exists())
        with self.assertRaises(SystemExit):
            pack.build(self.src, self.dst, check=True)
        self.assertFalse(self.dst.parent.exists())


if __name__ == "__main__":
    unittest.main()
