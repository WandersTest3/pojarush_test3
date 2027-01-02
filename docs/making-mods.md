# Making mods for Pojarush

Fabric and NeoForge `.jar` files don't run in Horizon. These kinds of mod run in the app:

| Kind | API | What it is | Where it runs |
|---|---|---|---|
| Content mod | `0.2` | Data and assets only: blocks, items, recipes, loot, tags, models, textures | 64 and 32 bits |
| Pojarush code mod | `0.1` | Rust compiled to WebAssembly (`mod.wasm`), isolated in a sandbox | 64 bits only |
| Horizon WebAssembly mod | `0.2`, `[wasm]` | Rust compiled to WebAssembly against Horizon's own mod API, such as the official Keystrokes | 64 bits only |
| Horizon native mod | `0.2`, `[native]` | Rust source that Horizon compiles together with the game on a computer | 64 bits only, once compiled (below) |

This page is about the first two. Horizon's own API is in `horizon/docs/modding/`.

### Native mods

A native mod runs from a copy compiled to WebAssembly from the same source, by the workflow below or on a 64-bit phone
(`ModCompiler.kt`: Rust in a small Linux, downloaded once, and the mod API of the engine in the APK,
`tools/mods/sdk-files.txt`). That works for
mods that only use the API's hooks; one that changes the game's own functions (`[[native.mixin]]` and the other
`[[native.*]]` tables, or `internals`) can't be compiled this way. `tools/mods/compile_mods.py` does it:

- The **Compile mods** workflow (Actions, Run workflow) goes over Horizon's catalog and publishes the compiled copies,
  each with its license and a link to its source, where the launcher's **Packs** page looks for them. It stops after
  some five hours: run it again for the mods that are left. `url` compiles one that is in no catalog and leaves it as
  the run's artifact.
- The game refuses a WebAssembly mod made with a version of the mod API whose calls or data it changed since, so the
  workflow compiles those of the catalog again too, from the source in their package.
- On a computer: `python3 tools/mods/compile_mods.py one --engine horizon --tool <cargo-horizon-mod> --url <https://...hmod> --out built`.

A mod that is only source code, picked in the launcher or put in the mods folder, is offered to be compiled on the phone. The
old `.hnmod` packages (`horizon-native.json`) belong to an API no game reads any more: for those the launcher looks up the
mod's current version by its id.

## 1. Tools

You need Rust installed and this repository cloned. For a ready project, a GitHub workflow that builds the `.hmod` without a computer, and an installer, see [`toolchain/`](../toolchain/README.md).

```sh
git clone https://github.com/WandersTest3/Pojarush_Test3
cd Pojarush_Test3/horizon
cargo install --path crates/cargo-horizon-mod
rustup target add wasm32-unknown-unknown
```

The `wasm32-unknown-unknown` target is only needed for code mods. `cargo horizon-mod` serves both APIs: with
`--template code`, or in a project whose manifest says `api = "0.1"` (or `"0.3"`), it is Pojarush's tool
(`crates/cargo-pojarush-mod`), and Horizon's otherwise.

## 2. Content mod

```sh
cargo horizon-mod new my-mod --template content
cd my-mod
cargo horizon-mod build
cargo horizon-mod check target/horizon-mod/my_mod.hmod
```

The template creates a complete block (`glowing_amethyst`) with these files:

| File | Purpose |
|---|---|
| `horizon-mod.toml` | The mod's manifest |
| `data/<id>/horizon/block/<name>.json` | Declares the block from a vanilla block |
| `data/<id>/horizon/item/<name>.json` | Declares an item from a vanilla item |
| `assets/<id>/blockstates/`, `models/`, `items/`, `lang/` | Look and names, as in a resource pack |
| `data/<id>/recipe/`, `loot_table/` | Recipes and drops, as in a data pack |
| `data/minecraft/tags/` | Additions to vanilla tags (for example `mineable/pickaxe`) |

Manifest:

```toml
id = "my_mod"
name = "My mod"
version = "0.1.0"
description = "..."
authors = ["Your name"]
api = "0.2"
side = "both"
capabilities = ["registries"]
```

