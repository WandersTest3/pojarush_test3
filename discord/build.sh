#!/usr/bin/env bash
# Builds what connects the launcher to Discord's library (README.md):
#   ANDROID_NDK_HOME=/path/to/ndk ./discord/build.sh discord_partner_sdk.aar
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
: "${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME to an Android NDK (r25 or newer)}"
AAR="${1:?the discord_partner_sdk.aar that Discord gives}"
TC="$(echo "$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/*/bin)"
SDK="$(mktemp -d)"
trap 'rm -rf "$SDK"' EXIT
[ "$(realpath "$AAR")" = "$HERE/discord_partner_sdk.aar" ] || cp "$AAR" "$HERE/discord_partner_sdk.aar"
unzip -qo "$HERE/discord_partner_sdk.aar" 'prefab/*' -d "$SDK"
MODULE="$SDK/prefab/modules/discord_partner_sdk"

for abi in ${ABIS:-arm64-v8a armeabi-v7a}; do
  case "$abi" in
    arm64-v8a) triple=aarch64-linux-android ;;
    armeabi-v7a) triple=armv7a-linux-androideabi ;;
    x86_64) triple=x86_64-linux-android ;;
    *) echo "unknown ABI $abi" >&2; exit 1 ;;
  esac
  out="$HERE/jniLibs/$abi"
  mkdir -p "$out"
  "$TC/${triple}26-clang++" -std=c++17 -O2 -fPIC -fvisibility=hidden -ffunction-sections -fdata-sections -Wall -I"$MODULE/include" \
    -shared -static-libstdc++ -Wl,--gc-sections -Wl,--exclude-libs,ALL -Wl,--no-undefined -Wl,-z,max-page-size=16384 -Wl,-soname,libpojarush_discord.so \
    -o "$out/libpojarush_discord.so" "$HERE/discord.cpp" "$MODULE/libs/android.$abi/libdiscord_partner_sdk.so" -llog
  "$TC/llvm-strip" "$out/libpojarush_discord.so"
done
