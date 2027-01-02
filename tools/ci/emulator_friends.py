#!/usr/bin/env python3
"""The lobby in the launcher on an emulator, with friends that come through Terracotta itself.

    emulator_friends.py <apk> <shots>

The friends are a second Terracotta on the same phone and this program, which speaks the lobby's words (docs/friends.md)."""
import base64
import hashlib
import io
import json
import re
import socket
import struct
import subprocess
import sys
import threading
import time
from pathlib import Path

from PIL import Image

import emulator
from emulator import DATA, GAME_PUBLIC, PKG, adb, broken, failures, finish, install, own, press, prefs, sh, shot, start, where

GREETING = b"POJARUSH-LOBBY/1\n"
SAID = f"{DATA}/cache/friends/state.json"


def skin(colour):
    image = Image.open("Pojarush/src/main/assets/creator_skin.png").convert("RGBA")
    tint = Image.new("RGBA", image.size, colour)
    mixed = Image.blend(image, tint, 0.45)
    mixed.putalpha(image.getchannel("A"))
    out = io.BytesIO()
    mixed.save(out, "PNG")
    return out.getvalue()


def cape():
    out = io.BytesIO()
    Image.new("RGBA", (64, 32), (255, 140, 0, 255)).save(out, "PNG")
    return out.getvalue()


def name_of(png):
    return hashlib.sha256(png).hexdigest()[:40]


