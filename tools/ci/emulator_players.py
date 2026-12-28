#!/usr/bin/env python3
"""A server with two other players, one of Pojarush and one of Cryogenic Launcher: emulator_players.py APK OUT RESOURCES"""
import base64
import json
import os
import subprocess
import sys
import time
import urllib.request
from pathlib import Path

import emulator as e

HERE = Path(__file__).parent / "players"
ME = "Testador"
VIA = (HERE / "via").exists()


def post(path, body):
    r = urllib.request.Request("http://127.0.0.1:8099" + path, json.dumps(body).encode(), {"Content-Type": "application/json"})
    return urllib.request.urlopen(r, timeout=20).read().decode()


def blocks(play, say):
    """Blocks placed on a 1.8 server through a proxy that translates: they have to be seen."""
    play(f"connect 10.0.2.2:25568 {ME}")
    play(f"wait-for loaded --timeout {280 * e.PATIENCE:.0f}")
    time.sleep(6)
    say(f"tp {ME} 0 4 0 0 40")
    say(f"gamemode 0 {ME}")
    say(f"give {ME} minecraft:stone 64")
    time.sleep(3)
    play("hotbar 1")
    for n, yaw in enumerate((0, 90, 180)):
        play(f"look {yaw} 40")
        time.sleep(1)
        e.look(f"4{n}-before")
        play("mouse right click")
        time.sleep(0.2)
        e.look(f"4{n}-now")
        time.sleep(3)
        e.look(f"4{n}-later")
        play("status")
    for x, z in ((0, 2), (0, 1), (-2, 0), (-1, 0), (-3, 0), (0, -2), (0, -1), (0, -3), (0, 3)):
        say(f"testforblock {x} 4 {z} minecraft:stone")
    time.sleep(2)


