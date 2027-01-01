# Building Pojarush

```sh
ANDROID_NDK_HOME=$ANDROID_HOME/ndk/25.2.9519653 ./horizon/android/build-android.sh
./gradlew :Pojarush:assembleRelease
```

Gradle makes `Pojarush-arm64-v8a-release.apk` and `Pojarush-armeabi-v7a-release.apk` in
`Pojarush/build/outputs/apk/release/`. Each APK's `versionCode` is `pojarush_version_code` × 10, plus 2 for the 64-bit
one and 1 for the 32-bit one; raise `pojarush_version_code` in `Pojarush/gradle.properties` for every version.

Signing reads `pojarush.jks` with `.store_password.txt`, `.key_password.txt` and `.key_alias.txt` (or
`STORE_PASSWORD`, `KEY_PASSWORD`, `KEY_ALIAS`); see `SIGNING.md`.

## Layout

| Path | What it is |
|---|---|
| `Pojarush/` | The Android app (Kotlin, Compose) |
| `Pojarush/src/main/jniLibs/<abi>/` | `libhorizon_android.so` (the game), `libhorizon_prepare.so` (and `libhorizon_prepare_263.so`, that of Minecraft 26.3), `libpojajava.so`, `libpojarush_java.so`, `libpojarush_vulkan.so` (the last two from `java-engine/`), `libpojaopen.so`, `libc++_shared.so` |
| `Pojarush/src/main/assets/horizon/` | The preparation bundle, kept out of Git: `research-lock.json`, `crates/horizon-prepare/src/exporters.rs`, the exporters' Java sources and `exporters/` (precompiled classes and `manifest.json`). The build stops (`verifyPrepareBundle`) when any of it is missing or the classes don't match the sources. `tools/prepare_bundle.py` makes it |
| `Pojarush/src/main/assets/horizon-26.3/` | The same for Minecraft 26.3. Its engine is in the branch [`engine-26.3`](https://github.com/WandersTest3/Pojarush_Test3/tree/engine-26.3), and the launcher downloads it as the part `rust-26.3-5` |
| `Pojarush/src/main/assets/java/index.json` | The parts of the Java area (runtimes, LWJGL, renderers): a copy of the list in the branch [`java`](https://github.com/WandersTest3/Pojarush_Test3/tree/java), for when it can't be read |
| `java-engine/` | The native side of the Java area ([java-engine/README.md](../java-engine/README.md)) |
| `java-agent/` | What shows the other players' skins and icons in Minecraft Java ([java-agent/README.md](../java-agent/README.md)); the launcher's build compiles it (`buildAgent`) |
| `falcon/` | Falcon, the C++ area's game, as Pojarush changes it: `falcon/build.sh` builds it into the launcher's `jniLibs` and assets, which Git ignores ([falcon/README.md](../falcon/README.md)). Without it the C++ area says it isn't there |
| `terracotta/` | The program that runs Terracotta beside the game, apart from the launcher ([terracotta/README.md](../terracotta/README.md)); the launcher's build compiles it (`buildTerracotta`) |
| `discord/` | The launcher's side of Discord's library, which isn't in the repository ([discord/README.md](../discord/README.md)); without it the launcher is built without its Discord pages |
| `Pojarush/src/main/assets/controls/` | Default controls |
| `Pojarush/licenses/` | The licenses of the app's libraries, which the APK carries with the engine's (`stageLicenses` in `Pojarush/build.gradle.kts`) |
| `Pojarush/src/main/assets/horizon-wasm-std.wasm` | The standard library the game links WebAssembly mods with, made for one engine: `cargo-horizon-mod horizon-mod wasm-std <file>` |
| `runtimes/jre-25/` | Java 25 for arm64 and 32-bit arm (from Zalith Launcher 2), downloaded by the app on the first preparation. The 32-bit one is corrected when it is unpacked (`JavaRuntime.fixMath`) |
| `horizon/` | Horizon's code with the Android port (`crates/horizon-android`, `horizon-client/src/android.rs`); `horizon/ENGINE` is the commit of Horizon it is based on |
| `tools/mods/compile_mods.py` | Compiles the catalog's mods to WebAssembly for this game; the **Compile mods** workflow, started by hand, runs it and publishes the result in the release `mods-<engine>` |
| `tools/mods/sdk-files.txt` | The files of `horizon/` the APK carries for compiling a mod on the phone (`packModSdk` in `Pojarush/build.gradle.kts`); `tools/mods/check_sdk.sh` compiles a mod with only them |
| `tools/ci/` | The **Emulator test** workflow (pushes to `ci/launcher` and `ci/game*`): opens the launcher and the game in an Android emulator |
| `.github/workflows/java.yml` | **Minecraft Java test** (pushes to `ci/java` and `ci/java-more`): installs and plays versions, mods and modpacks of Minecraft Java in an emulator |
| `.github/workflows/java-arm.yml` | **Java on ARM** (pushes to `ci/java-arm`): Forge's installers with the launcher's Java 8, 17 and 21, on ARM with Android's C library |
| `.github/workflows/java-engine.yml` | **Java engine** (pushes to `ci/java-engine*`): builds the Java area's libraries |
| `.github/workflows/falcon.yml` | **Falcon for phones** (pushes to `ci/falcon*`): builds the C++ area's game for each kind of phone |
| `.github/workflows/engine.yml` | **Engine for phones**: builds the game's libraries for both ABIs on GitHub, as `horizon/android/build-android.sh` does on a computer |
| `.github/workflows/phone.yml` | **Phone build test** (pushes to `ci/phone`): plays with the arm64-v8a library of the last **Engine for phones** run, in an emulator that translates ARM code |
| `.github/workflows/prepare.yml` | **Preparation test** (pushes to `ci/prepare*`): prepares Minecraft on an ARM machine with the APK's own programs, the Java the app downloads and Android's C library, for 64 and 32 bits, and compares the result with a computer's |
| `backend/worker/` | The Cloudflare Worker for problem reports, supporter cards, messages and the players' skins ([backend/README.md](../backend/README.md)) |
| `tools/donors.py` | Grants donations and manages the supporter cards on the `donors` branch |
| `horizon/crates/horizon-client/src/game/pojarush/own.rs` | Pojarush's zoom, FPS counter and Mods button; what they are set to is in `horizon-client-render/src/pojarush.rs` |
| `horizon/mods/pojarush-lib/` | What Pojarush's mods of Horizon's mod API share |
| `horizon/mods/pojarush-veinminer/` | Pojarush's Vein Miner |
| `horizon/mods/pojarush-autototem/` | Pojarush's Auto Totem mod |
| `horizon/mods/keystrokes-port/` | Keystrokes, ported from Horizon's official mod |
| `horizon/mods/pojarush-geckodemo/` | An example of the GeckoLib-style model API |
| `horizon/mods/pojarush-firstperson/` | Pojarush's first-person body mod |
| `horizon/mods/pojarush-3dskinlayers/` | A test port of 3D Skin Layers (tr7zw) |
| `horizon/mods/combat-hitboxes/` | A port of Combat Hitboxes |
| `horizon/mods/acvcape/` | A port of Acv Cape |
