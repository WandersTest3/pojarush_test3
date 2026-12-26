#!/usr/bin/env python3
"""Makes a preparation bundle the app carries (Pojarush/src/main/assets/horizon for the engine in
this repository, horizon-26.3 for the one of branch `engine-26.3`; outside Git): the exporters
horizon-prepare runs with Java on the phone, already compiled, and their sources.

    prepare_bundle.py ROOT [NAME]

ROOT is a folder where `horizon-prepare --prepare --root ROOT` of this engine ran on a computer. It
needs `research-lock.json` and `crates/horizon-prepare/src/exporters.rs` from horizon/, and
`mods/horizon/src/test/java` from Horizon's repository at the commit in horizon/ENGINE.
"""
import hashlib
import json
import shutil
import sys
from pathlib import Path

PARITY = Path("mods/horizon/src/test/java/dev/horizonlab/parity")
SETTINGS = b"exporters-v1 --release -proc:none -encoding UTF-8"
COMPILER = Path("crates/horizon-prepare/src/exporters.rs")
LOCK = Path("research-lock.json")

root = Path(sys.argv[1])
out = Path(__file__).resolve().parent.parent / "Pojarush/src/main/assets" / (sys.argv[2] if len(sys.argv) > 2 else "horizon")
built = [m.parent for m in (root / ".local/exporters").glob("*/manifest.json")]
if len(built) != 1:
    raise SystemExit(f"{len(built)} builds of the exporters in {root / '.local/exporters'}, not one")
classes = sorted(p for p in built[0].rglob("*.class"))
# Only the sources of what was compiled: the folder also holds hundreds of tests.
names = {c.stem.split("$")[0] for c in classes}
sources = [root / PARITY / f"{n}.java" for n in sorted(names)]
missing = [s.name for s in sources if not s.is_file()]
if missing:
    raise SystemExit(f"no source for {missing}")

shutil.rmtree(out, ignore_errors=True)
for path in [root / LOCK, root / COMPILER, *sources]:
    target = out / path.relative_to(root)
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(path.read_bytes())
hashes = {}
for path in classes:
    name = path.relative_to(built[0]).as_posix()
    target = out / "exporters" / name
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(path.read_bytes())
    hashes[name] = hashlib.sha256(path.read_bytes()).hexdigest()

# horizon-prepare's key (exporters.rs): it uses the classes only when this matches the files beside them.
key = hashlib.sha256(SETTINGS)
key.update((out / COMPILER).read_bytes().replace(b"\r", b""))
for path in [*sorted((out / PARITY).rglob("*.java")), out / LOCK]:
    data = path.read_bytes().replace(b"\r", b"")
    key.update(f"{path.relative_to(out).as_posix()}\0{len(data)}\0".encode())
    key.update(data)
(out / "exporters/manifest.json").write_text(json.dumps({"key": key.hexdigest(), "classes": hashes}, indent=1) + "\n")
print(f"{len(sources)} sources, {len(classes)} classes in {out}")