class Terracotta:
    """Another player's Terracotta, beside the launcher's own."""

    def __init__(self, name):
        library = sh(f"ls {DATA}/files/pojarush/terracotta/*/libterracotta.so").split()[0]
        sh(f"mkdir -p /data/local/tmp/{name}; cp {DATA}/files/pojarush/terracotta/data/terracotta.jar /data/local/tmp/{name}/t.jar; chmod 444 /data/local/tmp/{name}/t.jar")
        command = f"CLASSPATH=/data/local/tmp/{name}/t.jar /system/bin/app_process64 /system/bin com.wanderstest3.terracotta.Main {library} /data/local/tmp/{name}"
        self.process = subprocess.Popen(["adb", "shell", command], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
        self.joining = ""
        self.read()

    def read(self):
        for line in self.process.stdout:
            if line.startswith(">"):
                return line[1:].strip()
        raise RuntimeError("the other Terracotta ended")

    def ask(self, what):
        self.joining = what if what.startswith("join") else self.joining
        self.process.stdin.write(what + "\n")
        self.process.stdin.flush()
        return self.read()

    def until(self, wanted, seconds=180):
        end = time.time() + seconds
        while time.time() < end:
            said = json.loads(self.ask("state"))
            if said["state"] == wanted:
                return said
            if said["state"] == "exception":
                # A room that was just made takes its time to be found.
                if said.get("type") != 0 or not self.joining:
                    raise RuntimeError(f"the other Terracotta: {said}")
                print("again:", said, flush=True)
                self.ask("stop")
                self.ask(self.joining)
            time.sleep(1)
        raise RuntimeError(f"the other Terracotta never was {wanted}: {said}")


class Friend:
    """A launcher in the lobby."""

    def __init__(self, port, name, launcher, opening, colour, slim=False, caped=False):
        self.socket = socket.create_connection(("127.0.0.1", port), timeout=60)
        self.file = self.socket.makefile("rb")
        self.socket.sendall(GREETING)
        if self.file.read(len(GREETING)) != GREETING:
            raise RuntimeError("the lobby did not greet")
        self.heard = []
        looks = skin(colour)
        card = {"id": hashlib.sha256(name.encode()).hexdigest()[:32], "name": name, "launcher": launcher, "opening": opening, "slim": slim, "skin": name_of(looks)}
        self.say({"texture": name_of(looks), "png": base64.b64encode(looks).decode()})
        if caped:
            card["cape"] = name_of(cape())
            self.say({"texture": card["cape"], "png": base64.b64encode(cape()).decode()})
        self.say({"me": card})
        threading.Thread(target=self.listen, daemon=True).start()

    def say(self, what):
        self.socket.sendall((json.dumps(what) + "\n").encode())

    def listen(self):
        try:
            for line in self.file:
                said = json.loads(line)
                if said:
                    self.heard.append(said)
                self.say({})
        except OSError:
            pass


def state():
    text = sh(f"cat {SAID} 2>/dev/null").strip()
    return json.loads(text) if text.startswith("{") else {}


def until(what, check, seconds=120):
    end = time.time() + seconds
    while time.time() < end:
        now = state()
        if check(now):
            return now
        time.sleep(1)
    broken.append(f"{what}: {json.dumps(now)[:600]}")
    return now


def film(name, seconds):
    return subprocess.Popen(["adb", "shell", f"screenrecord --bit-rate 12000000 --time-limit {seconds} /data/local/tmp/{name}.mp4"])


def films(name, process):
    process.wait(timeout=90)
    adb("pull", f"/data/local/tmp/{name}.mp4", str(emulator.OUT / f"{name}.mp4"))


def order(**what):
    """What the launcher's own processes ask the lobby's."""
    sh(f"am start-foreground-service -n {PKG}/.multiplayer.FriendsService --es do '{json.dumps(what)}'")


def hosting():
    press("Amigos")
    time.sleep(2)
    shot("01-friends")
    press("Criar sala")
    now = until("the room", lambda s: s.get("kind") == "HOSTING", 240)
    time.sleep(2)
    shot("02-alone")
    room = now.get("room", "")
    print("room:", room, flush=True)
    other = Terracotta("guest")
    print("join:", other.ask(f"join\t{room}\tSteve"), flush=True)
    address = other.until("guest-ok")["url"]
    port = int(address.partition(":")[2] or 25565)
    adb("forward", "tcp:48000", f"tcp:{port}")
    began = film("03-first", 8)
    time.sleep(1)
    first = Friend(48000, "Russo", "cryogenic", "mlg", (40, 120, 255, 255), caped=True)
    films("03-first", began)
    shot("04-two")
    began = film("05-second", 12)
    time.sleep(1)
    second = Friend(48000, "Alex_Cave", "pojarush", "cave", (255, 60, 60, 255), slim=True)
    films("05-second", began)
    shot("06-three")
    more = [Friend(48000, f"Friend{i}", ("cryogenic_pc", "pojarush", "")[i % 3], "", c) for i, c in enumerate(((60, 255, 60, 255), (255, 255, 60, 255), (200, 60, 255, 255)))]
    time.sleep(4)
    shot("07-six")
    until("everybody is in", lambda s: len(s.get("members", [])) == 6)
    if not first.heard or len(first.heard[-1].get("members", [])) != 6:
        broken.append(f"the first friend sees {first.heard[-1:]}")
    # A world opens: what goes through the room reaches it.
    log = f"{GAME_PUBLIC}/logs/latest.log"
    sh(f"mkdir -p {GAME_PUBLIC}/logs; echo '[10:00:00] [Server thread/INFO]: Published LAN server on port 25570' > {log}")
    world = subprocess.Popen(["adb", "shell", "toybox nc -L -p 25570 cat"])
    order(do="playing", log=f"/storage/emulated/0{log[len('/data/media/0'):]}", game="Rust 26.4.1")
    now = until("the world is open", lambda s: s.get("world", {}).get("open"), 30)
    time.sleep(1)
    shot("08-world")
    with socket.create_connection(("127.0.0.1", 48000), timeout=30) as player:
        player.sendall(b"\x10\x00hello")
        answer = player.recv(64)
        print("through the room:", answer, flush=True)
        if answer != b"\x10\x00hello":
            broken.append(f"the world through the room answered {answer}")
    print("guests hear of it:", first.heard[-1].get("world"), flush=True)
    world.kill()
    sh("pkill -f 25570")
    for friend in more + [second]:
        friend.socket.close()
    until("they left", lambda s: len(s.get("members", [])) == 2, 40)
    time.sleep(1)
    shot("09-left")
    press("Sair", exact=False)
    time.sleep(3)
    shot("10-over")
    print("processes:", sh(f"ps -A | grep -E 'pojarush|app_process'"), flush=True)
    other.process.kill()


def host(listening):
    """A launcher's own room, as the one that is the host there."""
    members = [{"id": "ab" * 16, "name": "Russo", "launcher": "cryogenic", "opening": "", "slim": False, "skin": name_of(skin((40, 120, 255, 255))), "cape": "", "host": True, "playing": True}]

    def serve(client):
        first = client.recv(1, socket.MSG_PEEK)
        if first == b"\xfe":
            client.sendall(b"\xff\x00\x00")
            return client.close()
        file = client.makefile("rb")
        if file.read(len(GREETING)) != GREETING:
            return client.close()
        client.sendall(GREETING)
        looks = skin((40, 120, 255, 255))
        client.sendall((json.dumps({"texture": name_of(looks), "png": base64.b64encode(looks).decode()}) + "\n").encode())
        for line in file:
            said = json.loads(line)
            if "me" in said:
                members[1:] = [said["me"]]
                print("came:", {k: v for k, v in said["me"].items()}, flush=True)
                client.sendall((json.dumps({"members": members, "world": {"open": True, "game": "Rust 26.4.1"}}) + "\n").encode())
            else:
                client.sendall(b"{}\n")

    while True:
        client, _ = listening.accept()
        threading.Thread(target=serve, args=(client,), daemon=True).start()


def joining():
    if state().get("kind") != "OFF":
        # The first part stopped half way.
        order(do="leave")
        time.sleep(3)
    listening = socket.create_server(("127.0.0.1", 49000))
    threading.Thread(target=host, args=(listening,), daemon=True).start()
    adb("reverse", "tcp:49000", "tcp:49000")
    other = Terracotta("host")
    print("host:", other.ask("host\tRusso"), flush=True)
    for _ in range(20):
        sh("echo -n '[MOTD]Russo[/MOTD][AD]49000[/AD]' | toybox nc -u -w 1 -q 1 127.0.0.1 4445")
        if json.loads(other.ask("state"))["state"] != "host-scanning":
            break
    room = other.until("host-ok")["room"]
    print("their room:", room, flush=True)
    press("Amigos")
    time.sleep(2)
    at = where("U/XXXX-XXXX-XXXX-XXXX")
    if at:
        emulator.tap(*at)
    time.sleep(1)
    sh(f"input text '{room}'")
    time.sleep(1)
    shot("20-code")
    press("Entrar")
    until("in their room", lambda s: s.get("kind") == "JOINED" and len(s.get("members", [])) == 2, 240)
    time.sleep(3)
    shot("21-joined")
    print("state:", state(), flush=True)
    other.process.kill()
    time.sleep(40)
    shot("22-their-room-ended")


def main():
    emulator.OUT = Path(sys.argv[2])
    emulator.OUT.mkdir(parents=True, exist_ok=True)
    adb("wait-for-device")
    sh("logcat -G 16M")
    install(sys.argv[1])
    prefs("pojarush_controls", wallpaper_onboarding_done=True, language=emulator.LANGUAGE, show_to_players=False)
    emulator.prepared()
    own()
    start()
    time.sleep(3)
    shot("00-home")
    for part in (hosting, joining):
        try:
            part()
        except Exception as e:
            failures.append(f"{part.__name__}: {type(e).__name__}: {e}")
            shot(f"99-{part.__name__}")
    return finish()


if __name__ == "__main__":
    sys.exit(main())
