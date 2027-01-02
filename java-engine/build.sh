#!/usr/bin/env bash
# Builds what Minecraft Java needs on a phone from its sources (README.md):
#   ANDROID_NDK_HOME=/path/to/ndk ./java-engine/build.sh <output folder> [parts...]
#   ABIS="arm64-v8a" builds one of them only; x86_64 is for an emulator.
# Parts: bridge driver glfw lwjgl lwjgl2 java8 awt cacio jna openal freetype sdl shaders mobileglues krypton gl4es ltw mesa.
# MAVEN is another address of Maven Central, for cacio and jna.
# lwjgl2 and java8 need a JDK 8 in JAVA8_HOME (and ant), the renderers a newer NDK (r27).
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
OUT="$(mkdir -p "$1" && cd "$1" && pwd)"
shift
PARTS=("${@:-bridge}")
: "${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME to an Android NDK (r25 or newer)}"
SOURCES="${SOURCES:-$OUT/sources}"
BUILD="$OUT/build"
API=26
TC="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
JOBS="$(nproc)"
mkdir -p "$SOURCES" "$BUILD"

source_of() { # name repository tag
  if [ ! -d "$SOURCES/$1" ]; then
    git -c advice.detachedHead=false clone -q --depth 1 --branch "$3" "$2" "$SOURCES/$1"
  fi
}

abi_tools() {
  case "$1" in
    arm64-v8a) TRIPLE=aarch64-linux-android ;;
    armeabi-v7a) TRIPLE=armv7a-linux-androideabi ;;
    x86_64) TRIPLE=x86_64-linux-android ;;
    *) echo "unknown ABI $1" >&2; exit 1 ;;
  esac
  ABI="$1"
  CC="$TC/$TRIPLE$API-clang"
  CXX="$TC/$TRIPLE$API-clang++"
  STRIP="$TC/llvm-strip"
  LIB="$OUT/$ABI"
  mkdir -p "$LIB"
}

CFLAGS=(-O2 -fPIC -fvisibility=hidden -ffunction-sections -fdata-sections)
LDFLAGS=(-shared -Wl,--gc-sections -Wl,--no-undefined -Wl,-z,max-page-size=16384)

cmake_part() { # name source arguments...
  local name="$1" source="$2"
  shift 2
  cmake -S "$source" -B "$BUILD/$ABI/$name" -G Ninja -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$ABI" -DANDROID_PLATFORM="android-$API" -DANDROID_STL=c++_static \
    -DCMAKE_POLICY_VERSION_MINIMUM=3.5 -DCMAKE_SHARED_LINKER_FLAGS="-Wl,-z,max-page-size=16384" "$@" > "$BUILD/$ABI/$name.log" 2>&1 \
    || { tail -40 "$BUILD/$ABI/$name.log"; return 1; }
  cmake --build "$BUILD/$ABI/$name" -j "$JOBS" >> "$BUILD/$ABI/$name.log" 2>&1 || { tail -60 "$BUILD/$ABI/$name.log"; return 1; }
}

