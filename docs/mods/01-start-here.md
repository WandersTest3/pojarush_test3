# 1. Start here

Pojarush runs Minecraft Java 26.3 through **Horizon**, a rewrite of the game in Rust. Fabric, Forge and NeoForge `.jar`
mods don't run in it, because the game has no Java classes to change. Its mods are `.hmod` files: a zip with a
`horizon-mod.toml` that says what the mod is.

## The kinds of mod

| Kind | `api` | What is inside | Runs on |
|---|---|---|---|
| **Content mod** | `"0.2"` | Files only: blocks, items, recipes, loot, textures, terrain | 64 and 32 bits |
| **Horizon API mod** | `"0.2"`, with a `[wasm]` table the tool writes | Rust compiled to WebAssembly | 64 bits |
| **Pojarush API mod** | `"0.1"`, or `"0.3"` for a server mod | Rust compiled to WebAssembly | 64 bits |
| **Native mod** | `"0.2"`, with a `[native]` table | Rust source code, to be compiled | 64 bits, once compiled to WebAssembly |

Code mods run in a sandbox: they reach only what the game offers them.

## Which one to make

1. It only adds blocks, items, recipes, textures or terrain: a [content mod](06-content-mods.md). It is the easiest and
   the only one that runs on every phone.
2. It needs code: choose between the two APIs.

| | Horizon's API (0.2) | Pojarush's API (0.1) |
|---|---|---|
| Reach | Much larger: block entities, entity types, menus, networking, world generation, parts of vanilla's behaviour | HUD, keys, screens, inventory, camera, models, sounds, options; simple server mods |
| Same mod on Horizon for computers | Yes | No |
| Settings page | The game's own, one line for each setting | You build it from widgets |
| When the game updates | May have to be compiled again: the game refuses a mod whose calls changed since | Keeps running: functions are only added, each with a **level** |
| File size | A few MiB (the example here is 3.6 MiB) | 10 to 40 KiB |
| Test without the game | Rust tests | `cargo horizon-mod test` with a script |
| Page | [4](04-horizon-api-mods.md) | [5](05-pojarush-api-mods.md) |

For a small HUD, key or cosmetic mod that should last many game versions, Pojarush's API is the simplest. For blocks with
behaviour, new mobs, anything both sides of a server must know, or a mod that already exists for Horizon, use Horizon's.

## Your first mod

Without a computer, let GitHub build it: [page 2](02-setup-and-workflow.md#without-a-computer-github-builds-it). On a computer:

```sh
git clone --depth 1 https://github.com/WandersTest3/Pojarush_Test3
rustup target add wasm32-unknown-unknown
cargo install --path Pojarush_Test3/horizon/crates/cargo-horizon-mod
cd Pojarush_Test3/docs/mods/examples/hello-command
cargo horizon-mod build
cargo horizon-mod test
```

Installing the tool takes several minutes, once. The mod is `target/horizon-mod/example_hello_command.hmod`. Import it on the launcher's **Packs** page, start the game, open
a world and type `/hello`.

## How a mod lives

1. The launcher keeps mods in `Pojarush_Test3/horizon/game/mods/`. One you install is on from the start; the switch in
   **Packs > Mods** turns it off.
2. Mods load when the game starts: start it again after installing, updating or switching one.
3. A mod that can't load is shown in red in the game's **Mods** screen, with the reason. The log is
   `Pojarush_Test3/horizon/game/logs/latest.log`.
4. A mod's settings open from the **Mods** button of the title screen or the pause menu.

## What is already in the game

Zoom, the FPS counter, the Mods screen and the shader pack list used to be mods. They are part of the game now, set in the
graphics menu's Pojarush page. Old copies of `pojarush_zoom`, `pojarush_fps`, `pojarush_modmenu` and `pojarush_shaders` are
not loaded, and `ui::set_title_button` and `ui::set_video_button` show nothing.
