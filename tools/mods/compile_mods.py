#!/usr/bin/env python3
"""Compiles the mods of Horizon's catalog to WebAssembly for the game Pojarush has.

A native mod (`.hmod` with a `[native]` table) is Rust source that Horizon's desktop launcher
compiles against the game. A phone has no compiler, but a mod that only uses the mod API's hooks
builds from the same source as a WebAssembly mod, which the game loads by itself. Mods that
change the game's own functions (`[[native.mixin]]`, modules, bridges, loops) can't.

A WebAssembly mod comes compiled, but one made with another version of the mod API is refused by
the game, so those are built again from the source in their package.

    compile_mods.py plan  --engine horizon --published old/index.json --out plan.json
    compile_mods.py build --engine horizon --tool cargo-horizon-mod --plan plan.json --out built
    compile_mods.py index --plan plan.json --built built --published old/index.json --out publish
    compile_mods.py one   --engine horizon --tool cargo-horizon-mod --url https://... --out built

`index.json` is what the launcher reads (ModRegistry.kt): for each mod, the file to download, or
why there is none ("mixin", "license", "error", or "content" for a mod without code).
"""
import argparse
import hashlib
import io
import json
import re
import shutil
import subprocess
import sys
import time
import tomllib
import urllib.request
import zipfile
from pathlib import Path

REGISTRY = "https://horizon-rust.github.io/horizon-mods/index.json"
GAME = "26.3"
# Raise it to compile every mod again (a change in this script that changes what it makes).
RECIPE = 1
MAX_MOD = 64 * 1024 * 1024
TIMEOUT = 15 * 60
ROOM = 4 * 1024 ** 3
# Licenses that let anyone hand out a compiled copy. A mod under several needs all of them here.
FREE = {
    "0BSD", "AGPL-3.0-only", "AGPL-3.0-or-later", "Apache-2.0", "BSD-2-Clause", "BSD-3-Clause",
    "BSL-1.0", "CC-BY-3.0", "CC-BY-4.0", "CC-BY-NC-3.0", "CC-BY-NC-4.0", "CC-BY-NC-SA-4.0",
    "CC-BY-SA-3.0", "CC-BY-SA-4.0", "CC0-1.0", "GPL-2.0-only", "GPL-2.0-or-later", "GPL-3.0",
    "GPL-3.0-only", "GPL-3.0-or-later", "ISC", "LGPL-2.1", "LGPL-2.1-only", "LGPL-2.1-or-later",
    "LGPL-3.0", "LGPL-3.0-only", "LGPL-3.0-or-later", "MIT", "MIT-0", "MPL-2.0", "OSL-3.0",
    "Unlicense", "WTFPL", "Zlib",
}


def get(url, limit=MAX_MOD):
    if not url.startswith("https://"):
        raise ValueError(f"not an https address: {url}")
    request = urllib.request.Request(url, headers={"User-Agent": "Pojarush-mods"})
    for attempt in range(4):
        try:
            with urllib.request.urlopen(request, timeout=60) as r:
                data = r.read(limit + 1)
            if len(data) > limit:
                raise ValueError(f"larger than {limit} bytes: {url}")
            return data
        except OSError:
            if attempt == 3:
                raise
            time.sleep(3 * (attempt + 1))


def free(expression):
    terms = re.findall(r"[A-Za-z0-9.+-]+", expression or "")
    terms = [t for t in terms if t not in ("AND", "OR", "WITH")]
    return bool(terms) and all(t in FREE for t in terms)


def engine_id(engine):
    return (Path(engine) / "ENGINE").read_text().strip()


def key(engine, sha256):
    return f"{engine_id(engine)[:12]}:{RECIPE}:{sha256}"


def load(path):
    try:
        return json.loads(Path(path).read_text()).get("mods", {}) if path else {}
    except (OSError, ValueError):
        return {}


