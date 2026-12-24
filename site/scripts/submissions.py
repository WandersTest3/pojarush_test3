"""The site's bot: publishes, edits and deletes what people send from the site.

Each request is an issue the site opens, titled `[site] ...`, whose body holds one JSON block:

    {"v": 1, "root": "submissions" | "edits" | "huds", "id": "<id>", "meta": {...},
     "files": ["mod.hmod", ...], "repo": "<login>/pojarush-uploads", "commit": "<sha>"}

`files` are at the root of that commit, in a public repository of the issue's author. Every open
request is handled in one run, so one whose own run was dropped is not lost.
"""
import hashlib
import io
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import traceback
import zipfile
from datetime import datetime, timezone
from pathlib import Path, PurePosixPath

from PIL import Image

from common import (
    CONFIG, DATA, FILES_TAG, ID_RE, KEEP_DONE, REGISTRY, STATE, VERSION_RE, clean, gh, https, read_json, release_of,
    run, write_json,
)

Image.MAX_IMAGE_PIXELS = 40_000_000

MIB = 1 << 20
IMAGE_RE = r"(png|jpe?g|webp)"
ICON_TARGET = 128
FILE_RES = {
    "submissions": re.compile(rf"^(mod\.hmod|(icon|description-image|gallery-[1-5])\.{IMAGE_RE})$"),
    "edits": re.compile(rf"^(icon|description-image|gallery-[1-5])\.{IMAGE_RE}$"),
    "huds": re.compile(rf"^(controls\.json|icons\.zip|preview-[1-5]\.{IMAGE_RE})$"),
}
KEEP_NAME = {"mod.hmod", "controls.json", "icons.zip"}
LIMITS = {
    "mod.hmod": CONFIG["maxModMiB"] * MIB,
    "icon": CONFIG["maxIconMiB"] * MIB,
    "controls.json": CONFIG["maxHudJsonMiB"] * MIB,
    "icons.zip": CONFIG["maxHudZipMiB"] * MIB,
}
TITLE = "[site] "
MAX_REQUESTS = 40

REPO = os.environ["REPO"]
SITE_URL = CONFIG["siteUrl"]


class Reject(Exception):
    pass


class Request:
    def __init__(self, issue):
        self.number = issue["number"]
        self.author = issue["user"]["login"]
        m = re.search(r"```json\s*\n(.*?)\n```", issue["body"] or "", re.S)
        try:
            body = json.loads(m.group(1)) if m else None
        except (json.JSONDecodeError, RecursionError):
            body = None
        if not isinstance(body, dict) or body.get("v") != 1:
            raise Reject("The request could not be read. Send it from the site.")
        self.root = body.get("root")
        self.id = body.get("id")
        self.meta = body.get("meta")
        if self.root not in FILE_RES or not isinstance(self.meta, dict):
            raise Reject("The request could not be read. Send it from the site.")
        if not isinstance(self.id, str) or not ID_RE.match(self.id):
            raise Reject("Invalid id: use lowercase letters, digits and `_`, up to 64.")
        self.data = self.fetch(body) if body.get("files") else {}

    def fetch(self, body):
        """The request's files, as {key: (name, bytes)}, from a commit of its author's own repository."""
        repo, commit, wanted = body.get("repo"), body.get("commit"), body["files"]
        if not isinstance(repo, str) or not re.match(r"^[A-Za-z0-9-]{1,39}/[A-Za-z0-9._-]{1,100}$", repo):
            raise Reject("The request names no repository for its files.")
        if repo.split("/")[0].lower() != self.author.lower():
            raise Reject("The files must be in a repository of your own account.")
        if not isinstance(commit, str) or not re.match(r"^[0-9a-f]{40}$", commit):
            raise Reject("The request names no commit for its files.")
        if not isinstance(wanted, list) or len(wanted) > 12 or not all(isinstance(n, str) for n in wanted):
            raise Reject("The list of files could not be read.")
        try:
            tree = json.loads(gh("api", f"repos/{repo}/git/trees/{commit}"))["tree"]
        except subprocess.CalledProcessError:
            raise Reject(f"The files could not be read from `{repo}`. The repository must be public.")
        found = {e["path"]: e for e in tree if e["type"] == "blob"}
        data = {}
        for name in wanted:
            if not FILE_RES[self.root].match(name):
                raise Reject(f"`{name[:80]}` is not an accepted file.")
            key = name if name in KEEP_NAME else name.rsplit(".", 1)[0]
            if key in data:
                raise Reject(f"More than one `{key}`.")
            if name not in found:
                raise Reject(f"`{name}` did not arrive. Send it again.")
            size, limit = found[name]["size"], LIMITS.get(key, CONFIG["maxImageMiB"] * MIB)
            if size > limit:
                raise Reject(f"`{name}`: {size / MIB:.2f} MiB, more than the {limit / MIB:.0f} MiB allowed.")
            raw = gh("api", "-H", "Accept: application/vnd.github.raw", f"repos/{repo}/git/blobs/{found[name]['sha']}", text=False)
            if len(raw) != size:
                raise Reject(f"`{name}` did not arrive whole. Send it again.")
            data[key] = (name, raw)
        return data


