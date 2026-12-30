#!/usr/bin/env python3
"""Offline regression tests for the 26.4.1-bundle/26.3-launcher download failure."""
import json
import tempfile
import unittest
from pathlib import Path
from verify_game_bundle import check


class GameBundleTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        root = Path(self.tmp.name)
        self.source = root / "source.json"
        self.bundle = root / "bundle.json"
        self.launcher = root / "HorizonManager.kt"
        self.launcher.write_text('object HorizonManager { const val VERSION = "26.3" }')
        self.lock = {"minecraft": {"version": "26.3", "manifest_sha1": "a" * 40,
                                   "client_sha1": "b" * 40, "server_sha1": "c" * 40}}
        self.save(self.lock)

    def save(self, source, bundled=None):
        self.source.write_text(json.dumps(source))
        self.bundle.write_text(json.dumps(source if bundled is None else bundled))

    def test_matching_bundle(self):
        self.assertEqual("26.3", check(self.source, self.bundle, self.launcher))

    def test_copied_latest_upstream_bundle_is_rejected(self):
        newer = {"minecraft": dict(self.lock["minecraft"], version="26.4.1")}
        self.save(self.lock, newer)
        with self.assertRaisesRegex(ValueError, "packaged research-lock.json differs"):
            check(self.source, self.bundle, self.launcher)
        # Even if the source lock were accidentally updated too, the Kotlin downloader
        # must still be updated and tested before that bundle can ship.
        self.save(newer)
        with self.assertRaisesRegex(ValueError, "bundle version '26.4.1'.*launcher"):
            check(self.source, self.bundle, self.launcher)

    def test_bad_manifest_checksum_is_rejected(self):
        broken = {"minecraft": dict(self.lock["minecraft"], manifest_sha1="not-sha1")}
        self.save(broken)
        with self.assertRaisesRegex(ValueError, "manifest_sha1"):
            check(self.source, self.bundle, self.launcher)

    def test_downloaded_mojang_manifest_must_match_the_packaged_lock(self):
        manifest = self.source.parent / "26.3.json"
        data = {"downloads": {"client": {"sha1": "b" * 40},
                              "server": {"sha1": "c" * 40}},
                "assetIndex": {"sha1": "d" * 40}}
        self.lock["minecraft"]["accepted_asset_index_sha1"] = ["d" * 40]
        self.save(self.lock)
        manifest.write_text(json.dumps(data))
        self.assertEqual("26.3", check(self.source, self.bundle, self.launcher, manifest))
        data["downloads"]["client"]["sha1"] = "e" * 40
        manifest.write_text(json.dumps(data))
        with self.assertRaisesRegex(ValueError, "client checksum"):
            check(self.source, self.bundle, self.launcher, manifest)
        data["downloads"]["client"]["sha1"] = "b" * 40
        # Another valid index hash can be supplied by a pinned manifest even
        # when the optional alternate-index list does not include it.
        data["assetIndex"]["sha1"] = "e" * 40
        manifest.write_text(json.dumps(data))
        self.assertEqual("26.3", check(self.source, self.bundle, self.launcher, manifest))
        data["assetIndex"]["sha1"] = "not-a-sha1"
        manifest.write_text(json.dumps(data))
        with self.assertRaisesRegex(ValueError, "asset-index checksum"):
            check(self.source, self.bundle, self.launcher, manifest)

    def test_missing_lock_cannot_pass(self):
        self.bundle.unlink()
        with self.assertRaises(OSError):
            check(self.source, self.bundle, self.launcher)


if __name__ == "__main__":
    unittest.main()
