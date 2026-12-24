"""The bot against a pretend GitHub: python3 site/scripts/test_submissions.py

Mods also need the inspector (INSPECT=<path of hmod-inspect>); without it those tests are skipped.
"""
import hashlib
import io
import json
import os
import re
import subprocess
import tempfile
import unittest
import zipfile
from pathlib import Path

TMP = tempfile.TemporaryDirectory()
os.environ["REPO"] = "owner/site"
os.environ["SITE_DATA"] = f"{TMP.name}/data"
os.environ.update(GIT_AUTHOR_NAME="t", GIT_AUTHOR_EMAIL="t@t", GIT_COMMITTER_NAME="t", GIT_COMMITTER_EMAIL="t@t")

from PIL import Image

import submissions as bot
from common import DATA, REGISTRY, read_json


class GitHub:
    def __init__(self):
        self.issues, self.answers, self.trees, self.blobs, self.assets = [], {}, {}, {}, {}
        self.fail_upload = False

    def send(self, author, root, id, meta, files=None, repo=None, title="[site] test"):
        number = len(self.issues) + 1
        body = {"v": 1, "root": root, "id": id, "meta": meta}
        if files:
            commit = hashlib.sha1(str(number).encode()).hexdigest()
            tree = []
            for name, raw in files.items():
                sha = hashlib.sha1(raw).hexdigest()
                self.blobs[sha] = raw
                tree.append({"path": name, "type": "blob", "size": len(raw), "sha": sha})
            self.trees[commit] = tree
            body.update(files=list(files), repo=repo or f"{author}/pojarush-uploads", commit=commit)
        text = f"Sent from the site.\n\n```json\n{json.dumps(body)}\n```\n"
        self.issues.append({"number": number, "title": title, "body": text, "user": {"login": author}, "state": "open"})
        return number

    def __call__(self, *args, tries=3, text=True):
        if args[0] == "release":
            if self.fail_upload:
                raise subprocess.CalledProcessError(1, args, "", "boom")
            for path in args[3:args.index("-R")]:
                self.assets[Path(path).name] = Path(path).read_bytes()
            return ""
        path = next(a for a in args[1:] if a.startswith("repos/"))
        fields = dict(args[i + 1].split("=", 1) for i, a in enumerate(args) if a in ("-f", "-F"))
        if "/issues?state=open" in path:
            return "\n".join(json.dumps(i) for i in self.issues if i["state"] == "open")
        if m := re.search(r"/issues/(\d+)/comments$", path):
            self.answers[int(m[1])] = fields["body"]
            return ""
        if m := re.search(r"/issues/(\d+)$", path):
            for i in self.issues:
                if i["number"] == int(m[1]):
                    i["state"] = fields["state"]
            return ""
        if path.endswith("/issues"):
            return "900"
        if "/git/trees/" in path:
            return json.dumps({"tree": self.trees[path.rsplit("/", 1)[1]]})
        if "/git/blobs/" in path:
            return self.blobs[path.rsplit("/", 1)[1]]
        if "/releases/tags/" in path:
            return "1"
        if "/releases/1/assets" in path:
            return "\n".join(json.dumps({"id": n, "name": n}) for n in self.assets)
        if "/releases/assets/" in path:
            self.assets.pop(path.rsplit("/", 1)[1])
            return ""
        raise AssertionError(args)


def picture(color, size=(400, 200)):
    out = io.BytesIO()
    Image.new("RGB", size, color).save(out, "PNG")
    return out.getvalue()


def zipped(files):
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w") as z:
        for name, raw in files.items():
            z.writestr(name, raw)
    return out.getvalue()


HUD = {"name": "My HUD", "summary": "A HUD", "launchers": ["pojarush"]}
CONTROLS = b'{"controls": [1]}'


