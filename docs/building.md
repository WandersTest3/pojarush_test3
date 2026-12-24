# Building Peak

```sh
ANDROID_NDK_HOME=$ANDROID_HOME/ndk/25.2.9519653 ./horizon/android/build-android.sh
./gradlew :Pojarush:assembleRelease
```

Gradle makes `Peak-arm64-v8a-release.apk` and `Peak-armeabi-v7a-release.apk` in
`Pojarush/build/outputs/apk/release/`. Each APK's `versionCode` is `pojarush_version_code` × 10, plus 2 for the 64-bit
one and 1 for the 32-bit one; raise `pojarush_version_code` in `Pojarush/gradle.properties` for every version.

Signing reads `pojarush.jks` with `.store_password.txt`, `.key_password.txt` and `.key_alias.txt` (or
`STORE_PASSWORD`, `KEY_PASSWORD`, `KEY_ALIAS`); see `SIGNING.md`. Microsoft sign-in needs an Azure OAuth client ID in
`.oauth_client_id.txt` or `OAUTH_CLIENT_ID`; without it the app plays offline.

## Nightly builds

The **Nightly release** workflow rebuilds both APKs on every push (except the `ci/*` and `donors` branches) and
uploads them to the rolling [`nightly` prerelease](../../releases/tag/nightly): its APKs and its tag always follow the
latest commit. It never touches real releases — those are made by hand — and only a real release announces itself on
Discord.

Before its first successful run it needs one successful **Engine for phones** run (the game's libraries) and one
successful **Emulator test** run (the engine's wasm and `horizon-prepare`) — start both from the Actions tab or with
`gh workflow run engine.yml --ref <branch>` and `gh workflow run emulator.yml --ref <branch>`. While there are no such
runs (or their artifacts, which expire after 5 and 3 days, are gone) the nightly takes the libraries, the wasm and the
preparation bundle from the upstream release APKs instead, which works as long as this fork's `horizon/` is the
upstream's. After changing the engine here, run the two workflows once so the nightly uses this repository's own
builds again.

Signing reads the `POJARUSH_KEYSTORE_B64` (the `pojarush.jks` file, base64), `POJARUSH_STORE_PASSWORD`,
`POJARUSH_KEY_PASSWORD` and `POJARUSH_KEY_ALIAS` repository secrets; without them a nightly is signed with the
committed throwaway `nightly.p12` (password `nightly`, alias `pojarush`) — deliberately public, only for the rolling
prerelease, so one nightly installs over the previous one. Real releases always use `pojarush.jks`.

## Layout

| Path | What it is |
|---|---|
| `Pojarush/` | The Android app (Kotlin, Compose) |
| `Pojarush/src/main/jniLibs/<abi>/` | `libhorizon_android.so` (the game), `libhorizon_prepare.so`, `libpojajava.so`, `libc++_shared.so` |
| `Pojarush/src/main/assets/horizon/` | The preparation bundle, kept out of Git: `research-lock.json`, `crates/horizon-prepare/src/exporters.rs`, the exporters' Java sources and `exporters/` (precompiled classes and `manifest.json`). The build stops (`verifyPrepareBundle`) when any of it is missing or the classes don't match the sources. `tools/prepare_bundle.py` makes it |
| `Pojarush/src/main/assets/controls/` | Default controls |
| `Pojarush/src/main/assets/horizon-wasm-std.wasm` | The standard library the game links WebAssembly mods with, made for one engine: `cargo-horizon-mod horizon-mod wasm-std <file>` |
| `runtimes/jre-25/` | Java 25 for arm64 and 32-bit arm (from Zalith Launcher 2), downloaded by the app on the first preparation. The 32-bit one is corrected when it is unpacked (`JavaRuntime.fixMath`) |
| `horizon/` | Horizon's code with the Android port (`crates/horizon-android`, `horizon-client/src/android.rs`); `horizon/ENGINE` is the commit of Horizon it is based on |
| `tools/mods/compile_mods.py` | Compiles the catalog's mods to WebAssembly for this game; the **Compile mods** workflow, started by hand, runs it and publishes the result in the release `mods-<engine>` |
| `tools/ci/` | The **Emulator test** workflow (pushes to `ci/launcher` and `ci/game`): opens the launcher and the game in an Android emulator |
| `.github/workflows/engine.yml` | **Engine for phones**: builds the game's libraries for both ABIs on GitHub, as `horizon/android/build-android.sh` does on a computer |
| `.github/workflows/phone.yml` | **Phone build test** (pushes to `ci/phone`): plays with the arm64-v8a library of the last **Engine for phones** run, in an emulator that translates ARM code |
| `.github/workflows/prepare.yml` | **Preparation test** (pushes to `ci/prepare*`): prepares Minecraft on an ARM machine with the APK's own programs, the Java the app downloads and Android's C library, for 64 and 32 bits, and compares the result with a computer's |
| `.github/workflows/nightly.yml` | **Nightly release** (every push except `ci/*` and `donors`): builds both APKs and updates the rolling `nightly` prerelease — separate from real releases, which are made by hand |
| `backend/worker/` | The Cloudflare Worker for problem reports and supporter cards ([backend/README.md](../backend/README.md)) |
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
