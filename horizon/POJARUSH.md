# Horizon in Pojarush

This folder is [Horizon](https://github.com/horizon-rust/horizon) at the commit named in [`ENGINE`](ENGINE), a nightly of
25 December 2026 for Minecraft 26.4.1, with the changes [Wanders_Test3](https://github.com/WandersTest3) made for Pojarush, an Android launcher.
They were last changed on 1 January 2027. It is not Horizon's own release, and its problems are not Horizon's to answer.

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
| `crates/horizon-client/src/game/world/world_update.rs` | `view_center`: the world is drawn around the player where their chunk was sent, whatever centre ViaVersion gives |
| `crates/horizon-android/src/refused.rs` | System calls that Android 9 and older refuse come back with an answer instead of ending the game |
| `third_party/libmimalloc-sys/.../alloc.c` | `realloc` as a thread's first use of the allocator, where Android's has no heap yet (the cloud thread's crash) |
| `crates/horizon-client-render/src/gfx.rs` | `narrow_wanted`: no 12-byte terrain records on Qualcomm's Vulkan driver, which reads every other one wrong |
| `crates/horizon-client-render/src/graphics_ui.rs` | Resolution Scale, Dynamic Resolution and Target FPS are in the video settings |
| `crates/horizon-client/src/game/items/hand.rs` | `start_combo`: the launcher's Stun Slam and Pearl Catch buttons |
| `crates/horizon-assets/src/resolve.rs` | A pack's model whose name isn't an identifier is left out instead of closing the game |
| `crates/horizon-client/src/mobs/cem_anim.rs` | A custom model's `var.*` are the entity's, shared by its models, so that a cape and an armour follow the body; `pos_x`, `pos_y` and `pos_z` are lerped within the tick; `is_jumping` is the jump key |
| `crates/horizon-client/src/mobs/skin_layers.rs` | The 3D skin layers sit on the skin and stay under any armour |
| `crates/horizon-client/src/title/preset_buttons.rs`, `.../game/interface/screens.rs` | The Mods button is the last of the icons of the title screen and of the pause menu |
| `crates/cargo-horizon-mod/` | The mod tool on a phone, with a rustc that links with its own lld |

Elsewhere, a comment that starts with "Pojarush:" marks a change. Horizon's launcher and packages
for computers, its servers for mods and telemetry, its Java tests and its own workflows are left out.
