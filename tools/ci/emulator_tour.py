#!/usr/bin/env python3
"""Goes through the launcher's pages of both areas in an Android emulator as a player does, downloads and
opens a Minecraft Java, and takes pictures (.github/workflows/emulator.yml).

    emulator_tour.py APK OUT
"""
import gzip
import json
import re
import struct
import sys
import time
import zlib
from pathlib import Path

import emulator as e
import emulator_java as j
from emulator import DATA, FORMAT, GAME, PKG, PREPARED, VERSION, adb, back, expect, failures, nodes, own, prefs, press, sh, shot, start, where
from emulator_java import STRINGS, WIDTH, HEIGHT, need, word, work

GAME_VERSION = "1.21.1"
# Songs to test the player with, which the repository doesn't have: song0.mp3 to song2.mp3 with a title and a cover,
# and "No tags.ogg" with nothing but its name.
SONGS = Path(__file__).with_name("songs")
RUST = "/data/media/0/Pojarush_Test3/horizon"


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


def frames(label, most, process=PKG, seconds=8):
    """What moves by itself is drawn a few times a second, and not on every picture of the screen."""
    def drawn():
        for _ in range(6):
            said = sh(f"dumpsys gfxinfo {PKG}")
            parts = re.split(r"\*\* Graphics info for pid \d+ \[(.*?)\] \*\*", said)[1:]
            found = [re.search(r"Total frames rendered: (\d+)", part) for name, part in zip(parts[::2], parts[1::2]) if name == process]
            if found and found[0]:
                return int(found[0][1])
    before = drawn()
    if before is None:
        # A process that is too busy doesn't answer.
        return print(f"{label}: Android doesn't say how many pictures {process} drew", flush=True)
    began = time.time()
    time.sleep(seconds)
    after = drawn()
    if after is None:
        return print(f"{label}: Android doesn't say how many pictures {process} drew", flush=True)
    rate = (after - before) / (time.time() - began)
    print(f"{label}: {rate:.1f} pictures a second", flush=True)
    expect(f"{label} is drawn at most {most} times a second, and moves", 0 < rate <= most, True)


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


def world(folder, name, game):
    """A world as far as the launcher looks into one: the Minecraft that last saved it."""
    def text(value):
        return len(value).to_bytes(2, "big") + value.encode()
    version = b"\x0a" + text("Version") + b"\x08" + text("Name") + text(game) + b"\x00"
    level = Path("/tmp/level.dat")
    level.write_bytes(gzip.compress(b"\x0a\x00\x00\x0a" + text("Data") + version + b"\x00\x00"))
    sh(f"mkdir -p '{folder}/saves/{name}'")
    adb("push", str(level), f"{folder}/saves/{name}/level.dat")


