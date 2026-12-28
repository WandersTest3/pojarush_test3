# Horizon in Pojarush

This folder is [Horizon](https://github.com/horizon-rust/horizon) at the commit named in [`ENGINE`](ENGINE), a nightly of
25 December 2026 for Minecraft 26.4.1, with the changes [Wanders_Test3](https://github.com/WandersTest3) made for Pojarush, an Android launcher.
They were last changed on 27 December 2026. It is not Horizon's own release, and its problems are not Horizon's to answer.

The engine of Minecraft 26.3, which the launcher downloads for who plays that version, is in the branch
[`engine-26.3`](https://github.com/WandersTest3/Pojarush_Test3/tree/engine-26.3).

It stays under Horizon's license, LGPL-3.0-or-later ([`LICENSE`](LICENSE)), and what came from
[Starling](https://github.com/starling-client/starling) under the MIT license keeps it ([`LICENSE-starling`](LICENSE-starling)).

## What Pojarush changes

| Where | What |
|---|---|
| `android/`, `crates/horizon-android/`, `crates/horizon-client/src/android.rs` | The game as an Android library, and what the launcher's touch controls talk to |
| `crates/horizon-client/src/game/pojarush/` | Pojarush's own mods, voice chat and settings in the game |
| `crates/horizon-mods/`, `crates/horizon-mod-sdk/`, `crates/cargo-pojarush-mod/`, `mods/` | Pojarush's mod API (0.1) and the mods made with it |
| `crates/horizon-mod-wasm/` | WebAssembly mods compiled inside the game's own process, without the code nothing in them can reach |
| `third_party/android-activity/` | Android's main thread doesn't wait for a game that is busy |
| `third_party/wgpu-hal/src/vulkan/pipeline_store.rs` | The pipelines the graphics driver compiled, kept from one start to the next |
| `third_party/wgpu-hal/src/gles/egl.rs` | Adreno's OpenGL contexts without robust access, which some of its drivers fail with |
| `crates/horizon-assets/src/zip.rs` | Zipped packs on 32-bit phones |
| `crates/horizon-client-render/src/players.rs` | The skins the other launchers told of, and the icon of who plays with Pojarush or Cryogenic Launcher |
| `crates/cargo-horizon-mod/` | The mod tool on a phone, with a rustc that links with its own lld |

Elsewhere, a comment that starts with "Pojarush:" marks a change. Horizon's launcher and packages
for computers, its servers for mods and telemetry, its Java tests and its own workflows are left out.