A block copies a vanilla block and changes what it needs:

```json
{ "template": "minecraft:iron_block",
  "properties": { "hardness": 4.0, "light": 3, "sounds": "minecraft:amethyst_block" },
  "item": true }
```

An item copies a vanilla item and replaces data components:

```json
{ "template": "minecraft:iron_sword",
  "components": {
    "minecraft:max_damage": 900,
    "!minecraft:repairable": {} } }
```

Rules: the files live in the mod's own namespace (`assets/<id>/`, `data/<id>/`), plus additions in
`data/minecraft/tags/` and `data/c/tags/`. Unknown keys are refused. Two enabled mods can't use the same namespace.
More in `horizon/docs/mods.md` and `horizon/docs/modpacks.md`.

## 3. Code mod (WebAssembly)

```sh
cargo horizon-mod new my-code --template code
cd my-code
```

The generated `Cargo.toml` takes the SDK from this repository; `--sdk-path horizon/crates/horizon-mod-sdk` takes it
from a clone instead. Then:

```sh
cargo horizon-mod build
cargo horizon-mod check target/horizon-mod/my_code.hmod
```

`check` shows what the mod may do and runs it outside the game. With `--json`, its `output` lists what the mod did
during the trial run (chat lines, commands, swaps...).

Smallest example (`src/lib.rs`), a `/hello` command:

```rust
use horizon_mod_sdk::{Mod, Registration, chat};

struct MyMod {
    times: u32,
}

impl Mod for MyMod {
    fn init() -> Result<(Self, Registration), String> {
        Ok((MyMod { times: 0 }, Registration::new().command("hello")))
    }

    fn command(&mut self, _name: &str, args: &str) -> Result<Option<String>, String> {
        self.times += 1;
        chat::show(&format!("Hello {args}! ({} so far)", self.times));
        Ok(None)
    }
}

horizon_mod_sdk::export_mod!(MyMod);
```

Functions the game calls (all optional except `init`):

| Function | When | How to ask for it |
|---|---|---|
| `init()` | When the mod loads | Always |
| `tick(tick)` | 20 times a second | `Registration::new().on_tick()` |
| `frame(seconds)` | Every drawn frame | `.on_frame()` |
| `command(name, args)` | The player uses one of the mod's commands | `.command("name")` |
| `chat(text)` | A line reaches the chat | `.on_chat()` |
| `ui_select(id, row)` | A click on a button or row of the mod's screens | Capability `ui` |
| `ui_settings_opened()`, `ui_closed()` | The mod's settings page opens, a screen closes | Capability `ui` |

Capabilities (`capabilities` in the manifest). The player sees the list before turning the mod on, and the mod only
reaches what it asked for:

| Capability | Allows |
|---|---|
| `game-read` | Reading position, health, time and other game data |
| `chat` | Showing messages in the chat |
| `hud` | Drawing text on the HUD |
| `render` | Shapes on the HUD; camera shake, zoom, view (F5) and third-person position |
| `input` | Its own keys, the mouse wheel, the use button on the mod's items, the inventory |
| `ui` | Its own screens and a settings page in Options > Mods |
| `storage` | Saving the mod's settings to disk |
| `command` | Running vanilla commands as the player |
| `recipes` | Reading recipes and items (recipe viewers) |
| `registries` | New blocks and items through the mod's `data/` folder |

`render`, `input`, `ui` and `recipes` may still change between versions: besides `capabilities`, they must be listed
in `experimental = [...]` in the manifest, as in the zoom mod.

Mod information, in the style of `fabric.mod.json` (all optional, Pojarush 1.11.17 or newer):

```toml
minecraft = "26.3"                 # Minecraft versions: "26.3", "26.x", ">=26.3", "*"
license = "Mod Test3 License V1.0"
icon = "assets/my_code/icon.png"   # PNG inside the .hmod, shown in the mod lists

[contact]
homepage = "https://..."
sources = "https://..."
issues = "https://..."
```

