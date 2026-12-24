import json
import os
import re
import subprocess
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PUBLIC = ROOT / "site" / "public"
GUIDE = ROOT / "docs" / "mods"
DATA = Path(os.environ.get("SITE_DATA", ROOT / "site-data")).resolve()
REGISTRY = DATA / "registry"
CONFIG = json.loads((PUBLIC / "config.json").read_text(encoding="utf-8"))
FILES_TAG = "site-files"
STATE = DATA / "state.json"
KEEP_DONE = 200

ID_RE = re.compile(r"^[a-z0-9_]{1,64}$")
VERSION_RE = re.compile(r"^[A-Za-z0-9._+-]{1,64}$")
CONTROL_RE = re.compile(r"[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]")


def clean(text, limit, single_line=False):
    if not isinstance(text, str):
        return ""
    text = CONTROL_RE.sub("", text.replace("\r\n", "\n").replace("\r", "\n"))
    if single_line:
        text = " ".join(text.split())
    return text.strip()[:limit]


def https(url):
    return isinstance(url, str) and re.match(r"^https://[^\s<>\"']+$", url) is not None and len(url) <= 500


def run(args, **kw):
    return subprocess.run(args, check=True, text=True, capture_output=True, **kw).stdout


def gh(*args, tries=3, text=True):
    """A GitHub call, tried again when GitHub or the network fails."""
    for left in range(tries - 1, -1, -1):
        proc = subprocess.run(["gh", *args], capture_output=True, text=text)
        if proc.returncode == 0:
            return proc.stdout
        err = proc.stderr if text else proc.stderr.decode("utf-8", "replace")
        if left == 0 or re.search(r"HTTP 4(0[0134]|10|22)", err):
            raise subprocess.CalledProcessError(proc.returncode, proc.args, proc.stdout, err)
        time.sleep(2)


def read_json(path, default=None):
    return json.loads(path.read_text(encoding="utf-8")) if path.exists() else default


def write_json(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def load_projects():
    return [read_json(p) for p in sorted(REGISTRY.glob("*.json")) if p.name != "revoked.json"]


def load_huds():
    return [read_json(p) for p in sorted((REGISTRY / "huds").glob("*.json"))]


def load_revoked():
    return read_json(REGISTRY / "revoked.json", [])


def release_of(url):
    """`https://github.com/<repo>/releases/download/<tag>/<name>` as (repo, tag, name)."""
    m = re.match(r"^https://github\.com/([^/]+/[^/]+)/releases/download/([^/]+)/([^/]+)$", url or "")
    return m.groups() if m else None
