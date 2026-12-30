#!/usr/bin/env python3
"""Downloads from Mojang what `horizon-prepare --minecraft-dir` reads, without the sounds.

    fetch_minecraft.py research-lock.json DIR      and prints the server jar's path
"""
import concurrent.futures
import hashlib
import json
import sys
import urllib.request
from pathlib import Path

lock = json.loads(Path(sys.argv[1]).read_text())["minecraft"]
out = Path(sys.argv[2])


def get(url, path, sha1):
    path = Path(path)
    if path.is_file() and hashlib.sha1(path.read_bytes()).hexdigest() == sha1:
        return path
    for attempt in range(4):
        try:
            data = urllib.request.urlopen(url, timeout=120).read()
            break
        except OSError as error:
            if attempt == 3:
                raise OSError(f"Could not fetch {path.name} from {url}: {error}") from error
    if hashlib.sha1(data).hexdigest() != sha1:
        raise SystemExit(f"wrong SHA-1: {url}")
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)
    return path


version = lock["version"] if "version" in lock else "26.3"
folder = out / "versions" / version
last_failure = None
for sha in [lock["manifest_sha1"], *lock.get("accepted_manifest_sha1", [])]:
    try:
        manifest = get(f"https://piston-meta.mojang.com/v1/packages/{sha}/{version}.json", folder / f"{version}.json", sha)
        break
    except OSError as error:
        last_failure = error
else:
    raise SystemExit(f"No Minecraft {version} version file: {last_failure}")
info = json.loads(manifest.read_text())
downloads = info["downloads"]
jobs = [(downloads["client"]["url"], folder / f"{version}.jar", downloads["client"]["sha1"])]
server = out / f"server-{version}.jar"
jobs.append((downloads["server"]["url"], server, downloads["server"]["sha1"]))
for library in info["libraries"]:
    artifact = library.get("downloads", {}).get("artifact")
    if artifact:
        jobs.append((artifact["url"], out / "libraries" / artifact["path"], artifact["sha1"]))
index = info["assetIndex"]
objects = json.loads(get(index["url"], out / "assets/indexes" / f"{index['id']}.json", index["sha1"]).read_text())["objects"]
for name, o in objects.items():
    if not name.startswith("minecraft/sounds/"):
        h = o["hash"]
        jobs.append((f"https://resources.download.minecraft.net/{h[:2]}/{h}", out / "assets/objects" / h[:2] / h, h))
with concurrent.futures.ThreadPoolExecutor(16) as pool:
    list(pool.map(lambda j: get(*j), jobs))
print(server)
