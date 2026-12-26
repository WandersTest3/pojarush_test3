#!/usr/bin/env python3
"""Runs the programs of Forge's installers as the launcher does (ForgeInstaller.kt, JavaProgram.kt), with the
Java it downloads and Android's C library (Termux's Docker image), on an ARM machine.

    java_as_phone.py ABI TEMP GAME...        (from the repository's folder)

What comes from Mojang and Forge stays in TEMP.
"""
import hashlib
import json
import re
import shutil
import subprocess
import sys
import tarfile
import time
import urllib.request
import zipfile
from pathlib import Path

ABI, TEMP, GAMES = sys.argv[1], Path(sys.argv[2]).resolve(), sys.argv[3:]
IMAGE, PLATFORM = {"arm64-v8a": ("aarch64", "linux/arm64"), "armeabi-v7a": ("arm", "linux/arm/v7")}[ABI]
FORGE = "https://maven.minecraftforge.net/net/minecraftforge/forge"
IN = "/data/pojarush"
phone = TEMP / f"java-{ABI}"


def get(url, file):
    if not file.is_file():
        file.parent.mkdir(parents=True, exist_ok=True)
        for turn in range(4):
            try:
                file.write_bytes(urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "Pojarush"}), timeout=90).read())
                break
            except OSError:
                if turn == 3:
                    raise
                time.sleep(5)
    return file


def read(url):
    return json.loads(get(url, TEMP / "lists" / re.sub(r"\W", "-", url)).read_text())


def place(name):
    name, _, kind = name.partition("@")
    group, artifact, version, *more = name.split(":")
    return f"{group.replace('.', '/')}/{artifact}/{version}/{artifact}-{version}{''.join('-' + m for m in more)}.{kind or 'jar'}"


def java(major):
    folder = phone / f"jre-{major}"
    if not folder.is_dir():
        source = re.search(r'https://raw[^"]*/java/', Path("Pojarush/src/main/java/com/wanderstest3/pojarush/javaedition/Components.kt").read_text())[0]
        part = next(c for c in json.loads(Path("Pojarush/src/main/assets/java/index.json").read_text())["components"] if c["id"] == f"jre-{major}")
        for f in part["files"].get("universal", []) + part["files"][ABI]:
            file = get(source + f["path"], TEMP / "parts" / f["path"])
            assert hashlib.sha256(file.read_bytes()).hexdigest() == f["sha256"], f["path"]
            with tarfile.open(file) as tar:
                tar.extractall(folder, filter="tar")
    return folder


def steps(game, major):
    number = read("https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json")["promos"]
    number = f"{game}-{number.get(game + '-recommended') or number[game + '-latest']}"
    installer = zipfile.ZipFile(get(f"{FORGE}/{number}/forge-{number}-installer.jar", TEMP / "installers" / f"{number}.jar"))
    profile = json.loads(installer.read("install_profile.json"))
    libraries = phone / "libraries"
    for entry in installer.namelist():
        if entry.startswith("maven/") and not entry.endswith("/"):
            (libraries / entry[6:]).parent.mkdir(parents=True, exist_ok=True)
            (libraries / entry[6:]).write_bytes(installer.read(entry))
    for library in profile["libraries"]:
        artifact = library["downloads"]["artifact"]
        if artifact["url"]:
            get(artifact["url"], libraries / artifact["path"])
    work = phone / "work" / game
    work.mkdir(parents=True, exist_ok=True)
    data = {}
    for key, value in profile["data"].items():
        value = value["client"]
        if value.startswith("/"):
            (work / Path(value).name).write_bytes(installer.read(value[1:]))
            value = f"{IN}/work/{game}/{Path(value).name}"
        elif value.startswith("["):
            value = f"{IN}/libraries/{place(value[1:-1])}"
        data[key] = value.strip("'")
    shutil.copy(client(game), work / "client.jar")
    data |= {"SIDE": "client", "MINECRAFT_JAR": f"{IN}/work/{game}/client.jar", "MINECRAFT_VERSION": game, "ROOT": f"{IN}/work", "INSTALLER": f"{IN}/none", "LIBRARY_DIR": f"{IN}/libraries"}

    def fill(text):
        if text.startswith("["):
            return f"{IN}/libraries/{place(text[1:-1])}"
        return re.sub(r"\{([^{}]+)\}", lambda m: data.get(m[1], m[0]), text).strip("'")

    for step in profile["processors"]:
        if "client" not in step.get("sides", ["client"]):
            continue
        jar = place(step["jar"])
        main = re.search(r"Main-Class: *(\S+)", zipfile.ZipFile(libraries / jar).read("META-INF/MANIFEST.MF").decode())[1]
        path = ":".join(f"{IN}/libraries/{p}" for p in [jar] + [place(c) for c in step["classpath"]])
        yield main, ["-cp", path, main] + [fill(a) for a in step["args"]], {fill(k): fill(v) for k, v in step.get("outputs", {}).items()}


