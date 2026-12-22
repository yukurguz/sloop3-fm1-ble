#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Build the optional SLOOP studio bridge. No files are copied to the Android tree.
  python android/tools/native_render.py [--ndk /path/to/ndk]
  python3 android/tools/native_render.py --host   # Linux/JVM tests, no Android SDK
Only the Android output directory build/studio/native2/jniLibs/ may be passed
as -PstudioNative=<absolute path> to the local debug build, together with
-PstudioSamples=<absolute path to assets/>. No sample bank is linked into the SO.
"""
import argparse
from concurrent.futures import ThreadPoolExecutor
from hashlib import sha256
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "build/studio/native2"
ABIS = {"arm64-v8a": "aarch64-linux-android26", "x86_64": "x86_64-linux-android26"}
JNI = "android/src/main/cpp/native_render.c"
LIB = "libsloopstudio.so"
FLAGS = ["-O2", "-std=gnu11", "-fPIC", "-ffp-contract=off", "-fno-fast-math",
         "-ffunction-sections", "-fdata-sections", "-fvisibility=hidden", "-fstack-protector-strong",
         "-D_FORTIFY_SOURCE=2", "-I.", "-DS3_STUDIO", "-DS3_LIVE", "-DS3_TRAIN",
         "-DS3_SET", "-DS3_CAPTURE", "-DS3_WET"]
SOURCES = re.search(r"^ENGINE\s*=\s*(.+)$", (ROOT / "Makefile").read_text(), re.M).group(1).split()
assert len(SOURCES) == 24 and all(re.fullmatch(r"engine/\w+\.c", s) for s in SOURCES)
# These wrappers include the original source, adding only a fresh-instance
# reset for private state that otherwise survives one export to the next.
for name in ("voice", "wheel", "grain", "phys", "fm6"):
    SOURCES[SOURCES.index("engine/"+name+".c")] = "host/studio_"+name+".c"
SOURCES += ["app/" + x + ".c" for x in
            "project psound presets preset_data xbank usersnd store midi arp demo_song harmony".split()]
SOURCES += ["seq/seq.c", JNI, "host/studio_render.c"]
EXPORTS = {"Java_io_github_yukurguz_sloopprojects_NativeRender_" + x
           for x in ["version", "samples0", "render0", "melody0"]}


def run(*args):
    result = subprocess.run(args, cwd=ROOT, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    if result.returncode:
        raise SystemExit(" ".join(map(str, args)) + "\n" + result.stdout)
    return result.stdout


def toolchain(args):
    if args.host:
        if not sys.platform.startswith("linux"):
            raise SystemExit("--host builds a Linux library for JVM tests. Use Linux or WSL.")
        jdk = Path(shutil.which("javac")).resolve().parents[1] / "include"
        return ("gcc", "objcopy", "readelf", "nm",
                ["-I" + str(jdk), "-I" + str(jdk / "linux")])
    ndk = args.ndk or os.environ.get("ANDROID_NDK_HOME") or os.environ.get("ANDROID_NDK_ROOT")
    if not ndk:
        root = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
        if not root:
            raise SystemExit("Specify --ndk, ANDROID_NDK_HOME or ANDROID_HOME.")
        ndk = Path(root)/"ndk"/"28.2.13676358"
    platform = {"linux":"linux", "win32":"windows", "darwin":"darwin"}[sys.platform]
    tools = Path(ndk).resolve() / "toolchains/llvm/prebuilt" / (platform + "-x86_64") / "bin"
    suffix = ".exe" if platform == "windows" else ""
    return (*(str(tools / (f+suffix)) for f in ("clang", "llvm-objcopy", "llvm-readelf", "llvm-nm")), [])


def build(abi, args):
    cc, objcopy, readelf, nm, flags = toolchain(args)
    if not args.host:
        flags += ["--target=" + ABIS[abi]]
    print(abi, run(cc, "--version").splitlines()[0], flush=True)
    folder = OUT/"linux" if args.host else OUT/"jniLibs"/abi
    objects = OUT/"obj"/abi
    objects.mkdir(parents=True, exist_ok=True)

    def compile_one(src):
        dst = objects/(src.replace("/", "_") + ".o")
        # Do not inject PC twin instrumentation (backtrace, simulated byte
        # and event costs) into app/project.c or seq/seq.c.
        local = ["-DHOST"] if src == "host/studio_render.c" else []
        if src == JNI:
            local += ["-Wall", "-Wextra", "-Werror"]
        run(cc, *flags, *FLAGS, *local, "-c", src, "-o", dst)
        if src == "engine/fx.c":
            before = run(nm, "-S", dst)
            if not re.search(r"^\w+\s+0*800\s+[bBdD]\s+rev_y$",before,re.M):
                raise SystemExit("Expected the original 8 x 64 float rev_y in fx.o")
            run(objcopy, "--globalize-symbol=rev_y", dst)
            run(objcopy, "--redefine-sym", "rev_y=__wet_rev_y", dst)
        return dst

    with ThreadPoolExecutor(max_workers=4) as pool:
        inputs = list(pool.map(compile_one, SOURCES))
    # Only publish the library after an exact export allowlist and ELF checks.
    lib = objects/LIB
    version = objects/"jni.map"
    version.write_text("{ global: Java_io_github_yukurguz_sloopprojects_NativeRender_*; local: *; };\n")
    run(cc, *flags, "-shared", "-Wl,-soname,"+LIB, "-Wl,--gc-sections,--wrap=fx_render,--no-undefined",
        "-Wl,-z,relro,-z,now,-z,noexecstack,-z,max-page-size=16384", "-Wl,--exclude-libs,ALL", "-Wl,--version-script="+str(version),
        "-Wl,-Map,"+str(objects/"studio.map"), "-s", *inputs, "-lm", "-o", lib)
    exports = {x.split()[-1] for x in run(nm, "-D", "--defined-only", lib).splitlines() if x.strip()}
    if exports != EXPORTS:
        raise SystemExit("Unexpected JNI exports: " + str(exports))
    elf = run(readelf, "-W", "-h", "-d", "-l", lib)
    (objects/"elf.txt").write_text(elf)
    loads = [line for line in elf.splitlines() if line.lstrip().startswith("LOAD ")]
    if not loads or any(int(line.split()[-1],0)<16384 for line in loads) or "TEXTREL" in elf:
        raise SystemExit("Failed 16 KiB PT_LOAD / relocation check")
    blob = lib.read_bytes()
    expected_machine = 183 if abi=="arm64-v8a" else 62
    if blob[:6] != b"\x7fELF\x02\x01" or int.from_bytes(blob[18:20],"little") != expected_machine:
        raise SystemExit("Wrong target ELF format or architecture")
    if (ROOT/"assets/samples.bin").read_bytes() in blob:
        raise SystemExit("The native library must not embed a sample bank")
    print(abi, len(blob), sha256(blob).hexdigest(), "16K aligned", len(exports), "JNI methods", flush=True)
    return (lib, folder/LIB)


if __name__=="__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--host", action="store_true")
    parser.add_argument("--ndk")
    options = parser.parse_args()
    outputs = [build(arch, options) for arch in (["linux"] if options.host else ABIS)]
    for lib, path in outputs:
        path.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(lib, path)

