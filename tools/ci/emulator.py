#!/usr/bin/env python3
"""Runs an APK in an Android emulator and takes pictures of it (.github/workflows/emulator.yml).

    emulator.py launcher APK OUT                 every page and window of the launcher
    emulator.py game APK OUT RESOURCES           starts the game with prepared files and plays with it

It needs `adb` and an image that allows `adb root`. Only pictures and logs land in OUT.
"""
import json
import os
import re
import socket
import subprocess
import sys
import time
import xml.etree.ElementTree as ElementTree
import zipfile
from pathlib import Path

PKG = os.environ.get("POJARUSH_PACKAGE", "com.wanderstest3.pojarush")
DATA = f"/data/data/{PKG}"
GAME = f"{DATA}/files/pojarush/horizon"
OUT = Path("shots")
LANGUAGE = os.environ.get("POJARUSH_LANGUAGE", "pt-BR")
failures = []
# What a player can't do without: the test fails on these.
broken = []


# How much longer than usual to wait: an emulator that translates a phone's ARM code is slow.
PATIENCE = float(os.environ.get("POJARUSH_PATIENCE", "1"))


def adb(*args, timeout=120, binary=False):
    r = subprocess.run(["adb", *args], capture_output=True, timeout=timeout)
    return r.stdout if binary else (r.stdout + r.stderr).decode(errors="replace")


def sh(command, timeout=120):
    return adb("shell", command, timeout=timeout)


def shot(name):
    data = adb("exec-out", "screencap", "-p", binary=True)
    (OUT / f"{name}.png").write_bytes(data)
    print(f"picture {name}: {len(data)} bytes", flush=True)