def plan(a):
    projects = json.loads(get(REGISTRY))["projects"]
    published = load(a.published)
    only = {i.strip() for i in (a.ids or "").split(",") if i.strip()}
    build, done, keep = [], {}, []
    # Native mods first: the others may already run as they are.
    kinds = ("native-mod", "mod")
    for p in sorted((p for p in projects if p.get("kind") in kinds), key=lambda p: kinds.index(p["kind"])):
        version = next((v for v in p.get("versions", []) if v.get("game") == GAME), None)
        if not version or not version.get("file"):
            continue
        file = version["file"]
        k = key(a.engine, file["sha256"])
        if only and p["id"] not in only:
            if p["id"] in published:
                keep.append(p["id"])
            continue
        if published.get(p["id"], {}).get("key") == k and not only:
            keep.append(p["id"])
            continue
        entry = {"version": version["version"], "key": k}
        if not free(p.get("license")):
            done[p["id"]] = {**entry, "status": "license", "note": p.get("license") or "none"}
            continue
        build.append({"id": p["id"], "url": file["url"], "sha256": file["sha256"], "source": p.get("source", ""),
                      "license": p.get("license"), **entry})
    Path(a.out).write_text(json.dumps({"engine": engine_id(a.engine), "build": build, "done": done, "keep": keep}, indent=1))
    print(f"{len(build)} to compile, {len(done)} not redistributable, {len(keep)} up to date")


def strip_build(manifest):
    """The manifest without `[native]` and its rows, which a WebAssembly mod can't have, and
    without the `[wasm]` table of an earlier build."""
    out, skip = [], False
    for line in manifest.split("\n"):
        text = line.strip()
        if text.startswith("["):
            skip = re.match(r"\[\[?\s*(native|wasm)\s*[.\]]", text) is not None
        if not skip:
            out.append(line)
    return "\n".join(out)


class Refused(Exception):
    def __init__(self, status, note):
        super().__init__(note)
        self.status, self.note = status, note


def unpack(data, folder):
    with zipfile.ZipFile(io.BytesIO(data)) as z:
        if sum(i.file_size for i in z.infolist()) > 512 * 1024 * 1024:
            raise Refused("error", "unpacks to more than 512 MB")
        for info in z.infolist():
            target = (folder / info.filename).resolve()
            if folder.resolve() not in target.parents and target != folder.resolve():
                raise Refused("error", f"bad path in the package: {info.filename}")
            if (info.external_attr >> 16) & 0o170000 == 0o120000:
                raise Refused("error", f"link in the package: {info.filename}")
        z.extractall(folder)


def check(folder):
    """What the mod is, refused when it can't become a WebAssembly mod."""
    try:
        manifest = tomllib.loads((folder / "horizon-mod.toml").read_text())
    except (OSError, ValueError) as e:
        raise Refused("error", f"horizon-mod.toml: {e}")
    native = manifest.get("native", {})
    if not native and "wasm" not in manifest:
        raise Refused("content", "a mod without code")
    if not (folder / "src").is_dir():
        raise Refused("error", "its source code isn't in the package")
    rows = [k for k, v in native.items() if isinstance(v, list) and v]
    if rows or manifest.get("internals"):
        raise Refused("mixin", "changes the game's own code: " + ", ".join(rows or ["internals"]))
    try:
        cargo = tomllib.loads((folder / "Cargo.toml").read_text())
    except (OSError, ValueError) as e:
        raise Refused("error", f"Cargo.toml: {e}")
    # Cargo runs a build script outside the sandbox the compiled mod gets.
    if cargo.get("package", {}).get("build") or (folder / "build.rs").exists():
        raise Refused("error", "has a build script")
    tables = [cargo.get("dependencies", {}), cargo.get("build-dependencies", {})]
    tables += [t.get("dependencies", {}) for t in cargo.get("target", {}).values()]
    for name, spec in ((n, s) for t in tables for n, s in t.items()):
        if isinstance(spec, dict):
            if "git" in spec or "registry" in spec or "registry-index" in spec:
                raise Refused("error", f"dependency {name} is not from crates.io")
            path = spec.get("path")
            if path and not path.replace("\\", "/").startswith(".horizon/sdk/api/crates/"):
                inside = (folder / path).resolve()
                if inside != folder.resolve() and folder.resolve() not in inside.parents:
                    raise Refused("error", f"dependency {name} is outside the package")
    return manifest


