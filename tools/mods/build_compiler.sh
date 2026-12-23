#!/usr/bin/env bash
# The programs the phone's mod compiler ships in the APK (ModCompiler.kt): proot with its loader,
# and Horizon's mod tool as a static Linux binary. Needs the Android NDK r25c ($NDK; this proot
# doesn't build with a newer one), rustup with the
# engine's Rust and its musl targets, zig (pip install ziglang), git and python3.
#
#   tools/mods/build_compiler.sh [out]    writes out/<abi>/lib*.so, by default into jniLibs
#
# ABIS="x86_64" builds one of them alone, as the emulator test does (x86_64 isn't kept in Git).
set -euo pipefail
repo=$(cd "$(dirname "$0")/../.." && pwd)
out=${1:-$repo/Pojarush/src/main/jniLibs}
ndk=${NDK:?set NDK to an Android NDK}/toolchains/llvm/prebuilt/linux-x86_64/bin
proot_commit=334e5204577288cb7c526be65b6668afde0aae95
talloc_commit=d90569e95e19be34c7e4b8b7d18b7cd0025ac330
rust=$(tr -d '[:space:]' < "$repo/horizon/tools/ci/rust-version")
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

git -C "$work" init -q proot
git -C "$work/proot" fetch -q --depth 1 https://github.com/termux/proot "$proot_commit"
git -C "$work/proot" checkout -q FETCH_HEAD
git -C "$work" init -q samba
git -C "$work/samba" remote add origin https://github.com/samba-team/samba
git -C "$work/samba" sparse-checkout set lib/talloc
git -C "$work/samba" fetch -q --depth 1 --filter=blob:none origin "$talloc_commit"
git -C "$work/samba" checkout -q FETCH_HEAD

mkdir -p "$work/stub"
cat > "$work/stub/replace.h" <<'H'
#include <errno.h>
#include <stdarg.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <sys/auxv.h>
#define HAVE_INTPTR_T 1
#define HAVE_VA_COPY 1
#define HAVE_CONSTRUCTOR_ATTRIBUTE 1
#define HAVE_GETAUXVAL 1
#define TALLOC_BUILD_VERSION_MAJOR TALLOC_VERSION_MAJOR
#define TALLOC_BUILD_VERSION_MINOR TALLOC_VERSION_MINOR
#define TALLOC_BUILD_VERSION_RELEASE 0
#ifndef MIN
#define MIN(a, b) ((a) < (b) ? (a) : (b))
#endif
static inline void memset_explicit(void *p, int c, size_t n)
{
	memset(p, c, n);
	__asm__ __volatile__("" : : "r"(p) : "memory");
}
H

printf '#!/bin/sh\nargs=""\nfor x; do case "$x" in --target=*) ;; *) args="$args \\"$x\\"";; esac; done\neval exec python3 -m ziglang cc -target "${0##*cc-}-linux-musl" "$args"\n' > "$work/cc-aarch64"
cp "$work/cc-aarch64" "$work/cc-x86_64"
printf '#!/bin/sh\nexec python3 -m ziglang ar "$@"\n' > "$work/ar"
chmod +x "$work/cc-aarch64" "$work/cc-x86_64" "$work/ar"

for abi in ${ABIS:-arm64-v8a x86_64}; do
  case $abi in arm64-v8a) arch=aarch64 ;; x86_64) arch=x86_64 ;; *) echo "no compiler for $abi" >&2; exit 1 ;; esac
  cc=$ndk/$arch-linux-android26-clang
  build=$work/$arch
  mkdir -p "$build/lib" "$build/inc" "$out/$abi"
  "$cc" -O2 -fPIC -I"$work/stub" -I"$work/samba/lib/talloc" -c "$work/samba/lib/talloc/talloc.c" -o "$build/talloc.o"
  "$ndk/llvm-ar" rcs "$build/lib/libtalloc.a" "$build/talloc.o"
  cp "$work/samba/lib/talloc/talloc.h" "$build/inc/"
  cp -r "$work/proot/src" "$build/src"
  args=(-C "$build/src" -f GNUmakefile CC="$cc" LD="$cc" STRIP="$ndk/llvm-strip" OBJCOPY="$ndk/llvm-objcopy"
    OBJDUMP="$ndk/llvm-objdump" PROOT_UNBUNDLE_LOADER=.
    LDFLAGS="-L../lib -ltalloc -Wl,-z,noexecstack -Wl,-z,max-page-size=16384")
  flags="-D_FILE_OFFSET_BITS=64 -D_GNU_SOURCE -I. -I./ -I../inc"
  # The loader is freestanding, with a basename of its own: string.h is for proot alone.
  make "${args[@]}" CPPFLAGS="$flags" loader/loader loader/loader-m32
  # The offset of a symbol of the loader, which the Makefile takes with gawk.
  if [ "$arch" = aarch64 ]; then
    "$ndk/llvm-readelf" -s "$build/src/loader/loader" | python3 -c '
import sys
v = {f[-1]: int(f[1], 16) for f in map(str.split, sys.stdin) if len(f) >= 8 and f[-1] in ("pokedata_workaround", "_start")}
print("#include <unistd.h>\nconst ssize_t offset_to_pokedata_workaround=%d;" % (v["pokedata_workaround"] - v["_start"]))
' > "$build/src/loader/loader-info.c"
  fi
  make "${args[@]}" CPPFLAGS="$flags -include string.h" proot
  "$ndk/llvm-strip" -o "$out/$abi/libproot.so" "$build/src/proot"
  "$ndk/llvm-strip" -o "$out/$abi/libprootloader.so" "$build/src/loader/loader"

  target=$arch-unknown-linux-musl
  upper=$(echo "$target" | tr 'a-z-' 'A-Z_')
  # From horizon/, where Cargo finds the engine's settings.
  (cd "$repo/horizon" && env "CC_${target//-/_}=$work/cc-$arch" "AR_${target//-/_}=$work/ar" "CARGO_TARGET_${upper}_LINKER=rust-lld" \
    CARGO_PROFILE_RELEASE_OPT_LEVEL=s CARGO_PROFILE_RELEASE_LTO=thin CARGO_PROFILE_RELEASE_STRIP=true \
    CARGO_PROFILE_RELEASE_DEBUG=0 CARGO_PROFILE_RELEASE_PANIC=abort \
    cargo "+$rust" build --release -p cargo-horizon-mod --target "$target")
  cp "${CARGO_TARGET_DIR:-$repo/horizon/target}/$target/release/cargo-horizon-mod" "$out/$abi/libcargohorizonmod.so"
done
