#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Check the locally generated training bundle and the exact APK to be tested."""
from pathlib import Path
import argparse
import hashlib
import json
import sys
from zipfile import ZipFile

root = Path(__file__).resolve().parents[2]
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("apk", type=Path)
parser.add_argument("--personal-source", type=Path,
                    help="Verify the private debug copy against the original SMK MIDI directory")
parser.add_argument("--course", type=Path, default=root / "build/live/lessons/course")
parser.add_argument("--native", type=Path, help="Path to the two tested Studio ABI directories")
args = parser.parse_args()
local = args.course.resolve()
core = "sloop-course.json"
assets = {core: root / "android/src/main/assets" / core}
for name in ("lessons.json", "missions.json"):
    assets[name] = local / name
for style in "dubstep futurebass house lofi psy synthwave trance".split():
    name = "mascots/" + style + ".png"
    assets[name] = local / name
for name in ("school.json", "jam.json"):
    if (local / name).exists():
        assets[name] = local / name
if (local / "mascots/stages.txt").exists():
    assets["mascots/stages.txt"] = local / "mascots/stages.txt"
    for style in range(67):
        for prefix in ("scene", "pair"):
            name = f"mascots/{prefix}{style}.png"
            assets[name] = local / name
native = {}
if args.native:
    for name in ("samples.bin", "CREDITS-SAMPLES.txt"):
        assets[name] = root / "assets" / name
    for abi in ("arm64-v8a", "x86_64"):
        name = abi + "/libsloopstudio.so"
        native["lib/" + name] = args.native / name
apk = args.apk.resolve()
private = {}
if args.personal_source:
    import private_catalog
    source = args.personal_source.resolve()
    if source.is_relative_to(root) or any((p / ".git").exists() for p in apk.parents):
        sys.exit("Private music and personal APK must be kept outside the project")
    _, digests, index = private_catalog.sources(source)
    private = {"assets/private_smk/" + key + ".mid": sha for key, sha in digests.items()}
    private["assets/private_smk/index.json"] = hashlib.sha256(index).hexdigest()
with ZipFile(apk) as z:
    if z.testzip() or len(set(z.namelist())) != len(z.namelist()):
        sys.exit("Corrupt archive or duplicate entries")
    if sorted(p for p in z.namelist() if p.startswith("lib/")) != sorted(native):
        sys.exit("Unexpected native code")
    for key, source in native.items():
        if z.read(key) != source.read_bytes():
            sys.exit("Native renderer differs from tested source " + key)
    if native:
        print("PASS Studio renderers arm64-v8a, x86_64 and factory bank present")
    files = [x for x in z.namelist() if x.startswith("assets/")]
    if sorted(files) != sorted(["assets/" + name for name in assets] + list(private)):
        sys.exit("Unexpected APK asset set. Check local debug resources.")
    for path, sha in private.items():
        if hashlib.sha256(z.read(path)).hexdigest() != sha:
            sys.exit("Personal MIDI or index differs from the verified source.")
    if private:
        print("PASS private MIDI SHA256", len(private) - 1, "and verified index")
    for name, path in assets.items():
        data = z.read("assets/" + name)
        if not data or data != path.read_bytes():
            sys.exit("Missing or stale resource " + name)
        print(name, len(data), hashlib.sha256(data).hexdigest())
    for name in z.namelist():
        if name in private:
            continue
        if Path(name).suffix.lower() in {".s3p", ".mid", ".midi", ".keystore", ".jks", ".key", ".pfx", ".pem", ".csv", ".wav"}:
            sys.exit("Unexpected private file type inside APK")
    chapters = json.loads(z.read("assets/" + core))["chapters"]
    lessons = [lesson for c in chapters for lesson in c["lessons"]]
    print("Chapters", len(chapters), "lessons", len(lessons),
          "device checks", sum("verify" in x for x in lessons),
          "playable", sum("exercise" in x for x in lessons))
    if len({x["id"] for x in lessons}) != len(lessons):
        sys.exit("Duplicate course progress ID")
    for lesson in lessons:
        for key in ("title", "setup", "action", "check"):
            if not all(lesson[key].get(lang, "").strip() for lang in ("ru", "en")):
                sys.exit("Incomplete lesson " + lesson["id"])
print("PASS", len(assets)+len(private), "verified assets, APK SHA256", hashlib.sha256(apk.read_bytes()).hexdigest())
