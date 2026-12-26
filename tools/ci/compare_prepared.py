#!/usr/bin/env python3
"""Says where two preparations of Minecraft differ: compare_prepared.py ROOT OTHER_ROOT"""
import json
import re
import sys
from pathlib import Path

one, other = (next((Path(p) / ".local/horizon-client").iterdir()) for p in sys.argv[1:3])
LAMBDA = re.compile(r"0x[0-9a-f]{8,16}")


def files(root):
    return {p.relative_to(root).as_posix(): p for p in root.rglob("*") if p.is_file() and p.suffix != ".log"}


def plain(value):
    """The value without the order of sets and the addresses of lambdas."""
    if isinstance(value, dict):
        return {k: plain(v) for k, v in value.items() if not k.endswith("sha256")}
    if isinstance(value, list):
        items = [plain(v) for v in value]
        return sorted(items, key=lambda v: json.dumps(v, sort_keys=True))
    return LAMBDA.sub("0x", value) if isinstance(value, str) else value


a, b = files(one), files(other)
bad = [f"only in one: {n}" for n in sorted(a.keys() - b.keys())] + [f"only in the other: {n}" for n in sorted(b.keys() - a.keys())]
for name in sorted(a.keys() & b.keys()):
    x, y = a[name].read_bytes(), b[name].read_bytes()
    if x != y and not (name.endswith(".json") and plain(json.loads(x)) == plain(json.loads(y))):
        bad.append(f"differs: {name} ({len(x)} and {len(y)} bytes)")
print(f"{len(a)} and {len(b)} files, {len(bad)} differences")
print("\n".join(bad[:40]))
sys.exit(bool(bad))
