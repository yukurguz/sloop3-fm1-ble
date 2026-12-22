#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Package a local SMK catalog for private offline import. No network access.

  python -B android/tools/drive_pack.py SOURCE OUTPUT.zip [--apk PERSONAL.apk]
  python -B android/tools/drive_pack.py SOURCE OUTPUT.zip --check

SOURCE is the original SMK MIDI directory accepted by private_catalog.py.
Only the generated index and MIDI files go into the ZIP. Keep the ZIP private.
"""
import argparse
import csv
import json
import os
from pathlib import Path
import struct
from tempfile import TemporaryDirectory
from zipfile import BadZipFile, ZipFile, ZipInfo, ZIP_DEFLATED
import zlib

import private_catalog as catalog
from private_catalog import digest, require


def entries(files, hashes, index):
    """Use the same IDs, index bytes and song order as personal APK assets."""
    yield "index.json", index
    for row in json.loads(index):
        key = catalog.safe_id(row["id"])
        data = files[key].read_bytes()
        require(data.startswith(b"MThd") and digest(data) == hashes[key],
                "MIDI changed or has an invalid header.")
        yield key + ".mid", data


def write_zip(path, source):
    with ZipFile(path, "x", allowZip64=False) as archive:
        for name, raw in entries(*source):
            # Fixed date, permissions and order. No source paths or timestamps.
            info = ZipInfo(name)
            info.create_system = 3
            info.external_attr = 0o100600 << 16
            archive.writestr(info, raw, compress_type=ZIP_DEFLATED, compresslevel=6)


def check_headers(path, members):
    # The Android streaming reader sees local headers, whereas ZipFile reads
    # sizes and CRCs from the central directory. Check both views agree.
    with path.open("rb") as stream:
        for info in members:
            require(stream.tell() == info.header_offset, "Gap between ZIP members.")
            name = info.filename.encode("ascii")
            header = stream.read(30)
            require(len(header) == 30 and header[:4] == b"PK\x03\x04" and
                    struct.unpack_from("<HH", header, 6) == (0, ZIP_DEFLATED) and
                    struct.unpack_from("<IIIHH", header, 14) ==
                    (info.CRC, info.compress_size, info.file_size, len(name), 0)
                    and stream.read(len(name)) == name, "Inconsistent ZIP header.")
            stream.seek(info.compress_size, os.SEEK_CUR)
        start = stream.tell()
        end = stream.seek(-22, os.SEEK_END)
        require(stream.read(22) == struct.pack("<4s4H2IH", b"PK\x05\x06", 0, 0,
                len(members), len(members), end - start, start, 0), "Unexpected ZIP trailer.")


def verify(path, source, apk=None):
    """Verify without unpacking or trusting member names from the ZIP."""
    n = len(source[0])
    with ZipFile(path) as archive:
        members = archive.infolist()
        require(not archive.comment and len(members) == n + 1 and
                len(set(archive.namelist())) == n + 1, "Unexpected ZIP inventory.")
        check_headers(path, members)
        total = 0
        for info, (name, raw) in zip(members, entries(*source), strict=True):
            require(info.filename == name and info.orig_filename == name and
                    info.compress_type == ZIP_DEFLATED and not info.flag_bits and
                    not info.extra and not info.comment and info.file_size == len(raw)
                    and archive.read(info) == raw, "ZIP member differs from the verified catalog.")
            total += len(raw)
        if apk:
            prefix = "assets/private_smk/"
            with ZipFile(apk) as original:
                names = [p[len(prefix):] for p in original.namelist() if p.startswith(prefix)]
                require(sorted(names) == sorted(archive.namelist()), "Different APK inventory.")
                for name in names:
                    require(original.read(prefix + name) == archive.read(name),
                            "Personal APK and ZIP differ.")
    return n, total


def destination(root, output):
    require(not output.is_symlink(), "Output must not be a link.")
    dst = output.resolve()
    require(root.is_dir() and not root.is_relative_to(catalog.REPO)
            and dst.suffix.lower() == ".zip" and not dst.is_relative_to(root)
            and not dst.is_relative_to(catalog.REPO)
            and not any((p / ".git").exists() or p.name == ".git" for p in dst.parents),
            "Choose an independent private ZIP destination outside Git and the source.")
    return dst


def build(root, output, apk=None, check=False):
    root = root.resolve()
    dst = destination(root, output)
    require(not check or dst.is_file(), "Output missing.")
    source = catalog.sources(root)
    if not check and not dst.exists():
        dst.parent.mkdir(parents=True, exist_ok=True)
        with TemporaryDirectory(dir=dst.parent) as temp:
            staged = Path(temp) / "catalog.zip"
            write_zip(staged, source)
            verify(staged, source, apk)
            # Publish atomically only when free. Never replace another file.
            if os.name == "nt":
                staged.rename(dst)
            else:
                os.link(staged, dst)
    return verify(dst, source, apk)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--check", action="store_true", help="Verify an existing ZIP without writing")
    parser.add_argument("--apk", type=Path, help="Also compare the previous personal APK byte for byte")
    args = parser.parse_args()
    count, total = build(args.source, args.output, args.apk, args.check)
    print("PASS index.json +", count, "MIDI in catalog order, original SHA-256, no extra files")
    if args.apk:
        print("PASS all", count + 1, "assets identical to personal APK")
    print("Unpacked bytes", total, "ZIP bytes", args.output.stat().st_size)
    print("SHA256", digest(args.output.read_bytes()))


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, TypeError, KeyError, AttributeError, csv.Error,
            BadZipFile, RuntimeError, zlib.error, EOFError):
        raise SystemExit("Catalog check failed. Check catalog, output and reference APK.") from None
