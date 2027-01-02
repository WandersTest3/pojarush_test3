#!/usr/bin/env python3
"""Pojarush donors: the cards on the loading screen and the donations that unlock them.

The data lives on the `donors` branch of this repository (see backend/README.md):
config.json, donors.json, grants.json and skins/. Every command that changes it commits and
pushes that branch; run it from a clone with push access.

  python3 tools/donors.py grant PJ-XXXX-XXXX-XXXX-XXXX --brl 25
  python3 tools/donors.py add --name RussoViller --message "..." --skin skin.png --brl 67.67
  python3 tools/donors.py list
  python3 tools/donors.py remove russoviller-20261214
  python3 tools/donors.py config --api https://pojarush-backend.example.workers.dev
"""
import argparse
import datetime as dt
import hashlib
import json
import re
import secrets
import shutil
import struct
import subprocess
import sys
import tempfile
import urllib.request
from contextlib import contextmanager
from pathlib import Path

BRANCH = "donors"
BRASILIA = dt.timedelta(hours=-3)
ROOT = Path(__file__).resolve().parent.parent


def git(*args, cwd=ROOT, capture=False):
    result = subprocess.run(["git", *args], cwd=cwd, check=True, text=True, capture_output=capture)
    return result.stdout.strip() if capture else None


@contextmanager
def branch(message, push=True):
    work = Path(tempfile.mkdtemp(prefix="pojarush-donors-"))
    try:
        git("fetch", "--depth=50", "origin", BRANCH)
        git("worktree", "add", "--detach", str(work), "FETCH_HEAD")
        yield work
        git("add", "-A", cwd=work)
        if not git("status", "--porcelain", cwd=work, capture=True):
            print("Nothing changed.")
            return
        git("commit", "-m", message, cwd=work)
        if push:
            git("push", "origin", f"HEAD:{BRANCH}", cwd=work)
            print(f"Pushed to {BRANCH}.")
        else:
            print("Committed without pushing (--no-push).")
    finally:
        subprocess.run(["git", "worktree", "remove", "--force", str(work)], cwd=ROOT, check=False, capture_output=True)
        shutil.rmtree(work, ignore_errors=True)


def load(path, empty):
    return json.loads(path.read_text(encoding="utf-8")) if path.is_file() else empty


def save(path, data):
    path.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")


def normalize(launcher_id):
    text = launcher_id.upper().replace("O", "0").replace("I", "1").replace("L", "1")
    return re.sub(r"[^0-9A-Z]", "", text)


def id_hash(launcher_id):
    return hashlib.sha256(normalize(launcher_id).encode()).hexdigest()


def iso(moment):
    return moment.astimezone(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def parse_iso(text):
    return dt.datetime.fromisoformat(text.replace("Z", "+00:00"))


def add_month(moment):
    local = (moment.astimezone(dt.timezone.utc) + BRASILIA).replace(tzinfo=None)
    year, month = (local.year + 1, 1) if local.month == 12 else (local.year, local.month + 1)
    next_first = dt.date(year + (month == 12), 1 if month == 12 else month + 1, 1)
    last = (next_first - dt.timedelta(days=1)).day
    target = local.replace(year=year, month=month, day=min(local.day, last))
    return (target - BRASILIA).replace(tzinfo=dt.timezone.utc)


def usd_per_brl():
    sources = [
        ("https://open.er-api.com/v6/latest/USD", lambda d: d["rates"]["BRL"]),
        ("https://api.frankfurter.dev/v1/latest?base=USD&symbols=BRL", lambda d: d["rates"]["BRL"]),
    ]
    for url, pick in sources:
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "pojarush-donors"}), timeout=20) as r:
                return float(pick(json.load(r)))
        except Exception:
            continue
    sys.exit("Could not read the dollar rate: is there internet?")


def amounts(args):
    rate = usd_per_brl()
    if args.usd is not None:
        return round(args.usd, 2), round(args.usd * rate, 2), f"US$ {args.usd:.2f}"
    brl = args.brl
    print(f"1 USD = {rate:.4f} BRL: R$ {brl:.2f} = US$ {brl / rate:.2f}")
    return round(brl / rate, 2), round(brl, 2), "R$ " + f"{brl:,.2f}".replace(",", "X").replace(".", ",").replace("X", ".")


def slug(name):
    text = re.sub(r"[^a-z0-9]+", "-", name.lower()).strip("-")[:24]
    return text or "donor"


def png_size(data):
    if data[:8] != b"\x89PNG\r\n\x1a\n" or data[12:16] != b"IHDR":
        sys.exit("The skin is not a PNG.")
    return struct.unpack(">II", data[16:24])


def cmd_grant(args):
    hashed = id_hash(args.launcher_id)
    usd, brl, text = amounts(args)
    grant = {
        "id": "g-" + dt.datetime.now(dt.timezone.utc).strftime("%Y%m%d") + "-" + secrets.token_hex(3),
        "hash": hashed,
        "amountUsd": usd,
        "amountBrl": brl,
        "amount": text,
        "granted": iso(dt.datetime.now(dt.timezone.utc)),
        "claimed": None,
    }
    if args.note:
        grant["note"] = args.note
    with branch(f"Grant a donation card ({grant['id']})", push=not args.no_push) as work:
        path = work / "grants.json"
        data = load(path, {"grants": []})
        data.setdefault("grants", []).append(grant)
        save(path, data)
    print(f"Grant {grant['id']}: {text} (US$ {usd:.2f}) for {args.launcher_id}. Its launcher shows the thank-you screen on its next start.")