def version(game):
    listed = read("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json")["versions"]
    return read(next(v["url"] for v in listed if v["id"] == game))


def client(game):
    return get(version(game)["downloads"]["client"]["url"], TEMP / "clients" / f"{game}.jar")


def run(major, arguments):
    line = [f"{IN}/lib/libpojajava.so", "-Xmx768M", "-XX:+UseSerialGC", "-Djava.awt.headless=true", f"-Djava.io.tmpdir={IN}/tmp", f"-Duser.home={IN}/tmp", *arguments]
    script = f"unset LD_LIBRARY_PATH LD_PRELOAD PREFIX\nexport POJARUSH_JAVA_HOME={IN}/jre-{major} JAVA_HOME={IN}/jre-{major} HOME={IN}/tmp TMPDIR={IN}/tmp\ncd {IN}/work\nexec " + " ".join("'" + a + "'" for a in line)
    (phone / "run.sh").write_text(script)
    subprocess.run(["sudo", "chown", "-R", "1000:1000", str(phone)], check=True)
    subprocess.run(["sudo", "chmod", "-R", "a+rwX", str(phone)], check=True)
    began = time.time()
    try:
        done = subprocess.run(["sudo", "docker", "run", "--rm", "--name", "phone", "--privileged", "--platform", PLATFORM, "--user", "1000:1000", "-v", f"{phone}:{IN}", "--entrypoint", "/system/bin/sh", f"termux/termux-docker:{IMAGE}", f"{IN}/run.sh"], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, errors="replace", timeout=400)
        code, text = done.returncode, done.stdout
    except subprocess.TimeoutExpired as hung:
        subprocess.run(["sudo", "docker", "kill", "phone"])
        code, text = "hung", (hung.stdout or b"").decode(errors="replace")
    subprocess.run(["sudo", "chmod", "-R", "a+rwX", str(phone)], check=True)
    return code, text, time.time() - began


def main():
    (phone / "lib").mkdir(parents=True, exist_ok=True)
    (phone / "tmp").mkdir(exist_ok=True)
    for name in ("libpojajava.so", "libc++_shared.so"):
        shutil.copy(f"Pojarush/src/main/jniLibs/{ABI}/{name}", phone / "lib")
        (phone / "lib" / name).chmod(0o755)
    wrong = 0
    for game in GAMES:
        major = next(j for j in (8, 17, 21, 25) if j >= version(game).get("javaVersion", {}).get("majorVersion", 8))
        java(major)
        for name, arguments, outputs in steps(game, major):
            code, text, took = run(major, arguments)
            print(f"{ABI} {game} Java {major}: {name}: {code} in {took:.0f} s", flush=True)
            if code != 0:
                print("\n".join(text.splitlines()[-40:]), flush=True)
                wrong += 1
                break
            for file, sha1 in outputs.items():
                file = phone / Path(file).relative_to(IN)
                same = hashlib.sha1(file.read_bytes()).hexdigest() == sha1
                whole = same or zipfile.ZipFile(file).testzip() is None
                print(f"  {file.name}: {'as Forge has it' if same else 'compressed otherwise' if whole else 'broken'}", flush=True)
                wrong += not whole
    return 1 if wrong else 0


if __name__ == "__main__":
    sys.exit(main())