build_bridge() {
  "$CC" "${CFLAGS[@]}" -std=gnu11 -Wall -Wextra -Werror "$HERE"/bridge/*.c "${LDFLAGS[@]}" \
    -Wl,-soname,libpojarush_java.so -o "$LIB/libpojarush_java.so" -llog -landroid -ldl -lm
  "$CC" -O2 -fPIE -pie -Wall -Wl,-z,max-page-size=16384 "$HERE/open/open.c" -o "$LIB/libpojaopen.so"
  "$STRIP" "$LIB/libpojarush_java.so" "$LIB/libpojaopen.so"
}

build_driver() {
  "$CC" "${CFLAGS[@]}" -std=gnu11 -Wall -Wextra -Werror "$HERE/driver/driver.c" "${LDFLAGS[@]}" \
    -Wl,-soname,libvulkan.so -o "$LIB/libpojarush_vulkan.so" -llog -ldl
  "$STRIP" "$LIB/libpojarush_vulkan.so"
}

build_glfw() {
  source_of glfw https://github.com/glfw/glfw 3.4
  local tree="$BUILD/$ABI/glfw"
  rm -rf "$tree"
  mkdir -p "$tree"
  cp -r "$SOURCES/glfw/src" "$SOURCES/glfw/include" "$tree/"
  cp "$HERE/glfw/pojarush_platform.c" "$HERE/glfw/preedit.c" "$tree/src/"
  # The phone is the one platform there is, under the name programs on Linux expect.
  python3 -I - "$tree/src/platform.c" <<'PY'
import sys
path = sys.argv[1]
text = open(path).read()
mark = "static const struct\n{\n    int ID;"
assert mark in text and "supportedPlatforms[] =\n{\n" in text
text = text.replace(mark, "GLFWbool _glfwConnectPojarush(int platformID, _GLFWplatform* platform);\n\n" + mark, 1)
text = text.replace("supportedPlatforms[] =\n{\n", "supportedPlatforms[] =\n{\n    { GLFW_PLATFORM_X11, _glfwConnectPojarush },\n", 1)
open(path, "w").write(text)

# Minecraft 26.1 and 26.2 say with GLFW_IME whether a text field has the focus.
path = path.replace("platform.c", "input.c")
text = open(path).read()
mark = "        case GLFW_RAW_MOUSE_MOTION:"
assert text.count(mark) == 2
got, rest = text.split(mark, 1)
between, set_ = rest.split(mark, 1)
text = (got + "        case 0x00033007:\n            return pojarushTyping;\n" + mark + between
        + "        case 0x00033007:\n            pojarushTyping = value ? GLFW_TRUE : GLFW_FALSE;\n            poja_set_typing(pojarushTyping);\n            return;\n" + mark + set_)
mark = "GLFWAPI int glfwGetInputMode("
assert mark in text
text = text.replace(mark, "void poja_set_typing(int typing);\nstatic int pojarushTyping;\n\n" + mark, 1)
open(path, "w").write(text)
PY
  local files=()
  for name in context init input monitor platform vulkan window egl_context osmesa_context null_init null_monitor null_window \
    null_joystick posix_module posix_time posix_thread pojarush_platform preedit; do
    files+=("$tree/src/$name.c")
  done
  "$CC" "${CFLAGS[@]}" -std=gnu11 -D_GNU_SOURCE -D_GLFW_BUILD_DLL -D_GLFW_VULKAN_LIBRARY='"libvulkan.so"' \
    -I"$tree/include" -I"$tree/src" -I"$HERE/bridge" "${files[@]}" "${LDFLAGS[@]}" -Wl,-soname,libglfw.so -o "$LIB/libglfw.so" \
    -L"$LIB" -lpojarush_java -landroid -ldl -lm
  "$STRIP" "$LIB/libglfw.so"
}

# Each LWJGL is built against the libffi its own header is from.
build_ffi() { # version
  FFI="$BUILD/$ABI/libffi-$1.a"
  [ -f "$FFI" ] && return
  source_of "libffi-$1" https://github.com/libffi/libffi "v$1"
  local tree="$BUILD/$ABI/libffi-$1"
  rm -rf "$tree"
  cp -r "$SOURCES/libffi-$1" "$tree"
  (
    cd "$tree"
    ./autogen.sh
    CC="$CC" CXX="$CXX" AR="$TC/llvm-ar" RANLIB="$TC/llvm-ranlib" CFLAGS="-O2 -fPIC" ./configure --host="${TRIPLE/armv7a/arm}" \
      --disable-shared --enable-static --disable-docs --disable-multi-os-directory --disable-builddir
    make -j "$JOBS"
  ) > "$tree.log" 2>&1 || { tail -40 "$tree.log"; return 1; }
  cp "$(find "$tree" -name libffi.a | head -1)" "$FFI"
}

# The natives of one LWJGL 3: what Minecraft and its mods use, without liburing (desktop Linux only).
lwjgl_natives() { # version
  local version="$1" root="$SOURCES/lwjgl-$1" lib="$LIB/lwjgl-$1" ffi platform=linux
  source_of "lwjgl-$version" https://github.com/LWJGL/lwjgl3 "$version"
  case "$version" in
    3.3.*) build_ffi 3.4.6 ;;
    3.4.[012]) build_ffi 3.5.2 ;;
    *) build_ffi 3.8.0 ;;
  esac
  mkdir -p "$lib"
  case "$ABI" in
    arm64-v8a) ffi=aarch64 ;;
    armeabi-v7a) ffi=arm ;;
    x86_64) ffi=x86 ;;
  esac
  local modules="$root/modules/lwjgl" flags=(-DNDEBUG -DLWJGL_LINUX "-DLWJGL_$ffi" -w -Dregister= -std=gnu11)
  [ "$ABI" = x86_64 ] && flags+=(-DX86_64)
  local core="$modules/core/src" include=(-I"$modules/core/src/main/c" -I"$modules/core/src/main/c/linux" -I"$HERE/lwjgl")
  local files=() file
  for file in "$core"/main/c/*.c "$core"/generated/c/*.c "$core"/generated/c/linux/*.c; do
    case "$file" in *liburing*) ;; *) files+=("$file") ;; esac
  done
  # Until Android 10 who calls dlopen decides which files it may open, and what Java compiles may open none: the call has to
  # come from this library, and not be handed on by it.
  "$CC" "${CFLAGS[@]}" -fno-optimize-sibling-calls "${flags[@]}" "${include[@]}" -include pojarush_bionic.h -I"$core/main/c/libffi" -I"$core/main/c/libffi/$ffi" \
    "${files[@]}" "$FFI" "${LDFLAGS[@]}" -Wl,-soname,liblwjgl.so -o "$lib/liblwjgl.so" -ldl -llog
  local module
  for module in opengl stb tinyfd vma nanovg; do
    local source="$modules/$module/src" main=()
    [ -d "$source/generated/c" ] || continue
    [ -d "$source/main/c" ] && main=(-I"$source/main/c")
    [ "$module" = nanovg ] && main+=(-I"$modules/stb/src/main/c")
    [ "$module" = vma ] && main+=(-I"$modules/vulkan/src/main/c")
    files=()
    while IFS= read -r file; do files+=("$file"); done < <(find "$source/generated/c" -maxdepth 1 \( -name '*.c' -o -name '*.cpp' \) ! -name '*WGL.c' | sort)
    [ "$module" = tinyfd ] && files+=("$source/main/c/tinyfiledialogs.c")
    local compiler="$CC" extra=("${flags[@]}")
    if [ "$module" = vma ]; then compiler="$CXX" extra=("${flags[@]/-std=gnu11/-std=c++17}" -static-libstdc++ -fno-exceptions -fno-rtti); fi
    "$compiler" "${CFLAGS[@]}" "${extra[@]}" "${include[@]}" "${main[@]}" "${files[@]}" "${LDFLAGS[@]}" \
      -Wl,-soname,"liblwjgl_$module.so" -o "$lib/liblwjgl_$module.so" -lm -ldl -llog
  done
  "$STRIP" "$lib"/*.so
}

build_lwjgl() {
  local version
  for version in ${LWJGL:-3.3.3 3.4.1 3.4.3}; do lwjgl_natives "$version"; done
}

# LWJGL 2.9.4, for Minecraft up to 1.12.2, with a window of its own in place of X11's (lwjgl2/).
# Its jars are the same for every kind of phone: they go to universal/lwjgl-2.
lwjgl2_java() {
  local tree="$BUILD/lwjgl2" jars="$OUT/universal/lwjgl-2"
  [ -f "$jars/lwjgl_util.jar" ] && [ -d "$tree/src/native/generated/opengl" ] && return
  : "${JAVA8_HOME:?set JAVA8_HOME to a JDK 8, which LWJGL 2 is built with}"
  modules_of lwjgl2 https://github.com/LWJGL/lwjgl 2df01dd762e20ca0871edb75daf670ccacc89b60
  rm -rf "$tree"
  mkdir -p "$jars"
  cp -r "$SOURCES/lwjgl2" "$tree"
  JAVA_HOME="$JAVA8_HOME" ant -q -f "$tree/build.xml" generate-openal generate-opengl generate-opengl-capabilities \
    generate-opengl-references generate-opengles generate-opengles-capabilities generate-opencl generate-opencl-capabilities > "$tree.log" 2>&1 \
    || { tail -40 "$tree.log"; return 1; }
  rm -f "$tree"/src/java/org/lwjgl/opengl/Linux*.java
  cp -r "$HERE/lwjgl2/java/." "$tree/src/java/"
  # Repeated keys are asked for where the game reads text.
  sed -i 's/^\(\s*\)repeat_enabled = enable;/&\n\1org.lwjgl.opengl.InputTyping.set(enable);/' "$tree/src/java/org/lwjgl/input/Keyboard.java"
  grep -q InputTyping "$tree/src/java/org/lwjgl/input/Keyboard.java"
  local classes="$BUILD/lwjgl2-classes"
  rm -rf "$classes"
  mkdir -p "$classes" "$tree/headers"
  find "$tree/src/java" "$tree/src/generated" -name '*.java' ! -path '*/util/generator/*' ! -path '*/lwjgl/test/*' ! -path '*/lwjgl/examples/*' \
    ! -path '*/util/applet/*' > "$tree/sources.txt"
  "$JAVA8_HOME/bin/javac" -nowarn -source 1.6 -target 1.6 -encoding UTF-8 -g -d "$classes" -h "$tree/headers" \
    -cp "$tree/libs/jinput.jar:$tree/libs/AppleJavaExtensions.jar:$tree/libs/asm-debug-all.jar" @"$tree/sources.txt" > "$tree.log" 2>&1 \
    || { tail -40 "$tree.log"; return 1; }
  "$JAVA8_HOME/bin/javah" -d "$tree/headers" -cp "$classes" org.lwjgl.DefaultSysImplementation org.lwjgl.BufferUtils org.lwjgl.openal.AL \
    org.lwjgl.opengl.CallbackUtil org.lwjgl.opengl.GLContext
  mkdir -p "$BUILD/lwjgl2-util/org/lwjgl"
  rm -rf "$BUILD/lwjgl2-util/org/lwjgl/util"
  mv "$classes/org/lwjgl/util" "$BUILD/lwjgl2-util/org/lwjgl/"
  find "$classes/org/lwjgl/opengles" -name '*.class' ! -name 'ContextAttribs*' -delete
  "$JAVA8_HOME/bin/jar" cf "$jars/lwjgl.jar" -C "$classes" org
  "$JAVA8_HOME/bin/jar" cf "$jars/lwjgl_util.jar" -C "$BUILD/lwjgl2-util" org
}

build_lwjgl2() {
  lwjgl2_java
  local native="$BUILD/lwjgl2/src/native" lib="$LIB/lwjgl-2" name=liblwjgl64.so files=() file
  [ "$ABI" = armeabi-v7a ] && name=liblwjgl.so
  for file in "$native"/common/common_tools.c "$native"/common/extal.c "$native"/common/org_lwjgl_BufferUtils.c \
    "$native"/common/org_lwjgl_openal_*.c "$native"/common/opengl/extgl.c "$native"/common/opengl/org_lwjgl_opengl_CallbackUtil.c \
    "$native"/common/opengl/org_lwjgl_opengl_GLContext.c "$native"/generated/openal/*.c "$native"/generated/opengl/*.c; do
    case "$file" in *_WGL* | *_NVPresentVideo* | *_NVVideoCapture*) ;; *) files+=("$file") ;; esac
  done
  mkdir -p "$lib"
  "$CC" "${CFLAGS[@]}" -std=gnu11 -w -I"$BUILD/lwjgl2/headers" -I"$native/common" -I"$native/common/opengl" -I"$HERE/bridge" \
    "$HERE/lwjgl2/pojarush_lwjgl2.c" "${files[@]}" "${LDFLAGS[@]}" -Wl,-soname,$name -o "$lib/$name" -L"$LIB" -lpojarush_java -ldl -llog -lm
  "$STRIP" "$lib/$name"
}

build_sdl() {
  source_of sdl3 https://github.com/libsdl-org/SDL release-3.4.22
  local tree="$BUILD/$ABI/sdl3" files=() folder file
  rm -rf "$tree"
  mkdir -p "$tree"
  cp -r "$SOURCES/sdl3/src" "$SOURCES/sdl3/include" "$tree/"
  mkdir -p "$tree/src/video/pojarush"
  cp "$HERE/sdl/SDL_pojarushvideo.c" "$tree/src/video/pojarush/"
  # SDL's own Android part is made for its Java classes: here it is a Linux with a driver of its own.
  sed -i 's/^#if defined(ANDROID) || defined(__ANDROID__)$/#if 0/' "$tree/include/SDL3/SDL_platform_defines.h"
  sed -i 's/^#define SDL_DYNAMIC_API 1.*/#define SDL_DYNAMIC_API 0/' "$tree/src/dynapi/SDL_dynapi.h"
  for folder in . atomic audio audio/dummy camera camera/dummy core core/unix cpuinfo dialog dialog/dummy events filesystem \
    filesystem/posix filesystem/unix gpu haptic haptic/dummy hidapi io io/generic joystick joystick/dummy libm loadso/dlopen \
    locale locale/unix main main/generic misc power process process/dummy render sensor sensor/dummy stdlib storage \
    storage/generic thread thread/pthread time time/unix timer timer/unix tray tray/dummy video video/yuv2rgb video/pojarush; do
    for file in "$tree/src/$folder"/*.c; do
      [ -f "$file" ] || continue
      case "$file" in */SDL_dbus.c | */SDL_fcitx.c | */SDL_ibus.c | */SDL_ime.c | */SDL_gtk.c | */SDL_libthai.c | */SDL_fribidi.c) ;; *) files+=("$file") ;; esac
    done
  done
  "$CC" "${CFLAGS[@]}" -w -std=gnu11 -DDLL_EXPORT -DSDL_BUILDING_LIBRARY \
    '-DSDL_DECLSPEC=__attribute__((visibility("default")))' -DUSING_GENERATED_CONFIG_H \
    -I"$HERE/sdl" -I"$tree/include" -I"$tree/include/build_config" -I"$tree/src" -I"$tree/src/video/khronos" -I"$HERE/bridge" \
    "${files[@]}" "${LDFLAGS[@]}" -Wl,-soname,libSDL3.so -o "$LIB/libSDL3.so" -L"$LIB" -lpojarush_java -landroid -llog -ldl -lm
  "$STRIP" "$LIB/libSDL3.so"
}

