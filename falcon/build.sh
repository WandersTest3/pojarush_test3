#!/usr/bin/env bash
# Builds Falcon's game (falcon/README.md) as Pojarush changes it, into the launcher's jniLibs and assets.
#   falcon/build.sh [arm64-v8a x86_64 ...]
# Needs ANDROID_NDK_HOME, cmake, ninja, a C++20 compiler and git.
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
here="$root/falcon"
work=${FALCON_WORK:-$here/build}
ndk=${ANDROID_NDK_HOME:?}
tools="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
openssl=3.5.4
openssl_sha256=967311f84955316969bdb1d8d4b983718ef42338639c621ec4c34fddef355e99
mkdir -p "$work"

if [ ! -d "$work/source/.git" ]; then
    git init -q "$work/source"
    git -C "$work/source" remote add origin https://github.com/itarqos5/Falcon
fi
git -C "$work/source" fetch -q --depth 1 origin "$(cat "$here/COMMIT")"
git -C "$work/source" checkout -q -f FETCH_HEAD
git -C "$work/source" apply "$here/pojarush.patch"

if [ ! -f "$work/openssl.tar.gz" ]; then
    curl -sSLf -o "$work/openssl.tar.gz" "https://github.com/openssl/openssl/releases/download/openssl-$openssl/openssl-$openssl.tar.gz"
fi
echo "$openssl_sha256  $work/openssl.tar.gz" | sha256sum -c - > /dev/null
g++ -std=c++20 -O1 "$work/source/tools/make_blob.cpp" -o "$work/make_blob"

for abi in "${@:-arm64-v8a}"; do
    case $abi in
        arm64-v8a) target=android-arm64 ;;
        armeabi-v7a) target=android-arm ;;
        x86_64) target=android-x86_64 ;;
        *) echo "unknown ABI: $abi"; exit 1 ;;
    esac
    ssl="$work/openssl-$abi"
    if [ ! -f "$ssl/lib/libssl.a" ]; then
        rm -rf "$work/ssl-$abi" && mkdir "$work/ssl-$abi" && tar -xzf "$work/openssl.tar.gz" -C "$work/ssl-$abi" --strip-components 1
        (cd "$work/ssl-$abi" && export ANDROID_NDK_ROOT="$ndk" PATH="$tools:$PATH" &&
            ./Configure "$target" -D__ANDROID_API__=26 no-shared no-tests no-apps --prefix="$ssl" --libdir=lib > /dev/null &&
            make -j"$(nproc)" build_libs > make.log 2>&1 && make install_dev > /dev/null)
        rm -rf "$work/ssl-$abi"
    fi
    cmake -S "$work/source" -B "$work/$abi" -G Ninja -DCMAKE_BUILD_TYPE=Release \
        -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_static \
        -DFALCON_HOST_MAKE_BLOB="$work/make_blob" -DPOJARUSH_JNI="$here/bridge.cpp" \
        -DOPENSSL_ROOT_DIR="$ssl" -DOPENSSL_INCLUDE_DIR="$ssl/include" -DOPENSSL_CRYPTO_LIBRARY="$ssl/lib/libcrypto.a" -DOPENSSL_SSL_LIBRARY="$ssl/lib/libssl.a"
    cmake --build "$work/$abi" --target falcon_client -j"$(nproc)"
    out="$root/Pojarush/src/main/jniLibs/$abi"
    mkdir -p "$out"
    "$tools/llvm-strip" --strip-unneeded -o "$out/libfalcon_game.so" "$(find "$work/$abi" -name libfalcon_game.so | head -1)"
done

assets="$root/Pojarush/src/main/assets/falcon"
mkdir -p "$assets"
cp "$work/source/certs/cacert.pem" "$assets/cacert.pem"
cp "$here/LICENSE" "$assets/LICENSE.txt"
cp "$here/NOTICE" "$assets/NOTICE.txt"
