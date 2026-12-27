#!/usr/bin/env python3
"""How many pictures the launcher draws, and what they cost: the same steps for two versions of it."""
import re
import sys
import time
from pathlib import Path

import emulator as e
from emulator import FORMAT, PKG, PREPARED, VERSION, adb, own, press, sh, shot, start, prefs
from emulator_java import WIDTH, HEIGHT, word


def cpu():
    pid = sh(f"pidof {PKG}").split()[0]
    fields = sh(f"cat /proc/{pid}/stat").rsplit(")", 1)[1].split()
    return (int(fields[11]) + int(fields[12])) / 100


def measure(label, seconds, action=None):
    sh(f"dumpsys gfxinfo {PKG} reset > /dev/null")
    before, began = cpu(), time.time()
    if action:
        action()
    else:
        time.sleep(seconds)
    took, used = time.time() - began, cpu() - before
    said = sh(f"dumpsys gfxinfo {PKG}")
    get = lambda name: next(iter(re.findall(name + r": (\S+)", said)), "?")
    print(f"MEASURE {label}: {get('Total frames rendered')} frames, {used:.2f} s of CPU in {took:.1f} s; "
          f"50th {get('50th percentile')}, 90th {get('90th percentile')}, 95th {get('95th percentile')}, janky {get('Janky frames')}", flush=True)


def swipes():
    for _ in range(4):
        sh(f"input swipe {WIDTH // 2} {HEIGHT * 4 // 5} {WIDTH // 2} {HEIGHT // 4} 300")
        time.sleep(0.7)
    for _ in range(4):
        sh(f"input swipe {WIDTH // 2} {HEIGHT // 3} {WIDTH // 2} {HEIGHT * 4 // 5} 300")
        time.sleep(0.7)


def fake_rust():
    local = Path("/tmp/fake")
    local.mkdir(exist_ok=True)
    (local / "horizon-resources.json").write_text("{}")
    (local / "horizon-prepare.json").write_text('{"output_version": %s}' % FORMAT)
    folder = f"{PREPARED}/{VERSION}"
    sh(f"mkdir -p {folder}")
    for f in local.iterdir():
        adb("push", str(f), f"{folder}/{f.name}")


def main():
    e.OUT = Path(sys.argv[2])
    e.OUT.mkdir(parents=True, exist_ok=True)
    adb("wait-for-device")
    e.install(sys.argv[1])
    prefs("pojarush_controls", wallpaper_onboarding_done=True, language=e.LANGUAGE)
    fake_rust()
    own()
    start()
    press("Java")
    press(word("yes"))
    time.sleep(90)
    sh(f"am force-stop {PKG}")
    for turn in range(2):
        start()
        time.sleep(12)
        shot(f"home-{turn}")
        measure(f"home {turn}", 10)
        press(word("nav_controls"))
        time.sleep(4)
        measure(f"controls {turn}", 10)
        measure(f"controls scrolled {turn}", 0, swipes)
        press(word("nav_mods"))
        time.sleep(12)
        shot(f"versions-{turn}")
        measure(f"versions {turn}", 10)
        measure(f"versions scrolled {turn}", 0, swipes)
        sh(f"am start -W -n {PKG}/com.wanderstest3.pojarush.ControlEditorActivity")
        time.sleep(8)
        shot(f"editor-{turn}")
        measure(f"backdrop {turn}", 10)
        sh(f"am force-stop {PKG}")
        time.sleep(3)
    for n in range(5):
        sh(f"am force-stop {PKG}")
        time.sleep(4)
        said = sh(f"am start -W -n {PKG}/com.wanderstest3.pojarush.MainActivity")
        print("MEASURE start:", " ".join(re.findall(r"TotalTime: \d+", said)), flush=True)
        time.sleep(5)
    e.finish()


main()
