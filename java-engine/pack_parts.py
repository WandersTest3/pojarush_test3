#!/usr/bin/env python3
"""Makes the branch `java`: what the launcher downloads for Minecraft Java, and its list.

    pack_parts.py OUT --artifacts DIR [--jre DIR] [--mesa DIR] [--rust DIR]

--artifacts  the "Java engine" workflow's artifacts, unpacked (java-<part>-<abi>/{<abi>,universal})
--jre        the runtimes pack_java.py made (jre-8/universal.tar.xz, jre-8/bin-arm64.tar.xz...)
--mesa       Mesa's libraries by kind of phone (<abi>/libEGL_mesa.so...), of AmethystLauncher's build with Kopper and Zink
--rust       other versions' Horizon engines (26.3/<abi>/libhorizon_android.so)

A part that isn't given stays as OUT already has it. OUT/index.json is what Components.kt reads; the
launcher carries a copy of it (Pojarush/src/main/assets/java/index.json) for when there is no internet.
"""
import argparse
import hashlib
import io
import json
import lzma
import shutil
import tarfile
from pathlib import Path

ABIS = {"arm64-v8a": "arm64", "armeabi-v7a": "arm", "x86_64": "x86_64"}
MG = {"LIBGL_ES": "3", "LIBGL_EGL": "libmobileglues.so", "MG_DIR_PATH": "${data}", "POJAV_RENDERER": "opengles3_mobileglues"}
GL4ES = {"LIBGL_ES": "2", "LIBGL_MIPMAP": "3", "LIBGL_NORMALIZE": "1", "LIBGL_NOINTOVLHACK": "1", "LIBGL_NOERROR": "1", "POJAV_RENDERER": "opengles2"}
KRYPTON = {"LIBGL_USE_MC_COLOR": "1", "LIBGL_GL": "31", "LIBGL_ES": "3", "LIBGL_NORMALIZE": "1", "LIBGL_NOINTOVLHACK": "1", "LIBGL_NOERROR": "1", "POJAV_RENDERER": "opengles3_desktopgl_ng_gl4es"}
LTW = {"LIBGL_ES": "3", "POJAV_RENDERER": "opengles3_ltw"}
ZINK = {
    "GALLIUM_DRIVER": "zink", "MESA_LOADER_DRIVER_OVERRIDE": "zink", "LIBGL_DRIVERS_PATH": "${folder}", "MESA_GL_VERSION_OVERRIDE": "4.6", "MESA_GLSL_VERSION_OVERRIDE": "460",
    "force_glsl_extensions_warn": "true", "allow_higher_compat_version": "true", "allow_glsl_extension_directive_midshader": "true",
    "MESA_NO_ERROR": "1", "POJAV_RENDERER": "vulkan_zink",
}
# What the automatic choice goes by is `best`; `min` and `max` are the versions one is known to run.
PARTS = [
    {"id": "natives", "kind": "engine", "name": "Minecraft Java", "version": "1", "needed": True},
    {
        "id": "mobileglues", "kind": "renderer", "name": "MobileGlues", "version": "2.0.1", "needed": True, "best": "1.17",
        "gl": "libmobileglues.so", "egl": "libmobileglues.so", "gles": "3", "env": MG,
        "legacy": {
            "below": "1.17", "gl": "libSimpleFPEWrapper.so", "egl": "libSimpleFPEWrapper.so", "preload": ["libmobileglues.so"],
            "env": {"SFPEW_LAYER": "1", "SFPEW_EGL": "${folder}/libmobileglues.so", "SFPEW_RELAXED_CONTEXT": "1"},
        },
    },
    {"id": "gl4es", "kind": "renderer", "name": "GL4ES", "version": "1.1.7", "needed": False, "best": "", "gl": "libgl4es.so", "egl": "libEGL.so", "gles": "2", "env": GL4ES, "max": "1.16.5"},
    {"id": "krypton", "kind": "renderer", "name": "Krypton (NG-GL4ES)", "version": "1.1.7-ng", "needed": False, "gl": "libng_gl4es.so", "egl": "libEGL.so", "gles": "3", "env": KRYPTON, "max": "1.21.5"},
    {"id": "ltw", "kind": "renderer", "name": "LTW", "version": "1", "needed": False, "gl": "libltw.so", "egl": "libltw.so", "gles": "desktop", "env": LTW, "min": "1.17"},
    {
        "id": "zink", "kind": "renderer", "name": "Zink (Mesa, Vulkan)", "version": "23.0.4", "needed": False, "gl": "", "egl": "libEGL_mesa.so", "gles": "desktop", "env": ZINK,
        "preload": ["libcutils.so", "libglapi.so", "libzink_dri.so"], "max": "26.2", "vulkan": True,
    },
    {"id": "jre-8", "kind": "java", "name": "Java 8", "version": "1", "needed": False},
    {"id": "jre-17", "kind": "java", "name": "Java 17", "version": "1", "needed": False},
    {"id": "jre-21", "kind": "java", "name": "Java 21", "version": "1", "needed": False},
    {"id": "jre-25", "kind": "java", "name": "Java 25", "version": "1", "needed": False},
    {"id": "shaders", "kind": "engine", "name": "shaderc, SPIRV-Cross", "version": "1", "needed": False},
    {"id": "rust-26.3", "kind": "rust", "name": "Minecraft 26.3 (Rust)", "version": "1", "needed": False},
]


