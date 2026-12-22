#!/bin/bash
# Runs horizon-prepare as HorizonManager.runPrepare does, with Android's C library.
#
#     prepare_as_phone.sh PROGRAMS TEMP BUNDLE
#
# TEMP holds minecraft/ (fetch_minecraft.py), universal.tar.xz and bin-arm64.tar.xz.
set -euo pipefail
programs=$(realpath "$1") temp=$(realpath "$2") bundle=$(realpath "$3")
phone="$temp/phone"
app="$phone/files/pojarush"
mkdir -p "$app/horizon/java/bin" "$app/runtimes/jre-25" "$phone/cache/horizon-tmp" "$phone/lib"
cp "$programs"/* "$phone/lib/"
cp -r "$bundle" "$app/horizon/prepare"
cp -r "$temp/minecraft" "$app/horizon/minecraft"
for part in universal bin-arm64; do tar xJf "$temp/$part.tar.xz" -C "$app/runtimes/jre-25"; done
in=/data/pojarush
ln -sf "$in/lib/libpojajava.so" "$app/horizon/java/bin/java"
cat > "$phone/run.sh" <<EOF
unset LD_LIBRARY_PATH LD_PRELOAD PREFIX
export JAVA_HOME=$in/files/pojarush/horizon/java POJARUSH_JAVA_HOME=$in/files/pojarush/runtimes/jre-25
export PATH=\$JAVA_HOME/bin:/system/bin HOME=$in/files/pojarush/horizon TMPDIR=$in/cache/horizon-tmp
export _JAVA_OPTIONS="-Djava.io.tmpdir=\$TMPDIR -Djava.awt.headless=true"
cd $in/files/pojarush/horizon/prepare
id; ls -ld /tmp /system/lib64/libz.so 2>&1
java -version
exec $in/lib/libhorizon_prepare.so --prepare --root $in/files/pojarush/horizon/prepare --minecraft-dir $in/files/pojarush/horizon/minecraft --server-jar $in/files/pojarush/horizon/minecraft/server-26.3.jar
EOF
sudo chown -R 1000:1000 "$phone"
code=0
time sudo docker run --rm --privileged --user 1000:1000 -v "$phone:$in" --entrypoint /system/bin/sh termux/termux-docker:aarch64 "$in/run.sh" || code=$?
sudo chmod -R a+rX "$phone"
if [ "$code" != 0 ]; then
  echo "exit code $code"
  find "$app/horizon/prepare/.local" -name "*.log" -size +0 | while read -r log; do echo "== $log"; tail -n 25 "$log"; done
fi
exit "$code"
