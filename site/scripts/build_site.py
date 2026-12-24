"""Builds the site: its pages, the guide, the launcher's index and the images.

    python3 site/scripts/build_site.py <out> [--site-url <https://.../>] [--redirect-to <https://.../>]

With --redirect-to, the pages only send people on (the old address), and what the launcher reads
(index.json) and the sign-in page stay real.
"""
import argparse
import json
import os
import shutil
import subprocess
from datetime import datetime, timezone
from pathlib import Path

from common import CONFIG, DATA, GUIDE, PUBLIC, STATE, gh, load_huds, load_projects, load_revoked, read_json, release_of, write_json

KEEP_PAGES = {"callback.html"}
REDIRECT = """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Pojarush Mods</title>
<link rel="canonical" href="{to}">
<script>location.replace({js} + location.search + location.hash)</script>
<meta http-equiv="refresh" content="1; url={to}">
</head>
<body style="background:#1a0d25;color:#efe6f7;font-family:sans-serif;padding:24px"><p>Pojarush Mods moved to <a style="color:#ecf0b0" href="{to}">{to}</a></p></body>
</html>
"""


class Downloads:
    """How many times each file of a release was downloaded, as GitHub counts them."""

    def __init__(self):
        self.releases = {}

    def of(self, url):
        where = release_of(url)
        if not where or not os.environ.get("GH_TOKEN"):
            return 0
        repo, tag, name = where
        if (repo, tag) not in self.releases:
            self.releases[repo, tag] = self.read(repo, tag)
        return self.releases[repo, tag].get(name, 0)

    @staticmethod
    def read(repo, tag):
        try:
            release = gh("api", f"repos/{repo}/releases/tags/{tag}", "--jq", ".id").strip()
            text = gh("api", f"repos/{repo}/releases/{release}/assets?per_page=100", "--paginate",
                      "--jq", ".[] | [.name, .download_count] | @tsv")
        except subprocess.CalledProcessError:
            return {}
        return {name: int(count) for name, count in (line.split("\t") for line in text.splitlines())}


def guide(out):
    pages = []
    out.mkdir()
    for f in sorted(GUIDE.glob("*.md")):
        shutil.copy(f, out / f.name)
        if f.stem != "README":
            first = f.read_text(encoding="utf-8").split("\n", 1)[0].lstrip("# ").strip()
            pages.append({"page": f.stem, "title": first})
    write_json(out / "index.json", {"schema": 1, "pages": pages})


def main():
    args = argparse.ArgumentParser()
    args.add_argument("out")
    args.add_argument("--site-url", default=CONFIG["siteUrl"])
    args.add_argument("--redirect-to")
    args = args.parse_args()
    out = Path(args.out).resolve()
    if out.exists():
        shutil.rmtree(out)
    shutil.copytree(PUBLIC, out)
    write_json(out / "config.json", {**CONFIG, "siteUrl": args.site_url})
    guide(out / "docs")
    for kind in ("mods", "huds"):
        if (DATA / kind).exists():
            shutil.copytree(DATA / kind, out / kind)

    downloads = Downloads()
    generated = datetime.now(timezone.utc).replace(microsecond=0).isoformat().replace("+00:00", "Z")
    projects = []
    for p in load_projects():
        site = p.setdefault("site", {})
        per_version = {v["version"]: downloads.of(v["file"]["url"]) for v in p["versions"]}
        site["version_downloads"] = per_version
        p.pop("downloads", None)
        if sum(per_version.values()):
            p["downloads"] = sum(per_version.values())
        if site.get("icon_file"):
            p["icon"] = args.site_url + site["icon_file"]
        p.setdefault("source", f"{args.site_url}mod.html?id={p['id']}")
        projects.append(p)
    write_json(out / "index.json", {"schema": 1, "generated": generated, "projects": projects, "revoked": load_revoked()})

    huds = load_huds()
    for h in huds:
        h["downloads"] = h.pop("downloads_before", 0) + downloads.of(h["files"]["controls"]["url"])
    write_json(out / "huds.json", {"schema": 1, "generated": generated, "huds": huds})
    write_json(out / "state.json", {"generated": generated, "done": read_json(STATE, {"done": []})["done"]})

    if args.redirect_to:
        for page in out.glob("*.html"):
            if page.name not in KEEP_PAGES:
                to = args.redirect_to + ("" if page.name == "index.html" else page.name)
                page.write_text(REDIRECT.format(to=to, js=json.dumps(to)), encoding="utf-8")
    (out / ".nojekyll").write_text("")
    print(f"{len(projects)} mod(s), {len(huds)} HUD(s) -> {out}")


if __name__ == "__main__":
    main()
