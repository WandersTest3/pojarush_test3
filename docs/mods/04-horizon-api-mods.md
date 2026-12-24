# 4. Mods with Horizon's API

A mod with `api = "0.2"` is Rust written against `mod_api`, the crate Horizon's own mods use. For Pojarush it is compiled to
WebAssembly. The game calls **hooks** of the mod, and each hook receives a **host**: what it may ask of the game at that moment.

The example of this page is [`examples/horizon-coords`](examples/horizon-coords): the player's block position on the HUD, with a
setting and a key. It was built with `cargo horizon-mod build --wasm` against this version of the game; it was not run on a
phone.

## The project

```text
my-mod/
├── Cargo.toml
├── horizon-mod.toml            the manifest (page 3)
├── LICENSE.txt
├── icon.png                    optional
├── src/lib.rs
└── assets/<id>/lang/en_us.json
```

`Cargo.toml`, for a project in `horizon/mods/` ([why there](02-setup-and-workflow.md#a-horizon-api-project)):

```toml
[package]
name = "example_coords"
version = "1.0.0"
edition = "2024"
license-file = "LICENSE.txt"
publish = false

[dependencies]
horizon-mod-api = { path = "../../crates/horizon-mod-api" }

[workspace]
```

The package name in `Cargo.toml` is the mod's `id`.

## The code

```rust
use mod_api::{
    ClientHost, ClientTickPostEvent, GuiLayerPostEvent, Hooks, KeyRegistration, Registrar,
    RegistrationContext, SettingSpec,
};

const ID: &str = "example_coords";
const WHITE: u32 = 0xFFFF_FFFF;

#[derive(Default)]
pub struct Coords;

#[mod_api::horizon_mod]
impl Hooks for Coords {
    fn register(&self, registrar: &mut dyn Registrar, _: &RegistrationContext) {
        let shown = SettingSpec::toggle("shown", "example_coords.shown", true);
        if let Err(e) = registrar.register_setting(shown) {
            panic!("the setting was refused: {e:?}");
        }
        let mut key = KeyRegistration::new("toggle", "key.keyboard.k");
        key.label = "example_coords.key.toggle".into();
        registrar.register_key_mapping(key);
    }

    fn client_tick_post(&self, host: &mut dyn ClientHost, _: &mut ClientTickPostEvent) {
        while host.consume_click(ID, "toggle") {
            let shown = host.setting_bool("shown").unwrap_or(true);
            host.set_setting(ID, "shown", if shown { "false" } else { "true" });
        }
    }

    fn gui_layer_post(&self, host: &dyn ClientHost, event: &mut GuiLayerPostEvent<'_>) {
        if event.layer != "minecraft:hotbar" || !host.setting_bool("shown").unwrap_or(true) {
            return;
        }
        let Some(player) = host.local_player() else { return };
        let entity = player.entity();
        let (Some(eye), Some(height)) = (entity.eye_position(host), entity.eye_height(host)) else { return };
        let [x, y, z] = [eye[0], eye[1] - height, eye[2]].map(|v| v.floor() as i64);
        event.draw.text(&format!("{x} {y} {z}"), [4.0, 4.0], WHITE, true);
    }
}
```

What each part does:

| Part | What it does |
|---|---|
| `#[mod_api::horizon_mod]` on `impl Hooks` | Makes the type the mod. It needs `Default` |
| `register` | Runs once, before a world: settings, keys, blocks and everything else that is declared |
| `client_tick_post` | After each game tick, 20 times a second |
| `gui_layer_post` | After the game drew a layer of the HUD. `event.draw` draws over it |
| `&self` | Hooks don't get `&mut self`: keep state that changes in a `Mutex` or an atomic |
| `host` | What can be read or done now. Many reads are an `Option`: there may be no world |

Implement only the hooks you use. There are many more: [Hooks and the host](../../horizon/docs/modding/src/concepts/hooks-and-the-host.md).

## Settings and keys

A setting registered with `register_setting` gets a row on the mod's page in the Mods screen, and the game keeps its value.
A key registered with `register_key_mapping` appears in Controls, where the player can change it.

```json
{
  "example_coords.shown": "Show coordinates",
  "example_coords.key.toggle": "Show or hide coordinates"
}
```

Their names are translation keys. Put the texts in `assets/<id>/lang/en_us.json` and in one more file for each language,
such as `pt_br.json`.

[`pojarush-lib`](../../horizon/mods/pojarush-lib/src/lib.rs) makes each one a line. With
`pojarush-lib = { path = "../pojarush-lib" }` in the dependencies:

```rust
Page { id: ID, registrar }
    .toggle("enabled", true)
    .range("delay", [0.0, 1000.0, 25.0], 0.0)
    .choice("corner", &["left", "right"], 0)
    .key("toggle", "key.keyboard.k");
```

Its texts are `<id>.<key>`, `<id>.<key>.about` for the tooltip, `<id>.<key>.<option>` for a choice's options and
`<id>.key.<name>` for a key.

## Where to find each thing

Horizon's manual is in this repository. Its pages were written for Horizon on computers, so skip what they say about
Horizon's launcher and folders.

| You want | Read |
|---|---|
| Text, shapes and items on the HUD | [HUD drawing](../../horizon/docs/modding/src/how-to/client/hud-drawing.md) |
| Screens of your own | [Screens](../../horizon/docs/modding/src/how-to/client/screens.md) |
| Keys and the mouse | [Input](../../horizon/docs/modding/src/how-to/client/input.md) |
| Settings and files | [Config files and settings](../../horizon/docs/modding/src/how-to/mod-settings.md) |
| Blocks and items with behaviour | [Parts](../../horizon/docs/modding/src/concepts/parts.md) |
| A block that keeps data or works by itself | [Block entity types](../../horizon/docs/modding/src/concepts/parts/block-entity-types.md) |
| A machine's menu | [Machine menu data](../../horizon/docs/modding/src/how-to/world/machine-menu-data.md) |
| Mobs and their goals | [Entity parts and mob goals](../../horizon/docs/modding/src/concepts/parts/entity-parts-and-mob-goals.md) |
| How a mob looks | [Entity renderers](../../horizon/docs/modding/src/how-to/client/entity-renderers.md) |
| Commands on the server | [Server commands](../../horizon/docs/modding/src/how-to/entities/server-commands.md) |
| Client and server talking | [Networking](../../horizon/docs/modding/src/how-to/client/networking.md) |
| Data saved with a player, a block or the world | [Attachments](../../horizon/docs/modding/src/concepts/attachments.md) |
| Dimensions | [Dimension shape](../../horizon/docs/modding/src/how-to/world/dimension-shape.md) |
| Everything about the WebAssembly build | [WebAssembly mods](../../horizon/docs/modding/src/how-to/wasm-mods.md) |

What the manual marks **Not on wasm** or native-only can't be used in Pojarush: HTTP requests and chunk generators written in
code, for example. Neither can the
[native route](../../horizon/docs/modding/src/concepts/native-route.md) (mixins, bridges, loops, internals).

## Build and check

```sh
cargo horizon-mod build --wasm
cargo horizon-mod check target/horizon-mod/my_mod.hmod
```

`check` validates the package, but it doesn't run the mod: only the game does.

## When the game updates

The game checks a WebAssembly mod when it loads it. It refuses one that calls something it doesn't have or that changed
since. When a new Pojarush brings a newer Horizon, update the clone, build again and publish a new version. In the launcher,
such a mod appears as built for an older Horizon.
