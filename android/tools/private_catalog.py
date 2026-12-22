#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Build or verify the local SMK 0.14 MIDI assets for a private debug APK.

Usage: python android/tools/private_catalog.py SMK_MIDI_DIRECTORY OUTPUT [--check]
Both folders must be outside this repository. No network or device access.
"""
import argparse
import csv
import hashlib
import json
from pathlib import Path
import re
import tempfile

# Stable public keys, in compositions/N order from build 0.14. The first
# thirteen CSV numbers independently confirm this mapping by MIDI digest.
STOCK = ("tetris", "mario", "doom", "duke-nukem", "firestarter", "omen",
         "magic-fly", "just-blue", "pop-corn", "magnetic-fields", "symphony",
         "pulstar", "space-melody")
FIELDS = ("category", "categoryEn", "artist", "artistEn", "name", "nameEn", "aliases",
          "study", "studyEn")
ALT_FIELDS = ("category", "categoryEn", "artist", "artistEn")
TOTAL = 1331
REPO = Path(__file__).resolve().parents[2]


def require(ok, reason):
    if not ok:
        raise SystemExit("Catalog check failed. " + reason)


def text(s):
    require(isinstance(s, str) and s.strip() and len(s) <= 240 and
            not re.search(r"(?:[A-Za-z]:[\\/]|://|\\|[\x00-\x1f]|^/|\.\./)", s),
            "Unsupported metadata value.")
    return s


def safe_id(s):
    require(isinstance(s, str) and re.fullmatch("[a-z0-9][a-z0-9_-]{0,79}", s),
            "Unsupported MIDI id.")
    return s


def digest(data):
    return hashlib.sha256(data).hexdigest()


def files_at(folder):
    result = {}
    for f in folder.iterdir():
        if f.suffix.lower() != ".mid":
            continue
        key = safe_id(f.stem.lower())
        require(key not in result and f.is_file() and not f.is_symlink() and
                f.resolve().parent == folder, "Ambiguous or invalid MIDI source.")
        result[key] = f
    return result


def stock_clips(root):
    """Read alternate clip spellings if the original SMK trainer is present.

    The local MIDI directory is also usable on its own. Never execute JS and
    never include script contents, source names or filesystem paths in assets.
    """
    trainer = root.parent / "trainer" / "smk_trainer.js"
    if not trainer.is_file():
        return {}
    match = re.search(r"var compositions = (\[.*?\]);",
                      trainer.read_text(encoding="utf-8-sig"), re.S)
    require(match, "Missing SMK 0.14 stock clip table.")
    names = json.loads(match[1])
    require(tuple(r[0] for r in names) == STOCK[1:], "Stock clip order changed.")
    return {row[0]: text(" | ".join(text(v) for v in row[1:])) for row in names}


def lesson_counts(row):
    bpm = float(row["BPM"])
    notes = int(row["Нот"])
    require(0 < bpm <= 1000 and 0 < notes <= 1_000_000, "Invalid SMK lesson metrics.")
    return {"bpm": bpm, "notes": notes}


def sources(root):
    nested = root / "smk_catalog"
    require(nested.resolve() == nested and nested.is_dir(), "Expected SMK catalog.")
    singles, songs = files_at(root), files_at(nested)
    require(set(singles) == set(STOCK) and not (set(singles) & set(songs))
            and len(singles) + len(songs) == TOTAL, "Unexpected set of MIDI files.")
    files = {**singles, **songs}
    with (root / "Каталог.csv").open(encoding="utf-8-sig", newline="") as handle:
        data = list(csv.DictReader(handle, delimiter=";"))
    rows = {r["SHA256 MIDI"].strip().lower(): r for r in data}
    require(len(data) == len(rows) == TOTAL and
            {int(r["№ в SMK"]) for r in data} == set(range(1, TOTAL + 1)),
            "Expected unique CSV rows, numbers and digests.")
    original = json.loads((nested / "index.json").read_text(encoding="utf-8-sig"))
    require(len(original) == len(songs) and {r["id"] for r in original} == set(songs),
            "SMK index does not match sibling files.")
    hashes = {k: digest(v.read_bytes()) for k, v in files.items()}
    require(set(hashes.values()) == set(rows), "MIDI and CSV digests differ.")
    index = []
    clips = stock_clips(root)
    for number, key in enumerate(STOCK):
        r = rows[hashes[key]]
        require(int(r["№ в SMK"]) == number + 1, "Stock composition order changed.")
        entry = dict(id=key, stock=number, category=text(r["Раздел"]), categoryEn="Original 13",
                     artist=text(r["Исполнитель или игра"]), name=text(r["Название"]),
                     **lesson_counts(r))
        if key in clips:
            entry["clipNames"] = clips[key]
        if key == "tetris":
            entry.update(artistEn="Tetris", nameEn="Korobeiniki")
        elif key == "space-melody":
            entry.update(artistEn="Artemyev")
        index.append(entry)
    for src in original:
        key = safe_id(src["id"])
        label = dict(id=key)
        label.update((f, text(src[f])) for f in FIELDS if f in src)
        section = label["category"]
        if "alsoIn" in src:
            alt = src["alsoIn"]
            require("category" in alt and "artist" in alt, "Incomplete alternate listing.")
            label["alsoIn"] = {f: text(alt[f]) for f in ALT_FIELDS if f in alt}
            section += " / " + label["alsoIn"]["category"]
        r = rows[hashes[key]]
        require(int(r["№ в SMK"]) == len(index) + 1, "Catalog composition order changed.")
        label.update(lesson_counts(r))
        require((section, label["artist"], label["name"]) ==
                (r["Раздел"], r["Исполнитель или игра"], r["Название"]),
                "Artist, display name or category mismatch.")
        index.append(label)
    require(sum("study" in r for r in index) == 15 and
            all(("study" in r) == ("studyEn" in r) for r in index),
            "Expected 15 bilingual study descriptions.")
    index_bytes = (json.dumps(index, ensure_ascii=False, separators=(",", ":")) + "\n").encode()
    require(len(index_bytes) < 4 * 1024 * 1024, "Android index size limit.")
    return files, hashes, index_bytes


def check(folder, hashes, index_bytes):
    expected = {key + ".mid" for key in hashes} | {"index.json"}
    require({f.name for f in folder.iterdir()} == expected, "Unexpected output inventory.")
    for f in folder.iterdir():
        require(f.is_file() and not f.is_symlink() and f.resolve().parent == folder,
                "Unexpected output file type.")
        data = f.read_bytes()
        if f.name == "index.json":
            require(data == index_bytes, "Metadata differs.")
        else:
            require(data.startswith(b"MThd") and digest(data) == hashes[f.stem],
                    "MIDI integrity check failed.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--check", action="store_true", help="Read-only verification of an existing directory")
    args = parser.parse_args()
    src, dst = args.source.resolve(), args.output.resolve()
    require(src.is_dir() and not src.is_relative_to(REPO) and not dst.is_relative_to(REPO)
            and not dst.is_relative_to(src) and not src.is_relative_to(dst)
            and not any((p / ".git").exists() for p in (dst, *dst.parents)),
            "Select independent source and private output directories outside this repository.")
    files, hashes, index = sources(src)
    if not args.check and not dst.exists():
        dst.parent.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(dir=dst.parent) as temp:
            staged = Path(temp) / "catalog"
            staged.mkdir()
            for key, f in files.items():
                (staged / (key + ".mid")).write_bytes(f.read_bytes())
            (staged / "index.json").write_bytes(index)
            check(staged, hashes, index)
            staged.rename(dst)
    require(dst.is_dir(), "Output folder missing.")
    check(dst, hashes, index)
    labels = json.loads(index)
    groups = {r["category"] for r in labels} | {r["alsoIn"]["category"] for r in labels if "alsoIn" in r}
    print("PASS 1331 original MIDI SHA-256 matches, 1331 unique lowercase ids, 1 index, no extra files.")
    print("PASS 13 stock ids 0..12 by CSV number and SHA-256, 1318 SMK ids. CSV category/artist/title validated.")
    print("Categories", len(groups), "CSV artists", len({r["artist"] for r in labels}),
          "aliases", sum("aliases" in r for r in labels), "alsoIn", sum("alsoIn" in r for r in labels))
    print("Study RU+EN", sum("study" in r and "studyEn" in r for r in labels),
          "stock clip tables", sum("clipNames" in r for r in labels),
          "tempo and note counts", sum("bpm" in r and "notes" in r for r in labels))
    print("Index bytes", len(index), "MIDI bytes", sum(f.stat().st_size for f in files.values()))


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, TypeError, KeyError, AttributeError, csv.Error):
        raise SystemExit("Catalog check failed. Verify folders, source files and metadata.") from None