`cargo horizon-mod build` packs the icon. A mod made for another Minecraft version is refused with the version it was
made for.

API level 10 (capability `ui`): `ui::mods()` and `ui::open_mod_settings(id)` for mod lists; `ui::shader_packs()`,
`ui::shader_pack()`, `ui::set_shader_pack(name)`, `ui::open_shader_options()`, `ui::open_shader_packs()` and
`ui::reload_shader_pack()` for shaders.

Level 11: `ui::open_mod_list()` opens the game's Mod Menu screen (list on the left, details on the right). Since
Pojarush 3.0.0 `ui::set_title_button` and `ui::set_video_button` show nothing: the title screen and the pause menu have
the game's own Mods button, and a mod's settings open from the Mod Menu.

GeckoLib-style models (level 11, capability `render`): put the Bedrock geometry (`<name>.geo.json`, the format of
GeckoLib and Blockbench), the animations (`<name>.animation.json`) and the PNG texture (up to 128x128) in the mod's
`models/` folder. `cargo horizon-mod build` packs the folder. In code:

```rust
let id = render::spawn_model("totem.geo.json", "totem.png", ModelPlace { x, y, z, yaw, pitch: 0.0, scale: 1.0 })?;
render::play_animation(id, "totem.animation.json", "animation.totem.spin", true);
render::set_bone(id, "head", (0.0, 45.0, 0.0), true); // turn or hide a bone from code
render::place_model(id, new_place);
render::remove_model(id);
```

Models the mod builds itself and attaches to the player (level 11): `render::spawn_model_json(geometry, "player:skin",
place)` takes Bedrock geometry as text and the player's skin as the texture; `render::attach_model(id, "head")` attaches
the model to a part of the player (drawn in third person); `render::hide_player_parts(&["hat".into()])` hides parts of
the model; `render::player_skin()` gives the skin (64x64 RGBA) and `render::player_skin_slim()` says whether the arms
are slim. `render::set_player_cape("capes/x.png")` puts a 64x32 cape from the mod's `models/` folder on the player
(on the elytra too).

Level 12: `ui::open_screen_v3` and `ui::set_settings_v3` take every widget, including `entity`, which draws the player
(`"player"`) or an entity (`"minecraft:zombie"`) in 3D in a box, turned toward the cursor if `follow_cursor`.
`ui::set_resets(&[ids])` says which buttons and sliders go back to their default with Shift + click: the game calls
`ui_select(id, u32::MAX)`. In the shader options, Shift + click also puts an option back to the pack's default.

Level 13: `game::entities(distance)` lists the entities near the player as the frame shows them (id, type, position,
hitbox, eye height, where they look, hurt time, vehicle, whether they are targeted), `game::hitboxes_shown()` says
whether F3+B is on, `render::set_world_shapes(shapes, on_top)` draws lines, arrows, boxes and points in the world and
`render::hide_hitboxes(true)` takes away the game's own hitboxes (the Combat Hitboxes port in
`horizon/mods/combat-hitboxes` uses it). `entity` widgets up to 64 pixels high become tiles, four to a row;
`"cape:FILE"` draws a cape from the mod's `models/` folder in 3D; clicking an `entity` calls `ui_select(id, 0)`.
`"player:back"` shows the player from behind, and a `"column"` entity splits the screen as Mod Menu does: the widgets
before it stay in a fixed left column and the ones after it scroll in the right column.

Level 14: `input::inventory()` lists the player's stacks (0–8 hotbar, 9–35 inventory, 36–39 armor, 40 off hand) and
`input::swap_offhand(slot)` swaps a slot from 0 to 35 with the off hand, as the F key does in the inventory (PR Auto
Totem uses it).

Level 17 (capability `render`): `render::set_first_person_body(true)` draws your own body in first person: the head,
the hat and anything worn on the head are hidden, and the body moves back so it does not cover the camera. Custom
entity models (`player.jem`) and `hide_player_parts` apply to it; the vanilla hand and held item are not drawn, the body's own hands hold the items. `render::set_first_person_hand_hidden(true)` leaves
out the vanilla first-person arm (held items still draw). Example: `horizon/mods/pojarush-firstperson` (F6).