build_openal() {
  source_of openal https://github.com/kcat/openal-soft 1.24.3
  cmake_part openal "$SOURCES/openal" -DLIBTYPE=SHARED -DALSOFT_UTILS=OFF -DALSOFT_EXAMPLES=OFF -DALSOFT_TESTS=OFF -DALSOFT_INSTALL=OFF \
    -DALSOFT_NO_CONFIG_UTIL=ON -DALSOFT_BACKEND_WAVE=OFF -DALSOFT_REQUIRE_OPENSL=ON -DALSOFT_EMBED_HRTF_DATA=OFF
  cp "$BUILD/$ABI/openal/libopenal.so" "$LIB/libopenal.so"
  "$STRIP" "$LIB/libopenal.so"
}

# The FreeType each LWJGL's bindings are made for.
build_freetype() {
  local version tag
  for version in 3.3.3:VER-2-13-2 3.4.1:VER-2-15-0 3.4.3:VER-2-15-0; do
    tag="${version#*:}" version="${version%%:*}"
    source_of "freetype-$tag" https://github.com/freetype/freetype "$tag"
    if [ ! -f "$BUILD/$ABI/freetype-$tag/libfreetype.so" ]; then
      cmake_part "freetype-$tag" "$SOURCES/freetype-$tag" -DBUILD_SHARED_LIBS=ON -DFT_DISABLE_HARFBUZZ=ON -DFT_DISABLE_BROTLI=ON \
        -DFT_DISABLE_PNG=ON -DFT_DISABLE_BZIP2=ON -DFT_DISABLE_ZLIB=ON
    fi
    mkdir -p "$LIB/lwjgl-$version"
    cp "$BUILD/$ABI/freetype-$tag/libfreetype.so" "$LIB/lwjgl-$version/libfreetype.so"
    "$STRIP" "$LIB/lwjgl-$version/libfreetype.so"
  done
}