def cmd_add(args):
    skin = Path(args.skin).read_bytes()
    width, height = png_size(skin)
    if width not in (64, 128, 256) or height not in (width, width // 2):
        sys.exit("The skin must be 64x64 or 64x32 (or the same shape, 128 or 256 wide).")
    message = " ".join(args.message.split())
    if not 1 <= len(message) <= 32:
        sys.exit("The message has 1 to 32 characters.")
    usd, brl, text = amounts(args)
    start = parse_iso(args.start) if args.start else dt.datetime.now(dt.timezone.utc).replace(microsecond=0)
    day = iso(start)[:10].replace("-", "")
    entry_id = f"{slug(args.name)}-{day}"
    skin_path = f"skins/{entry_id}.png"
    entry = {
        "id": entry_id,
        "grant": "",
        "name": args.name[:16],
        "message": message,
        "amountUsd": usd,
        "amountBrl": brl,
        "amount": text,
        "skin": skin_path,
        "slim": args.slim,
        "start": iso(start),
        "end": iso(add_month(start)),
    }
    with branch(f"Donor card: {entry['name']}", push=not args.no_push) as work:
        (work / "skins").mkdir(exist_ok=True)
        (work / skin_path).write_bytes(skin)
        path = work / "donors.json"
        data = load(path, {"donors": []})
        data["donors"] = [d for d in data.get("donors", []) if d.get("id") != entry_id] + [entry]
        save(path, data)
    print(f"{entry['name']}: {text} (US$ {usd:.2f}), from {entry['start']} until {entry['end']}.")


def cmd_remove(args):
    with branch(f"Remove donor card {args.entry}", push=not args.no_push) as work:
        path = work / "donors.json"
        data = load(path, {"donors": []})
        keep = [d for d in data.get("donors", []) if d.get("id") != args.entry]
        if len(keep) == len(data.get("donors", [])):
            sys.exit(f"No card {args.entry}.")
        for gone in data["donors"]:
            if gone.get("id") == args.entry and gone.get("skin"):
                (work / gone["skin"]).unlink(missing_ok=True)
        data["donors"] = keep
        save(path, data)


def cmd_config(args):
    with branch("Backend address", push=not args.no_push) as work:
        path = work / "config.json"
        data = load(path, {})
        data["api"] = args.api.rstrip("/")
        save(path, data)


def cmd_list(args):
    git("fetch", "--depth=50", "origin", BRANCH)
    def show(name):
        try:
            return json.loads(git("show", f"FETCH_HEAD:{name}", capture=True))
        except subprocess.CalledProcessError:
            return {}
    now = dt.datetime.now(dt.timezone.utc)
    print("Backend:", show("config.json").get("api") or "(not set)")
    print("Cards:")
    for d in show("donors.json").get("donors", []):
        state = "active" if parse_iso(d["start"]) <= now < parse_iso(d["end"]) else "expired" if now >= parse_iso(d["end"]) else "waiting"
        print(f"  {d['id']}: {d['name']} \"{d['message']}\" US$ {d.get('amountUsd', 0):.2f} ({state} until {d['end']})")
    print("Grants:")
    for g in show("grants.json").get("grants", []):
        state = f"published {g['claimed']}" if g.get("claimed") else "waiting for the donor"
        print(f"  {g['id']}: {g.get('amount', '')} US$ {g.get('amountUsd', 0):.2f}, {state}{' - ' + g['note'] if g.get('note') else ''}")


def main():
    parser = argparse.ArgumentParser(description="Pojarush donors (the donors branch).")
    sub = parser.add_subparsers(dest="command", required=True)

    def money(p):
        group = p.add_mutually_exclusive_group(required=True)
        group.add_argument("--brl", type=float, help="the donation in reais, converted at today's dollar rate")
        group.add_argument("--usd", type=float, help="the donation in dollars")

    p = sub.add_parser("grant", help="unlock the thank-you screen and the card form for a launcher ID")
    p.add_argument("launcher_id")
    money(p)
    p.add_argument("--note", help="a private note (the donor's name, the payment)")
    p.add_argument("--no-push", action="store_true")
    p.set_defaults(run=cmd_grant)

    p = sub.add_parser("add", help="add a card directly, without the donor's launcher")
    p.add_argument("--name", required=True)
    p.add_argument("--message", required=True)
    p.add_argument("--skin", required=True, help="a 64x64 or 64x32 PNG")
    p.add_argument("--slim", action="store_true", help="the skin has slim (Alex) arms")
    p.add_argument("--start", help="ISO time the card starts (default: now); it ends one month later")
    money(p)
    p.add_argument("--no-push", action="store_true")
    p.set_defaults(run=cmd_add)

    p = sub.add_parser("remove", help="take a card down")
    p.add_argument("entry")
    p.add_argument("--no-push", action="store_true")
    p.set_defaults(run=cmd_remove)

    p = sub.add_parser("config", help="the backend's address the launchers use")
    p.add_argument("--api", required=True)
    p.add_argument("--no-push", action="store_true")
    p.set_defaults(run=cmd_config)

    p = sub.add_parser("list", help="show the cards and the grants")
    p.set_defaults(run=cmd_list)

    args = parser.parse_args()
    args.run(args)


if __name__ == "__main__":
    main()