Level 21 (server mods, `side = "server"`, `api = "0.3"`): capabilities `server-commands` (`server_commands::run`: any vanilla
command, quietly, with the operator level the mod names), `entities` (`entities::nearby`: the mobs the server simulates),
`items` (`items::count`, `take`, `give` on the plain items players carry) and `menus` (`menus::open`, `set_items`, `close`: a
chest-shaped menu of 1 to 6 rows whose clicks reach the mod). New hooks: `block_used`, `menu_clicked`, `menu_closed`. They run
where the world is simulated: the integrated server in single player and on a server. Not covered: new dimensions, new entity
types with their own models or goals, container screens other than chest-shaped menus, and a binary client-server message channel.
Example: `horizon/crates/horizon-mod-sdk/examples/workshop` (a machine with a menu, and a Sentinel mob); reference:
`horizon/docs/api/mods-reference.md`. Server mods run on the 64-bit APK only.

Custom sky: the engine reads `assets/minecraft/optifine/sky/world0/skyN.properties` (and `mcpatcher/sky`, and
`world1` for the End) and FabricSkyboxes' `square-textured` skies in `assets/fabricskyboxes/sky/*.json`, with fading
by time of day, rotation with the sun, weather and OptiFine's blend modes. Shader packs that draw their own sky win.

Other OptiFine features in resource packs:
- **Emissive textures:** with `optifine/emissive.properties` (`suffix.emissive=_e`), `textures/block/<name>_e.png` is
  drawn over the block at full brightness; mobs already used `<texture>_e`.
- **Connected Textures** (`optifine/ctm/**/*.properties`): the `ctm` (47 tiles), `ctm_compact`, `horizontal`,
  `vertical`, `top`, `random`, `repeat` and `fixed` methods, with `matchTiles`/`matchBlocks`, `connect`, `faces`,
  `heights`, `weights`, `symmetry` and `innerSeams`. The `overlay*`, `horizontal+vertical` and `vertical+horizontal`
  methods and rules limited by `biomes` are left out.
- **Natural Textures** (`optifine/natural.properties`): rotation and mirroring per block.
- **Random Entities** (`optifine/random/entity/...`): `<texture>2.png`, `3`... per mob, with the `textures`/`skins`,
  `weights`, `name`/`names`, `heights`, `baby`, `health` (also in `%`), `biomes`, `blocks`, `weather`, `dayTime` and
  `moonPhase` rules (rules with other tests, such as `professions` or `nbt`, are skipped).
- **Custom Entity Models** (`optifine/cem/*.jem`): reloaded with the resource packs, without a restart, and for baby
  models too (`zombie_baby.jem`), as Fresh Animations uses them.
- **Player models** (`player.jem`, `player_slim.jem`): the player's own model and other players', as Fresh Animations:
  Player Extension ships them; also drawn by the first-person body.

Mod keys (`input::register_key`) show in Controls > Key Binds, in a section per mod, with a reset button. Settings
pages lay buttons and sliders out in two columns. Translated name and description in the manifest:

```toml
[translations.pt_br]
name = "..."
description = "..."
```

Example: `horizon/mods/pojarush-3dskinlayers`.

Molang expressions in animations still count as 0; numeric values, `lerp_mode` `catmullrom`, `loop` and
`animation_length` work. Full example: `horizon/mods/pojarush-geckodemo` (key J).

