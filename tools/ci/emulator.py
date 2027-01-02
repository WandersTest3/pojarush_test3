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
import threading
import time
import xml.etree.ElementTree as ElementTree
import zipfile
from pathlib import Path

PKG = os.environ.get("POJARUSH_PACKAGE", "com.wanderstest3.pojarush")
DATA = f"/data/data/{PKG}"
GAME = f"{DATA}/files/pojarush/horizon"
# The Minecraft of the engine in horizon/, and where the launcher keeps what it prepared of it (RustVersion.kt).
LOCK = Path("horizon/research-lock.json")
VERSION = json.loads(LOCK.read_text())["minecraft"]["version"] if LOCK.is_file() else "26.4.1"
PREPARED = f"{GAME}/{'prepare' if VERSION == '26.3' else 'prepare-' + VERSION}/.local/horizon-client"
FORMAT = 5 if VERSION == "26.3" else 6
FOLDER = "/storage/emulated/0/Pojarush_Test3/horizon/game-" + VERSION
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


def screen():
    """The parts of what is on the screen, as Android's own accessibility services see them."""
    for _ in range(4):
        # It fails without saying so while the screen keeps changing, and what is there is from before.
        out = sh("rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml && cat /sdcard/ui.xml")
        start = out.find("<?xml")
        if start >= 0:
            break
        time.sleep(1)
    else:
        return []
    return list(ElementTree.fromstring(out[start:out.rfind(">") + 1]).iter("node"))


def written():
    """What the text fields on the screen hold."""
    return [n.get("text") for n in screen() if n.get("class") == "android.widget.EditText"]


def nodes():
    """Everything on the screen with a text or a description: (label, x, y)."""
    found = []
    for n in screen():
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
    return value == wanted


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
        if isinstance(v, float):
            return f'<float name="{k}" value="{v}" />'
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
    # The name is somebody's: this launcher doesn't tell the others that it is its own.
    prefs("pojarush_controls", wallpaper_onboarding_done=True, language=LANGUAGE, show_to_players=False)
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
    lines = log.splitlines()
    # The launcher's and the game's; uiautomator, which reads the screen, has its own.
    crashes = [l for n, l in enumerate(lines) if "Fatal signal" in l or f"ANR in {PKG}" in l
               or "FATAL EXCEPTION" in l and any(f"Process: {PKG}" in near for near in lines[n + 1:n + 4])]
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
    # The connection drops in the middle of the download, which goes on from there.
    time.sleep(6)
    sh("svc wifi disable; svc data disable")
    time.sleep(12)
    shot("62-compiling-offline")
    sh("svc wifi enable; svc data enable")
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
TAPS = {3: "Controles", 6: "Pacotes", 8: "Shaders", 10: "Gráficos", 13: "Interface", 16: "Jogar"}
STEPS = 18


def tutorial():
    """The guided tour, from its first step to the last."""
    def step(seen):
        return next((int(t.split("/")[0]) for t, _, _ in seen if re.fullmatch(rf"\d+/{STEPS}", t)), None)

    # As in a phone that never had the launcher.
    sh(f"am force-stop {PKG}")
    prefs("pojarush_tutorial", done=False)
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
    press("Reportar")
    time.sleep(2)
    press("Escolher a versão")
    time.sleep(1)
    press("Reporte geral")
    time.sleep(3)
    shot("62-report-notice")
    expect("the report's notice", any("LEIA ANTES DE ENVIAR" in t for t, _, _ in nodes()), True)
    back()
    # With the day's reports sent.
    now = int(sh("date +%s").strip()) * 1000
    sh(f"am force-stop {PKG}")
    prefs("pojarush_reports", sent_general=f"{now - 3600000},{now - 1800000},{now - 900000}")
    own()
    start()
    press("Reportar")
    time.sleep(2)
    press("Escolher a versão")
    time.sleep(1)
    press("Reporte geral")
    time.sleep(3)
    shot("63-report-limit")
    expect("the day's limit", any("Você já enviou 3 destes hoje" in t for t, _, _ in nodes()), True)
    back()