def nodes():
    """Everything on the screen with a text or a description: (label, x, y)."""
    for _ in range(4):
        out = sh("uiautomator dump /sdcard/ui.xml && cat /sdcard/ui.xml")
        start = out.find("<?xml")
        if start >= 0:
            break
        time.sleep(1)
    else:
        return []
    found = []
    for n in ElementTree.fromstring(out[start:out.rfind(">") + 1]).iter("node"):
        x0, y0, x1, y1 = map(int, re.findall(r"-?\d+", n.get("bounds", "0 0 0 0")))
        for label in (n.get("text"), n.get("content-desc")):
            if label:
                found.append((label, (x0 + x1) // 2, (y0 + y1) // 2))
    return found


def tap(x, y):
    sh(f"input tap {x} {y}")
    time.sleep(1.2)


def press(label, exact=True, last=False):
    """Taps the first (or last) thing labelled [label]; False when it isn't on the screen."""
    seen = nodes()
    for text, x, y in reversed(seen) if last else seen:
        if (text == label) if exact else (label.lower() in text.lower()):
            tap(x, y)
            return True
    failures.append(f"not on the screen: {label} (there: {[t for t, _, _ in seen][:40]})")
    print(failures[-1], flush=True)
    return False


def where(label):
    """The centre of what is labelled [label], or None."""
    return next(((x, y) for text, x, y in nodes() if text == label), None)


def hold(x, y, name, seconds=3):
    """A picture taken while a finger rests on a point."""
    finger = subprocess.Popen(["adb", "shell", f"input swipe {x} {y} {x} {y} {seconds * 1000}"])
    time.sleep(1.5)
    shot(name)
    finger.wait()
    time.sleep(0.5)


def preference(name, key):
    m = re.search(rf'name="{key}"[^>]*?(?:value="([^"]*)"|>([^<]*)<)', sh(f"cat {DATA}/shared_prefs/{name}.xml"))
    return (m.group(1) or m.group(2)) if m else None


def expect(what, value, wanted):
    print(f"{'ok ' if value == wanted else 'BAD'} {what}: {value} (wanted {wanted})", flush=True)
    if value != wanted:
        failures.append(f"{what}: {value} instead of {wanted}")


def memory(label):
    """What the launcher holds, and what is left of this computer's memory."""
    held = sh(f"dumpsys meminfo {PKG} | grep -E 'TOTAL PSS|Native Heap:|Graphics:|Java Heap:'")
    free = [l.split()[1] for l in open("/proc/meminfo") if l.startswith("MemAvailable")]
    print(f"memory, {label}: " + " ".join(held.split()) + f"; computer: {int(free[0]) // 1024} MB free", flush=True)


def back():
    sh("input keyevent 4")
    time.sleep(1)


def prefs(name, **values):
    def row(k, v):
        if isinstance(v, bool):
            return f'<boolean name="{k}" value="{str(v).lower()}" />'
        if isinstance(v, int):
            return f'<int name="{k}" value="{v}" />'
        text = str(v).replace("&", "&amp;").replace("<", "&lt;").replace('"', "&quot;")
        return f'<string name="{k}">{text}</string>'
    body = "\n".join(row(k, v) for k, v in values.items())
    local = Path("/tmp/prefs.xml")
    local.write_text(f"<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n{body}\n</map>\n")
    sh(f"mkdir -p {DATA}/shared_prefs")
    adb("push", str(local), f"{DATA}/shared_prefs/{name}.xml")


def own():
    """Gives the app the files that root put in its folders."""
    user = sh(f"stat -c %u {DATA}").strip()
    sh(f"chown -R {user}:{user} {DATA}/shared_prefs {DATA}/files && chmod -R go-rwx {DATA}/files && restorecon -R {DATA}")
    sh(f"chown -R {user}:ext_data_rw /data/media/0/Android/data/{PKG}")


def install(apk):
    print(adb("install", "-r", "-g", apk, timeout=600), flush=True)
    print(sh(f"getprop ro.product.cpu.abilist; dumpsys package {PKG} | grep -m1 primaryCpuAbi"), flush=True)
    adb("root")
    time.sleep(3)
    adb("wait-for-device")
    sh(f"appops set {PKG} MANAGE_EXTERNAL_STORAGE allow")
    sh("settings put global window_animation_scale 0; settings put global transition_animation_scale 0")
    sh("settings put secure immersive_mode_confirmations confirmed")
    # Google's images: their home screen can be too slow here, and its window would be on top.
    sh("settings put global hide_error_dialogs 1")
    account = {"name": "Wanders_Test3", "microsoft": False, "ely": False}
    prefs("pojarush_accounts", list=json.dumps([account]), active="offline:wanders_test3")
    prefs("pojarush_controls", wallpaper_onboarding_done=True, language=LANGUAGE)
    prefs("pojarush_tutorial", done=True)
    prefs("pojarush_donation", button_visible=True, stage=9)
    prefs("pojarush_birthday", **{f"{k}_{y}": True for k in ("soon", "today", "late") for y in (2025, 2026, 2027)})
    prefs("pojarush_launcher", asked_notifications=True)
    skins = f"/data/media/0/Android/data/{PKG}/files/skins"
    sh(f"mkdir -p {skins}")
    adb("push", "Pojarush/src/main/assets/creator_skin.png", f"{skins}/offline_wanders_test3.png")


def start():
    sh(f"am start -W -n {PKG}/com.wanderstest3.pojarush.MainActivity")
    time.sleep(6)


def finish():
    try:
        log = adb("logcat", "-d", "-v", "threadtime", timeout=300)
    except subprocess.TimeoutExpired:
        log = ""
        failures.append("the emulator stopped answering")
    (OUT / "logcat.txt").write_text(log)
    crashes = [l for l in log.splitlines() if "FATAL EXCEPTION" in l or "Fatal signal" in l or f"ANR in {PKG}" in l]
    print("\n".join(["-- crashes --", *crashes, "-- problems --", *failures, "-- broken --", *broken]), flush=True)
    return 1 if crashes or broken else 0


def colour():
    """Red, green and blue one after the other: each stays as it was left."""
    bars = {t: y for t, _, y in nodes() if t in ("R", "G", "B")}
    left = {}
    for channel, x, shift in (("R", 500, 16), ("G", 900, 8), ("B", 1200, 0)):
        if channel not in bars:
            failures.append(f"no bar for {channel}")
            return
        tap(x, bars[channel])
        time.sleep(1)
        value = int(preference("pojarush_controls", "accent_color") or 0) & 0xFFFFFF
        for other, (bits, was) in left.items():
            expect(f"{other} after {channel}", value >> bits & 255, was)
        left[channel] = (shift, value >> shift & 255)
    print("picked:", left, flush=True)
    shot("52-colour-picked")


def put_mod(name, needs):
    """A content mod in the game's folder, as one installed by hand."""
    path = Path(f"/tmp/{name}.hmod")
    with zipfile.ZipFile(path, "w") as z:
        z.writestr("horizon-mod.toml", f'id = "{name}"\nname = "{name.title()}"\nversion = "1.0.0"\napi = "0.2"\n'
                   f'authors = ["Test"]\ndescription = "A mod for the test."\ncapabilities = ["registries"]\n[dependencies]\n{needs} = ">=1.0"\n')
        z.writestr(f"data/{name}/recipe/none.json", "{}")
    sh(f"mkdir -p {GAME_PUBLIC}/mods")
    adb("push", str(path), f"{GAME_PUBLIC}/mods/{name}.hmod")
    sh("chown -R media_rw:media_rw /data/media/0/Pojarush_Test3")


def put_mods(variable):
    """Installs the mods in the folder that an environment variable names, if it is there."""
    folder = os.environ.get(variable)
    if folder:
        sh(f"mkdir -p {GAME_PUBLIC}/mods")
        for f in sorted(Path(folder).glob("*.hmod")):
            adb("push", str(f), f"{GAME_PUBLIC}/mods/{f.name}")
        sh("chown -R media_rw:media_rw /data/media/0/Pojarush_Test3")


def installed_mods():
    return sorted(sh(f"ls {GAME_PUBLIC}/mods").split())


def compile_a_mod(name):
    """A native mod of Horizon's catalog, compiled on the phone by the button on its row."""
    press("Pacotes", exact=False)
    time.sleep(2)
    press("Mods")
    press("Baixar")
    time.sleep(3)
    press("Horizon")
    time.sleep(8)
    press("Pesquisar")
    sh(f"input text {name}")
    time.sleep(3)
    if "mInputShown=true" in sh("dumpsys input_method"):
        back()
    shot("60-compile-search")
    press("Compilar")
    time.sleep(2)
    shot("61-compile-question")
    press("Compilar", last=True)
    began = time.time()
    shown = 0
    log = f"cat {DATA}/files/pojarush/compiler/last-build.log"
    while time.time() - began < 45 * 60 * PATIENCE:
        time.sleep(20)
        texts = [t for t, _, _ in nodes()]
        if any(f.lower().startswith(name.lower()) for f in installed_mods()):
            break
        if any(t.startswith("Não foi possível compilar") for t in texts):
            break
        if time.time() - began > shown * 120:
            shown += 1
            print(f"compile, {time.time() - began:.0f} s: {[t for t in texts if 'ompil' in t or 'Baixando' in t or 'Descompactando' in t or 'Instalando' in t]}", flush=True)
            shot(f"62-compiling-{shown}")
    shot("63-compiled")
    built = [f for f in installed_mods() if f.lower().startswith(name.lower())]
    print(f"{'ok ' if built else 'BAD'} compiled on the phone after {time.time() - began:.0f} s: {built}", flush=True)
    print(sh(log)[-6000:], flush=True)
    if not built:
        broken.append(f"{name} was not compiled: {[t for t, _, _ in nodes()][:30]}")
    print(sh(f"du -sm {DATA}/files/pojarush/compiler"), flush=True)


# The steps of the tutorial that a tap on the lit option ends.
TAPS = {3: "Controles", 6: "Pacotes", 8: "Shaders", 9: "Baixar", 11: "Gráficos", 15: "Interface", 18: "Jogar"}
STEPS = 20


def tutorial():
    """The guided tour, from its first step to the last."""
    def step(seen):
        return next((int(t.split("/")[0]) for t, _, _ in seen if re.fullmatch(rf"\d+/{STEPS}", t)), None)

    # This version shows it to who had the launcher set up already.
    sh(f"am force-stop {PKG}; rm -f {DATA}/shared_prefs/pojarush_tutorial.xml")
    own()
    start()
    for wanted in range(1, STEPS + 1):
        seen = nodes()
        if step(seen) != wanted:
            broken.append(f"tutorial: at step {step(seen)} instead of {wanted}")
            shot(f"60-tutorial-lost-at-{wanted}")
            return
        shot(f"60-tutorial-{wanted:02}")
        if wanted == 3:
            # Nothing but the lit option answers, nor does the back button.
            other = next((x, y) for t, x, y in seen if t == "Interface")
            tap(*other)
            back()
            expect("the tutorial holds the rest back", step(nodes()), 3)
            shot("61-tutorial-held")
        if wanted in TAPS:
            for text, x, y in seen:
                if text == TAPS[wanted]:
                    tap(x, y)
                    time.sleep(1.5)
                    if step(nodes()) != wanted:
                        break
        else:
            press("Concluir" if wanted == STEPS else "Próximo")
            time.sleep(1)
    expect("the tutorial is over", step(nodes()), None)
    expect("it stays over", preference("pojarush_tutorial", "done"), "true")
    press("Reportar problema")
    time.sleep(2)
    shot("62-report-notice")
    expect("the report's notice", any("LEIA ANTES DE ENVIAR" in t for t, _, _ in nodes()), True)
    back()
    # With the day's reports sent.
    now = int(sh("date +%s").strip()) * 1000
    sh(f"am force-stop {PKG}")
    prefs("pojarush_reports", sent=f"{now - 3600000},{now - 1800000}")
    own()
    start()
    press("Reportar problema")
    time.sleep(2)
    shot("63-report-limit")
    expect("the day's limit", any("Você já enviou os seus 2 reportes" in t for t, _, _ in nodes()), True)
    back()


def launcher(apk):
    install(apk)
    put_mod("alpha", "beta")
    local = Path("/tmp/fake")
    local.mkdir(exist_ok=True)
    (local / "horizon-resources.json").write_text("{}")
    (local / "horizon-prepare.json").write_text('{"output_version": 5}')
    folder = f"{GAME}/prepare/.local/horizon-client/26.3"
    sh(f"mkdir -p {folder}")
    for f in local.iterdir():
        adb("push", str(f), f"{folder}/{f.name}")
    # The last game ended with an error nobody saw yet.
    home = f"{GAME}/home"
    sh(f"mkdir -p {home}")
    sh(f"echo 1 > {home}/running; echo 1 > {home}/exit-code; echo 'Mod alpha needs beta >=1.0' > {home}/exit-reason")
    own()
    start()
    shot("00-after-a-crash")
    press("Tenho tudo sob controle")
    shot("01-play")
    # What the launcher costs while it is only being looked at.
    sh(f"dumpsys gfxinfo {PKG} reset")
    print(sh(f"top -b -d 8 -n 2 -p {sh(f'pidof {PKG}').strip()} | tail -1"), flush=True)
    print(sh(f"dumpsys gfxinfo {PKG} | grep -E 'Total frames|Janky|50th|90th'; dumpsys meminfo {PKG} | grep -E 'TOTAL|Native Heap|Dalvik Heap|Graphics'"), flush=True)
    hold(700, 560, "01-play-crouched")
    for page in ("Info", "Contas", "Logs", "Reportar problema", "Doação", "Baixar novamente/Consertar"):
        if press(page):
            time.sleep(1.5)
            shot("02-" + re.sub(r"\W+", "_", page))
            if page == "Info" and press("Licenças de terceiros"):
                time.sleep(2)
                shot("03-licenses")
                back()
            back()
    for n, page in enumerate(("Controles", "Mouse", "Pacotes", "Gráficos", "Editor NBT", "Música", "Interface", "Outros")):
        if press(page, exact=False):
            time.sleep(2)
            shot(f"1{n}-{page}")
            if page == "Controles" and press("Exportar"):
                time.sleep(1.5)
                time.sleep(3)
                shot("30-export")
                there = [text for text, _, _ in nodes()]
                for name in ("Pojarush", "Zalith", "PojavLauncher", "Fold Craft", "DroidBridge", "Continuar"):
                    if not any(name in text for text in there):
                        failures.append(f"the export window hides {name}")
                press("Continuar")
                shot("32-export-icons")
                press("Sim")
                time.sleep(3)
                shot("33-export-save")
                press("SAVE") or press("Save") or press("Salvar")
                time.sleep(3)
                print(sh("ls -la /sdcard/Download /sdcard/Documents; cd /sdcard/Download && for f in *.zip; do unzip -l \"$f\"; done"), flush=True)
            if page == "Pacotes":
                press("Apagar")
                shot("38-delete-a-mod")
                press("Cancelar")
                expect("mods after Cancel", installed_mods(), ["alpha.hmod"])
                press("Apagar")
                press("Apagar", last=True)
                expect("mods after deleting", installed_mods(), [])
                press("Baixar")
                time.sleep(4)
                shot("40-pojarush-mods")
                press("Horizon")
                time.sleep(6)
                shot("41-horizon-mods")
                memory("the catalog")
                for _ in range(3):
                    sh("input swipe 1400 900 1400 150 250")
                    time.sleep(1)
                shot("42-horizon-mods-more")
                memory("the catalog, scrolled")
                press("Voltar ao topo")
                time.sleep(2)
                shot("43-horizon-mods-top")
                press("Próxima")
                time.sleep(3)
                shot("44-horizon-mods-page-2")
                expect("page 2", any(t.startswith("Página 2 de") for t, _, _ in nodes()), True)
                continue
            if page == "Interface":
                at = where("85%")
                if at:
                    tap(*at)
                    sh("input text 95")
                    time.sleep(1)
                    shot("50-typed-size")
                    press("OK")
                    time.sleep(1)
                    expect("typed font size", preference("pojarush_controls", "font_scale"), "0.95")
                sh("input swipe 2100 900 2100 200 500")
                time.sleep(1)
                at = next(((x, y) for text, x, y in nodes() if text.startswith("#")), None)
                if at:
                    tap(*at)
                for _ in range(2):
                    sh("input swipe 2100 900 2100 250 500")
                    time.sleep(1)
                shot("51-colour")
                colour()
            sh("input swipe 2100 900 2100 200 500")
            time.sleep(1.5)
            shot(f"1{n}-{page}-more")
            memory(page)
    tutorial()
    if os.environ.get("POJARUSH_COMPILE"):
        compile_a_mod(os.environ["POJARUSH_COMPILE"])
    return finish()


class Game:
    """The running game's control socket (crates/horizon-client/src/control.rs), over adb."""

    def __init__(self, endpoint, wait=240):
        until = time.time() + wait * PATIENCE
        while True:
            text = sh(f"cat {endpoint} 2>/dev/null").strip()
            if text.startswith("{"):
                break
            if time.time() > until:
                raise RuntimeError("the game did not open its control socket")
            time.sleep(2)
        end = json.loads(text)
        adb("forward", "tcp:47000", f"tcp:{end['port']}")
        self.socket = socket.create_connection(("127.0.0.1", 47000), timeout=300 * PATIENCE)
        self.lines = self.socket.makefile("r")
        self.socket.sendall(f"auth {end['token']}\n".encode())
        self.lines.readline()

    @classmethod
    def watched(cls):
        """The socket that `agentControl` opens in a player's own game. `--control-socket` would make
        the window an agent's, whose mouse the game takes without asking the system."""
        self = cls.__new__(cls)
        path = f"{DATA}/cache/horizon-control.sock"
        for _ in range(60):
            if path in sh(f"ls {path}"):
                break
            time.sleep(1)
        sh("setenforce 0")
        print(adb("forward", "tcp:47001", f"localfilesystem:{path}").strip(), flush=True)
        self.socket = socket.create_connection(("127.0.0.1", 47001), timeout=300 * PATIENCE)
        self.lines = self.socket.makefile("r")
        return self

    def __call__(self, line):
        self.socket.sendall(f"{line}\n".encode())
        reply = self.lines.readline().strip()
        print(f"> {line}\n  {reply[:600]}", flush=True)
        return json.loads(reply) if reply else {}


def dark(name):
    """Whether a picture is (almost) all black."""
    from PIL import Image
    small = Image.open(OUT / f"{name}.png").convert("L").resize((64, 32))
    return sum(small.tobytes()) / (64 * 32) < 6


def running():
    return sh(f"pidof {PKG}:horizon").strip()


def look(name):
    shot(name)
    if not running():
        failures.append(f"{name}: the game is not running")
    elif dark(name):
        failures.append(f"{name}: the screen is black")


def lit(name, seconds=25):
    """The game draws again: a picture that isn't black, [seconds] after now at the latest."""
    seconds *= PATIENCE
    began = time.time()
    while True:
        shot(name)
        if not running():
            failures.append(f"{name}: the game is not running")
            return
        if not dark(name):
            print(f"{name}: drawn within {time.time() - began:.1f} s", flush=True)
            return
        if time.time() - began > seconds:
            failures.append(f"{name}: still black after {seconds} s")
            return
        time.sleep(0.5)


def leave(pause):
    """Out to the home screen and back, [pause] seconds at each."""
    sh("input keyevent 3")
    time.sleep(pause)
    sh(f"am start -n {PKG}/com.wanderstest3.pojarush.MainActivity")
    time.sleep(pause)


def tail():
    log = sh(f"tail -n 60 {GAME_PUBLIC}/logs/latest.log")
    print(log, flush=True)


def log_head():
    """How the game's log begins: with its time, so another for each start."""
    return sh(f"head -n 3 {GAME_PUBLIC}/logs/latest.log 2>/dev/null").strip()


def first_frame(name, limit=600, restless=False, last=""):
    """Waits for the game's first frame, with pictures of the loading screen on the way; a
    [restless] player goes out and comes back all the time. [last] is the log_head() of the
    start before this one."""
    limit *= PATIENCE
    began = time.time()
    for n in range(10_000):
        if log_head() != last and "first frame after" in sh(f"cat {GAME_PUBLIC}/logs/latest.log 2>/dev/null"):
            break
        if time.time() - began > limit:
            failures.append(f"{name}: no first frame after {limit} s")
            break
        if not running():
            failures.append(f"{name}: the game ended while it loaded")
            break
        if n < 4 or n % 8 == 0:
            look(f"{name}-loading-{n}")
        if restless and n % 8 == 4:
            leave((0.3, 1, 2.5)[n // 8 % 3])
        time.sleep(3)
    print(f"{name}: first frame after {time.time() - began:.0f} s", flush=True)
    time.sleep(6)
    look(f"{name}-title")


GAME_PUBLIC = "/data/media/0/Pojarush_Test3/horizon/game"


def labels(menu):
    return [b.get("label") for b in menu.get("widgets", [])]


def touch(play, label, wait=60, across=0.5):
    """Taps something of the game's menus by its label, [across] of its width from the left."""
    wide = max(map(int, re.findall(r"\d+", sh("wm size").splitlines()[-1])))
    until = time.time() + wait * PATIENCE
    while True:
        menu = play("ui")
        for b in menu.get("widgets", []):
            if (b.get("label") or "").startswith(label) and b["enabled"]:
                # The world's name opens the keyboard, over the buttons at the bottom.
                if "mInputShown=true" in sh("dumpsys input_method"):
                    sh("input keyevent 4")
                    time.sleep(3)
                x, y, w, h = b["bounds"]
                scale = wide / menu["gui_size"][0]
                tap(int((x + w * across) * scale), int((y + h / 2) * scale))
                # The system, busy with a software GPU, may lose a tap: again if nothing changed.
                for _ in range(5):
                    time.sleep(2)
                    if labels(play("ui")) != labels(menu):
                        return True
                sh("input keyevent 224; wm dismiss-keyguard")
                break
        if time.time() > until:
            broken.append(f"the game has no button {label}")
            return False
        time.sleep(2)


def by_hand():
    """Into a world and about it with fingers alone: the buttons walk, a drag on the screen looks."""
    play = Game.watched()
    touch(play, "Singleplayer")
    time.sleep(3)
    shot("06-worlds")
    # Without a world yet the game goes straight to making one.
    if not any((l or "").startswith("Game Mode") for l in labels(play("ui"))):
        touch(play, "Create New World")
        time.sleep(3)
    # A flat world without monsters: the player may not drown in the sea or meet a slime.
    for _ in range(4):
        if any("Peaceful" in (l or "") for l in labels(play("ui"))):
            break
        touch(play, "Difficulty")
    # Pojarush's floating button is over the middle of the tab.
    touch(play, "World", across=0.15)
    touch(play, "World Type")
    print("world type:", [l for l in labels(play("ui")) if "World Type" in (l or "")], flush=True)
    touch(play, "Create New World")
    play(f"wait-for loaded --timeout {280 * PATIENCE:.0f}")
    time.sleep(8)
    look("06-by-hand")

    fingers(play, "06-by-hand-walked")
    every_button(play)


# Android's key codes of the default layout, as the game names them.
KEY_NAMES = {29: "a", 31: "c", 32: "d", 33: "e", 47: "s", 48: "t", 51: "w", 59: "left.shift", 61: "tab",
             62: "space", 111: "escape", 113: "left.control", 131: "f1", 132: "f2", 133: "f3", 135: "f5"}
LAYOUT = "Pojarush/src/main/assets/controls/Pojarush_Default_V1.0.json"


def places():
    """Every button of the default layout with its centre on the screen."""
    wide, high = sorted(map(int, re.findall(r"\d+", sh("wm size").splitlines()[-1])), reverse=True)
    density = int(re.findall(r"\d+", sh("wm density").splitlines()[-1])[-1]) / 160

    def side(size):
        return size["dp"] * density if "dp" in size else size["fraction"] * (wide if size.get("ofWidth") else high)

    for b in json.loads(Path(LAYOUT).read_text())["buttons"]:
        w, h = side(b["width"]), side(b["height"])
        yield b, int((wide - w) * b["x"] + w / 2), int((high - h) * b["y"] + h / 2)


def every_button(play):
    """Presses each button of the default layout, one after the other, and asks the game what came."""
    def finger(at, held=200):
        sh(f"input swipe {at[0]} {at[1]} {at[0]} {at[1]} {held}", timeout=300)
        time.sleep(1.5 * PATIENCE)

    def news(after):
        return [e for e in play("input-log").get("events", []) if e["seq"] > after]

    def last():
        return max((e["seq"] for e in play("input-log").get("events", [])), default=0)

    def screen():
        return play("status").get("screen")

    def check(what, ok, saw=""):
        print(f"{'ok ' if ok else 'BAD'} button {what} {saw}", flush=True)
        if not ok:
            broken.append(f"button {what} {saw}")

    found = {}
    for b, x, y in places():
        first = (b["press"] + b["tap"] + b["toggle"] or [{}])[0]
        name = first.get("code", first.get("button", first.get("lines", first.get("t"))))
        found.setdefault((first.get("t"), name), []).append((x, y))
    key = lambda code: found[("key", code)][0]

    for (kind, value), spots in found.items():
        if kind == "key" and value in (33, 48, 111, 131) or kind in ("menu", "mouse"):
            continue
        for at in spots:
            seen = last()
            finger(at)
            events = news(seen)
            if kind == "key":
                wanted = f"key.keyboard.{KEY_NAMES[value]}"
                got = any(e.get("key") == wanted and e["action"] == "down" for e in events)
            else:
                wanted = "a wheel step"
                got = any(e.get("kind") in ("wheel", "scroll") for e in events)
            check(f"{wanted} at {at}", got, "" if got else str(events)[-400:])
            # A toggle is let go again.
            if kind == "key" and value == 59:
                finger(at)

    # The screens: opened by their button, closed by the pause button.
    for code, name in ((33, "inventory"), (48, "chat"), (111, "pause")):
        finger(key(code), 250)
        opened = screen()
        check(f"that opens {name}", opened != "playing", f"(screen {opened})")
        look(f"06-button-{name}")
        if name == "chat":
            chat_keyboard(play, check)
        if "mInputShown=true" in sh("dumpsys input_method"):
            sh("input keyevent 4")
            time.sleep(2)
        if screen() != "playing":
            finger(key(111), 250)
        check(f"that closes {name}", screen() == "playing", f"(screen {screen()})")

    # The mouse buttons, by what they do in the world: placing, picking and breaking a block.
    def holding():
        return play("status").get("held") or {}

    play("hotbar 1")
    play("give stone 8")
    time.sleep(3)
    for turn, at in enumerate(found.get(("mouse", 1), [])):
        before = holding().get("count")
        for pitch in (55, 45, 65):
            play(f"look {turn * 90} {pitch}")
            time.sleep(2)
            finger(at)
            time.sleep(2)
            if holding().get("count") != before:
                break
        check(f"mouse right at {at} places a block", holding().get("count") != before, f"(stone {before} -> {holding().get('count')})")
    for at in found.get(("mouse", 2), []):
        play("look 0 55")
        play("hotbar 9")
        time.sleep(2)
        finger(at)
        time.sleep(2)
        picked = holding().get("item")
        check(f"mouse middle at {at} picks the block", picked is not None, f"(in hand {picked})")
    for turn, at in enumerate(found.get(("mouse", 0), [])):
        play("hotbar 9")
        # Each at a block of its own: the hole of the one before is too deep to reach its end.
        play(f"look {turn * 180} 60")
        time.sleep(3)
        before = play("status").get("target")
        finger(at, 8000)
        time.sleep(3)
        after = play("status").get("target")
        check(f"mouse left at {at} breaks the block", before is not None and after != before, f"({before} -> {after})")

    # Shift in the inventory: a shift click moves the stack out of the hotbar.
    play("look 0 10")
    play("hotbar 1")
    play("give stone 8")
    time.sleep(3)
    held = holding().get("item")
    finger(key(59))
    down = play("status").get("physical_keys")
    check("shift held", "ShiftLeft" in str(down), str(down))
    finger(key(33), 250)
    menu = play("ui")
    wide = max(map(int, re.findall(r"\d+", sh("wm size").splitlines()[-1])))
    gui_wide, gui_high = menu["gui_size"]
    scale = wide / gui_wide
    look("06-button-shift")
    finger((int(((gui_wide - 176) / 2 + 16) * scale), int(((gui_high - 166) / 2 + 150) * scale)))
    finger(key(111), 250)
    after = (play("status").get("held") or {}).get("item")
    check("shift click in the inventory", held is not None and after != held, f"(in hand {held} -> {after})")
    kept = play("status").get("physical_keys")
    check("shift still held after the inventory", "ShiftLeft" in str(kept), str(kept))
    finger(key(111), 250)
    finger(key(111), 250)
    kept = play("status").get("physical_keys")
    check("shift still held after pause", screen() == "playing" and "ShiftLeft" in str(kept), f"(screen {screen()}) {kept}")
    finger(key(59))
    let_go = play("status").get("physical_keys")
    check("shift let go", "ShiftLeft" not in str(let_go), str(let_go))


def chat_keyboard(play, check):
    """The phone's keyboard, the first time a chat opens: it is up, on the view that types into the
    game, and a letter touched on it is written in the chat."""
    time.sleep(3 * PATIENCE)
    said = sh("dumpsys input_method")
    served = re.findall(r"mServedView=(\S+)", said)
    check("chat opens the keyboard", "mInputShown=true" in said, f"(served {served[:2]})")
    check("the keyboard types into the game", any("GameTextInput" in v for v in served), f"(served {served[:2]})")
    wide, high = sorted(map(int, re.findall(r"\d+", sh("wm size").splitlines()[-1])), reverse=True)
    tap(wide // 2, int(high * 0.72))
    time.sleep(3 * PATIENCE)
    look("06-button-chat-typed")
    print("chat field:", json.dumps([w for w in play("ui").get("widgets", []) if w.get("kind") == "field"])[:500], flush=True)


def fingers(play, picture):
    """Holds the forward button and drags on the screen: the player has to walk and look."""
    def player():
        s = play("status")
        return (s.get("player") or {}).get("position"), s.get("yaw")
    before = player()
    sh("input swipe 226 695 226 695 4000", timeout=300)
    time.sleep(3)
    walked = player()
    # The first motion after the game takes the pointer doesn't count, as in Minecraft.
    for _ in range(3):
        sh("input swipe 1300 500 1700 500 1500", timeout=300)
        time.sleep(1)
    looked = player()
    print(f"by hand: {before} -> {walked} -> {looked}", flush=True)
    print("input:", json.dumps(play("input-log"))[-3000:], flush=True)
    if None in (before[0], walked[0]) or before[0] == walked[0]:
        broken.append("the forward button doesn't walk")
    if walked[1] == looked[1]:
        broken.append("a drag doesn't turn the view")
    look(picture)


def poke(play, label, quiet=False, wait=0):
    """One tap on the widget whose label has [label], once it is there: a pack being compiled
    leaves the page empty for a while."""
    until = time.time() + wait * PATIENCE
    menu = play("ui")
    while time.time() < until and not any(label.lower() in (l or "").lower() for l in labels(menu)):
        time.sleep(3)
        menu = play("ui")
    wide = max(map(int, re.findall(r"\d+", sh("wm size").splitlines()[-1])))
    for b in menu.get("widgets", []):
        if label.lower() in (b.get("label") or "").lower():
            x, y, w, h = b["bounds"]
            scale = wide / menu["gui_size"][0]
            tap(int((x + w / 2) * scale), int((y + h / 2) * scale))
            return True
    if not quiet:
        broken.append(f"no {label} on the shader page: {labels(menu)}")
    return False


def shader_packs(play):
    """Each pack of POJARUSH_SHADERS, chosen and applied on the game's own page, as a player does."""
    log = f"cat {GAME_PUBLIC}/logs/latest.log"
    for name in sorted(p.stem for p in Path(os.environ.get("POJARUSH_SHADERS", "none")).glob("*.zip")):
        seen = len(sh(log).splitlines())
        play("options shader-packs")
        time.sleep(3)
        if not (poke(play, name) and poke(play, "Apply")):
            continue
        time.sleep(30 * PATIENCE)
        # The pack's own options, as PR Shaders shows them.
        if poke(play, "Shader Options", wait=120):
            until = time.time() + 240 * PATIENCE
            while time.time() < until and "Reset" not in labels(play("ui")):
                time.sleep(5)
            time.sleep(4 * PATIENCE)
            look(f"16-options-{name}")
            print(f"options of {name}: {labels(play('ui'))[:40]}", flush=True)
            poke(play, "Done", quiet=True)
            time.sleep(3)
        # Out of the pack's page and the options, to see the world through the pack.
        for _ in range(3):
            if play("status").get("screen") == "playing":
                break
            poke(play, "Done", quiet=True)
            time.sleep(3)
        play("resume")
        time.sleep(10)
        look(f"16-shader-{name}")
        play("status")
        said = sh(log).splitlines()[seen:]
        print(f"-- log, {name}: {len(said)} lines", flush=True)
        print("\n".join(l for l in said if re.search(r"(?i)shader|pack|wgpu|error|warn|panic", l))[-4000:], flush=True)
        # A pack of gbuffers programs alone has no full-screen program to count.
        drawn = any("draws with gbuffers_" in l for l in said)
        refused = [l for l in said if re.search(r"TooManyGroups|was refused|but its texture is", l) or "0 programs ()" in l and not drawn]
        print(f"{'BAD' if refused else 'ok '} shader pack {name}", flush=True)
        if refused:
            broken.append(f"shader pack {name}: {refused[0][-300:]}")


def game(apk, resources):
    install(apk)
    prefs("pojarush_controls", wallpaper_onboarding_done=True, language=LANGUAGE, virtual_mouse=False, fixed_resolution=True, fixed_width=960, fixed_height=432)
    root = f"{GAME}/prepare/.local/horizon-client"
    sh(f"mkdir -p {root}")
    print(adb("push", resources, "/data/local/tmp/res.tar", timeout=1200), flush=True)
    print(sh(f"cd {root} && tar xf /data/local/tmp/res.tar && ls | head; rm /data/local/tmp/res.tar; df -h /data", timeout=1200), flush=True)
    put_mods("POJARUSH_MODS")
    put_mod("alpha", "beta")
    packs = os.environ.get("POJARUSH_SHADERS")
    if packs:
        sh(f"mkdir -p {GAME_PUBLIC}/shaderpacks")
        for f in sorted(Path(packs).glob("*.zip")):
            adb("push", str(f), f"{GAME_PUBLIC}/shaderpacks/{f.name}")
    sh(f"echo agentControl:true > {GAME_PUBLIC}/horizon-extras.txt; chown -R media_rw:media_rw /data/media/0/Pojarush_Test3")
    own()
    start()
    if where("Close app"):
        press("Close app")
    shot("01-launcher")
    if "onboardAccessibility:false" not in sh(f"cat {GAME_PUBLIC}/options.txt"):
        broken.append("the launcher didn't write the game's settings")

    # As a player does: Play, out to the home screen and back while it loads and after.
    press("Jogar", last=True)
    time.sleep(2)
    shot("01-missing-mods")
    press("Jogar sem eles")
    # The loading screen is there from the tap on, the launcher's own at first.
    for n in range(3):
        shot(f"02-tap-{n}")
        if dark(f"02-tap-{n}"):
            failures.append(f"02-tap-{n}: the screen is black")
    look("02-start-now")
    sh("input keyevent 3")
    time.sleep(2)
    shot("02-home-while-loading")
    time.sleep(2)
    sh(f"am start -n {PKG}/com.wanderstest3.pojarush.MainActivity")
    time.sleep(1)
    look("02-start-again")
    first_frame("02-start", restless=True)
    tail()
    sh("input keyevent 3")
    time.sleep(8)
    shot("03-home")
    print("in the background:", running(), sh(f"top -b -n 1 -p {running() or 1} | tail -2"), flush=True)
    start()
    look("04-back")
    time.sleep(6)
    look("04-back-later")
    # In a hurry: the window changes hands while the game is busy with the one before.
    for n, pause in enumerate((1, 1, 1, 0, 0.3, 0.6, 1, 1.5, 0.2, 0.5, 1, 0.8)):
        leave(pause)
        if n % 3 == 2:
            lit(f"05-back-again-{n // 3}")
    sh("input keyevent 26")
    time.sleep(5)
    sh("input keyevent 224; wm dismiss-keyguard")
    time.sleep(5)
    look("06-screen-off-and-on")
    # Another theme's colours over the system: Android would start the activity again, and the game with it.
    before = running()
    sh("cmd overlay enable --user 0 com.android.theme.font.notoserifsource || true; cmd overlay enable-exclusive --user 0 --category com.android.internal.systemui.navbar.threebutton")
    time.sleep(8)
    print("overlays:", sh("cmd overlay list --user 0 android"), flush=True)
    if running() != before:
        broken.append("the game closed when the system's theme changed")
    try:
        by_hand()
    except Exception as e:
        broken.append(f"by hand: {type(e).__name__}: {e}")
    tail()

    # The game dies: the launcher has to say so and stay usable.
    sh(f"kill -9 {running()}")
    time.sleep(3)
    start()
    shot("07-after-a-crash")
    print([t for t, _, _ in nodes()][:30], flush=True)

    # A world, with the control socket.
    endpoint = f"{GAME}/control.json"
    sh(f"rm -f {endpoint}")
    args = ",".join(["--resources", f"{GAME}/prepare/.local/horizon-client/26.3", "--game-dir", "/storage/emulated/0/Pojarush_Test3/horizon/game",
                     "--home", f"{GAME}/home", "--name", "Wanders_Test3", "--control-socket", endpoint])
    extras = {
        "horizon_game_dir": "/storage/emulated/0/Pojarush_Test3/horizon/game", "horizon_home": f"{GAME}/home",
        "horizon_logs": "/storage/emulated/0/Pojarush_Test3/horizon/game", "horizon_cache": f"{GAME}/cache",
        "horizon_wasm_std": f"{GAME}/horizon-wasm-std.wasm", "horizon_graphics_api": os.environ.get("POJARUSH_GRAPHICS", "auto"),
        "horizon_skin_model": "slim", "horizon_date": "",
        "horizon_skin_path": f"/storage/emulated/0/Android/data/{PKG}/files/skins/offline_wanders_test3.png",
    }
    command = f"am start -n {PKG}/com.wanderstest3.pojarush.horizon.HorizonActivity --esal horizon_args '{args}' "
    command += " ".join(f"--es {k} '{v}'" for k, v in extras.items())
    print(sh(command), flush=True)
    try:
        play = Game(endpoint)
        play("hello")
        play("screen")
        play("click-button Continue")
        time.sleep(3)
        look("08-title")
        play("options mods")
        time.sleep(2)
        look("09-mods")
        play("key esc tap")
        play("open Test 5 creative")
        play(f"wait-for loaded --timeout {280 * PATIENCE:.0f}")
        time.sleep(5)
        look("10-world")
        play("status")
        play("move forward 3")
        look("11-moved")
        play("open-inventory")
        time.sleep(4)
        look("12-inventory")
        play("close")
        play("key f5 tap")
        time.sleep(3)
        look("13-third-person")
        play("stats")
        shader_packs(play)
        # Out of a world and back, then the game is left from the launcher's side.
        sh("input keyevent 3")
        time.sleep(6)
        start()
        time.sleep(3)
        look("13-world-again")
        # The resources load again while the player is away: they come with a new renderer.
        log = f"cat {GAME_PUBLIC}/logs/latest.log"
        before = sh(log).count("rebuilt on the same device")
        for line in ("key f3 down", "key t tap", "key f3 up"):
            play(line)
        sh("input keyevent 3")
        began = time.time()
        while sh(log).count("rebuilt on the same device") == before and time.time() - began < 240 * PATIENCE:
            time.sleep(3)
        print(f"loaded again behind the home screen after {time.time() - began:.0f} s", flush=True)
        time.sleep(5)
        start()
        lit("13-loaded-again-away", 60)
        play("quit")
        for _ in range(20):
            if not running():
                break
            time.sleep(1)
    except Exception as e:
        failures.append(f"world: {type(e).__name__}: {e}")
    time.sleep(5)
    shot("14-after-quit")
    print("still running after quitting:", running() or "no", flush=True)
    tail()

    # From the launcher once more: only what POJARUSH_MODS_LATER brings is left to compile.
    put_mods("POJARUSH_MODS_LATER")
    own()
    last = log_head()
    press("Jogar", last=True)
    time.sleep(2)
    if where("Jogar sem eles"):
        press("Jogar sem eles")
    time.sleep(3)
    first_frame("15-second-start", last=last)
    sh("input keyevent 3")
    time.sleep(3)
    tail()
    adb("pull", f"{GAME_PUBLIC}/logs", str(OUT / "logs"))
    adb("pull", f"{GAME_PUBLIC}/crash-reports", str(OUT / "crash-reports"))
    return finish()


def main():
    global OUT
    mode, apk, out = sys.argv[1:4]
    OUT = Path(out)
    OUT.mkdir(parents=True, exist_ok=True)
    adb("wait-for-device")
    sh("logcat -G 16M")
    if mode == "launcher":
        return launcher(apk)
    if mode == "game":
        return game(apk, sys.argv[4])
    raise SystemExit(__doc__)


if __name__ == "__main__":
    sys.exit(main())
