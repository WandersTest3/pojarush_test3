#!/usr/bin/env python3
"""Goes through the launcher's pages of both areas in an Android emulator as a player does, downloads and
opens a Minecraft Java, and takes pictures (.github/workflows/emulator.yml).

    emulator_tour.py APK OUT
"""
import json
import sys
import time
from pathlib import Path

import emulator as e
import emulator_java as j
from emulator import DATA, FORMAT, GAME, PKG, PREPARED, VERSION, adb, back, expect, failures, nodes, own, prefs, press, sh, shot, start, where
from emulator_java import STRINGS, WIDTH, HEIGHT, need, word, work

GAME_VERSION = "1.21.1"


def texts():
    return [t for t, _, _ in nodes()]


def has(text):
    return any(text in t for t in texts())


def look(label, name, wait=2.5, **how):
    """Presses [label] and takes a picture of what it opens."""
    if press(label, **how):
        time.sleep(wait)
        shot(name)
        return True
    return False


def cancel():
    """Closes the window that is open; now and then the screen is read without it."""
    for _ in range(4):
        at = where(word("cancel"))
        if at:
            e.tap(*at)
            time.sleep(1.5)
            return
        time.sleep(1.5)


def scroll(x=WIDTH - 60):
    """Down the page. What a slow machine takes for a tap opens a window, which is closed."""
    sh(f"input swipe {x} {HEIGHT * 4 // 5} {x} {HEIGHT // 4} 900")
    time.sleep(1.5)
    if where(word("cancel")):
        cancel()


def home(name):
    """The side button, whose name is Play's too."""
    for _ in range(3):
        at = next(((x, y) for text, x, y in nodes() if text == word("nav_home") and x < 200), None)
        if at:
            e.tap(*at)
            time.sleep(2)
            if where(word("nav_logs")):
                break
        else:
            back()
    shot(name)


def card():
    """Opens the page of the first card: what is just above its button."""
    at = where(word("registry_tab_download"))
    if at:
        e.tap(at[0], at[1] - 110)
        time.sleep(5)


def fake_rust():
    """What makes the launcher believe that the Rust game is prepared."""
    local = Path("/tmp/fake")
    local.mkdir(exist_ok=True)
    (local / "horizon-resources.json").write_text("{}")
    (local / "horizon-prepare.json").write_text(json.dumps({"output_version": FORMAT}))
    folder = f"{PREPARED}/{VERSION}"
    sh(f"mkdir -p {folder}")
    for f in local.iterdir():
        adb("push", str(f), f"{folder}/{f.name}")


def rust():
    shot("01-home-rust")
    look(word("java_manage"), "02-manage-rust")
    look(word("mods_tab_mods"), "03-manage-mods")
    look(word("java_worlds"), "04-manage-worlds")
    back()
    look(word("java_versions"), "05-versions-rust")
    look(word("java_manage"), "06-versions-to-manage", last=True)
    expect("Play is only on the home page", len([t for t in texts() if t == word("play")]), 1)
    look(word("nav_mods"), "10-packs-rust", wait=6)
    look(word("mods_tab_mods"), "11-mods-rust", wait=10)
    expect("Horizon comes first", has("Pojarush Mods") and has("Horizon"), True)
    scroll()
    time.sleep(3)
    shot("12-mod-cards")
    need(word("registry_tab_download"))
    time.sleep(6)
    shot("12-mod-dialog")
    cancel()
    card()
    shot("13-mod-page")
    look(word("page_details"), "14-mod-details")
    back()
    sh(f"input swipe {WIDTH - 60} {HEIGHT // 3} {WIDTH - 60} {HEIGHT - 80} 900")
    time.sleep(2)
    look(word("mods_tab_shaders"), "15-shaders-rust", wait=8)
    scroll()
    time.sleep(4)
    shot("15-shader-cards")
    need(word("registry_tab_download"))
    time.sleep(6)
    shot("16-shader-dialog")
    cancel()
    look(word("nav_graphics"), "17-graphics-rust")
    home("18-home")


