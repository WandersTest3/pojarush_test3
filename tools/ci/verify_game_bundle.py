#!/usr/bin/env python3
"""Fail a release build if the APK's Minecraft bundle is for a different game.

The native engine, the preparation bundle, and HorizonManager's download version
must agree. A previous nightly copied the *latest* upstream bundle (26.4.1) into
a launcher that downloaded 26.3: no version-file URL made from those values can
work, despite the APK itself building and being signed successfully.
"""
import json
import re
import sys
from pathlib import Path

SHA1 = re.compile(r"[0-9a-f]{40}\Z")
VERSION = re.compile(r'\bconst\s+val\s+VERSION\s*=\s*"([^"]+)"')


def check(expected_path: Path, bundled_path: Path, manager_path: Path,
          manifest_path: Path | None = None) -> str:
    source = expected_path.read_bytes()
    bundled = bundled_path.read_bytes()
    if source != bundled:
        raise ValueError("The packaged research-lock.json differs from this engine's research-lock.json")
    minecraft = json.loads(bundled)["minecraft"]
    matches = VERSION.findall(manager_path.read_text())
    if len(matches) != 1 or minecraft.get("version") != matches[0]:
        raise ValueError(f"Minecraft bundle version {minecraft.get('version')!r} does not match the launcher's {matches!r}")
    for key in ("manifest_sha1", "client_sha1", "server_sha1"):
        if not SHA1.fullmatch(minecraft.get(key, "")):
            raise ValueError(f"Missing or invalid Minecraft {key} in the packaged lock")
    if manifest_path is not None:
        manifest = json.loads(manifest_path.read_bytes())
        for kind in ("client", "server"):
            if manifest["downloads"][kind]["sha1"] != minecraft[f"{kind}_sha1"]:
                raise ValueError(f"The downloaded Minecraft manifest has the wrong {kind} checksum")
        # The manifest's own assetIndex.sha1 is verified by fetch_minecraft.py;
        # accepted_asset_index_sha1 only lists *alternate* republished index bytes.
        # It must not be used as an allowlist for the current manifest's index.
        index_sha1 = manifest["assetIndex"]["sha1"]
        if not SHA1.fullmatch(index_sha1):
            raise ValueError("The downloaded Minecraft manifest has an invalid asset-index checksum")
    return matches[0]


if __name__ == "__main__":
    if len(sys.argv) not in (4, 5):
        sys.exit("Usage: verify_game_bundle.py EXPECTED_LOCK BUNDLED_LOCK HORIZON_MANAGER_KT [DOWNLOADED_MANIFEST]")
    try:
        version = check(*(Path(arg) for arg in sys.argv[1:]))
    except (OSError, ValueError, KeyError, TypeError) as error:
        sys.exit(f"Incompatible Minecraft preparation bundle: {error}")
    print(f"Verified APK bundle and launcher agree on Minecraft {version}")
