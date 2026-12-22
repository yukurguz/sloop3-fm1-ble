#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Pack your own MIDI folder for SLOOP Projects, entirely offline. Python 3.10+.

  python pack_library.py "Music" "SLOOP-Music.zip"
  python pack_library.py "Music" "SLOOP-Music.zip" --check

Use artist subfolders inside category subfolders. Only MIDI files are copied.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import stat
import struct
import tempfile
import zipfile

MIB = 1024 * 1024
MAX_SONGS = 5000


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def validate(data):
    """Catch common export errors before one bad MIDI rejects a whole library.

    Match TrainerMidi's note, track and event limits. The app still parses
    every piece itself and selects the melody for the 27-key keyboard.
    """
    size = len(data)
    pos = events = notes = tempos = 0

    def take(n):
        nonlocal pos
        end = pos + n
        require(end <= limit, "обрыв данных MIDI")
        pos = end
        return data[pos-n:pos]

    def byte():
        return take(1)[0]

    def param():
        v = byte()
        require(v < 128, "ошибка данных MIDI")
        return v

    def length():
        n = 0
        for _ in range(4):
            b = byte()
            n = n * 128 + (b & 127)
            if b < 128:
                return n
        raise ValueError("ошибка длины MIDI")

    limit = size
    require(take(4) == b"MThd", "нет заголовка MIDI")
    header = take(int.from_bytes(take(4), "big"))
    require(len(header) >= 6, "неполный заголовок MIDI")
    fmt, count, division = struct.unpack_from(">HHH", header)
    require((fmt == 0 and count == 1) or (fmt == 1 and 1 <= count <= 256),
            "нужен MIDI 0 или 1, до 256 дорожек")
    require(0 < division < 32768, "нужна шкала PPQ")
    tracks = 0
    while pos < size:
        kind = take(4)
        n = int.from_bytes(take(4), "big")
        if kind != b"MTrk":
            take(n)
            continue
        tracks += 1
        require(tracks <= count, "лишняя дорожка")
        limit = pos + n
        require(limit <= size, "обрыв дорожки")
        status = 0
        while True:
            events += 1
            require(events <= 500_000, "больше 500 000 событий")
            length()  # delta ticks
            first = byte()
            if first == 255:
                status = 0
                meta = param()
                payload = take(length())
                if meta == 47:
                    require(not payload and not any(take(limit - pos)), "неверный конец дорожки")
                    break
                if meta == 81:
                    tempos += 1
                    require(len(payload) == 3 and any(payload) and tempos <= 32768,
                            "ошибка карты темпа")
            elif first in (240, 247):
                status = 0
                take(length())
            else:
                if first >= 128:
                    status = first
                    first = param()
                require(128 <= status < 240, "неверный статус MIDI")
                if status >> 4 in (12, 13):
                    continue
                velocity = param()
                if status >> 4 == 9 and velocity:
                    # Channel 10 uses FM-1's GM drum map. Other notes are ignored.
                    if status == 0x99 and (not 35 <= first <= 82 or first in
                                          (58, 71, 72, 73, 74, 78, 79)):
                        continue
                    notes += 1
                    require(notes <= 120_000, "больше 120 000 нот")
        limit = size
    require(tracks == count, "не хватает дорожки")
    require(notes > 0, "нет подходящих нот")


def label(s, fallback):
    value = " ".join(s.split())
    return value[:100] or fallback


def linked(path):
    # Skip Windows junctions too. A music folder must never silently include
    # content reached via a link outside that folder.
    return path.is_symlink() or bool(getattr(path.lstat(), "st_file_attributes", 0)
                                     & stat.FILE_ATTRIBUTE_REPARSE_POINT)


def files(root):
    def failed(error):
        raise error

    for base, directories, names in os.walk(root, onerror=failed):
        folder = Path(base)
        directories[:] = sorted(d for d in directories if not d.startswith(".")
                                 and not linked(folder / d))
        for name in sorted(names):
            p = folder / name
            if name.startswith(".") or p.suffix.lower() not in (".mid", ".midi"):
                continue
            if not linked(p) and p.is_file():
                yield p