def reports():
    look(word("report_button"), "20-report")
    look(word("report_choose"), "21-report-versions")
    look(word("report_general"), "22-report-general", wait=5)
    look(word("suggest_only"), "23-suggestion")
    expect("a suggestion asks for no pictures", has(word("report_add_photos")), False)
    back()
    look("???", "24-soon")
    e.tap(WIDTH // 2, HEIGHT // 4)
    time.sleep(1)


def java():
    look("Java", "30-java-question")
    press(word("yes"))
    time.sleep(6)
    shot("31-java-parts-coming")
    work("everything Java needs")
    print(sh(f"ls {DATA}/files/pojarush/java/components"), flush=True)
    home("32-home-java")
    look(word("nav_mods"), "33-packs-java", wait=14)
    look(word("java_kind_jokes"), "34-april-fools", wait=10)
    press(word("java_kind_release"))
    for n in range(5):
        scroll()
        time.sleep(4)
        shot(f"35-releases-{n}")
    look(word("back_to_top"), "36-back-to-top")
    time.sleep(2)
    j.write(word("registry_search"), GAME_VERSION)
    need(GAME_VERSION, last=True)
    time.sleep(6)
    need("Fabric")
    time.sleep(6)
    shot("37-install")
    look(word("registry_install"), "38-music-question", last=True)
    press(word("music_without"))
    time.sleep(3)
    work("installing the game")
    time.sleep(2)
    shot("39-ready")
    expect("the game is ready", has(word("version_ready")), True)
    press(word("version_ready_later"))
    index = sh("ls /data/media/0/Pojarush_Test3/java/assets/indexes; cat /data/media/0/Pojarush_Test3/java/versions/*/pojarush.json")
    print(index, flush=True)
    home("40-home-java")
    look(word("java_versions"), "41-versions-java")
    look(word("java_manage"), "42-manage-java", last=True)
    look(word("nav_graphics"), "43-graphics-java", wait=4)
    look(word("graphics_api_auto"), "44-default-renderer")
    cancel()


def downloads():
    press(word("nav_mods"))
    time.sleep(3)
    look(word("java_tab_modpacks"), "50-modpacks", wait=12)
    look(word("game_version"), "51-game-versions", wait=4)
    cancel()
    need(word("registry_tab_download"))
    time.sleep(8)
    shot("52-modpack-dialog")
    cancel()
    press(word("nav_controls"))
    press(word("nav_mods"))
    time.sleep(3)
    look(word("mods_tab_mods"), "53-mods", wait=12)
    j.write(word("registry_search"), "Sodium")
    time.sleep(6)
    scroll()
    card()
    shot("54-project")
    look(word("page_gallery"), "55-gallery", wait=8)
    look(word("java_versions"), "56-files", wait=6)
    look(word("page_details"), "57-details")
    look(word("registry_tab_download"), "58-file-dialog", wait=8)
    look("Beta", "59-beta")
    # An older one, for the updates to find something.
    e.tap(*(where("Beta") or (WIDTH * 3 // 4, HEIGHT // 3)))
    look("0.8.14-fabric", "59-older", exact=False)
    need(word("registry_install"), last=True)
    time.sleep(3)
    work("Sodium")
    back()
    back()
    look(word("mods_tab_shaders"), "60-shaders", wait=12)


def manage():
    home("60-home")
    press(word("java_manage"))
    time.sleep(2)
    look(word("mods_tab_mods"), "61-installed-mods")
    press(word("java_look_updates"))
    shot("62-looking-for-updates")
    time.sleep(12)
    shot("63-updates")
    expect("there is an update", has(word("updates_replace")), True)
    if has(word("updates_title")):
        need("Atualizar", exact=False, last=True)
        time.sleep(4)
        work("the update")
        time.sleep(2)
        shot("64-updated")
        print(sh("ls /data/media/0/Pojarush_Test3/java/versions/*/mods"), flush=True)
    back()


def play():
    """Opens the game, gives up while it opens, and opens it again for the downloads inside it."""
    home("69-home")
    for turn in ("cancelled", "played"):
        need(word("play"), last=True)
        until = time.time() + 300
        while not j.playing() and time.time() < until:
            time.sleep(2)
        time.sleep(3)
        shot(f"70-opening-{turn}")
        if turn == "cancelled":
            look(word("cancel_opening"), "71-cancelled", wait=6)
            expect("the game is gone", j.playing(), "")
            expect("it isn't told as a crash", has(word("crash_title")), False)
    time.sleep(100)
    shot("72-title")
    if not j.playing():
        failures.append("the game didn't stay open")
        return
    # The floating button.
    at = where("Menu") or (WIDTH // 2, 40)
    e.tap(*at)
    time.sleep(3)
    shot("73-floating-menu")
    look(word("registry_tab_download"), "74-in-game-downloads", wait=15)
    scroll(WIDTH * 3 // 5)
    time.sleep(4)
    shot("74-in-game-cards")
    look(word("registry_tab_download"), "75-in-game-dialog", wait=8, last=True)
    if press(word("registry_install"), last=True):
        time.sleep(25)
        shot("76-in-game-downloaded")
    print(sh("ls -la /data/media/0/Pojarush_Test3/java/versions/*/resourcepacks"), flush=True)
    sh(f"am force-stop {PKG}")


def colours():
    """The text can be read on the brightest and on the darkest color."""
    for name, value in (("white", -1), ("yellow", 0xFFFFE000 - (1 << 32)), ("black", 0xFF000000 - (1 << 32))):
        sh(f"am force-stop {PKG}")
        prefs("pojarush_controls", wallpaper_onboarding_done=True, language=e.LANGUAGE, accent_color=value)
        own()
        start()
        shot(f"80-colour-{name}")
        press(word("nav_controls"))
        time.sleep(2)
        shot(f"81-colour-{name}-controls")


def main():
    e.OUT = Path(sys.argv[2])
    e.OUT.mkdir(parents=True, exist_ok=True)
    adb("wait-for-device")
    e.install(sys.argv[1])
    prefs("pojarush_controls", wallpaper_onboarding_done=True, language=e.LANGUAGE, virtual_mouse=False, fixed_resolution=True, fixed_width=WIDTH // 2, fixed_height=HEIGHT // 2)
    fake_rust()
    own()
    start()
    for part in (rust, reports, java, downloads, manage, play, colours):
        print(f"== {part.__name__}", flush=True)
        if "device" not in adb("get-state"):
            failures.append(f"{part.__name__}: the emulator is gone")
            break
        try:
            part()
        except SystemExit as wrong:
            failures.append(f"{part.__name__}: {wrong}")
            shot(f"99-{part.__name__}")
    print(sh(f"tail -60 /data/media/0/Pojarush_Test3/java/versions/*/logs/pojarush.log"), flush=True)
    return 1 if e.finish() or failures else 0


if __name__ == "__main__":
    sys.exit(main())