class Bot(unittest.TestCase):
    def setUp(self):
        subprocess.run(f"rm -rf {DATA} {TMP.name}/origin && git init -q --bare -b site-data {TMP.name}/origin && git clone -q {TMP.name}/origin {DATA}"
                       f" && cd {DATA} && git checkout -q -b site-data && echo '{{\"done\": []}}' > state.json && git add -A && git commit -qm start"
                       f" && git push -q origin site-data", shell=True, check=True, capture_output=True)
        self.gh = bot.gh = GitHub()

    def hud(self, author="ana", id="my_hud", color="red", controls=CONTROLS, **extra):
        return self.gh.send(author, "huds", id, {**HUD, **extra}, {"controls.json": controls, "preview-1.png": picture(color)})

    def pushed(self):
        return subprocess.run(["git", "-C", f"{TMP.name}/origin", "ls-tree", "-r", "--name-only", "site-data"], capture_output=True, text=True).stdout

    def refused(self, number, words):
        self.assertTrue(self.gh.answers[number].startswith("❌"), self.gh.answers[number])
        self.assertIn(words, self.gh.answers[number])
        self.assertEqual("closed", self.gh.issues[number - 1]["state"])

    def test_hud_is_published_and_deleted(self):
        a = self.hud()
        bot.main()
        self.assertTrue(self.gh.answers[a].startswith("✅"))
        self.assertIn("registry/huds/my_hud.json", self.pushed())
        self.assertEqual(1, len(self.gh.assets))
        b = self.gh.send("Ana", "huds", "my_hud", {"delete": True})
        bot.main()
        self.assertTrue(self.gh.answers[b].startswith("✅"))
        self.assertNotIn("my_hud", self.pushed())
        self.assertEqual({}, self.gh.assets)
        self.assertEqual([a, b], read_json(DATA / "state.json")["done"])

    def test_one_run_handles_every_request(self):
        numbers = [self.hud(id=f"hud_{i}") for i in range(4)]
        bot.main()
        self.assertTrue(all(self.gh.answers[n].startswith("✅") for n in numbers))

    def test_hud_update_replaces_its_files(self):
        self.hud()
        bot.main()
        same = self.hud(controls=b'{"controls": [2]}')
        bot.main()
        self.refused(same, "updated HUD image")
        self.hud(color="blue", controls=b'{"controls": [2]}')
        bot.main()
        record = read_json(REGISTRY / "huds" / "my_hud.json")
        self.assertEqual([record["files"]["controls"]["name"]], list(self.gh.assets))

    def test_others_cannot_touch_it(self):
        self.hud()
        bot.main()
        self.refused_by("bob", self.gh.send("bob", "huds", "my_hud", {"delete": True}))
        self.refused_by("bob", self.hud(author="bob", color="blue"))

    def refused_by(self, author, number):
        bot.main()
        self.refused(number, "belongs to ana")

    def test_files_come_from_the_authors_own_repository(self):
        n = self.gh.send("bob", "huds", "x", HUD, {"controls.json": CONTROLS}, repo="ana/pojarush-uploads")
        bot.main()
        self.refused(n, "your own account")

    def test_bad_requests_are_answered(self):
        cases = [
            (self.gh.send("ana", "huds", "../x", HUD), "Invalid id"),
            (self.gh.send("ana", "huds", "x", HUD), "controls file is missing"),
            (self.gh.send("ana", "huds", "x", HUD, {"evil.sh": b"x"}), "not an accepted file"),
            (self.gh.send("ana", "huds", "x", HUD, {"controls.json": b"{", "preview-1.png": picture("red")}), "not valid JSON"),
            (self.gh.send("ana", "huds", "x", HUD, {"controls.json": CONTROLS, "preview-1.png": b"nope"}), "not a valid"),
            (self.gh.send("ana", "huds", "x", HUD, {"controls.json": CONTROLS, "preview-1.png": picture("red"),
                                                   "icons.zip": zipped({"../a.png": b"x"})}), "Unsafe path"),
            (self.gh.send("ana", "edits", "nothing", {"delete_mod": True}), "does not exist"),
        ]
        self.gh.issues[1]["body"] += ""
        bot.main()
        for number, words in cases:
            self.refused(number, words)
        self.assertEqual("state.json\n", self.pushed())

    def test_ordinary_issues_are_left_alone(self):
        n = self.gh.send("ana", "huds", "x", {}, title="My game crashes")
        bot.main()
        self.assertEqual("open", self.gh.issues[n - 1]["state"])

    def test_a_failure_changes_nothing_and_is_told(self):
        n = self.hud()
        self.gh.fail_upload = True
        with self.subTest():
            bot.main()
        self.refused(n, "nothing was changed")
        self.assertNotIn("my_hud", self.pushed())

    def test_answers_notify_nobody(self):
        n = self.hud(name="@everyone")
        bot.main()
        self.assertNotIn("@everyone", self.gh.answers[n])

    @unittest.skipUnless(os.environ.get("INSPECT"), "needs INSPECT")
    def test_mod_life(self):
        def hmod(version):
            manifest = f'id = "glow"\nname = "Glow"\nversion = "{version}"\ndescription = "d"\nauthors = ["ana"]\napi = "0.2"\nside = "both"\ncapabilities = ["registries"]\n'
            return zipped({"horizon-mod.toml": manifest, "assets/glow/lang/en_us.json": "{}"})
        meta = {"summary": "Glows", "pojarush": "3.0.2", "gallery": [{"file": "gallery-1.png"}], "featured": 0}
        a = self.gh.send("ana", "submissions", "glow", meta, {"mod.hmod": hmod("1.0.0"), "gallery-1.png": picture("red")})
        bot.main()
        self.assertTrue(self.gh.answers[a].startswith("✅"), self.gh.answers[a])
        again = self.gh.send("ana", "submissions", "glow", meta, {"mod.hmod": hmod("1.0.0"), "gallery-1.png": picture("red")})
        bot.main()
        self.refused(again, "already published")
        keep = [{"keep": Path(p).name} for p in read_json(REGISTRY / "glow.json")["site"]["gallery"]]
        self.gh.send("ana", "submissions", "glow", {**meta, "gallery": keep}, {"mod.hmod": hmod("1.0.1")})
        self.gh.send("ana", "edits", "glow", {"summary": "New", "delete_versions": ["1.0.0"]})
        bot.main()
        record = read_json(REGISTRY / "glow.json")
        self.assertEqual((["1.0.1"], "New"), ([v["version"] for v in record["versions"]], record["summary"]))
        self.assertEqual(["glow-1.0.1.hmod"], list(self.gh.assets))
        self.gh.send("ana", "edits", "glow", {"delete_mod": True})
        bot.main()
        self.assertEqual(({}, "state.json\n"), (self.gh.assets, self.pushed()))


if __name__ == "__main__":
    unittest.main()