OptiFine CEM: resource packs with `assets/minecraft/optifine/cem/<entity>.jem` (and `.jpm`) replace or add parts of
the mobs' models and animate them with expressions (`cem_animation.txt`: functions, `var.*`, `this`/`part`/ids,
`limb_swing`, `head_pitch`, `health`, `is_on_ground`...). The jem's textures must be in `textures/entity/`.
`var.*` and `varb.*` belong to the mob and are shared by all its models (body and layers: wool, saddle, armour,
charged creeper), as in OptiFine; `global_var.*` and `global_varb.*` are shared by every mob. `frame_time`,
`frame_counter`, `day_time`, `day_count`, `dimension`, `player_pos_*`, `player_rot_*` and `rule_index` (the Random
Entities rule that matched) come from the real frame. Entity Model Features' variables work too: `is_climbing`, `is_crawling`, `is_gliding`,
`is_swimming`, `is_jumping`, `is_blocking`, `is_using_item`, `is_right_handed`, `is_holding_item_right`/`left`,
`is_swinging_right_arm`/`left_arm` (the arm of the hand in use, as EMF reads it), `is_player_first_person`,
`is_player_third_person(_reversed)`, `distance`, `move_forward`, `move_strafing`, `is_paused`, `is_in_gui`,
`is_first_person_hand`, `is_in_hand`, `fluid_depth`, `fluid_depth_up`, `fluid_depth_down`, `height_above_ground`
(measured only for mobs whose model reads them) and `frame_count`; `rot_x` and `rot_y` are radians, and `pos_x`,
`pos_y` and `pos_z` follow the frame, as in EMF. `nbt()` reads the held items, `Inventory` (the off-hand slot),
`RootVehicle.Entity.id` (a boat, a minecart or a mob ridden), sleeping and `abilities.flying`. The inventory's
player and the first-person hand keep variables of their own, starting as a copy of the world's, and the hand is
drawn through the player model's arm, so Fresh Animations' first-person animations (`fp_*`) play and Detailed
Animations keeps the vanilla arm, as in EMF. Its functions: `wrapdeg`, `wraprad`, `degdiff`, `raddiff`, `randomb`,
`catmullrom`, `hermite`, `quadbezier`, `cubicbezier`, `keyframe`, `keyframeloop` and the easings
(`easein<curve>`, `easeout<curve>`, `easeinout<curve>` with `quad`, `cubic`, `quart`, `quint`, `sine`, `expo`,
`circ`, `back`, `elastic`, `bounce`; called as `easeinoutcubic(t, from, to)`). Layer models take OptiFine's names (`creeper_charge`,
`sheep_wool`, `puffer_fish_*`, `tropical_fish_a/b`...).