def pack(files, target, links=()):
    """The files as an archive that comes out the same every time, with links from one name to another."""
    data = io.BytesIO()
    with tarfile.open(fileobj=data, mode="w", format=tarfile.GNU_FORMAT) as tar:
        for name in sorted(files):
            info = tarfile.TarInfo(name)
            content = files[name].read_bytes()
            info.size, info.mode = len(content), 0o755
            tar.addfile(info, io.BytesIO(content))
        for name, to in links:
            info = tarfile.TarInfo(name)
            info.type, info.linkname = tarfile.SYMTYPE, to
            tar.addfile(info)
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(lzma.compress(data.getvalue(), preset=9 | lzma.PRESET_EXTREME))


def tree(folder, skip=()):
    return {p.relative_to(folder).as_posix(): p for p in folder.rglob("*") if p.is_file() and p.name not in skip}


def main():
    options = argparse.ArgumentParser()
    options.add_argument("out", type=Path)
    for name in ("artifacts", "jre", "mesa", "rust"):
        options.add_argument(f"--{name}", type=Path)
    args = options.parse_args()
    out = args.out
    for abi, short in ABIS.items():
        if args.artifacts:
            engine = args.artifacts / f"java-engine-{abi}"
            # The bridge itself is in the APK.
            pack(tree(engine / abi, {"libpojarush_java.so", "libpojaopen.so"}), out / f"natives/{abi}.tar.xz")
            if abi == "arm64-v8a":
                pack(tree(engine / "universal"), out / "natives/universal.tar.xz")
            pack(tree(args.artifacts / f"java-shaders-{abi}" / abi), out / f"shaders/{abi}.tar.xz")
            for part in ("mobileglues", "renderers"):
                for folder in sorted((args.artifacts / f"java-{part}-{abi}" / abi / "renderers").iterdir()):
                    if folder.name != "zink":
                        pack(tree(folder), out / f"{folder.name}/{abi}.tar.xz")
            if args.mesa and (args.mesa / abi).is_dir():
                # Mesa asks for its driver by either name.
                files = {**tree(args.mesa / abi, {"libglxshim.so"}), **tree(args.artifacts / f"java-renderers-{abi}" / abi / "renderers/zink")}
                pack(files, out / f"zink/{abi}.tar.xz", [("zink_dri.so", "libzink_dri.so")])
        if args.rust:
            for version in sorted(args.rust.iterdir()):
                if (version / abi).is_dir():
                    pack(tree(version / abi), out / f"rust-{version.name}/{abi}.tar.xz")
        if args.jre:
            for java in sorted(args.jre.iterdir()):
                (out / java.name).mkdir(parents=True, exist_ok=True)
                if (java / f"bin-{short}.tar.xz").is_file():
                    shutil.copy(java / f"bin-{short}.tar.xz", out / f"{java.name}/{abi}.tar.xz")
                    shutil.copy(java / "universal.tar.xz", out / f"{java.name}/universal.tar.xz")
    components = []
    for part in PARTS:
        files = {}
        for name in ("universal", *ABIS):
            path = out / part["id"] / f"{name}.tar.xz"
            if path.is_file():
                data = path.read_bytes()
                files[name] = [{"path": path.relative_to(out).as_posix(), "sha256": hashlib.sha256(data).hexdigest(), "size": len(data)}]
        if set(files) - {"universal"}:
            components.append({**part, "files": files})
    (out / "index.json").write_text(json.dumps({"v": 1, "components": components}, indent=1) + "\n")
    for c in components:
        print(c["id"], {k: round(sum(f["size"] for f in v) / 1e6, 1) for k, v in c["files"].items()})


main()