class Result:
    """What a request did: for its author, and what is left to do once the data is saved."""

    def __init__(self, message, page, uploads=(), drop=()):
        self.message = message
        self.page = page
        self.uploads = list(uploads)
        self.drop = list(drop)


def now_iso():
    return datetime.now(timezone.utc).replace(microsecond=0).isoformat().replace("+00:00", "Z")


def owned(author, record, what):
    if author.lower() not in [o.lower() for o in record["owners"]]:
        raise Reject(f"`{what}` belongs to {', '.join(record['owners'])}.")


def file_info(name, raw):
    return {"name": name, "url": f"https://github.com/{REPO}/releases/download/{FILES_TAG}/{name}",
            "size": len(raw), "sha256": hashlib.sha256(raw).hexdigest()}


def make_like_issue(mod_id):
    """The closed issue whose hearts are the mod's likes."""
    try:
        text = gh("api", f"repos/{REPO}/issues", "-f", f"title=Likes: {mod_id}", "-f",
                  f"body=Heart reactions on this issue are the likes of {SITE_URL}mod.html?id={mod_id}. Please do not comment here.",
                  "--jq", ".number", tries=1)
        number = int(text)
        gh("api", "-X", "PATCH", f"repos/{REPO}/issues/{number}", "-f", "state=closed", "-f", "state_reason=not_planned")
    except (subprocess.CalledProcessError, ValueError):
        return None
    return number


def inspect(hmod_path, icon_path):
    proc = subprocess.run([inspector(), str(hmod_path), "--icon-out", str(icon_path)], capture_output=True, text=True)
    try:
        result = json.loads(proc.stdout)
    except json.JSONDecodeError:
        raise Reject("The .hmod could not be read.")
    if not result.get("ok"):
        raise Reject(f"Invalid .hmod: {result.get('error')}")
    return result["result"]


def inspector():
    """The program with the game's own checks, which the `Site inspector` workflow builds."""
    path = Path(os.environ.get("INSPECT") or Path(tempfile.gettempdir()) / "hmod-inspect")
    if not path.exists():
        for asset in release_assets():
            if asset["name"] == "hmod-inspect":
                path.write_bytes(gh("api", "-H", "Accept: application/octet-stream",
                                    f"repos/{REPO}/releases/assets/{asset['id']}", text=False))
                path.chmod(0o755)
                break
        else:
            raise RuntimeError("hmod-inspect is not in the release yet: run the Site inspector workflow")
    return str(path)


def release_id():
    try:
        return gh("api", f"repos/{REPO}/releases/tags/{FILES_TAG}", "--jq", ".id").strip()
    except subprocess.CalledProcessError:
        return gh("api", f"repos/{REPO}/releases", "-f", f"tag_name={FILES_TAG}", "-f", "name=Files of the mods site",
                  "-f", "body=The mods and HUDs people publish on the site. The site's bot keeps this release: do not edit it.",
                  "-F", "prerelease=true", "-f", "make_latest=false", "--jq", ".id").strip()


def release_assets():
    text = gh("api", f"repos/{REPO}/releases/{release_id()}/assets?per_page=100", "--paginate",
              "--jq", ".[] | {id, name} | @json")
    return [json.loads(line) for line in text.splitlines()]


def upload(files):
    if not files:
        return
    release_id()
    with tempfile.TemporaryDirectory() as tmp:
        paths = []
        for name, raw in files:
            path = Path(tmp) / name
            path.write_bytes(raw)
            paths.append(str(path))
        gh("release", "upload", FILES_TAG, *paths, "-R", REPO, "--clobber")