def picture(path, width, height, colour):
    """A PNG of the size of a skin or a cape, in squares of two shades of [colour]."""
    def part(name, data):
        return struct.pack(">I", len(data)) + name + data + struct.pack(">I", zlib.crc32(name + data))
    rows = b"".join(b"\0" + b"".join(bytes(c * (3 if (x // 2 + y // 2) % 2 else 2) // 3 for c in colour) + b"\xff" for x in range(width)) for y in range(height))
    path.write_bytes(b"\x89PNG\r\n\x1a\n" + part(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)) + part(b"IDAT", zlib.compress(rows)) + part(b"IEND", b""))


def wardrobe():
    """Skins and capes that the player put in the launcher before."""
    skins = f"/data/media/0/Android/data/{PKG}/files/skins"
    for folder, size, colours in (("library", (64, 64), ((200, 60, 60), (60, 160, 80), (90, 90, 220))), ("capes", (64, 32), ((220, 180, 40), (120, 40, 160)))):
        sh(f"mkdir -p {skins}/{folder}")
        for n, colour in enumerate(colours):
            picture(Path("/tmp/look.png"), *size, colour)
            adb("push", "/tmp/look.png", f"{skins}/{folder}/look{n}.png")


def shared_folder():
    """A game folder from before 3.0.6, which both Minecrafts in Rust had."""
    folder = f"{RUST}/game"
    sh(f"mkdir -p {folder}/mods {folder}/mods-26.3 {folder}/resourcepacks {DATA}/files/pojarush/horizon/prepare/.local/horizon-client/26.3")
    sh(f"echo new > {folder}/mods/new.hmod; echo old > {folder}/mods-26.3/old.hmod; echo pack > {folder}/resourcepacks/pack.zip")
    sh(f"echo mod.new:true > {folder}/horizon-mods.txt; echo mod.old:true > {folder}/horizon-mods-26.3.txt; echo fov:0.5 > {folder}/options.txt")
    world(folder, "Old", "26.3")
    world(folder, "New", "26.4.1")
    # As Android leaves what an app writes there.
    shared = RUST.rsplit("/", 1)[0]
    sh(f"touch {folder}/.pojarush-settings; chown -R media_rw:media_rw {shared}; find {shared} -type d -exec chmod 2770 {{}} +; find {shared} -type f -exec chmod 660 {{}} +")


def folders():
    """Each has its own now, and nothing was lost on the way."""
    def there(folder):
        return sorted(sh(f"cd {RUST}/{folder} && find mods saves resourcepacks -mindepth 1 -maxdepth 1 ! -name .nomedia; cat horizon-mods.txt; grep fov options.txt").split())
    expect("26.4.1's folder", there("game-26.4.1"), sorted(["mods/new.hmod", "saves/Old", "saves/New", "resourcepacks/pack.zip", "mod.new:true", "fov:0.5"]))
    expect("26.3's folder", there("game-26.3"), sorted(["mods/old.hmod", "saves/Old", "resourcepacks/pack.zip", "mod.old:true", "fov:0.5"]))


def rust():
    shot("01-home-rust")
    folders()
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
    for n in range(3):
        scroll()
        shot(f"17-graphics-rust-{n}")
    home("18-home")
    frames("the skin on the home page", 14)


def tap(x, y):
    """A place of a 2400 by 1080 screen: the system doesn't read a window that keeps moving."""
    e.tap(WIDTH * x // 2400, HEIGHT * y // 1080)


def accounts():
    """Who plays and how they look: a skin and a cape from those put in the launcher before."""
    home("19-home")
    look(word("nav_accounts"), "19-accounts", wait=4)
    def step(x, y, name, wait=3):
        tap(x, y)
        time.sleep(wait)
        shot(name)
    step(1878, 415, "19-skins", 5)
    step(714, 555, "19-skin-worn")
    step(1140, 333, "19-skin-site", 25)
    back()
    time.sleep(3)
    shot("19-skins-after-site")
    back()
    time.sleep(2)
    step(1878, 525, "19-capes", 5)
    step(714, 555, "19-cape-worn")
    back()
    time.sleep(2)
    step(1866, 714, "19-accounts-after")
    kept = sh(f"ls /data/media/0/Android/data/{PKG}/files/skins")
    print(kept, flush=True)
    expect("a skin and a cape are worn", [end in kept for end in ("wanders_test3.png", "wanders_test3.cape.png")], [True, True])
    back()


def report(name, area, other):
    """The page of a report knows which version it is about, and shows only its area's."""
    look(word("report_button"), name)
    expect("the version is chosen already", has(area), True)
    press(area, exact=False)
    time.sleep(2)
    shot(f"{name}-versions")
    expect(f"none of the other area", has(other), False)


def reports():
    report("20-report", "Rust · Minecraft 26.4.1", "Java · ")
    expect("both Minecrafts in Rust", has("26.3"), True)
    look(word("report_general"), "22-report-general", wait=5)
    look(word("suggest_only"), "23-suggestion")
    expect("a suggestion asks for no pictures", has(word("report_add_photos")), False)
    back()
    look("???", "24-soon")
    e.tap(WIDTH // 2, HEIGHT // 4)
    time.sleep(1)
    look(word("info_short"), "25-info")
    look(word("third_party_licenses"), "26-licenses")
    look("Horizon (LGPL-3.0-or-later)", "27-license")
    back()
    back()


def playing_music():
    pid = sh(f"pidof {PKG}").split()
    return any(f"/{p} state:started" in sh("dumpsys audio | grep AudioPlaybackConfiguration") for p in pid)


def music():
    """The songs with what their files say of them, the player, its sound and a playlist."""
    if not SONGS.is_dir():
        return print("no songs to play")
    look(word("nav_music"), "26-music", wait=5)
    expect("the songs' own names", [has(t) for t in ("Nether Sunrise", "Creeper Waltz", "Deep Slate", "No tags")], [True] * 4)
    press("Creeper Waltz")
    time.sleep(4)
    shot("26-music-plays")
    expect("a song plays", playing_music(), True)
    press(word("music_next"))
    press(word("music_repeat"))
    press(word("music_favorites"), last=True)
    press(word("music_playlists"))
    time.sleep(1)
    look(word("music_favorites"), "26-music-favorites", last=True)
    back()
    look(word("music_sound"), "27-music-sound")
    press(word("music_muffled"))
    press(word("music_bass"))
    time.sleep(3)
    shot("27-music-effects")
    expect("it still plays", playing_music(), True)
    press(word("music_playlists"))
    time.sleep(1)
    look(word("music_new_playlist"), "28-music-naming")
    j.write(word("java_name"), "Test")
    press("OK")
    time.sleep(2)
    press("Test")
    time.sleep(1)
    press(word("music_add_songs"))
    time.sleep(1)
    press("Nether Sunrise", last=True)
    press("Deep Slate", last=True)
    press("OK")
    time.sleep(2)
    shot("28-music-playlist")
    expect("the playlist has its songs", has("Nether Sunrise") and has("Deep Slate"), True)
    back()
    look(word("music_songs"), "29-music-songs")
    press("Deep Slate", last=True)
    look(word("music_words"), "29-music-words", wait=6)
    expect("its words", has("Home before the night"), True)
    press("Follow the light", exact=False)
    time.sleep(1)
    shot("29-music-words-tapped")
    sh("input keyevent 3")
    time.sleep(4)
    expect("it goes on behind", playing_music(), True)
    sh("cmd statusbar expand-notifications")
    time.sleep(3)
    shot("29-music-behind")
    sh("cmd statusbar collapse")
    start()
    time.sleep(3)
    expect("and in the launcher again", playing_music(), True)
    press(word("nav_music"))
    time.sleep(2)
    press(word("music_pause"))
    time.sleep(1)
    expect("it pauses", playing_music(), False)
    shot("29-music-paused")
    sh("input keyevent 3; sleep 2")
    start()
    time.sleep(3)
    expect("paused, it stays so", playing_music(), False)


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
    for n in range(5):
        scroll()
        shot(f"45-graphics-java-{n}")
    home("46-home-java")
    report("47-report", f"Java · {GAME_VERSION}", "Rust · ")
    back()
    back()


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
    e.tap(WIDTH * 3 // 10, HEIGHT * 11 // 20)
    time.sleep(8)
    shot("55-picture")
    if has(word("overlay_close")):
        at = f"{WIDTH * 2 // 5} {HEIGHT // 2}"
        sh(f"input tap {at}; input tap {at}")
        time.sleep(2)
        shot("55-picture-close")
    else:
        failures.append("the picture didn't open")
    back()
    look(word("java_versions"), "56-files", wait=6)
    look(word("page_details"), "57-details")
    look(word("registry_tab_download"), "58-file-dialog", wait=8)
    look("Beta", "59-beta")
    # An older one, for the updates to find something.
    need(word("registry_install"), last=True)
    time.sleep(3)
    work("Sodium")
    press(word("nav_controls"))
    press(word("nav_mods"))
    time.sleep(3)
    look(word("mods_tab_shaders"), "60-shaders", wait=12)
    press(word("mods_tab_resource"))
    time.sleep(6)
    j.write(word("registry_search"), "Fresh Animations")
    time.sleep(8)
    scroll()
    card()
    time.sleep(6)
    shot("60-fresh-animations")
    for n in range(3):
        sh(f"input swipe {WIDTH * 3 // 4} {HEIGHT * 4 // 5} {WIDTH * 3 // 4} {HEIGHT // 4} 700")
        time.sleep(3)
        shot(f"60-fresh-animations-{n}")
    back()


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
        if turn == "played":
            frames("the loading screen", 26, f"{PKG}:java", 5)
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
    at = where("Menu") or (WIDTH // 2, HEIGHT // 27)
    e.tap(*at)
    time.sleep(3)
    shot("73-floating-menu")
    look(word("skin_tab"), "73-floating-skins", wait=5)
    if SONGS.is_dir():
        look(word("nav_music"), "73-floating-music", wait=4)
        expect("the game plays the launcher's songs", has("Nether Sunrise"), True)
        press(word("music_next"), last=True)
        time.sleep(1)
        shot("73-floating-next")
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


def cpp():
    """The C++ area, whose game isn't in the emulator's APK: its home and its packs."""
    home("77-home")
    look("C++", "77-cpp-about", wait=3)
    press("OK")
    time.sleep(3)
    shot("77-home-cpp")
    look(word("java_versions"), "77-cpp-versions", wait=3)
    press(word("donation_close")) or press("OK")
    look(word("nav_mods"), "78-cpp-packs", wait=6)
    look(word("mods_tab_resource"), "78-cpp-resource", wait=12)
    look(word("mods_tab_shaders"), "78-cpp-shaders", wait=12)
    home("79-home-cpp")
    press("Rust")
    time.sleep(2)


def colours():
    """The text can be read on the brightest and on the darkest color."""
    for name, value in (("white", -1), ("yellow", 0xFFFFE000 - (1 << 32)), ("black", 0xFF000000 - (1 << 32))):
        sh(f"am force-stop {PKG}")
        prefs("pojarush_controls", wallpaper_onboarding_done=True, language=e.LANGUAGE, show_to_players=False, accent_color=value)
        own()
        start()
        shot(f"80-colour-{name}")
        press(word("nav_controls"))
        time.sleep(2)
        shot(f"81-colour-{name}-controls")


def filmed(name, what, seconds=12):
    """A film of what [what] sets off."""
    film = e.subprocess.Popen(["adb", "shell", f"screenrecord --size {WIDTH // 2}x{HEIGHT // 2} --time-limit {seconds} /data/local/tmp/{name}.mp4"])
    time.sleep(1)
    what()
    film.wait(timeout=seconds + 60)
    adb("pull", f"/data/local/tmp/{name}.mp4", str(e.OUT / f"{name}.mp4"))


def opening():
    """The player's arrivals, for a launcher that donated enough for both; the windows of the licenses and of the openings."""
    sh(f"am force-stop {PKG}")
    prefs("pojarush_controls", wallpaper_onboarding_done=True, language=e.LANGUAGE, show_to_players=False, opening="mlg")
    prefs("pojarush_donors", reais=60.0)
    own()
    filmed("89-opening-mlg", start)
    shot("89-opened-mlg")
    sh(f"am force-stop {PKG}")
    prefs("pojarush_controls", wallpaper_onboarding_done=True, language=e.LANGUAGE, show_to_players=False, opening="cave")
    prefs("pojarush_donors", reais=20.0)
    own()
    filmed("90-opening", start)
    shot("90-opened")
    look(word("opening_title"), "91-opening-window")
    cancel()
    back()
    home("92-home")
    look(word("nav_graphics"), "92-graphics")
    press("16:9")
    time.sleep(1)
    shot("92-graphics-16-9")
    home("92-home-again")
    look(word("info_short"), "93-info", wait=4)
    look(word("third_party_licenses"), "94-licenses", wait=4) or look(word("third_party_licenses"), "94-licenses", wait=4)
    name = next((t for t in texts() if t.startswith("Monocraft")), None)
    if name:
        look(name, "95-license", wait=4)
        press("OK")
    press("OK")
    home("95-home")
    look(word("nav_others"), "96-others")
    scroll()
    shot("97-others-below")


PARTS = (rust, accounts, reports, music, cpp, java, downloads, manage, play, colours, opening)


def main():
    """All of it, or only some parts, as in "tour:java+downloads"; what comes after java needs it."""
    wanted = [p for p in "".join(sys.argv[3:4]).partition(":")[2].split("+") if p]
    e.OUT = Path(sys.argv[2])
    e.OUT.mkdir(parents=True, exist_ok=True)
    adb("wait-for-device")
    e.install(sys.argv[1])
    prefs("pojarush_controls", wallpaper_onboarding_done=True, language=e.LANGUAGE, show_to_players=False, virtual_mouse=False, fixed_resolution=True, fixed_width=WIDTH // 2, fixed_height=HEIGHT // 2)
    fake_rust()
    shared_folder()
    wardrobe()
    if SONGS.is_dir():
        sh(f"mkdir -p {DATA}/files/menu_music")
        for song in SONGS.iterdir():
            adb("push", str(song), f"{DATA}/files/menu_music/{song.name}")
    own()
    start()
    for part in PARTS:
        if wanted and part.__name__ not in wanted:
            continue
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
