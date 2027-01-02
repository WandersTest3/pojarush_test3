#!/usr/bin/env python3
"""Installs a version of Minecraft Java from the launcher's own pages in an Android emulator, plays it and
takes pictures (.github/workflows/java.yml).

    emulator_java.py APK OUT CASE

CASE is a version, with a mod loader after a colon if it has one: 1.8.9, 1.20.1:Fabric, 26.4.1. After the loader,
"/47.4" picks the first of its builds with that in its name (1.20.1:Forge/47.4). After that, "+vulkan" asks for
Minecraft's own Vulkan and "+opengl" for its OpenGL, "+renderer" for one of the launcher's (1.21.1:NeoForge+ltw) and "+driver" for another
Vulkan driver, the emulator's own drawing on the processor. Zink asks more of Vulkan than the emulator has. "+texture" plays on the alternative screen.
"+friends" opens the world to them with Terracotta and joins it. "+mod-modmenu" adds what Modrinth finds with that name, and pack:adrenaline+1.21.11 plays a modpack of it.
"tour" goes through all the launcher's pages instead, or some of them, as in tour:java+downloads (emulator_tour.py).
"""
import re
import socket
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ElementTree
from pathlib import Path

import emulator as e
from emulator import DATA, PKG, adb, failures, nodes, own, prefs, sh, shot, start, tap, where, written

RES = Path("Pojarush/src/main/res")
JAVA = "/data/media/0/Pojarush_Test3/java"
# A computer without a GPU draws a game on a whole phone's screen so slowly that Android closes it now and then.
SMALL = Path(sys.argv[0]).stem == Path(__file__).stem and not sys.argv[3].startswith("tour")
WIDTH, HEIGHT = (1200, 540) if SMALL else (2400, 1080)


def strings():
    found = {}
    for folder in ("values", "values-pt-rBR"):
        for s in ElementTree.parse(RES / folder / "strings.xml").getroot().iter("string"):
            found[s.get("name")] = (s.text or "").replace("\\'", "'").replace('\\"', '"')
    return found


STRINGS = strings()


def word(name):
    """What the launcher shows for the text [name], up to its first blank."""
    return re.split(r"%\d\$[sd]", STRINGS[name])[0].strip()


def need(label, exact=True, last=False):
    """Presses what is labelled [label], further down the page if it isn't on the screen; without it there is no test."""
    for _ in range(9):
        seen = nodes()
        # A slow machine's own home screen.
        waiting = next(((x, y) for text, x, y in seen if text == "Wait" and any("isn't responding" in t for t, _, _ in seen)), None)
        if waiting:
            tap(*waiting)
            time.sleep(8)
            continue
        for text, x, y in reversed(seen) if last else seen:
            # What the edge of the screen cuts in half isn't there to be pressed yet.
            if ((text == label) if exact else (label.lower() in text.lower())) and y < HEIGHT * 26 // 27:
                tap(x, y)
                return
        sh(f"input swipe {WIDTH // 2} {HEIGHT * 5 // 8} {WIDTH // 2} {HEIGHT // 4} 400")
        time.sleep(1.5)
    shot("98-missing")
    raise SystemExit(f"not on the screen: {label} (there: {[t for t, _, _ in nodes()][:40]})")


def write(label, text):
    """Writes [text] in the field that says [label] while it is empty; a slow machine loses letters now and then."""
    for _ in range(4):
        need(label)
        for letter in text:
            sh(f"input text {'%s' if letter == ' ' else letter}")
        time.sleep(1)
        # Back closes the keyboard, and the page when there is none.
        if "mInputShown=true" in sh("dumpsys input_method | grep mInputShown"):
            sh("input keyevent 4")
        time.sleep(3)
        if text in written():
            return
        print(f"  {text} was not written well", flush=True)
        if where(word("cancel")):
            need(word("cancel"))
        else:
            sh("input keyevent --longpress 67 67 67 67 67 67 67 67 67 67")
    raise SystemExit(f"{text} can't be written")


def working():
    """What the launcher is downloading or installing, or None."""
    clear = 0
    for _ in range(12):
        seen = [t for t, _, _ in nodes()]
        if word("java_work_background") in seen:
            break
        # The screen can't be read now and then, or is between two steps.
        clear += 1 if seen else 0
        if clear == 4:
            return None
        time.sleep(1.5)
    else:
        return "..."
    return next((t for t in seen if "MB)" in t), "...")