# Shader compilers, for Minecraft on Vulkan (26.2 and newer).
build_shaders() {
  source_of shaderc https://github.com/google/shaderc v2026.3
  [ -d "$SOURCES/shaderc/third_party/glslang" ] || (cd "$SOURCES/shaderc" && python3 -I utils/git-sync-deps > /dev/null 2>&1)
  cmake_part shaderc "$SOURCES/shaderc" -DSHADERC_SKIP_TESTS=ON -DSHADERC_SKIP_EXAMPLES=ON -DSHADERC_SKIP_COPYRIGHT_CHECK=ON -DSPIRV_SKIP_TESTS=ON \
    -DCMAKE_SHARED_LINKER_FLAGS="-Wl,-z,max-page-size=16384 -Wl,-u,spvSoftwareVersionString -Wl,-u,spvFuzzerOptionsCreate -Wl,-u,spvReducerOptionsCreate"
  source_of spirv-cross https://github.com/KhronosGroup/SPIRV-Cross vulkan-sdk-1.4.357.0
  cmake_part spirv-cross "$SOURCES/spirv-cross" -DSPIRV_CROSS_SHARED=ON -DSPIRV_CROSS_CLI=OFF -DSPIRV_CROSS_ENABLE_TESTS=OFF
  cp "$(find "$BUILD/$ABI/shaderc" -name 'libshaderc_shared.so' | head -1)" "$LIB/libshaderc.so"
  cp "$(readlink -f "$BUILD/$ABI/spirv-cross/libspirv-cross-c-shared.so")" "$LIB/libspirv-cross.so"
  # LWJGL's binding of SPIRV-Tools is to the copy inside shaderc.
  "$TC/llvm-nm" -D --defined-only "$LIB/libshaderc.so" | grep -q spvSoftwareVersionString
  "$STRIP" "$LIB/libshaderc.so" "$LIB/libspirv-cross.so"
}