def drop(urls):
    """Deletes files nothing names any more; one that stays behind harms nobody."""
    names = {where[2] for where in map(release_of, urls) if where and where[0].lower() == REPO.lower() and where[1] == FILES_TAG}
    if not names:
        return
    try:
        for asset in release_assets():
            if asset["name"] in names:
                gh("api", "-X", "DELETE", f"repos/{REPO}/releases/assets/{asset['id']}")
    except subprocess.CalledProcessError as e:
        print(f"::warning::files not deleted: {e.stderr}")


def open_image(data, label):
    try:
        img = Image.open(io.BytesIO(data))
        img.verify()
        img = Image.open(io.BytesIO(data))
        img.load()
    except Exception:
        raise Reject(f"The {label} is not a valid PNG, JPEG or WEBP image.")
    if img.format not in ("PNG", "JPEG", "WEBP"):
        raise Reject(f"The {label} must be PNG, JPEG or WEBP.")
    return img


def save_icon(data, out):
    img = open_image(data, "icon").convert("RGBA")
    if min(img.size) < CONFIG["minIconPx"]:
        raise Reject(f"The icon is too small. Use at least {CONFIG['minIconPx']}×{CONFIG['minIconPx']} px.")
    side = max(img.size)
    if side < ICON_TARGET:
        factor = -(-ICON_TARGET // side)
        img = img.resize((img.width * factor, img.height * factor), Image.NEAREST)
    elif side > 256:
        scale = 256 / side
        size = (max(1, round(img.width * scale)), max(1, round(img.height * scale)))
        img = img.resize(size, Image.LANCZOS)
    out.parent.mkdir(parents=True, exist_ok=True)
    img.save(out, "PNG", optimize=True)


def webp_bytes(img, width):
    img = img.convert("RGBA" if img.mode in ("RGBA", "LA", "P") else "RGB")
    if img.width > width:
        img = img.resize((width, max(1, round(img.height * width / img.width))), Image.LANCZOS)
    buf = io.BytesIO()
    img.save(buf, "WEBP", quality=82, method=6)
    return buf.getvalue()


def digest(data):
    return hashlib.sha256(data).hexdigest()[:10]


def sync_files(folder, pattern, keep):
    if not folder.exists():
        return
    for f in folder.glob(pattern):
        if f.name not in keep:
            f.unlink()


def apply_media(mod_id, site_old, data, meta):
    assets = DATA / "mods" / mod_id
    old_gallery = list(site_old.get("gallery") or [])
    by_name = {Path(p).name: p for p in old_gallery}
    new_files = {}

    if "gallery" in meta:
        spec = meta["gallery"]
        if not isinstance(spec, list) or len(spec) > CONFIG["maxGalleryImages"]:
            raise Reject(f"The gallery accepts up to {CONFIG['maxGalleryImages']} images.")
        gallery = []
        for entry in spec:
            if not isinstance(entry, dict):
                raise Reject("Invalid gallery entry.")
            if "keep" in entry:
                path = by_name.get(entry["keep"])
                if not path:
                    raise Reject("A gallery image to keep does not exist anymore.")
            elif "file" in entry:
                stem = str(entry["file"]).rsplit(".", 1)[0]
                if not stem.startswith("gallery-") or stem not in data:
                    raise Reject("A gallery image is missing.")
                img = open_image(data[stem][1], "gallery image")
                if min(img.size) < 200:
                    raise Reject("Gallery images must be at least 200 px on each side.")
                raw = webp_bytes(img, 1600)
                name = f"g-{digest(raw)}.webp"
                new_files[name] = raw
                path = f"mods/{mod_id}/{name}"
            else:
                raise Reject("Invalid gallery entry.")
            if path not in gallery:
                gallery.append(path)
    else:
        gallery = old_gallery

    if "featured" in meta:
        index = meta["featured"]
        if index is None:
            featured = None
        elif isinstance(index, int) and not isinstance(index, bool) and 0 <= index < len(gallery):
            featured = gallery[index]
        else:
            raise Reject("Invalid featured gallery image.")
    else:
        featured = site_old.get("featured")
        if featured not in gallery:
            featured = None

    banner_name = None
    banner_raw = None
    if featured:
        name = Path(featured).name
        old_banner = site_old.get("banner")
        if featured == site_old.get("featured") and old_banner and re.search(r"/banner-[0-9a-f]{10}\.webp$", old_banner):
            banner_name = Path(old_banner).name
        else:
            source = new_files.get(name)
            if source is None:
                source = (DATA / featured).read_bytes()
            banner_raw = webp_bytes(open_image(source, "gallery image"), 960)
            banner_name = f"banner-{digest(banner_raw)}.webp"

    desc_rel = site_old.get("description_image")
    desc_raw = None
    if "description_image" in meta:
        spec = meta["description_image"]
        if spec is None:
            desc_rel = None
        elif isinstance(spec, dict) and spec.get("keep"):
            pass
        elif isinstance(spec, dict) and spec.get("file"):
            stem = str(spec["file"]).rsplit(".", 1)[0]
            if stem != "description-image" or stem not in data:
                raise Reject("The description image is missing.")
            img = open_image(data[stem][1], "description image")
            if min(img.size) < 100:
                raise Reject("The description image must be at least 100 px on each side.")
            desc_raw = webp_bytes(img, 1280)
            desc_rel = f"mods/{mod_id}/d-{digest(desc_raw)}.webp"
        else:
            raise Reject("Invalid description image.")

    if gallery or featured or desc_rel or new_files or "gallery" in meta or desc_raw:
        assets.mkdir(parents=True, exist_ok=True)
    for name, raw in new_files.items():
        (assets / name).write_bytes(raw)
    if banner_raw:
        (assets / banner_name).write_bytes(banner_raw)
    if desc_raw:
        (DATA / desc_rel).write_bytes(desc_raw)
    sync_files(assets, "g-*.webp", {Path(p).name for p in gallery})
    sync_files(assets, "banner*.webp", {banner_name} if banner_name else set())
    sync_files(assets, "d-*.webp", {Path(desc_rel).name} if desc_rel else set())
    return {
        "gallery": gallery,
        "featured": featured,
        "banner": f"mods/{mod_id}/{banner_name}" if banner_name else None,
        "description_image": desc_rel,
    }


def pick_categories(meta, old):
    categories = meta.get("categories")
    if isinstance(categories, list):
        return [c for c in dict.fromkeys(categories) if c in CONFIG["categories"]][: CONFIG["maxCategories"]]
    return old


def check_controls(raw):
    def refuse(_):
        raise ValueError
    try:
        data = json.loads(raw.decode("utf-8"), parse_constant=refuse)
    except (UnicodeDecodeError, ValueError, RecursionError):
        raise Reject("`controls.json` is not valid JSON.")
    if not isinstance(data, (dict, list)) or not data:
        raise Reject("`controls.json` must be a non-empty JSON object or list.")


def check_zip(raw):
    try:
        z = zipfile.ZipFile(io.BytesIO(raw))
        infos = [i for i in z.infolist() if not i.is_dir()]
    except (zipfile.BadZipFile, NotImplementedError, OSError):
        raise Reject("`icons.zip` is not a valid ZIP file.")
    if not infos:
        raise Reject("The ZIP has no images.")
    if len(infos) > 500:
        raise Reject("The ZIP has more than 500 files.")
    total = 0
    for info in infos:
        name = info.filename
        path = PurePosixPath(name)
        if name.startswith("/") or "\\" in name or ".." in path.parts or ":" in path.parts[0]:
            raise Reject(f"Unsafe path in the ZIP: `{name[:80]}`.")
        if path.suffix.lower() not in (".png", ".jpg", ".jpeg", ".webp") or path.name.startswith("."):
            raise Reject(f"The ZIP must contain only PNG, JPEG or WEBP images. Found `{name[:80]}`.")
        if info.flag_bits & 0x1:
            raise Reject("The ZIP is encrypted.")
        if info.file_size > 8 * MIB:
            raise Reject(f"`{name[:80]}` is larger than 8 MiB.")
        total += info.file_size
        if total > 60 * MIB:
            raise Reject("The ZIP expands to more than 60 MiB.")
    for info in infos:
        try:
            img = Image.open(io.BytesIO(z.read(info)))
            img.verify()
        except Exception:
            raise Reject(f"`{info.filename[:80]}` in the ZIP is not a valid image.")
        if img.format not in ("PNG", "JPEG", "WEBP"):
            raise Reject(f"`{info.filename[:80]}` in the ZIP must be PNG, JPEG or WEBP.")


def edit(req):
    reg_path = REGISTRY / f"{req.id}.json"
    existing = read_json(reg_path)
    if not existing:
        raise Reject(f"`{req.id}` does not exist.")
    owned(req.author, existing, req.id)
    meta = req.meta

    if meta.get("delete_mod") is True:
        reg_path.unlink()
        shutil.rmtree(DATA / "mods" / req.id, ignore_errors=True)
        return Result(f"{existing['name']}: deleted", SITE_URL, drop=[v["file"]["url"] for v in existing["versions"]])

    site = dict(existing.get("site", {}))
    gone = []
    if "delete_versions" in meta:
        wanted = meta["delete_versions"]
        if not isinstance(wanted, list) or not all(isinstance(x, str) for x in wanted):
            raise Reject("Invalid list of versions to delete.")
        known = {v["version"] for v in existing["versions"]}
        if not set(wanted) <= known:
            raise Reject("A version to delete does not exist.")
        if set(wanted) >= known:
            raise Reject("The only version cannot be deleted. Delete the whole mod page instead.")
        gone = [v["file"]["url"] for v in existing["versions"] if v["version"] in wanted]
        existing["versions"] = [v for v in existing["versions"] if v["version"] not in wanted]
        site["min_pojarush"] = {k: x for k, x in site.get("min_pojarush", {}).items() if k not in wanted}
    if "summary" in meta:
        existing["summary"] = clean(meta["summary"], 160, True)
        if not existing["summary"]:
            raise Reject("A short description is required.")
    if "license" in meta:
        existing["license"] = clean(meta["license"], 100, True)
        if not existing["license"]:
            raise Reject("A license is required.")
    if "source" in meta:
        if https(meta["source"]):
            existing["source"] = meta["source"]
        else:
            existing.pop("source", None)
    if "description" in meta:
        existing["description"] = clean(meta["description"], 20000)
    site["categories"] = pick_categories(meta, site.get("categories", []))
    if not site.get("like_issue"):
        like = make_like_issue(req.id)
        if like:
            site["like_issue"] = like
    if "icon" in req.data:
        save_icon(req.data["icon"][1], DATA / "mods" / req.id / "icon.png")
        site["icon_file"] = f"mods/{req.id}/icon.png"
    site.update(apply_media(req.id, site, req.data, meta))
    site["edited"] = now_iso()
    existing["site"] = site
    write_json(reg_path, existing)
    return Result(f"{existing['name']}: {'version deleted' if gone else 'saved'}", f"{SITE_URL}mod.html?id={req.id}", drop=gone)


def hud(req):
    reg_path = REGISTRY / "huds" / f"{req.id}.json"
    existing = read_json(reg_path)
    meta, data, folder = req.meta, req.data, req.id
    if existing:
        owned(req.author, existing, folder)
    assets = DATA / "huds" / folder

    if meta.get("delete") is True:
        if not existing:
            raise Reject("This HUD does not exist.")
        reg_path.unlink()
        shutil.rmtree(assets, ignore_errors=True)
        return Result(f"{existing['name']}: deleted", f"{SITE_URL}huds.html", drop=[f["url"] for f in existing["files"].values() if f])

    name = clean(meta.get("name"), 60, True)
    summary = clean(meta.get("summary"), 160, True)
    if not name:
        raise Reject("The HUD needs a name.")
    if not summary:
        raise Reject("The HUD needs a short description.")
    valid = [x["id"] for x in CONFIG["launchers"]]
    chosen = meta.get("launchers")
    if not isinstance(chosen, list) or not chosen:
        raise Reject("Select at least one launcher for this HUD.")
    if any(not isinstance(x, str) or x not in valid for x in chosen):
        raise Reject("Unknown launcher selected.")
    if "controls.json" not in data:
        raise Reject("The controls file is missing.")
    previews = sorted(k for k in data if k.startswith("preview-"))
    if not previews:
        raise Reject("A HUD image is required.")

    controls = data["controls.json"][1]
    check_controls(controls)
    icons = data.get("icons.zip", (None, None))[1]
    if icons is not None:
        check_zip(icons)

    images = []
    thumb = None
    for key in previews:
        img = open_image(data[key][1], "HUD image")
        if min(img.size) < 200:
            raise Reject("HUD images must be at least 200 px on each side.")
        raw = webp_bytes(img, 1600)
        images.append((f"p-{digest(raw)}.webp", raw))
        if thumb is None:
            small = webp_bytes(img, 800)
            thumb = (f"t-{digest(small)}.webp", small)
    if existing and {n for n, _ in images} <= {Path(x).name for x in existing.get("previews", [])}:
        raise Reject("To update a HUD you must send an updated HUD image. The image sent is the same as the current one.")
    pictures = dict([*images, thumb])
    sync_files(assets, "*", pictures)
    assets.mkdir(parents=True, exist_ok=True)
    for fname, raw in pictures.items():
        (assets / fname).write_bytes(raw)

    files = {"controls": file_info(f"{folder}-{digest(controls)}.json", controls),
             "icons": file_info(f"{folder}-{digest(icons)}-icons.zip", icons) if icons is not None else None}
    uploads = [(files["controls"]["name"], controls)] + ([(files["icons"]["name"], icons)] if icons is not None else [])
    before = 0
    old = []
    if existing:
        used = {f["url"] for f in files.values() if f}
        old = [f["url"] for f in existing["files"].values() if f and f["url"] not in used]
        before = existing.get("downloads_before", 0)
        if existing["files"]["controls"]["url"] in old:
            before += downloads(existing["files"]["controls"]["url"])
    now = now_iso()
    write_json(reg_path, {
        "id": folder,
        "name": name,
        "summary": summary,
        "description": clean(meta.get("description"), 20000),
        "owners": existing["owners"] if existing else [req.author],
        "files": files,
        "launchers": [x for x in valid if x in chosen],
        "previews": [f"huds/{folder}/{n}" for n, _ in images],
        "thumb": f"huds/{folder}/{thumb[0]}",
        **({"downloads_before": before} if before else {}),
        "created": existing["created"] if existing else now,
        "updated": now,
    })
    return Result(name, f"{SITE_URL}hud.html?id={folder}", uploads, old)


def downloads(url):
    from build_site import Downloads
    return Downloads().of(url)


def submit(req):
    meta, data = req.meta, req.data
    if "mod.hmod" not in data:
        raise Reject("The .hmod file is missing.")
    with tempfile.TemporaryDirectory() as tmp:
        hmod_bytes = data["mod.hmod"][1]
        hmod = Path(tmp) / "mod.hmod"
        hmod.write_bytes(hmod_bytes)
        icon_out = Path(tmp) / "icon.png"
        m = inspect(hmod, icon_out)
        icon_from_mod = icon_out.read_bytes() if m["icon"] and icon_out.exists() else None

    mod_id, version = m["id"], m["version"]
    if mod_id != req.id:
        raise Reject(f"The file is the mod `{mod_id}`, not `{req.id}`.")
    if not VERSION_RE.match(version):
        raise Reject(f"Version `{version}`: use only letters, digits, `.`, `-`, `_` and `+`.")
    pojarush = clean(meta.get("pojarush"), 20, True)
    if pojarush not in CONFIG["pojarushVersions"]:
        raise Reject("Choose the Pojarush_Test3 version this mod works from.")

    reg_path = REGISTRY / f"{mod_id}.json"
    existing = read_json(reg_path)
    if existing:
        owned(req.author, existing, mod_id)
        if any(v["version"] == version for v in existing["versions"]):
            raise Reject(f"Version `{version}` of `{mod_id}` is already published. Raise the version in `horizon-mod.toml`.")
    site_old = (existing or {}).get("site", {})
    name = clean(m["name"], 80, True)
    if not name:
        raise Reject("The mod has no name.")
    summary = clean(meta.get("summary"), 160, True) or (existing["summary"] if existing else clean(m["description"], 160, True))
    if not summary:
        raise Reject("A short description is required.")
    license_ = clean(meta.get("license"), 100, True) or clean(m["license"], 100, True) or (existing or {}).get("license") or "MIT"
    contact = {k: v for k, v in m["contact"].items() if https(v)}
    source = next((u for u in (meta.get("source"), contact.get("sources"), contact.get("homepage"), (existing or {}).get("source")) if https(u)), None)
    if "description" in meta:
        description = clean(meta["description"], 20000)
    else:
        description = existing.get("description", "") if existing else clean(m["description"], 20000)
    changelog = clean(meta.get("changelog"), 6000)

    icon_rel = site_old.get("icon_file")
    icon_path = DATA / "mods" / mod_id / "icon.png"
    if "icon" in data:
        save_icon(data["icon"][1], icon_path)
        icon_rel = f"mods/{mod_id}/icon.png"
    elif icon_from_mod:
        try:
            save_icon(icon_from_mod, icon_path)
            icon_rel = f"mods/{mod_id}/icon.png"
        except Reject:
            pass
    media = apply_media(mod_id, site_old, data, meta)

    info = file_info(f"{mod_id}-{version.replace('+', '_')}.hmod", hmod_bytes)
    now = now_iso()
    entry = {
        "version": version,
        "published": now[:10],
        **({"changelog": changelog} if changelog else {}),
        "api": m["api"],
        "side": m["side"] or "client",
        **({"capabilities": m["capabilities"]} if m["capabilities"] else {}),
        **({"api_level": m["api_level"]} if m["api_level"] is not None else {}),
        "game": clean(m["minecraft"], 40, True) or CONFIG["defaultGame"],
        "file": info,
    }
    like = site_old.get("like_issue") or make_like_issue(mod_id)
    write_json(reg_path, {
        "id": mod_id,
        "kind": "mod",
        "name": name,
        "summary": summary,
        "description": description,
        "authors": [clean(a, 60, True) for a in m["authors"] if clean(a, 60, True)][:20] or [req.author],
        "owners": existing["owners"] if existing else [req.author],
        "license": license_,
        **({"source": source} if source else {}),
        "versions": [entry] + (existing["versions"] if existing else []),
        "site": {
            "categories": pick_categories(meta, site_old.get("categories", [])),
            "icon_file": icon_rel,
            **media,
            **({"like_issue": like} if like else {}),
            "min_pojarush": {**site_old.get("min_pojarush", {}), version: pojarush},
            "code": bool(m["code"]),
            "contact": contact,
            "translations": {
                code: {"name": clean(tr.get("name"), 80, True), "summary": clean(tr.get("description"), 160, True)}
                for code, tr in list(m["translations"].items())[:40]
                if isinstance(tr, dict)
            },
            "created": site_old.get("created", now),
            "updated": now,
        },
    })
    return Result(f"{name} {version}", f"{SITE_URL}mod.html?id={mod_id}", [(info["name"], hmod_bytes)])


def git(*args):
    return run(["git", "-C", str(DATA), *args])


def save(message):
    git("add", "-A")
    if git("status", "--porcelain").strip():
        git("commit", "-q", "-m", message)
    for left in range(4, -1, -1):
        try:
            git("push", "-q", "origin", "HEAD:site-data")
            return
        except subprocess.CalledProcessError:
            if not left:
                raise
            git("pull", "-q", "--rebase", "origin", "site-data")


def forget_changes(start):
    git("reset", "-q", "--hard", start)
    git("clean", "-fdq")


def answer(number, text, ok):
    # People's names and texts must not notify anyone.
    text = text.replace("@", "@\u200b")
    gh("api", f"repos/{REPO}/issues/{number}/comments", "-f", f"body={text}")
    gh("api", "-X", "PATCH", f"repos/{REPO}/issues/{number}", "-f", "state=closed",
       "-f", f"state_reason={'completed' if ok else 'not_planned'}")


def handle(issue):
    number = issue["number"]
    start = git("rev-parse", "HEAD").strip()
    try:
        req = Request(issue)
        result = {"submissions": submit, "edits": edit, "huds": hud}[req.root](req)
        state = read_json(STATE, {"done": []})
        state["done"] = [n for n in state["done"] if n != number][-(KEEP_DONE - 1):] + [number]
        write_json(STATE, state)
        upload(result.uploads)
        save(f"{result.message} (#{number})")
    except Reject as e:
        forget_changes(start)
        answer(number, f"❌ Not accepted:\n\n{e}", False)
        return False
    except Exception as e:
        traceback.print_exc()
        print(getattr(e, "stderr", "") or "", file=sys.stderr)
        forget_changes(start)
        answer(number, "❌ The bot had a problem and nothing was changed. Send it again in a few minutes.", False)
        return False
    answer(number, f"✅ **{result.message}**\n\n{result.page}", True)
    drop(result.drop)
    return True


def main():
    pages = gh("api", f"repos/{REPO}/issues?state=open&sort=created&direction=asc&per_page=100", "--paginate",
               "--jq", ".[] | select(.pull_request | not) | {number, title, body, user: {login: .user.login}} | @json")
    issues = [json.loads(line) for line in pages.splitlines()]
    done = sum(handle(i) for i in [i for i in issues if i["title"].startswith(TITLE)][:MAX_REQUESTS])
    print(f"{done} request(s) published")


if __name__ == "__main__":
    main()