def tutorial_again():
    """From the second time on a tap anywhere goes to the next step."""
    sh(f"am force-stop {PKG}")
    prefs("pojarush_tutorial", done=False, seen=True)
    own()
    start()
    shot("64-tutorial-again")
    width, height = sorted(map(int, re.findall(r"\d+", sh("wm size"))[:2]), reverse=True)
    for wanted in range(1, STEPS + 1):
        now = next((int(t.split("/")[0]) for t, _, _ in nodes() if re.fullmatch(rf"\d+/{STEPS}", t)), None)
        if now != wanted:
            broken.append(f"tutorial again: at step {now} instead of {wanted}")
            shot(f"64-tutorial-again-lost-at-{wanted}")
            return
        tap(width // 2, height - 12)
        time.sleep(1.5)
    expect("the second tutorial is over", preference("pojarush_tutorial", "done"), "true")


def messages():
    """A message of the team, as the launcher keeps it, opens by itself and once."""
    said = "Oi! Entre no jogo, faça o erro de novo e mande as logs."
    row = {"id": "400000000000000001", "thread": "111111111111111111", "text": said, "time": int(time.time() * 1000), "mine": False}
    sh(f"am force-stop {PKG}")
    prefs("pojarush_messages", list=json.dumps([row], ensure_ascii=False))
    own()
    start()
    there = [t for t, _, _ in nodes()]
    shot("65-message")
    expect("the message is shown", said in there and "Equipe do Pojarush" in there, True)
    press("Sua resposta", exact=False)
    sh("input text feito")
    time.sleep(1)
    shot("66-message-answer")
    if "mInputShown=true" in sh("dumpsys input_method"):
        back()
    press("Fechar")
    time.sleep(1)
    expect("the message is read", (preference("pojarush_messages", "read") or "0") != "0", True)
    expect("the messages have a button", bool(press("Mensagens")), True)
    time.sleep(1)
    shot("67-messages-again")
    back()


def editor():
    """The joystick's own options: its tolerance area and its border."""
    press("Controles")
    time.sleep(1.5)
    press("Editar")
    time.sleep(4)
    shot("70-editor")
    width, height = sorted(map(int, re.findall(r"\d+", sh("wm size"))[:2]), reverse=True)
    press("+ Joystick")
    time.sleep(1.5)
    shot("71-editor-joystick")
    there = [t for t, _, _ in nodes()]
    expect("the joystick's tolerance area", any(t.startswith("Área de tolerância") for t in there), True)
    for n in range(4):
        if any(t.startswith("Cor da borda") for t, _, _ in nodes()):
            break
        sh(f"input swipe {int(width * 0.85)} {int(height * 0.8)} {int(width * 0.85)} {int(height * 0.3)} 400")
        time.sleep(1)
    shot("72-editor-border")
    expect("the joystick's border colour", any(t.startswith("Cor da borda") for t, _, _ in nodes()), True)
    back()
    time.sleep(1)


def prepared():
    """As if the game's files were there already."""
    local = Path("/tmp/fake")
    local.mkdir(exist_ok=True)
    (local / "horizon-resources.json").write_text("{}")
    (local / "horizon-prepare.json").write_text(json.dumps({"output_version": FORMAT}))
    folder = f"{PREPARED}/{VERSION}"
    sh(f"mkdir -p {folder}")
    for f in local.iterdir():
        adb("push", str(f), f"{folder}/{f.name}")


def launcher(apk):
    install(apk)
    put_mod("alpha", "beta")
    prepared()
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
    for page in ("Info", "Contas", "Logs", "Reportar", "Doação", "Gerenciar"):
        if press(page):
            time.sleep(1.5)
            shot("02-" + re.sub(r"\W+", "_", page))
            if page == "Info" and press("Licenças de terceiros"):
                time.sleep(2)
                shot("03-licenses")
                back()
            back()
    for n, page in enumerate(("Controles", "Mouse", "Pacotes", "Gráficos", "Música", "Interface", "Outros")):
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
                press("Mods")
                time.sleep(4)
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
    tutorial_again()
    messages()
    editor()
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


GAME_PUBLIC = f"/data/media/0/Pojarush_Test3/horizon/game-{VERSION}"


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


def brightness(name):
    """How bright the middle of a picture is, from 0 to 255."""
    from PIL import Image
    picture = Image.open(OUT / f"{name}.png").convert("L")
    width, height = picture.size
    middle = picture.crop((width // 4, height // 4, width * 3 // 4, height * 3 // 4))
    return sum(value * count for value, count in enumerate(middle.histogram())) / (middle.width * middle.height)


def own_mods(play):
    """Night Vision by its key and Dynamic Lights by a torch in the hand, at midnight."""
    if not os.environ.get("POJARUSH_MODS"):
        return
    play("key f5 tap")
    play("time 18000")
    play("look 0 35")
    time.sleep(4)
    look("20-night")
    play("key g tap")
    time.sleep(3)
    look("21-night-vision")
    play("key g tap")
    time.sleep(3)
    look("22-night-again")
    night, seen, again = (brightness(n) for n in ("20-night", "21-night-vision", "22-night-again"))
    print(f"night {night:.1f}, with night vision {seen:.1f}, after it {again:.1f}", flush=True)
    if seen < night + 15 or again > night + 8:
        broken.append(f"night vision: {night:.1f}, {seen:.1f}, {again:.1f}")
    play("give minecraft:torch")
    time.sleep(1)
    play("select minecraft:torch")
    time.sleep(3)
    look("23-torch-in-hand")
    torch = brightness("23-torch-in-hand")
    print(f"with a torch in the hand {torch:.1f}", flush=True)
    if torch < again + 5:
        broken.append(f"dynamic lights: {again:.1f} without the torch, {torch:.1f} with it")
    play("time 6000")
    play("look 0 10")
    play("key f5 tap")


def looks():
    """A skin whose outer layer can't be missed where something should cover it, and a cape: their paths for the game."""
    from PIL import Image
    skin = Image.open("Pojarush/src/main/assets/creator_skin.png").convert("RGBA")
    for box in ((32, 0, 64, 16), (16, 32, 56, 48), (48, 48, 64, 64), (0, 32, 16, 48), (0, 48, 16, 64)):
        skin.paste((255, 0, 255, 255), box)
    cape = Image.new("RGBA", (64, 32), (255, 140, 0, 255))
    cape.paste((255, 255, 255, 255), (1, 1, 11, 4))
    folder = f"/data/media/0/Android/data/{PKG}/files/skins"
    for name, image in (("test_skin", skin), ("test_cape", cape)):
        image.save(f"/tmp/{name}.png")
        adb("push", f"/tmp/{name}.png", f"{folder}/{name}.png")
    return [f"/storage/emulated/0/Android/data/{PKG}/files/skins/{name}.png" for name in ("test_skin", "test_cape")]


def layers(play):
    """The 3D skin layers alone, and under each armour, whose holes show the skin and nothing else of it."""
    look("28-layers")
    for armour in ("netherite", "diamond"):
        for slot, piece in (("head", "helmet"), ("chest", "chestplate"), ("legs", "leggings"), ("feet", "boots")):
            play(f"command item replace entity @s armor.{slot} with minecraft:{armour}_{piece}")
        time.sleep(3)
        look(f"28-layers-{armour}")
    play("command clear @s")
    time.sleep(2)


def jumps(play, name):
    """A film of jumps, standing and running."""
    film = subprocess.Popen(["adb", "shell", f"screenrecord --bit-rate 12000000 --time-limit 14 /data/local/tmp/{name}.mp4"])
    time.sleep(1)
    for _ in range(3):
        play("key space down")
        time.sleep(0.15)
        play("key space up")
        time.sleep(1)
    runner = threading.Thread(target=play, args=("move forward 2 --sprint --jump",))
    runner.start()
    runner.join()
    film.wait(timeout=90)
    adb("pull", f"/data/local/tmp/{name}.mp4", str(OUT / f"{name}.mp4"))


def animation_packs(play):
    """The player from the front with packs of animated models: standing, walking, running, hitting."""
    folder = os.environ.get("POJARUSH_PACKS")
    if not folder:
        return
    log = f"cat {GAME_PUBLIC}/logs/latest.log"
    sh(f"mkdir -p {GAME_PUBLIC}/resourcepacks")
    names = {f.stem: f for f in sorted(Path(folder).glob("*.zip"))}
    for f in names.values():
        adb("push", str(f), f"{GAME_PUBLIC}/resourcepacks/{f.name}")
    # Not the open world's own files: the game could write them no more.
    sh(f"chown -R media_rw:media_rw {GAME_PUBLIC}/resourcepacks")
    # On a white floor in the sky, where nothing is in the way.
    play("command execute at @s run fill ~-15 180 ~-15 ~15 180 ~15 minecraft:white_concrete")
    play("command tp @s ~ 181 ~")
    time.sleep(4)
    # From the front, near.
    for _ in range(2):
        play("key f5 tap")
        time.sleep(1.5)
    play("options-set fov 40")
    layers(play)
    for label, packs in (("fresh", ("fresh-animations", "fa-player")), ("detailed", ("detailed-animations",))):
        if any(p not in names for p in packs):
            failures.append(f"no pack for {label}")
            continue
        seen = len(sh(log).splitlines())
        chosen = json.dumps(["vanilla", *(f"file/{p}.zip" for p in packs)])
        play(f"options-set resourcePacks {chosen}")
        time.sleep(45 * PATIENCE)
        look(f"30-{label}-standing")
        for way, name in (("move forward 1.5", "walking"), ("move back 1.5", "backwards"), ("move forward 1.5 --sprint", "running"), ("move forward 1.5 --sneak", "sneaking")):
            mover = threading.Thread(target=play, args=(way,))
            mover.start()
            time.sleep(0.9)
            shot(f"31-{label}-{name}")
            mover.join()
        play("attack")
        shot(f"32-{label}-hitting")
        jumps(play, f"33-{label}-jumps")
        for _ in range(2):
            play("key f5 tap")
            time.sleep(1.5)
        play("command tp @s ~ ~ ~-8")
        time.sleep(2)
        look(f"34-{label}-behind")
        jumps(play, f"34-{label}-jumps-behind")
        play("key f5 tap")
        play("command tp @s ~ ~ ~-8")
        time.sleep(2)
        said = sh(log).splitlines()[seen:]
        problems = [l for l in said if re.search(r"(?i)\bcem\b|\.jem|\.jpm|animation", l) and re.search(r"(?i)warn|error|unknown|unsupported", l)]
        print(f"-- models of {label} --", *problems[:40], sep="\n", flush=True)
    play('options-set resourcePacks ["vanilla"]')
    play("options-set fov 70")
    time.sleep(20)
    play("key f5 tap")


def as_a_player():
    """Play, out to the home screen and back while it loads and after."""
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


def scenes():
    """Which scenes alone the commit asks for, in a line of its message: `scenes: commands, old-world`."""
    said = subprocess.run(["git", "log", "-1", "--format=%B"], capture_output=True, text=True).stdout
    found = re.search(r"(?m)^scenes: *(.+)$", said)
    return [one.strip() for one in found[1].split(",")] if found else []


# Where AOSP's keyboard has its letters, of its width and of the height of its four rows.
ROWS = ("qwertyuiop", "asdfghjkl", "zxcvbnm")


def letters(text):
    """Types on the phone's own keyboard, as a player does."""
    frame = re.findall(r"touchable region=SkRegion\(\((\d+),(\d+),(\d+),(\d+)\)\)", sh("dumpsys window InputMethod"))
    wide, high = sorted(map(int, re.findall(r"\d+", sh("wm size").splitlines()[-1])), reverse=True)
    left, top, right, bottom = map(int, frame[-1]) if frame else (0, high // 2, wide, high)
    print("keyboard:", left, top, right, bottom, flush=True)
    row_high = (bottom - top) / 5
    for letter in text:
        row = next(i for i, keys in enumerate(ROWS) if letter in keys)
        keys = ROWS[row]
        cell = (right - left) / 10
        x = left + (right - left) / 2 + (keys.index(letter) - (len(keys) - 1) / 2) * cell
        tap(int(x), int(top + row_high * (row + 1.5)))
        time.sleep(0.4)


def commands(play):
    """A command in the chat, typed on the phone's keyboard: what it can go on with is shown."""
    def typed():
        fields = [w for w in play("ui").get("widgets", []) if w.get("kind") == "field"]
        print("chat field:", json.dumps(fields)[:400], flush=True)
    for name, key in (("slash", "key slash tap"), ("chat", "key t tap")):
        play(key)
        time.sleep(4 * PATIENCE)
        look(f"40-commands-{name}-open")
        if name == "chat":
            sh("input text /")
            time.sleep(1)
        letters("gam")
        time.sleep(3)
        look(f"40-commands-{name}-typed")
        typed()
        sh("input text emode")
        time.sleep(1)
        sh("input keyevent 62")
        time.sleep(3)
        look(f"40-commands-{name}-arguments")
        typed()
        sh("input text survival")
        time.sleep(1)
        sh("input keyevent 66")
        time.sleep(3)
        look(f"40-commands-{name}-sent")
        play("status")
        play("key esc tap")
        time.sleep(1)
        play("command gamemode creative")


def old_world(play):
    """A world of an older Minecraft, put in the folder by hand, opens."""
    name = "Old World"
    play("disconnect")
    time.sleep(5)
    look("41-old-title")
    print(play(f"open {name.replace(' ', '_')}"), flush=True)
    play(f"wait-for loaded --timeout {280 * PATIENCE:.0f}")
    time.sleep(6)
    look("41-old-world")
    print(sh(f"ls -la '{GAME_PUBLIC}/saves/{name.replace(' ', '_')}'"), flush=True)


def downloaded_engine():
    """Where the launcher keeps an older Minecraft's engine, which it downloads."""
    source = Path("Pojarush/src/main/java/com/wanderstest3/pojarush/horizon/RustVersion.kt").read_text()
    return f"{DATA}/files/pojarush/java/components/" + re.search(r'"(rust-26\.3[^"]*)"', source)[1]


def game(apk, resources):
    install(apk)
    prefs("pojarush_controls", wallpaper_onboarding_done=True, language=LANGUAGE, show_to_players=False, virtual_mouse=False, fixed_resolution=True, fixed_width=960, fixed_height=432)
    root = PREPARED
    sh(f"mkdir -p {root}")
    skin, cape = looks()
    if VERSION == "26.3":
        # An older Minecraft's engine isn't in the APK: here it is as the launcher downloads it.
        part = downloaded_engine()
        sh(f"mkdir -p {part}")
        adb("push", "engine/jni/libhorizon_android.so", f"{part}/libhorizon_android.so", timeout=600)
        prefs("pojarush_prepare", version=VERSION)
    print(adb("push", resources, "/data/local/tmp/res.tar", timeout=1200), flush=True)
    print(sh(f"cd {root} && tar xf /data/local/tmp/res.tar && ls | head; rm /data/local/tmp/res.tar; df -h /data", timeout=1200), flush=True)
    put_mods("POJARUSH_MODS")
    if not os.environ.get("POJARUSH_QUICK"):
        put_mod("alpha", "beta")
    packs = os.environ.get("POJARUSH_SHADERS")
    if packs:
        sh(f"mkdir -p {GAME_PUBLIC}/shaderpacks")
        for f in sorted(Path(packs).glob("*.zip")):
            adb("push", str(f), f"{GAME_PUBLIC}/shaderpacks/{f.name}")
    if Path("old-world").is_dir():
        adb("push", "old-world/.", f"{GAME_PUBLIC}/saves/Old_World", timeout=600)
    sh(f"(echo agentControl:true; echo threeDSkinLayers:true) > {GAME_PUBLIC}/horizon-extras.txt; chown -R media_rw:media_rw /data/media/0/Pojarush_Test3")
    own()
    start()
    if where("Close app"):
        press("Close app")
    shot("01-launcher")
    if "onboardAccessibility:false" not in sh(f"cat {GAME_PUBLIC}/options.txt"):
        broken.append("the launcher didn't write the game's settings")

    # POJARUSH_QUICK: only the world, with the own mods and the animated packs.
    quick = bool(os.environ.get("POJARUSH_QUICK")) or bool(scenes())
    if not quick:
        as_a_player()

    # A world, with the control socket.
    endpoint = f"{GAME}/control.json"
    sh(f"rm -f {endpoint}")
    args = ",".join(["--resources", f"{PREPARED}/{VERSION}", "--game-dir", FOLDER,
                     "--home", f"{GAME}/home", "--name", "Wanders_Test3", "--control-socket", endpoint])
    extras = {
        "horizon_game_dir": FOLDER, "horizon_home": f"{GAME}/home",
        "horizon_logs": FOLDER, "horizon_cache": f"{GAME}/cache",
        "horizon_wasm_std": f"{GAME}/horizon-wasm-std.wasm", "horizon_graphics_api": os.environ.get("POJARUSH_GRAPHICS", "auto"),
        "horizon_skin_model": "slim", "horizon_date": "",
        "horizon_skin_path": skin, "horizon_cape_path": cape,
    }
    activity = "HorizonActivity"
    if VERSION == "26.3":
        activity = "DownloadedEngineActivity"
        extras["horizon_engine"] = f"{downloaded_engine()}/libhorizon_android.so"
    command = f"am start -n {PKG}/com.wanderstest3.pojarush.horizon.{activity} --esal horizon_args '{args}' "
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
        if scenes():
            for one in scenes():
                try:
                    {"commands": commands, "old-world": old_world}[one](play)
                except Exception as e:
                    broken.append(f"{one}: {type(e).__name__}: {e}")
            tail()
            adb("pull", f"{GAME_PUBLIC}/logs", str(OUT / "logs"))
            return finish()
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
        try:
            own_mods(play)
            animation_packs(play)
        except Exception as e:
            broken.append(f"what is new: {type(e).__name__}: {e}")
        if quick:
            tail()
            adb("pull", f"{GAME_PUBLIC}/logs", str(OUT / "logs"))
            return finish()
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