Upscaling (level 25, capability `render`): `render::set_upscaler(Some(Upscaler { render_scale, temporal, sharpness,
frame_generation }))` draws the world at `render_scale` percent (25 to 100) of the screen and rebuilds it at the
screen's size, from several frames drawn a fraction of a pixel apart (`temporal`) or stretched, then sharpens it
(`sharpness`, 0 to 1). `frame_generation` is the number of pictures shown per drawn frame: 0 automatic (from the frame
time and the display's refresh rate), 1 off, 2 to 6. The pictures in between move the camera from the previous drawn
frame to the new one through the world's depth; the hand and the HUD stay as drawn, mobs keep their place until the
next drawn frame, and each generated picture adds one refresh of latency. `None`
gives the player's Resolution Scale, FXAA, TAA and Upscaling settings back. Under a shader pack, the pack's
anti-aliasing replaces the temporal rebuild and the sharpening.

Camera (level 28, capability `render`): `render::set_perspective(render::Perspective::ThirdPersonBack)` switches the
view as F5 does (`first-person`, `third-person-back`, `third-person-front`); F5 goes on cycling from it, and
`game::camera()` reads it. `render::set_camera_offset(Some(render::CameraOffset { right, up, back }))` puts the
third-person camera `right`, `up` and `back` blocks from the player's eyes, in the camera's own space, in place of the
camera distance, until the next call; `None` gives the vanilla camera back. Blocks in the way pull the camera in
towards the eyes, as they pull in the vanilla third-person camera. First person ignores the offset; in front view the
camera faces the player, so its right is the player's left. Each part is clamped to -32 to 32 blocks, and with several
mods the first loaded mod's offset counts. A camera over the right shoulder, in the style of Shoulder Surfing:

```rust
use horizon_mod_sdk::render::{self, CameraOffset, Perspective};

render::set_perspective(Perspective::ThirdPersonBack);
render::set_camera_offset(Some(CameraOffset { right: 0.75, up: 0.15, back: 3.0 }));
// Back to vanilla:
render::set_camera_offset(None);
render::set_perspective(Perspective::FirstPerson);
```

Light (level 31, capability `render`): `render::set_night_vision(1.0)` lights the world as the Night Vision effect does,
from 0.0 to 1.0 and without the potion; like Fullbright, it is off on the servers of others. `render::set_dynamic_lights`
sets what gives off light and how often it is looked for:

```rust
use horizon_mod_sdk::render::{self, DynamicLights};

render::set_dynamic_lights(DynamicLights {
    enabled: true,
    updates_per_second: 30, // 0 is every frame
    most: 16,
    strength: 1.0,
    underwater: true,
    player: true,
    entities: true,
    items: true,
    fire: true,
});
```

Full examples in this repository:

- `horizon/mods/pojarush-autototem`: reads the inventory, puts a totem in the off hand when the last one is used and
  shows a totem counter above the XP level.
- `horizon/mods/acvcape`: a port of Acv Cape (Java, Bedrock and Dungeons II capes, favorites, No Cape). The capes'
  textures are not in the repository: `horizon/mods/acvcape/fetch-capes.sh ACV-Cape-Fabric-<version>.jar` copies them
  from the jar.
- `horizon/mods/combat-hitboxes`: a port of Combat Hitboxes (Apache-2.0).
- `horizon/mods/pr-punshi`: both arms in view, with their size, place and movement on a settings page.
- `horizon/mods/pr-nightvision`: night vision with a key (G) and a settings page.
- `horizon/mods/pr-dynamiclights`: what gives off light lights what is around it, with its update rate and its kinds.
- `horizon/mods/pojarush-3dskinlayers`: an unofficial test port of 3D Skin Layers, by tr7zw (all credit to the
  original author; do not redistribute): the skin's second layer as 3D voxels.
- `horizon/crates/horizon-mod-sdk/examples/`: `welcome`, `coords-hud`, `beacons`, `ruby-content`, `predator-missile`.
- The full API contract: `horizon/crates/horizon-mod-sdk/wit/horizon.wit`.

Made with the mod API of Horizon itself (`api = "0.2"`, `horizon/docs/modding/`), compiled to WebAssembly with
`cargo horizon-mod build --wasm`. Their settings are a line each, their page, their key on Controls and their texts
(`assets/<id>/lang/`) are the game's, and what they do with the world is the game's own code. The shared part is
`horizon/mods/pojarush-lib`:

- `horizon/mods/keystrokes-port`: a port of Horizon's official Keystrokes 3.0.1 (MIT): a HUD layer, the player's keys and
  two settings.
- `horizon/mods/crosshair-indicator`: what the crosshair is on, in a few lines.
- `horizon/mods/pojarush-firstperson`: your own body in first person, a key (F6) and a setting.
- `horizon/mods/pojarush-veinminer`: a server mod: breaks a tree or a vein as the player would, with a command and a file
  for each player in the world's folder.
- `horizon/mods/pojarush-voicechat`: no code, only the package that turns on the voice chat the game has
  (`horizon/crates/horizon-voice-chat`, JKearnsl's, MIT): a mod gets no microphone and no sockets.

The zoom, the FPS counter, the Mod Menu and the shader pack list were mods until 2.1.35. They are part of the game
now (`horizon/crates/horizon-client-render/src/pojarush.rs`, `horizon/crates/horizon-client/src/game/pojarush/own.rs`),
set in the graphics menu's Pojarush page; copies of those mods are not loaded.

More mods, and how to publish your own: https://github.com/WandersTest3/Pojarush_Test3-Mods

## 4. Install and turn on

1. Install it from the Packs page (Mods > Download), or with Import, or copy the `.hmod` to
   `Pojarush_Test3/horizon/game-26.4.1/mods/`.
2. It is on from the start; the switch in Packs > Mods turns it off, and a touch on its row shows what it may do.
3. Start the game again: mods only load at startup.

A mod that doesn't load shows in red in the list, with the reason.