def hung():
    """Where an installer's Java stands: its threads, and its own dump, which the launcher logs when it dies."""
    pid = sh("pidof libpojajava.so").strip().split(" ")[0]
    if not pid:
        return
    (e.OUT / "threads.txt").write_text(sh(f"ps -T -o PID,TID,S,TIME,WCHAN,NAME -p {pid}; tr '\\0' ' ' < /proc/{pid}/cmdline; echo; debuggerd -b {pid}", timeout=120))
    sh(f"kill -3 {pid}; sleep 3; kill -9 {pid}")
    time.sleep(3)


def work(what, limit=700):
    began = last = time.time()
    step = ""
    while True:
        now = working()
        if now is None:
            seen = [t for t, _, _ in nodes()]
            wrong = next((t for t in seen if t.startswith(word("registry_failed"))), None)
            if wrong:
                raise SystemExit(f"{what}: {wrong}")
            break
        if now != step and time.time() - last > 15:
            print(f"  {time.time() - began:.0f} s: {now}", flush=True)
            step, last = now, time.time()
        if time.time() - began > limit:
            hung()
            raise SystemExit(f"{what}: not done after {limit} s: {now}")
        time.sleep(3)
    print(f"{what}: {time.time() - began:.0f} s", flush=True)


def playing():
    return sh(f"pidof {PKG}:java").strip()


def folder():
    """The played version's game folder."""
    name = re.split(r"[+/]", sys.argv[3])[0].replace(":", " ")
    if name.startswith("pack "):
        # A modpack's folder has the pack's name; the one without a mods folder is the game under it.
        name = Path(sh(f"ls -d {JAVA}/versions/*/mods | head -1").strip() or "none/mods").parent.name
    return f"{JAVA}/versions/{name}"


def log():
    """The launcher's log of the game, and the game's own: Forge for the oldest ones writes most of it only there."""
    return sh(f"cd '{folder()}/logs' && cat pojarush.log latest.log fml-client-latest.log 2>/dev/null", timeout=60)


def until(what, words, limit):
    """Waits for one of [words] in the game's log."""
    began = time.time()
    while time.time() - began < limit:
        text = log()
        if any(w in text for w in words):
            print(f"{what} after {time.time() - began:.0f} s", flush=True)
            return True
        if not playing():
            failures.append(f"{what}: the game is not running")
            return False
        time.sleep(4)
    failures.append(f"{what}: not after {limit} s")
    return False


def button(x, y, scale):
    """A finger on a point of the game's interface, counted from its middle at the top, or the bottom when [y] is negative."""
    sh(f"input tap {int(WIDTH / 2 + x * scale)} {int(y * scale if y >= 0 else HEIGHT + y * scale)}")
    time.sleep(2.5)


def modrinth(tab, name, game=""):
    """Downloads the first thing Modrinth finds for [name], as a player does."""
    need(tab)
    time.sleep(5)
    if game:
        for _ in range(4):
            need(word("game_version"))
            time.sleep(4)
            if where(word("cancel")):
                break
        need(game)
        time.sleep(3)
    write(word("registry_search"), name)
    time.sleep(6)
    shot(f"08-{tab.lower()}")
    need(word("registry_tab_download"))
    time.sleep(8)
    shot(f"08-{tab.lower()}-file")
    need(word("registry_install"), last=True)
    time.sleep(3)
    if where(word("music_with")):
        need(word("music_with"))
        time.sleep(3)
    work(f"{name} from Modrinth")
    if where(word("version_ready_later")):
        need(word("version_ready_later"))
    shot(f"10-{tab.lower()}")


def own_natives():
    """Puts the libraries of tools/ci/natives-x86_64.tar.xz, when a test brings them, over the published ones."""
    built = Path("tools/ci/natives-x86_64.tar.xz")
    if not built.is_file():
        return
    with tempfile.TemporaryDirectory() as folder:
        subprocess.run(["tar", "xJf", str(built), "-C", folder], check=True)
        adb("push", folder + "/.", f"{DATA}/files/pojarush/java/components/natives/", timeout=300)
    own()
    print(sh(f"md5sum {DATA}/files/pojarush/java/components/natives/libSDL3.so"), flush=True)


