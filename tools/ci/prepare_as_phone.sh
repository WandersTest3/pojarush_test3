#!/bin/bash
# Runs horizon-prepare as HorizonManager.runPrepare does, with Android's C library.
#
#     prepare_as_phone.sh ABI TEMP        (from the repository's folder)
#
# TEMP holds minecraft/ (fetch_minecraft.py) and the parts of Java (JavaRuntime.kt); the phone's
# folder is TEMP/ABI.
set -euo pipefail
abi=$1 temp=$(realpath "$2")
game=$(python3 -c 'import json; print(json.load(open("horizon/research-lock.json"))["minecraft"]["version"])')
case "$abi" in
  arm64-v8a) part=bin-arm64 image=aarch64 platform=linux/arm64 heap= ;;
  # As on a phone of 32 bits (HorizonManager.prepare and weakDeviceJava).
  armeabi-v7a) part=bin-arm image=arm platform=linux/arm/v7
    weak=$(grep -o 'is64Bit() -> " -XX[^"]*' Pojarush/src/main/java/com/wanderstest3/pojarush/horizon/HorizonManager.kt | cut -d'"' -f2)
    heap="-Xmx1024M${weak:?no options for 32 bits in HorizonManager.kt}" ;;
  *) echo "unknown ABI $abi" >&2; exit 1 ;;
esac
phone="$temp/$abi"
app="$phone/files/pojarush"
mkdir -p "$app/horizon/java/bin" "$app/runtimes/jre-25" "$phone/cache/horizon-tmp" "$phone/lib"
cp Pojarush/src/main/jniLibs/"$abi"/{libhorizon_prepare,libpojajava,libc++_shared}.so "$phone/lib/"
chmod +x "$phone"/lib/*
cp -r Pojarush/src/main/assets/horizon "$app/horizon/prepare"
cp -r "$temp/minecraft" "$app/horizon/minecraft"
for file in universal "$part"; do tar xJf "$temp/$file.tar.xz" -C "$app/runtimes/jre-25"; done
if [ "$abi" = armeabi-v7a ]; then
  # JavaRuntime.fixMath, with its own numbers.
  python3 - "$app/runtimes/jre-25/lib/server/libjvm.so" <<'EOF'
import re
import sys
source = open("Pojarush/src/main/java/com/wanderstest3/pojarush/JavaRuntime.kt").read()
at = int(re.search(r"MATH_ENTRY = (0x[0-9a-f]+)L", source)[1], 16)
was, now = (bytes.fromhex(re.search(rf'MATH_ENTRY_{n} = "([0-9a-f]+)"', source)[1]) for n in ("WAS", "NOW"))
with open(sys.argv[1], "r+b") as library:
    library.seek(at)
    assert library.read(len(was)) == was, "another build of Java"
    library.seek(at)
    library.write(now)
EOF
fi
in=/data/pojarush
ln -sf "$in/lib/libpojajava.so" "$app/horizon/java/bin/java"
cat > "$phone/run.sh" <<EOF
unset LD_LIBRARY_PATH LD_PRELOAD PREFIX
horizon=$in/files/pojarush/horizon
export JAVA_HOME=\$horizon/java POJARUSH_JAVA_HOME=$in/files/pojarush/runtimes/jre-25
export PATH=\$JAVA_HOME/bin:/system/bin HOME=\$horizon TMPDIR=$in/cache/horizon-tmp
export _JAVA_OPTIONS="-Djava.io.tmpdir=\$TMPDIR -Djava.awt.headless=true $heap"
${heap:+export HORIZON_PREPARE_HEAP=1024M}
cd \$horizon/prepare
exec $in/lib/libhorizon_prepare.so --prepare --root \$horizon/prepare --minecraft-dir \$horizon/minecraft --server-jar \$horizon/minecraft/server-$game.jar
EOF
sudo chown -R 1000:1000 "$phone"
code=0
sudo docker run --rm --privileged --platform "$platform" --user 1000:1000 -v "$phone:$in" --entrypoint /system/bin/sh "termux/termux-docker:$image" "$in/run.sh" || code=$?
sudo chmod -R a+rX "$phone"
if [ "$code" != 0 ]; then
  echo "exit code $code"
  find "$app/horizon/prepare/.local" -name "*.log" -size +0 | while read -r log; do echo "== $log"; tail -n 25 "$log"; done
fi
exit "$code"