def collect(root):
    index, songs = [], {}
    total = duplicates = 0
    for path in files(root):
        rel = path.relative_to(root)
        with path.open("rb") as stream:
            data = stream.read(MIB + 1)
        require(len(data) <= MIB, f"{rel} — файл больше 1 МиБ")
        key = hashlib.sha256(data).hexdigest()
        if key in songs:
            duplicates += 1
            continue
        require(len(index) < MAX_SONGS, "больше 5 000 разных MIDI")
        total += len(data)
        require(total <= 64 * MIB, "больше 64 МиБ до сжатия")
        try:
            validate(data)
        except ValueError as error:
            raise ValueError(f"{rel} — {error}") from error
        folders = rel.parts[:-1]
        category = label(folders[0], "Мои треки") if folders else "Мои треки"
        artist = label(folders[-1], "Без автора") if len(folders) >= 2 else "Без автора"
        index.append(dict(id=key, name=label(path.stem, "MIDI"), artist=artist, category=category))
        songs[key] = data
    require(index, "нет файлов .mid или .midi")
    raw = json.dumps(index, ensure_ascii=False, separators=(",", ":")).encode()
    require(len(raw) <= 2 * MIB, "индекс больше 2 МиБ, разделите подборку")
    require(len(raw) + total <= 64 * MIB, "индекс и MIDI больше 64 МиБ")
    return raw, songs, duplicates


def write(target, index, songs):
    with zipfile.ZipFile(target, "x", allowZip64=False) as archive:
        def put(name, data):
            # No source paths, modification times or operating system names.
            info = zipfile.ZipInfo(name)
            info.create_system = 3
            archive.writestr(info, data, compress_type=zipfile.ZIP_DEFLATED)
        put("index.json", index)
        for key, data in songs.items():
            put(key + ".mid", data)
    require(target.stat().st_size <= 32 * MIB, "ZIP больше 32 МиБ, разделите подборку")
    with zipfile.ZipFile(target) as z:
        require(z.read("index.json") == index, "ошибка записи index.json")
        for key, data in songs.items():
            require(z.read(key + ".mid") == data, "ошибка записи MIDI")


def build(source, output, check=False):
    root = source.resolve(strict=True)
    require(root.is_dir(), "выберите папку с MIDI")
    require(not output.is_symlink(), "нельзя использовать ссылку для ZIP")
    target = output.resolve()
    require(target.suffix.lower() == ".zip" and not target.is_relative_to(root),
            "выберите имя .zip за пределами папки MIDI")
    require(not any((p / ".git").exists() or p.name == ".git" for p in target.parents),
            "сохраните личный ZIP за пределами Git")
    if check:
        require(target.is_file(), "для проверки выберите готовый ZIP")
    else:
        require(not target.exists(), "файл уже существует, выберите новое имя ZIP")
    index, songs, duplicates = collect(root)
    target.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=target.parent) as tmp:
        stage = Path(tmp) / "music.zip"
        write(stage, index, songs)
        if check:
            require(target.stat().st_size == stage.stat().st_size and
                    target.read_bytes() == stage.read_bytes(),
                    "ZIP отличается от новой сборки этой папки")
        elif os.name == "nt":
            stage.rename(target)  # Windows rejects an existing destination.
        else:
            os.link(stage, target)
    return len(songs), duplicates


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--check", action="store_true", help="Compare against a fresh local build")
    args = parser.parse_args()
    try:
        count, duplicates = build(args.source, args.output, args.check)
    except (OSError, ValueError, zipfile.BadZipFile, zipfile.LargeZipFile) as error:
        parser.exit(1, f"Ошибка — {error}\n")
    print("Проверено" if args.check else "Готово", args.output)
    print(f"Композиций {count}, одинаковых копий пропущено {duplicates}")


if __name__ == "__main__":
    main()
