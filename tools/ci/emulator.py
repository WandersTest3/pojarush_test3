#!/usr/bin/env python3
"""Runs a debug APK in an Android emulator and takes pictures of it (.github/workflows/emulator.yml).

    emulator.py launcher APK OUT                 every page and window of the launcher
    emulator.py game APK OUT RESOURCES           starts the game with prepared files and plays with it

It needs `adb` and an image that allows `adb root`. Only pictures and logs land in OUT.
"""
import json
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ElementTree
from pathlib import Path

PKG = "com.wanderstest3.pojarush.debug"
DATA = f"/data/data/{PKG}"
GAME = f"{DATA}/files/pojarush/horizon"
OUT = Path("shots")
LANGUAGE = os.environ.get("POJARUSH_LANGUAGE", "pt-BR")
failures = []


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


def press(label, exact=True):
    """Taps what is labelled [label]; False when it isn't on the screen."""
    seen = nodes()
    for text, x, y in seen:
        if (text == label) if exact else (label.lower() in text.lower()):
            tap(x, y)
            return True
    failures.append(f"not on the screen: {label} (there: {[t for t, _, _ in seen][:40]})")
    print(failures[-1], flush=True)
    return False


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
    sh(f"chown -R {user}:{user} {DATA}/shared_prefs {DATA}/files && restorecon -R {DATA}")
    sh(f"chown -R {user}:ext_data_rw /data/media/0/Android/data/{PKG}")


def install(apk):
    print(adb("install", "-r", "-g", apk, timeout=600), flush=True)
    adb("root")
    time.sleep(3)
    adb("wait-for-device")
    sh(f"appops set {PKG} MANAGE_EXTERNAL_STORAGE allow")
    sh("settings put global window_animation_scale 0; settings put global transition_animation_scale 0")
    sh("settings put secure immersive_mode_confirmations confirmed")
    account = {"name": "Wanders_Test3", "microsoft": False, "ely": False}
    prefs("pojarush_accounts", list=json.dumps([account]), active="offline:wanders_test3")
    prefs("pojarush_controls", wallpaper_onboarding_done=True, language=LANGUAGE)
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
    (OUT / "logcat.txt").write_text(adb("logcat", "-d", "-v", "threadtime", timeout=300))
    log = (OUT / "logcat.txt").read_text(errors="replace")
    crashes = [l for l in log.splitlines() if "FATAL EXCEPTION" in l or "Fatal signal" in l or "ANR in" in l]
    print("\n".join(["-- crashes --", *crashes, "-- problems --", *failures]), flush=True)
    return 1 if crashes else 0


def launcher(apk):
    install(apk)
    local = Path("/tmp/fake")
    local.mkdir(exist_ok=True)
    (local / "horizon-resources.json").write_text("{}")
    (local / "horizon-prepare.json").write_text('{"output_version": 5}')
    folder = f"{GAME}/prepare/.local/horizon-client/26.3"
    sh(f"mkdir -p {folder}")
    for f in local.iterdir():
        adb("push", str(f), f"{folder}/{f.name}")
    own()
    start()
    shot("01-play")
    for page in ("Info", "Contas", "Logs", "Reportar problema", "Doação", "Baixar novamente/Consertar"):
        if press(page):
            time.sleep(1.5)
            shot("02-" + re.sub(r"\W+", "_", page))
            back()
    for n, page in enumerate(("Controles", "Mouse", "Pacotes", "Gráficos", "Editor NBT", "Música", "Interface", "Outros")):
        if press(page, exact=False):
            time.sleep(2)
            shot(f"1{n}-{page}")
            if page == "Controles" and press("Exportar"):
                time.sleep(1.5)
                shot("30-export")
                sh("input swipe 1200 800 1200 300 400")
                time.sleep(1)
                shot("31-export-more")
                back()
            sh("input swipe 1400 900 1400 200 500")
            time.sleep(1.5)
            shot(f"1{n}-{page}-more")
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
    raise SystemExit(__doc__)


if __name__ == "__main__":
    sys.exit(main())