def compile_one(engine, tool, data, origin):
    """The mod as a WebAssembly `.hmod`. It is built inside the engine's tree, which the tool
    takes as the SDK, always at the same path: the next mod reuses the compiled mod API."""
    folder = Path(engine).resolve() / "target" / "mods" / "mod"
    folder.mkdir(parents=True, exist_ok=True)
    # What hundreds of mods leave there fills a disk: then the next one starts from nothing.
    if shutil.disk_usage(folder).free < ROOM:
        shutil.rmtree(folder / "target", ignore_errors=True)
    for old in folder.iterdir():
        if old.name != "target":
            shutil.rmtree(old) if old.is_dir() and not old.is_symlink() else old.unlink()
    unpack(data, folder)
    manifest = check(folder)
    text = (folder / "horizon-mod.toml").read_text()
    (folder / "horizon-mod.toml").write_text(strip_build(text))
    cargo = (folder / "Cargo.toml").read_text().replace(".horizon/sdk/api/", "../../../")
    if not re.search(r"(?m)^\s*\[workspace", cargo):
        cargo += "\n[workspace]\n"
    (folder / "Cargo.toml").write_text(cargo)
    result = folder / "target" / "horizon-mod" / f"{manifest['id']}.hmod"
    result.unlink(missing_ok=True)
    try:
        run = subprocess.run([str(Path(tool).resolve()), "horizon-mod", "build", "--wasm"], cwd=folder, text=True,
                             stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=TIMEOUT, errors="replace")
    except subprocess.TimeoutExpired:
        raise Refused("error", "took too long to compile")
    if run.returncode or not result.is_file():
        errors = re.findall(r"(?m)^error(?:\[E\d+\])?: .*", run.stdout)
        errors = [e for e in errors if "could not compile" not in e] or run.stdout.strip().split("\n")[-3:]
        raise Refused("error", f"{len(errors)} errors: " + " | ".join(errors[:3])[:400])
    # The license travels with the compiled copy, and so does where its source is.
    epoch = (1980, 1, 1, 0, 0, 0)
    out = io.BytesIO()
    with zipfile.ZipFile(result) as built, zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        names = set(built.namelist())
        for info in built.infolist():
            z.writestr(zipfile.ZipInfo(info.filename, epoch), built.read(info), zipfile.ZIP_DEFLATED, 9)
        # The game refuses a package with other files at its root than these names start.
        for extra in sorted(folder.iterdir()):
            if extra.is_file() and re.match(r"(?i)(licen[cs]e|copying|notice|credits)", extra.name) and extra.name not in names:
                name = extra.name if re.match("(LICEN[CS]E|COPYING|NOTICE)", extra.name) else f"NOTICE-{extra.name}"
                z.writestr(zipfile.ZipInfo(name, epoch), extra.read_bytes(), zipfile.ZIP_DEFLATED, 9)
        note = f"{manifest['name']} {manifest['version']}, compiled to WebAssembly for Pojarush.\n{origin}\n"
        z.writestr(zipfile.ZipInfo("NOTICE-compiled.txt", epoch), note, zipfile.ZIP_DEFLATED, 9)
    return manifest, out.getvalue()


