import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

API = "https://discord.com/api/v10"
AGENT = "DiscordBot (https://github.com/WandersTest3/pojarush_test3, 1.0)"
SINCE = "2027-01-01T15:00"
FILE_LIMIT = 25 * 1024 * 1024
TOTAL_LIMIT = 450 * 1024 * 1024


def get(url, token=None, raw=False):
    headers = {"User-Agent": AGENT}
    if token:
        headers["Authorization"] = "Bot " + token
    for _ in range(6):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=60) as res:
                body = res.read()
                return body if raw else json.loads(body)
        except urllib.error.HTTPError as error:
            if error.code != 429:
                raise
            time.sleep(float(error.headers.get("Retry-After", "5")) + 1)
    raise RuntimeError("rate limited")


def threads(token, guild, channel):
    found = {}
    for thread in get(f"{API}/guilds/{guild}/threads/active", token)["threads"]:
        if thread.get("parent_id") == channel:
            found[thread["id"]] = thread
    before = None
    while True:
        query = {"limit": 100}
        if before:
            query["before"] = before
        page = get(f"{API}/channels/{channel}/threads/archived/public?" + urllib.parse.urlencode(query), token)
        for thread in page["threads"]:
            found[thread["id"]] = thread
        if not page.get("has_more") or not page["threads"]:
            return list(found.values())
        before = page["threads"][-1]["thread_metadata"]["archive_timestamp"]


def messages(token, thread):
    result = []
    before = None
    while True:
        query = {"limit": 100}
        if before:
            query["before"] = before
        page = get(f"{API}/channels/{thread}/messages?" + urllib.parse.urlencode(query), token)
        result += page
        if len(page) < 100:
            return result[::-1]
        before = page[-1]["id"]


def ideas(token, guild, channel, out):
    """What people wrote in the channels for ideas, besides the forum of reports."""
    found = []
    for one in get(f"{API}/guilds/{guild}/channels", token):
        name = one["name"].lower()
        found.append({"id": one["id"], "name": one["name"], "type": one["type"]})
        if one["id"] == channel or not any(word in name for word in ("ide", "sugest", "suggest", "sugg", "feedback", "bug", "report")):
            continue
        wrote = []
        try:
            places = [(t["id"], t["name"]) for t in threads(token, guild, one["id"])] if one["type"] in (15, 16) else [(one["id"], one["name"])] if one["type"] in (0, 5) else []
            for place, title in places:
                wrote.append({"id": place, "title": title, "messages": [{"date": m["timestamp"], "text": m.get("content", ""), "bot": bool(m["author"].get("bot")), "files": len(m.get("attachments", [])),
                    "likes": sum(r["count"] for r in m.get("reactions", []))} for m in messages(token, place)]})
        except urllib.error.HTTPError as error:
            wrote.append({"error": error.code})
        found[-1]["wrote"] = wrote
    with open(os.path.join(out, "ideas.json"), "w", encoding="utf-8") as handle:
        json.dump(found, handle, ensure_ascii=False)


def main(out):
    token = os.environ.get("DISCORD_BOT_TOKEN", "").strip()
    webhook = os.environ.get("DISCORD_REPORTS_WEBHOOK", "").strip()
    if not token:
        sys.exit("The DISCORD_BOT_TOKEN secret is missing")
    if not webhook:
        sys.exit("The DISCORD_REPORTS_WEBHOOK secret is missing")
    hook = get(webhook.split("?")[0])
    guild, channel = hook["guild_id"], hook["channel_id"]
    os.makedirs(out, exist_ok=True)
    try:
        ideas(token, guild, channel, out)
    except urllib.error.HTTPError as error:
        print("ideas:", error.code)
    total = 0
    posts = empty = files = 0
    for thread in threads(token, guild, channel):
        folder = os.path.join(out, thread["id"])
        os.makedirs(folder, exist_ok=True)
        entries = []
        for message in messages(token, thread["id"]):
            attached = []
            for item in message.get("attachments", []):
                name = os.path.basename(item["filename"])
                kind = item.get("content_type") or ""
                if message["timestamp"] < SINCE or item["size"] > FILE_LIMIT or total + item["size"] > TOTAL_LIMIT:
                    attached.append({"name": name, "skipped": True})
                    continue
                saved = item["id"] + "_" + name
                with open(os.path.join(folder, saved), "wb") as handle:
                    handle.write(get(item["url"], raw=True))
                total += item["size"]
                files += 1
                attached.append({"name": saved})
            if not message.get("content") and not message.get("embeds") and not attached:
                empty += 1
            entries.append({
                "date": message["timestamp"],
                "id": message["id"],
                "from": "webhook" if message.get("webhook_id") else "bot" if message["author"].get("bot") else "person",
                "content": message.get("content", ""),
                "embeds": message.get("embeds", []),
                "attachments": attached,
            })
        with open(os.path.join(folder, "report.json"), "w", encoding="utf-8") as handle:
            json.dump({"id": thread["id"], "title": thread["name"], "tags": thread.get("applied_tags", []), "messages": entries}, handle, ensure_ascii=False)
        posts += 1
    print(f"posts={posts} files={files} empty_messages={empty}")


if __name__ == "__main__":
    try:
        main(sys.argv[1])
    except urllib.error.HTTPError as error:
        sys.exit(f"Discord answered {error.code}")
    except (urllib.error.URLError, KeyError, ValueError, RuntimeError) as error:
        sys.exit(f"Failed: {type(error).__name__}")
