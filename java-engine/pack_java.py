#!/usr/bin/env python3
"""Makes the Java runtimes the launcher downloads (branch `java`, folders jre-*) out of the ones of
Fold Craft Launcher, which are OpenJDK built for Android: without the Lucida fonts, which OpenJDK's
licence does not cover (DejaVu takes their places), without what only a debugger or a compiler uses,
and with Java 8's jars unpacked, so that the phone has no unpack200 to run.

    pack_java.py RUNTIMES OUT [major...]

RUNTIMES has jre8, jre17, ... with universal.tar.xz and bin-<arch>.tar.xz. Needs unpack200 for Java 8.
AWT=<folder> has <abi>/libawt_xawt.so for Java 8 (build.sh's part `awt`, in jre-8/).
"""
import io
import json
import lzma
import os
import shutil
import subprocess
import sys
import tarfile
import tempfile
import zipfile
from pathlib import Path

ABIS = {"arm64": "arm64-v8a", "arm": "armeabi-v7a", "x86_64": "x86_64"}
FONTS = Path("/usr/share/fonts/truetype/dejavu")
LEFT_OUT = ("ct.sym", "libjdwp.so", "libdt_socket.so", "jexec", "Xusage.txt", "libhprof.so", "libjava_crw_demo.so")


def font_for(name):
    if "Typewriter" in name:
        return FONTS / ("DejaVuSansMono-Bold.ttf" if "Bold" in name else "DejaVuSansMono.ttf")
    return FONTS / ("DejaVuSans-Bold.ttf" if "Bold" in name else "DejaVuSans.ttf")


def left_out(path):
    name = path.name
    return name in LEFT_OUT or path.parts[0] in ("bin", "man", "demo", "sample") and name != "java"


def unpack_jars(root):
    for packed in sorted(root.rglob("*.pack")):
        jar = packed.with_suffix("")
        with tempfile.NamedTemporaryFile(suffix=".jar") as temp:
            subprocess.run(["unpack200", str(packed), temp.name], check=True, stderr=subprocess.DEVNULL, env={**os.environ, "JAVA_TOOL_OPTIONS": ""})
            # Stored: xz makes the download as small, and the phone opens them faster.
            with zipfile.ZipFile(temp.name) as source, zipfile.ZipFile(jar, "w", zipfile.ZIP_STORED) as out:
                for entry in source.infolist():
                    out.writestr(zipfile.ZipInfo(entry.filename, (1980, 1, 1, 0, 0, 0)), source.read(entry))
        packed.unlink()


def pack(root, target):
    target.parent.mkdir(parents=True, exist_ok=True)
    raw = io.BytesIO()
    with tarfile.open(fileobj=raw, mode="w", format=tarfile.GNU_FORMAT) as tar:
        for path in sorted(root.rglob("*")):
            info = tar.gettarinfo(path, path.relative_to(root).as_posix())
            info.uid = info.gid = info.mtime = 0
            info.uname = info.gname = ""
            if path.is_file() and not path.is_symlink():
                with open(path, "rb") as data:
                    tar.addfile(info, data)
            else:
                tar.addfile(info)
    target.write_bytes(lzma.compress(raw.getvalue(), preset=9 | lzma.PRESET_EXTREME))
    print(target, target.stat().st_size)


def main():
    runtimes, out = Path(sys.argv[1]), Path(sys.argv[2])
    for major in sys.argv[3:] or ["8", "17", "21"]:
        for part in ["universal", *(f"bin-{arch}" for arch in ABIS)]:
            if major == "25" and part in ("bin-arm64", "bin-arm"):
                continue
            with tempfile.TemporaryDirectory() as folder:
                root = Path(folder) / "java"
                with tarfile.open(runtimes / f"jre{major}" / f"{part}.tar.xz") as tar:
                    tar.extractall(root, filter="tar")
                for path in sorted(root.rglob("*"), reverse=True):
                    inside = path.relative_to(root)
                    if path.is_file() and left_out(inside):
                        path.unlink()
                    elif path.name.startswith("Lucida"):
                        shutil.copyfile(font_for(path.name), path)
                if major == "8" and part != "universal" and os.environ.get("AWT"):
                    for library in root.rglob("libawt_xawt.so"):
                        shutil.copyfile(Path(os.environ["AWT"]) / ABIS[part.removeprefix("bin-")] / library.name, library)
                unpack_jars(root)
                for path in sorted((p for p in root.rglob("*") if p.is_dir()), reverse=True):
                    if not any(path.iterdir()):
                        path.rmdir()
                pack(root, out / f"jre-{major}" / f"{part}.tar.xz")


main()