def build(a):
    job = json.loads(Path(a.plan).read_text())
    out = Path(a.out)
    out.mkdir(parents=True, exist_ok=True)
    results = {}
    end = time.time() + float(a.minutes or 1e6) * 60
    for n, mod in enumerate(job["build"], 1):
        started = time.time()
        if started > end:
            print(f"out of time: {len(job['build']) - n + 1} mods are left for the next run")
            break
        entry = {"version": mod["version"], "key": mod["key"]}
        try:
            data = get(mod["url"])
        except OSError as e:
            # Not the mod's fault: the next run tries it again.
            print(f"[{n}/{len(job['build'])}] {mod['id']}: not downloaded, {e}", flush=True)
            continue
        try:
            if hashlib.sha256(data).hexdigest() != mod["sha256"]:
                raise Refused("error", "the download does not match the catalog's SHA-256")
            origin = (f"License: {mod['license']}\nSource code: {mod['url']}\n(SHA-256 {mod['sha256']})\n"
                      f"Project: {mod['source'] or '-'}")
            manifest, packed = compile_one(a.engine, a.tool, data, origin)
            if manifest["id"] != mod["id"]:
                raise Refused("error", f"the package says it is {manifest['id']}")
            name = re.sub(r"[^A-Za-z0-9._-]", "_", f"{mod['id']}-{mod['version']}.hmod")
            (out / name).write_bytes(packed)
            entry |= {"status": "ok", "file": name, "size": len(packed), "sha256": hashlib.sha256(packed).hexdigest()}
        except Refused as e:
            entry |= {"status": e.status, "note": e.note}
        except (ValueError, KeyError, zipfile.BadZipFile) as e:
            entry |= {"status": "error", "note": f"{type(e).__name__}: {e}"[:300]}
        except OSError as e:
            print(f"[{n}/{len(job['build'])}] {mod['id']}: not compiled this time, {e}", flush=True)
            continue
        results[mod["id"]] = entry
        print(f"[{n}/{len(job['build'])}] {mod['id']}: {entry['status']} {entry.get('note', entry.get('size', ''))} "
              f"({time.time() - started:.0f} s)", flush=True)
        (out / "results.json").write_text(json.dumps(results, indent=1))
    (out / "results.json").write_text(json.dumps(results, indent=1))


def index(a):
    job = json.loads(Path(a.plan).read_text())
    published = load(a.published)
    built = Path(a.built)
    results = json.loads((built / "results.json").read_text()) if (built / "results.json").is_file() else {}
    mods = {i: published[i] for i in job["keep"] if i in published} | job["done"] | results
    out = Path(a.out)
    out.mkdir(parents=True, exist_ok=True)
    for entry in results.values():
        if entry["status"] != "ok":
            continue
        data = (built / entry["file"]).read_bytes()
        with zipfile.ZipFile(io.BytesIO(data)) as z:
            if "mod.wasm" not in z.namelist() or "horizon-mod.toml" not in z.namelist():
                raise SystemExit(f"{entry['file']}: not a compiled mod")
        (out / entry["file"]).write_bytes(data)
    stamp = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
    (out / "index.json").write_text(json.dumps(
        {"schema": 1, "game": GAME, "engine": job["engine"], "generated": stamp, "mods": dict(sorted(mods.items()))}, indent=1) + "\n")
    count = {}
    for entry in mods.values():
        count[entry["status"]] = count.get(entry["status"], 0) + 1
    print(", ".join(f"{v} {k}" for k, v in sorted(count.items())))


def one(a):
    data = get(a.url)
    out = Path(a.out)
    out.mkdir(parents=True, exist_ok=True)
    try:
        manifest, packed = compile_one(a.engine, a.tool, data, f"Source code: {a.url}\n(SHA-256 {hashlib.sha256(data).hexdigest()})")
    except Refused as e:
        raise SystemExit(f"{e.status}: {e.note}")
    path = out / f"{manifest['id']}-{manifest['version']}.hmod"
    path.write_bytes(packed)
    print(f"{path} ({len(packed)} bytes)")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    for name, options in {
        "plan": ["engine", "out", "?published", "?ids"],
        "build": ["engine", "tool", "plan", "out", "?minutes"],
        "index": ["plan", "built", "out", "?published"],
        "one": ["engine", "tool", "url", "out"],
    }.items():
        command = commands.add_parser(name)
        for option in options:
            command.add_argument("--" + option.lstrip("?"), required=not option.startswith("?"))
    a = parser.parse_args()
    {"plan": plan, "build": build, "index": index, "one": one}[a.command](a)


if __name__ == "__main__":
    sys.exit(main())
