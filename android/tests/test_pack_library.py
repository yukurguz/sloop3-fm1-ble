#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Run python -B android/tests/test_pack_library.py -v. Synthetic MIDI only."""
import json
from pathlib import Path
import struct
import sys
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
import pack_library as pack


def midi(note=64, channel=0, *, fmt=0, ppq=480, events=None):
    if events is None:
        events = bytes([0, 0x90 + channel, note, 96, 0x83, 96, note, 0])
    end = bytes.fromhex("00 ff 2f 00")
    tempo = bytes.fromhex("00 ff 51 03 07 a1 20")
    chunks = [events + end] if fmt == 0 else [tempo + end, events + end]
    return (struct.pack(">4sIHHH", b"MThd", 6, fmt, len(chunks), ppq) +
            b"".join(struct.pack(">4sI", b"MTrk", len(c)) + c for c in chunks))


class LibraryTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.home = Path(tmp.name)
        self.source = self.home / "Мои MIDI"
        self.artist = self.source / "Учёба" / "Ансамбль"
        self.artist.mkdir(parents=True)
        self.song = self.artist / "Тема.MIDI"
        self.song.write_bytes(midi())
        self.target = self.home / "Music.zip"

    def test_layout_and_identical_copies(self):
        (self.source / "Клавиши.mid").write_bytes(midi(68, fmt=1))
        (self.artist / "Тема2.mid").write_bytes(midi())
        (self.artist / "notes.txt").write_text("private")
        (self.artist / ".hidden.mid").write_bytes(b"not music")
        self.assertEqual(pack.build(self.source, self.target), (2, 1))
        with ZipFile(self.target) as z:
            rows = json.loads(z.read("index.json"))
            self.assertEqual(z.namelist(), ["index.json"] + [r["id"] + ".mid" for r in rows])
            self.assertEqual([r["name"] for r in rows], ["Клавиши", "Тема"])
            self.assertEqual(rows[1]["artist"], "Ансамбль")
            self.assertEqual(rows[1]["category"], "Учёба")
            for row, original in zip(rows, [midi(68, fmt=1), midi()]):
                self.assertRegex(row["id"], r"^[0-9a-f]{64}$")
                self.assertEqual(z.read(row["id"] + ".mid"), original)

    def test_recheck_does_not_overwrite_and_detects_changes(self):
        pack.build(self.source, self.target)
        original = self.target.read_bytes()
        self.assertEqual(pack.build(self.source, self.target, check=True), (1, 0))
        self.song.write_bytes(midi(40))
        for check in [True, False]:
            with self.assertRaises(ValueError):
                pack.build(self.source, self.target, check=check)
            self.assertEqual(original, self.target.read_bytes())
        self.song.write_bytes(midi())
        self.target.write_bytes(original[:-3])
        with self.assertRaises(ValueError):
            pack.build(self.source, self.target, check=True)
        self.assertEqual(self.target.read_bytes(), original[:-3])

    def test_format_timing_notes_and_chunks(self):
        for bad in (b"RIFF", midi(fmt=2), midi(ppq=0), midi(ppq=32768),
                    midi()[:-1], midi(events=b""), midi(note=10, channel=9),
                    midi(events=b"\0\x90\xff\x00"), midi(events=b"\xf0" * 5),
                    midi(events=bytes.fromhex("00 ff 51 03 00 00 00"))):
            with self.subTest(data=bad):
                self.song.write_bytes(bad)
                with self.assertRaisesRegex(ValueError, "Тема.MIDI"):
                    pack.build(self.source, self.target)
                self.assertFalse(self.target.exists())
        pack.validate(midi(36, 9))
        pack.validate(midi(events=bytes.fromhex("00 f0 02 01 f7 00 c0 01 00 90 40 7f")))

    def test_empty_size_and_count_limits(self):
        self.song.unlink()
        with self.assertRaises(ValueError):
            pack.build(self.source, self.target)
        self.song.write_bytes(b"x" * (pack.MIB + 1))
        with self.assertRaises(ValueError):
            pack.build(self.source, self.target)
        self.song.write_bytes(midi())
        (self.source / "other.mid").write_bytes(midi(55))
        with patch.object(pack, "MAX_SONGS", 1), self.assertRaises(ValueError):
            pack.build(self.source, self.target)
        self.assertFalse(self.target.exists())

    def test_private_output_outside_source_and_repo(self):
        (self.home / "repo" / ".git").mkdir(parents=True)
        for dst in (self.source / "oops.zip", self.home / "repo" / "oops.zip", self.home / "output"):
            with self.assertRaises(ValueError):
                pack.build(self.source, dst)
            self.assertFalse(dst.exists())

    def test_linked_files_skipped(self):
        outside = self.home / "external"
        outside.mkdir()
        external = outside / "private.mid"
        external.write_bytes(midi(49))
        try:
            (self.source / "link.mid").symlink_to(external)
            (self.source / "linkdir").symlink_to(outside, target_is_directory=True)
        except OSError:
            self.skipTest("symlinks unavailable")
        self.assertEqual(pack.build(self.source, self.target), (1, 0))


if __name__ == "__main__":
    unittest.main()