def main():
    apk, out, resources = sys.argv[1:4]
    e.OUT = Path(out)
    e.OUT.mkdir(parents=True, exist_ok=True)
    back = subprocess.Popen(["node", str(HERE / "back.mjs"), "8099"], stdout=open(e.OUT / "backend.log", "w"), stderr=subprocess.STDOUT)
    folder = Path("/tmp/server")
    folder.mkdir(exist_ok=True)
    (folder / "eula.txt").write_text("eula=true\n")
    (folder / "server.properties").write_text("online-mode=false\nlevel-type=minecraft\\:flat\ngamemode=creative\nforce-gamemode=true\nspawn-protection=0\n"
                                              "enforce-secure-profile=false\nview-distance=5\nsimulation-distance=4\nallow-flight=true\nspawn-monsters=false\nwhite-list=false\nenforce-whitelist=false\n")
    server = subprocess.Popen([os.environ["SERVER_JAVA"], "-Xmx1500m", "-jar", os.environ["SERVER_JAR"], "nogui"], cwd=folder,
                              stdin=subprocess.PIPE, stdout=open(e.OUT / "server.log", "w"), stderr=subprocess.STDOUT, text=True)

    def say(line):
        server.stdin.write(line + "\n")
        server.stdin.flush()

    for _ in range(180):
        if "Done (" in (e.OUT / "server.log").read_text():
            break
        time.sleep(1)
    say("time set noon")
    old = subprocess.Popen(["/bin/true"])
    via = subprocess.Popen(["/bin/true"])
    say_old = lambda line: None
    if VIA:
        place = Path("/tmp/server18")
        place.mkdir(exist_ok=True)
        (place / "eula.txt").write_text("eula=true\n")
        (place / "server.properties").write_text("online-mode=false\nlevel-type=FLAT\nserver-port=25566\nspawn-protection=0\ngenerate-structures=false\nspawn-monsters=false\n")
        manifest = json.load(urllib.request.urlopen("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"))
        url = next(v["url"] for v in manifest["versions"] if v["id"] == "1.8.9")
        urllib.request.urlretrieve(json.load(urllib.request.urlopen(url))["downloads"]["server"]["url"], place / "server.jar")
        old = subprocess.Popen([os.environ["JAVA_HOME_8_X64"] + "/bin/java", "-Xmx700m", "-jar", "server.jar", "nogui"], cwd=place,
                               stdin=subprocess.PIPE, stdout=open(e.OUT / "server18.log", "w"), stderr=subprocess.STDOUT, text=True)

        def say_old(line):
            old.stdin.write(line + "\n")
            old.stdin.flush()

        releases = json.load(urllib.request.urlopen("https://api.github.com/repos/ViaVersion/ViaProxy/releases/latest"))
        jar = next(a for a in releases["assets"] if a["name"].endswith(".jar") and "java8" not in a["name"].lower())
        print("proxy", jar["name"], flush=True)
        folder2 = Path("/tmp/via")
        folder2.mkdir(exist_ok=True)
        urllib.request.urlretrieve(jar["browser_download_url"], folder2 / "ViaProxy.jar")
        time.sleep(25)
        via = subprocess.Popen([os.environ["SERVER_JAVA"], "-Xmx600m", "-jar", "ViaProxy.jar", "cli", "--bind-address", "0.0.0.0:25568", "--target-address", "127.0.0.1:25566",
                                "--target-version", "1.8.x"], cwd=folder2, stdout=open(e.OUT / "via.log", "w"), stderr=subprocess.STDOUT)
    b64 = lambda name: base64.b64encode((HERE / name).read_bytes()).decode()
    friend = "PJ-AAAA-BBBB-CCCC-DDDD"
    print(post("/players/me", {"id": friend, "name": "Amigo0", "kind": "offline", "skin": b64("friend.png"), "cape": b64("cape.png"), "slim": True}))
    print(post("/players", {"names": [], "me": "Amigo0", "id": friend, "playing": True}))
    bots = []
    for name, parts in (("Amigo", "127"), ("Cryo", "255")):
        bots.append(subprocess.Popen(["engine/horizon-bots", "--server", "127.0.0.1:25565", "--bots", "1", "--behaviour", "stand", "--name", name, "--seconds", "5000",
                                      "--view-distance", "4"], env={**os.environ, "BOT_PARTS": parts}, stdout=open(e.OUT / f"bot-{name}.log", "w"), stderr=subprocess.STDOUT))

    e.install(apk)
    e.prefs("pojarush_accounts", list=json.dumps([{"name": ME, "microsoft": False, "ely": False}]), active=f"offline:{ME.lower()}")
    e.prefs("pojarush_controls", wallpaper_onboarding_done=True, language=e.LANGUAGE, show_to_players=True, virtual_mouse=False, fixed_resolution=True, fixed_width=960, fixed_height=432)
    e.sh(f"mkdir -p {e.PREPARED}")
    e.adb("push", resources, "/data/local/tmp/res.tar", timeout=1200)
    print(e.sh(f"cd {e.PREPARED} && tar xf /data/local/tmp/res.tar && ls | head; rm /data/local/tmp/res.tar", timeout=1200), flush=True)
    skins = f"/data/media/0/Android/data/{e.PKG}/files/skins"
    e.adb("push", "Pojarush/src/main/assets/creator_skin.png", f"{skins}/offline_{ME.lower()}.png")
    e.sh(f"mkdir -p {e.GAME_PUBLIC}; echo agentControl:true > {e.GAME_PUBLIC}/horizon-extras.txt; chown -R media_rw:media_rw /data/media/0/Pojarush_Test3")
    e.own()
    e.start()
    if e.where("Close app"):
        e.press("Close app")
    time.sleep(10)
    e.shot("01-launcher")
    endpoint = f"{e.GAME}/control.json"
    e.sh(f"rm -f {endpoint}")
    args = ",".join(["--resources", f"{e.PREPARED}/{e.VERSION}", "--game-dir", e.FOLDER, "--home", f"{e.GAME}/home", "--name", ME, "--control-socket", endpoint])
    extras = {"horizon_game_dir": e.FOLDER, "horizon_home": f"{e.GAME}/home", "horizon_logs": e.FOLDER, "horizon_cache": f"{e.GAME}/cache",
              "horizon_wasm_std": f"{e.GAME}/horizon-wasm-std.wasm", "horizon_graphics_api": "auto", "horizon_skin_model": "slim", "horizon_date": "",
              "horizon_skin_path": f"/storage/emulated/0/Android/data/{e.PKG}/files/skins/offline_{ME.lower()}.png"}
    command = f"am start -n {e.PKG}/com.wanderstest3.pojarush.horizon.HorizonActivity --esal horizon_args '{args}' "
    print(e.sh(command + " ".join(f"--es {k} '{v}'" for k, v in extras.items())), flush=True)
    try:
        play = e.Game(endpoint)
        play("hello")
        play("click-button Continue")
        time.sleep(3)
        e.look("08-title")
        if VIA:
            blocks(play, say_old)
            play("disconnect")
            time.sleep(4)
            play("key esc tap")
            time.sleep(2)
        print("me", post("/players", {"names": [ME, "Amigo0", "Cryo0"], "text": True}), flush=True)
        play(f"connect 10.0.2.2:25565 {ME}")
        play(f"wait-for loaded --timeout {280 * e.PATIENCE:.0f}")
        time.sleep(8)
        say(f"tp {ME} 0 -60 0 0 0")
        time.sleep(2)
        say(f"execute at {ME} run tp Amigo0 1 -60 3 180 0")
        say(f"execute at {ME} run tp Cryo0 -1 -60 3 180 0")
        time.sleep(8)
        e.look("20-friends")
        say("tp Amigo0 1 -60 3 0 0")
        time.sleep(5)
        e.look("21-friend-behind")
        play("key tab down")
        time.sleep(3)
        e.look("22-list")
        play("key tab up")
        play("key f5 tap")
        time.sleep(3)
        e.look("23-third-person")
        play("key f5 tap")
        time.sleep(3)
        e.look("24-front")
        print("me", post("/players", {"names": [ME, "Amigo0", "Cryo0"], "text": True}), flush=True)
        # Blocks placed by hand are seen at once, and stay.
        play("key f5 tap")
        play("status")
        play("quit")
        time.sleep(10)
    except Exception as error:
        e.failures.append(f"server: {type(error).__name__}: {error}")
        e.shot("29-failed")
    print("me", post("/players", {"names": [ME]}), flush=True)
    e.tail()
    e.adb("pull", f"{e.GAME_PUBLIC}/logs", str(e.OUT / "logs"))
    code = e.finish()
    for bot in bots:
        bot.kill()
    server.kill()
    old.kill()
    via.kill()
    back.kill()
    return code


if __name__ == "__main__":
    sys.exit(main())