def moves(seconds=3):
    """Whether the game's picture changes by itself: the title's panorama turns."""
    from PIL import Image, ImageChops, ImageStat
    import io
    # The middle of the left side: neither a button nor the floating menu.
    box = (WIDTH // 40, HEIGHT // 3, WIDTH // 5, HEIGHT * 2 // 3)
    pictures = []
    for _ in range(2):
        pictures.append(Image.open(io.BytesIO(adb("exec-out", "screencap", "-p", binary=True))).convert("RGB").crop(box))
        time.sleep(seconds)
    change = sum(ImageStat.Stat(ImageChops.difference(*pictures)).mean)
    print(f"  the picture changed by {change:.2f}", flush=True)
    return change > 0.25


def resolutions():
    """Changes the game's resolution from the floating menu, which has to go on drawing in the new one."""
    if not e.expect("the game moves", moves(), True) and not moves():
        return
    for label in (word("graphics_mode_percent"), word("graphics_mode_fixed"), word("graphics_mode_percent")):
        tap(*(where("Menu") or (WIDTH // 2, HEIGHT // 27)))
        time.sleep(2)
        need(word("nav_graphics"))
        time.sleep(1.5)
        need(label)
        time.sleep(1.5)
        shot(f"20-resolution-{len(list(e.OUT.glob('20-resolution-*')))}")
        need(word("overlay_close"))
        time.sleep(3)
        e.expect(f"the game moves after {label}", moves(), True)


def driver():
    """Gives the launcher a Vulkan driver (test_driver.c), as one the player imported, and chooses it in Graphics."""
    folder = f"{DATA}/files/pojarush/drivers/Test"
    sh(f"mkdir -p {folder}")
    with tempfile.TemporaryDirectory() as here:
        about = Path(here, "driver.json")
        about.write_text('{"name": "Test", "detail": "1.0", "library": "vulkan.test.so"}')
        adb("push", str(about), f"{folder}/driver.json")
    adb("push", str(Path(sys.argv[1]).with_name("vulkan.test.so")), f"{folder}/vulkan.test.so")
    own()
    start()
    need(word("nav_graphics"))
    time.sleep(2)
    for name in (word("driver_system"), "Test"):
        need(name)
        time.sleep(7)
        sh(f"input swipe {WIDTH // 2} {HEIGHT * 5 // 8} {WIDTH // 2} {HEIGHT * 3 // 8} 600")
        time.sleep(2)
        shot(f"11-driver-{name.split()[0]}")
        print(f"driver {name}: {[t for t, _, _ in nodes() if 'Vulkan 1.' in t]}", flush=True)
    e.expect("the other driver answers", any(t.startswith("Imported ") for t, _, _ in nodes()), True)


def overlay(tab):
    """Opens the floating menu at [tab]."""
    tap(*(where("Menu") or (WIDTH // 2, HEIGHT // 27)))
    time.sleep(2)
    need(tab)
    time.sleep(1.5)


def friends(scale):
    """Makes a room for the open world, and joins it with another copy of the program, as another launcher would."""
    sh("input keyevent 111")
    time.sleep(3)
    button(53, (HEIGHT / scale - 166) / 4 + 132, scale)
    time.sleep(3)
    shot("40-lan")
    button(-80, -18, scale)
    time.sleep(4)
    shot("41-open")
    print("the world's port:", re.findall(r"(?:Started serving on|hosted on port) \d+", log())[-1:], flush=True)
    overlay(word("multiplayer_title"))
    shot("42-friends")
    need(word("multiplayer_host_button"))
    room = None
    for n in range(40):
        time.sleep(5)
        seen = [t for t, _, _ in nodes()]
        room = next((t for t in seen if re.fullmatch(r"U/[0-9A-Z-]{19}", t)), None)
        if room or any(t.startswith(word("multiplayer_failed")) for t in seen):
            break
    shot("43-room")
    if not e.expect("the room has a code", bool(room), True):
        return
    home = f"{DATA}/files/pojarush/terracotta"
    library = sh(f"ls {home}/*/libterracotta.so").split()[0]
    guest = subprocess.Popen(["adb", "shell", f"CLASSPATH={home}/data/terracotta.jar app_process /system/bin com.wanderstest3.terracotta.Main {library} /data/local/tmp/guest"],
                             stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)

    def ask(what):
        if what:
            guest.stdin.write(what + "\n")
            guest.stdin.flush()
        return next((line.strip()[1:] for line in guest.stdout if line.startswith(">")), "")
    print("guest:", ask(""), ask(f"join\t{room}\tGuest"), flush=True)
    said = ""
    for _ in range(60):
        said = ask("state")
        if "guest-ok" in said or "exception" in said:
            break
        time.sleep(3)
    print("guest:", said, flush=True)
    if e.expect("the friend is in the room", "guest-ok" in said, True):
        port = (re.findall(r"127\.0\.0\.1:(\d+)", said) or ["25565"])[0]
        # Minecraft still answers how the clients before 1.7 asked for a server's name.
        adb("forward", "tcp:45999", f"tcp:{port}")
        answer = b""
        try:
            with socket.create_connection(("127.0.0.1", 45999), timeout=30) as wire:
                wire.sendall(b"\xfe\x01")
                answer = wire.recv(300)
        except OSError as wrong:
            print("the friend's connection:", wrong, flush=True)
        print("the friend's Minecraft hears:", answer, flush=True)
        e.expect("the world answers the friend", answer[:1] == b"\xff", True)
        time.sleep(6)
        shot("44-friend-there")
    guest.stdin.close()
    need(word("overlay_close"))


def play(case):
    name, *wishes = case.split("+")
    game, _, loader = name.partition(":")
    loader, _, build = loader.partition("/")
    name = name.partition("/")[0]
    numbers = [int(n) for n in re.findall(r"\d+", game)]
    e.install(sys.argv[1])
    if SMALL:
        sh(f"wm size {HEIGHT}x{WIDTH}; wm density 210")
    prefs("pojarush_launcher", asked_notifications=True)
    # A finger clicks where it touches; half the size is what these machines draw in time.
    prefs("pojarush_controls", texture_view="texture" in wishes, wallpaper_onboarding_done=True, language=e.LANGUAGE, show_to_players=False, virtual_mouse=False, fixed_resolution=True, fixed_width=WIDTH // 2, fixed_height=HEIGHT // 2)
    own()
    start()
    shot("00-first")
    need(word("onboarding_java_only"))
    time.sleep(4)
    shot("02-java")
    # They come by themselves the first time.
    work("everything Java needs")
    shot("04-parts-done")
    own_natives()
    # How much higher the title's buttons can be, for a loader's or a mod's own: this point is in both.
    moved = 8 if loader == "NeoForge" else 0
    if "driver" in wishes:
        driver()
    wish = next((w for w in wishes if w not in ("driver", "texture", "friends")), "")
    if wish and wish not in ("vulkan", "opengl") and game != "pack" and not wish.startswith("mod-"):
        renderer = {"mobileglues": "MobileGlues", "gl4es": "GL4ES", "krypton": "Krypton", "ltw": "LTW", "zink": "Zink"}[wish]
        print("asked for the renderer", renderer, flush=True)
    need(word("nav_mods"))
    time.sleep(5)
    shot("05-versions")
    if game == "pack":
        game, wish = wish, ""
        numbers = [int(n) for n in re.findall(r"\d+", game)]
        modrinth("Modpacks", loader, game)
        loader = ""
        moved = 8
    else:
        write(word("registry_search"), game)
        shot("06-search")
        # The field itself comes first.
        need(game, last=True)
        time.sleep(6)
        shot("07-install")
        if loader:
            need(loader)
            time.sleep(6)
            if build:
                label = next((x, y) for t, x, y in nodes() if t == STRINGS["java_loader_version"].replace("%1$s", loader))
                tap(*next((x, y) for t, x, y in nodes() if x > label[0] and abs(y - label[1]) < 12))
                time.sleep(2)
                need(build, exact=False)
                time.sleep(2)
            shot("08-loader")
        need(word("registry_install"), last=True)
        time.sleep(2)
        need(word("music_with"))
        time.sleep(3)
        shot("09-installing")
        work(f"installing {name}")
        last = time.time() + 600
        while not where(word("version_ready_later")) and time.time() < last:
            time.sleep(5)
        shot("10-installed")
        if where(word("version_ready_later")):
            need(word("version_ready_later"))
    if wish.startswith("mod-"):
        modrinth("Mods", wish[4:])
        wish = ""
        moved = 8
    if wish:
        need(word("nav_graphics"))
        time.sleep(3)
        if wish in ("vulkan", "opengl"):
            need(word(f"graphics_api_{wish}"))
        else:
            need(word("graphics_api_auto"))
            time.sleep(1)
            need(renderer, exact=False)
        time.sleep(1)
        shot("11-graphics")
    need(word("nav_home"))
    time.sleep(2)
    need(word("play"), last=True)
    time.sleep(5)
    shot("12-opening")
    if where(word("java_check_off")):
        print("mods that break on phones: turned off", flush=True)
        need(word("java_check_off"))
        time.sleep(5)
    began = pressed = time.time()
    while not playing():
        seen = [t for t, _, _ in nodes()]
        # The side button has the same name: with both there, nothing was asked for yet.
        if seen.count(word("play")) > 1 and time.time() - pressed > 45:
            need(word("play"), last=True)
            pressed = time.time()
        wrong = next((t for t in seen if t.startswith(word("registry_failed"))), None)
        if wrong or time.time() - began > 900:
            shot("12-not-opened")
            raise SystemExit(f"the game didn't open: {wrong}")
        time.sleep(3)
    print(f"the game's process is there after {time.time() - began:.0f} s", flush=True)
    for n in range(4):
        time.sleep(8)
        shot(f"13-loading-{n}")
    # Its sounds are the last thing the game loads before the title.
    if not until("loaded", ("Sound engine started", "SoundSystem", "OpenAL initialized", "Narrator library"), 420) and playing():
        (e.OUT / "threads.txt").write_text(sh(f"debuggerd -b {playing()}", timeout=120))
    last = time.time() + 300
    while where(word("cancel_opening")) and time.time() < last:
        time.sleep(5)
    time.sleep(35)
    shot("20-title")
    if "driver" in wishes:
        e.expect("the game has the other driver", "Vulkan driver: Test" in sh("logcat -d -s PojarushVulkan"), True)
        e.expect("the game is drawn with the other driver", "Imported " in log(), True)
    if not playing():
        return
    if numbers[:2] >= [1, 13] or numbers[:2] >= [1, 6] and game[0] not in "ab":
        resolutions()
    scale = 1
    while WIDTH / (scale + 1) >= 320 and HEIGHT / (scale + 1) >= 240:
        scale += 1
    middle = HEIGHT / scale / 4
    button(0, middle + 48 + 10 - moved, scale)
    time.sleep(3)
    shot("21-singleplayer")
    if game.startswith("a"):
        button(0, HEIGHT / scale / 6 + 10, scale)
    else:
        button(79, -42, scale)
        time.sleep(3)
        shot("22-create")
        if game.startswith("b"):
            button(0, middle + 118, scale)
        else:
            button(-80, -18, scale)
    if game[0] in "ab" or numbers[:2] < [1, 3]:
        # They have no server inside to say it.
        time.sleep(60)
    else:
        if not until("in the world", ("joined the game", "logged in with entity id"), 600) and playing():
            pid = playing()
            (e.OUT / "threads.txt").write_text(sh(f"top -H -b -n 1 -p {pid} | head -40; debuggerd -b {pid}", timeout=120))
    time.sleep(40)
    shot("23-world")
    if not playing():
        return
    sh(f"input swipe {WIDTH * 3 // 4} {HEIGHT // 2} {WIDTH * 3 // 4 - 300} {HEIGHT // 2} 500")
    time.sleep(4)
    shot("24-turned")
    # From the front, with the skin of the launcher and the icon beside the name in the list (java-agent/).
    sh("input keyevent 135; input keyevent 135")
    time.sleep(4)
    shot("24-from-the-front")
    sh("input keyevent 135; sleep 1; input keyevent --longpress 61")
    shot("24-list")
    # A key of a real keyboard, as the emulator's is.
    sh("input keyevent 33")
    time.sleep(4)
    shot("25-inventory")
    sh("input keyevent 33")
    time.sleep(2)
    sh("input keyevent 48")
    time.sleep(4)
    shot("26-chat")
    sh("input text hello123")
    time.sleep(2)
    shot("27-chat-written")
    sh("input keyevent 66")
    time.sleep(3)
    shot("28-chat-sent")
    text = log()
    print("chat:", [l for l in text.splitlines() if "hello" in l][:3], flush=True)
    if "friends" in wishes:
        friends(scale)
    sh("input keyevent 3")
    time.sleep(5)
    sh(f"am start -n {PKG}/com.wanderstest3.pojarush.MainActivity")
    time.sleep(10)
    shot("29-back")
    sh("input keyevent 111")
    time.sleep(3)
    shot("30-menu")


def main():
    e.OUT = Path(sys.argv[2])
    e.OUT.mkdir(parents=True, exist_ok=True)
    adb("wait-for-device")
    sh("logcat -G 16M")
    print(sh("getprop ro.opengles.version; dumpsys SurfaceFlinger | grep -m3 GLES"), flush=True)
    try:
        play(sys.argv[3])
    except SystemExit as wrong:
        failures.append(str(wrong))
        shot("99-end")
    text = log()
    print("\n".join(text.splitlines()[-120:]), flush=True)
    for name in ("logs", "crash-reports", "options.txt"):
        adb("pull", f"{folder()}/{name}", str(e.OUT / name))
    print(sh(f"cat {DATA}/files/pojarush/java/home/exit-code; ls -la {JAVA}/versions '{folder()}'; du -sh {DATA}/files/pojarush/java/*"), flush=True)
    crashed = e.finish()
    return 1 if crashed or failures else 0


if __name__ == "__main__":
    if sys.argv[3].partition(":")[0] == "tour":
        import emulator_tour
        sys.exit(emulator_tour.main())
    sys.exit(main())
