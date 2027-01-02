"""Posts each text of a file as the bot in its forum post, once: {"<post id>": "<text>"}."""
import json, os, sys, time, urllib.error, urllib.request

API = "https://discord.com/api/v10"
HEADERS = {
    "authorization": "Bot " + os.environ["DISCORD_BOT_TOKEN"],
    "user-agent": "DiscordBot (https://github.com/WandersTest3/Pojarush_Test3, 1.0)",
    "content-type": "application/json",
}


def call(method, path, body=None):
    data = json.dumps(body).encode() if body is not None else None
    for _ in range(5):
        request = urllib.request.Request(API + path, data=data, headers=HEADERS, method=method)
        try:
            with urllib.request.urlopen(request, timeout=30) as answer:
                return json.load(answer)
        except urllib.error.HTTPError as error:
            if error.code != 429:
                raise SystemExit(f"{method} {path.split('?')[0]}: HTTP {error.code} {error.read()[:200]!r}")
            time.sleep(float(json.load(error).get("retry_after", 2)) + 0.5)
    raise SystemExit("Discord is busy")


me = call("GET", "/users/@me")["id"]
sent = skipped = 0
for post, text in json.load(open(sys.argv[1], encoding="utf-8")).items():
    said = "!" + text
    known = call("GET", f"/channels/{post}/messages?limit=100")
    if any(m["author"]["id"] == me and m["content"] == said for m in known):
        skipped += 1
        continue
    call("POST", f"/channels/{post}/messages", {"content": said, "allowed_mentions": {"parse": []}})
    sent += 1
    time.sleep(1)
print(f"sent {sent}, already there {skipped}")