modules_of() { # name repository commit submodules...
  local name="$1" repository="$2" commit="$3"
  shift 3
  [ -d "$SOURCES/$name" ] && return
  git -c advice.detachedHead=false clone -q --filter=blob:none "$repository" "$SOURCES/$name"
  git -C "$SOURCES/$name" -c advice.detachedHead=false checkout -q "$commit"
  [ $# -eq 0 ] || git -C "$SOURCES/$name" submodule update -q --init --depth 1 "$@"
}

renderer() { # folder library...
  local folder="$LIB/renderers/$1" library
  shift
  mkdir -p "$folder"
  for library in "$@"; do cp "$library" "$folder/"; done
  "$STRIP" "$folder"/*.so
}

# The renderers, each from its authors' repository.
build_mobileglues() {
  local mg=MobileGlues-cpp
  modules_of mobileglues https://github.com/MobileGL-Dev/MobileGlues e341beb \
    $mg/3rdparty/perfetto $mg/3rdparty/xxhash $mg/3rdparty/glslang $mg/3rdparty/SPIRV-Cross $mg/include/ska
  cmake_part mobileglues "$SOURCES/mobileglues/$mg"
  modules_of sfpew https://github.com/MobileGL-Dev/SimpleFPEWrapper 566fb5f 3rdparty/glm 3rdparty/glslang 3rdparty/SPIRV-Cross 3rdparty/googletest
  cmake_part sfpew "$SOURCES/sfpew" -DSFPEW_LTO=OFF -DSFPEW_BUILD_TESTS=OFF -DBUILD_TESTING=OFF
  renderer mobileglues "$(find "$BUILD/$ABI/mobileglues" -name libmobileglues.so | head -1)" "$(find "$BUILD/$ABI/sfpew" -name libSimpleFPEWrapper.so | head -1)"
}

build_krypton() {
  modules_of krypton https://github.com/BZLZHH/NG-GL4ES 6e153a1 3rdparty/glslang 3rdparty/SPIRV-Cross
  cmake_part krypton "$SOURCES/krypton"
  renderer krypton "$(find "$BUILD/$ABI/krypton" "$SOURCES/krypton/lib" -name 'libng_gl4es.so' 2>/dev/null | head -1)"
}

build_gl4es() {
  modules_of gl4es https://github.com/ptitSeb/gl4es afa2a34
  cmake_part gl4es "$SOURCES/gl4es" -DNOX11=ON -DNOEGL=OFF -DSTATICLIB=OFF
  cp "$(find "$BUILD/$ABI/gl4es" "$SOURCES/gl4es/lib" -name 'libGL.so*' 2>/dev/null | head -1)" "$BUILD/$ABI/libgl4es.so"
  renderer gl4es "$BUILD/$ABI/libgl4es.so"
}

build_ltw() {
  modules_of ltw https://github.com/artdeell/LTW ec0e899
  cmake_part ltw "$SOURCES/ltw/ltw/src/main/tinywrapper" -DCMAKE_C_FLAGS=-Wno-incompatible-function-pointer-types
  renderer ltw "$(find "$BUILD/$ABI/ltw" -name libltw.so | head -1)"
}

# What Mesa (Zink) needs beside its own libraries.
build_mesa() {
  mkdir -p "$LIB/renderers/zink"
  "$CC" "${CFLAGS[@]}" -Wall -Wextra "$HERE/mesa/cutils.c" "${LDFLAGS[@]}" -Wl,-soname,libcutils.so -o "$LIB/renderers/zink/libcutils.so"
  "$STRIP" "$LIB/renderers/zink/libcutils.so"
}

# Java 8 asks Android for its name servers through a class of the runtime's own (java8/).
build_java8() {
  local classes="$BUILD/java8"
  [ -f "$OUT/universal/java8.jar" ] && return
  : "${JAVA8_HOME:?set JAVA8_HOME to a JDK 8}"
  rm -rf "$classes"
  mkdir -p "$classes" "$OUT/universal"
  "$JAVA8_HOME/bin/javac" -nowarn -XDignore.symbol.file -source 8 -target 8 -d "$classes" $(find "$HERE/java8" -name '*.java')
  "$JAVA8_HOME/bin/jar" cf "$OUT/universal/java8.jar" -C "$classes" .
}

# The rest of Java 8's window toolkit (java8/native/awt.c), which pack_java.py puts in the runtime: jre-8/<abi>.
build_awt() {
  local out="$OUT/jre-8/$ABI" stub="$BUILD/$ABI/awt"
  mkdir -p "$out" "$stub"
  "$CC" -shared -Wl,-soname,libawt_headless.so -x c /dev/null -o "$stub/libawt_headless.so"
  "$CC" "${CFLAGS[@]}" -Wall "$HERE/java8/native/awt.c" -shared -Wl,-z,max-page-size=16384 -Wl,--no-as-needed -L"$stub" -lawt_headless \
    -Wl,-soname,libawt_xawt.so -o "$out/libawt_xawt.so"
  "$STRIP" "$out/libawt_xawt.so"
}

# Caciocavallo: the window toolkit of Java over a screen nobody sees, for Minecraft older than 1.6.
build_cacio() {
  local jars="$BUILD/cacio" site="${MAVEN:-https://repo1.maven.org/maven2}/com/github/caciocavallosilano" name hash
  [ -f "$OUT/universal/cacio.jar" ] && return
  : "${JAVA8_HOME:?set JAVA8_HOME to a JDK 8}"
  rm -rf "$jars"
  mkdir -p "$jars/classes" "$OUT/universal"
  for name in cacio-shared:95f4f1161d23bc15cdb6140fba0a6c11534d9070e8f3d7695c2a6d3b51b6c29c cacio-tta:97c349f1dad4f7f32d51e4d58c72af33672187258002585438db1084a95d1514; do
    hash="${name#*:}" name="${name%:*}"
    [ -f "$SOURCES/$name.jar" ] || curl -sSf --retry 8 --retry-all-errors --retry-delay 15 -o "$SOURCES/$name.jar" "$site/$name/1.10/$name-1.10.jar"
    echo "$hash  $SOURCES/$name.jar" | sha256sum -c --quiet
    (cd "$jars/classes" && "$JAVA8_HOME/bin/jar" xf "$SOURCES/$name.jar")
  done
  # Android has no fontconfig: the fonts come from the list the launcher writes, which this manager reads.
  python3 -I - "$jars/classes/com/github/caciocavallosilano/cacio/peer/CacioToolkit.class" <<'PY'
import sys
path = sys.argv[1]
code = open(path, "rb").read()
was, now = (b"\x01" + len(name).to_bytes(2, "big") + name for name in (b"sun.awt.FcFontManager", b"sun.awt.X11FontManager"))
assert code.count(was) == 1
open(path, "wb").write(code.replace(was, now))
PY
  # What JUnit and AssertJ run tests with.
  rm -rf "$jars/classes/META-INF" "$jars/classes"/com/github/caciocavallosilano/cacio/ctc/junit
  "$JAVA8_HOME/bin/jar" cf "$OUT/universal/cacio.jar" -C "$jars/classes" .
}

# JNA's own build for Android, one for each version of its native side that Minecraft's asks for.
build_jna() {
  local site="${MAVEN:-https://repo1.maven.org/maven2}/net/java/dev/jna/jna" one native version hash
  for one in 7:5.19.1:b57125cb7d16253f0d65a80f7d3a4c3664effa711b8bdbb7f87fb572ce1624ed \
    6:5.13.0:3a03daf5a7212201c3a9b44f734dfc9babb3addcb5cbfa639f9f535e887925c0 \
    5:4.4.0:63d01d07a0c43fedbd2da7fede418c00bae613a85966c7ab30aa892db8664c4d; do
    IFS=: read -r native version hash <<< "$one"
    [ -f "$SOURCES/jna-$version.aar" ] || curl -sSf --retry 8 --retry-all-errors --retry-delay 15 -o "$SOURCES/jna-$version.aar" "$site/$version/jna-$version.aar"
    echo "$hash  $SOURCES/jna-$version.aar" | sha256sum -c --quiet
    mkdir -p "$LIB/jna/$native"
    unzip -qoj "$SOURCES/jna-$version.aar" "jni/$ABI/libjnidispatch.so" -d "$LIB/jna/$native"
  done
}

for abi in ${ABIS:-arm64-v8a armeabi-v7a}; do
  abi_tools "$abi"
  mkdir -p "$BUILD/$ABI"
  for part in "${PARTS[@]}"; do
    echo "== $abi: $part"
    "build_$part"
  done
done
