# 5. Mods with Pojarush's API

A mod with `api = "0.1"` is a Rust `cdylib` crate that implements the `Mod` trait of `horizon-mod-sdk`, exported with
`export_mod!`. `cargo horizon-mod build` compiles it for `wasm32-unknown-unknown` and packs it into a `.hmod`.

Every snippet on this page is taken from, or is a reduced form of, a mod in [`examples/`](examples) (built and
tested) or in [`horizon/mods/`](../../horizon/mods). Function names are exact; the list of every function is
in the [API reference](07-pojarush-api-reference.md).

## What you can make

| You want | Capability | Functions | Level | Detail |
|---|---|---|---|---|
| Text in a screen corner | `hud` | `hud::set_panel`, `hud::clear` | 0 | below |
| Shapes, sprites, bars, icons on the HUD | `render` | `render::set_hud`, `set_corner`, `text_width`, `gui_size` | 0 | below |
| A HUD the player drags, scales or keeps over menus | `render` | `set_hud_drag`, `take_hud_drag`, `set_hud_scale`, `set_hud_always` | 7, 9 | below |
| A minimap | `render` | `render::set_minimap` | 1 | [page 7](07-pojarush-api-reference.md) |
| Distant terrain past the render distance | `render` | `render::set_far_terrain` | 7 | [page 7](07-pojarush-api-reference.md) |
| Zoom, camera shake | `render` | `render::set_zoom`, `render::shake` | 0 | below |
| Lines and boxes in the world (hitboxes, markers) | `render`, `game-read` | `render::set_world_shapes`, `hide_hitboxes`, `game::entities` | 13 | below |
| 3D models and animations (GeckoLib style) | `render` | `render::spawn_model`, `play_animation`, `set_bone`, `attach_model` | 11 | below |
| Parts, skin or cape of the local player | `render` | `hide_player_parts`, `player_skin`, `set_player_cape` | 11 | below |
| Your own body in first person | `render` | `render::set_first_person_body`, `set_first_person_hand_hidden` | 17 | below |
| First-person hand animations | `render` | `render::set_hand_animations` | 18 | below |
| Size, place and angle of the first-person arms | `render` | `render::set_hand_size`, `set_hand_offset`, `set_hand_rotation` | 19, 23, 29 | below |
| A key of its own (the player can rebind it) | `input` | `input::register_key`, `input::poll` | 0 | below |
| The mouse wheel, the use button on its own items | `input` | `claim_wheel`, `claim_items` | 0 | below |
| Read movement and click keys, clicks per second | `input` | `input::mapping`, `clicks_per_second` | 0 | [page 7](07-pojarush-api-reference.md) |
| Read the inventory, swap into the off hand, open or close the inventory, pick a hotbar slot | `input` | `inventory`, `swap_offhand`, `current_screen`, `open_inventory`, `close_inventory`, `select_hotbar`, `swap_hands` | 14 to 16 | below |
| A settings page in Options > Mods, with toggles, sliders and buttons | `ui` | `ui::set_settings_v3`, `set_slider`, `set_resets`, `language` | 8, 12 | below |
| Your own screens | `ui` | `ui::open_screen_v3` | 12 | below |
| The game's mod list | `ui` | `ui::open_mod_list` | 11 | [page 7](07-pojarush-api-reference.md) |
| Shader pack shortcuts (list, pick, reload, open options) | `ui` | `ui::shader_packs`, `set_shader_pack`, `open_shader_options`, `reload_shader_pack` | 10 | [page 7](07-pojarush-api-reference.md) |
| Save settings | `storage` | `storage::get`, `set`, `delete` | 0 | below |
| Commands of your own (`/name`) | none | `Registration::command("name")` | 0 | below |
| Run vanilla commands as the player | `command` | `command::run`, `run_quiet` | 0, 3 | below |
| Messages only the player sees | `chat` | `chat::show` | 0 | [page 7](07-pojarush-api-reference.md) |
| Read position, health, food, dimension, time, the block under the crosshair | `game-read` | `game::get_player`, `get_clock`, `raycast` | 0, 2 | [page 7](07-pojarush-api-reference.md) |
| Recipe and item panels (a recipe viewer) | `recipes` | `recipes::all`, `items`, `known`, `place`, `give`; `browser::*` | 5, 6 | [page 7](07-pojarush-api-reference.md) |
| Players and blocks on a server | `players`, `world` | `players::*`, `world::get_block`, `set_blocks` | 1, 4 | experimental server mods: below |
| A menu of its own, drawn freely, also in place of the main menu | `ui`, `render`, `input` | `ui::open_canvas`, `input::poll_pointer`, `input::cursor`, `render::set_hud` | 20 | below |
| A video settings menu, performance presets (Sodium / Exordium style options) | `settings` | `settings::option_keys`, `get_option`, `set_option` | 20 | below |
| Sounds, the mod's own included | `sound` | `sound::play`, `play_at` | 20 | below |
| The player's status effects | `game-read` | `game::effects` | 20 | [page 7](07-pojarush-api-reference.md) |
| The camera: first or third person, over the shoulder | `render` | `render::set_perspective`, `set_camera_offset` | 28 | below |
| Render scale, sharpening and generated frames | `render` | `render::set_upscaler`, `frame_generation_pictures` | 25, 26 | [page 7](07-pojarush-api-reference.md) |
| Click, use, drop, move and turn the view | `input` | `input::attack`, `use_item`, `press`, `drop_item`, `aim` | 22, 24 | [page 7](07-pojarush-api-reference.md) |
| Item wear and names, armour, effects, the player list, the weather, the server | `game-read` | `game::stacks`, `status`, `tab_list`, `world_info` | 24 | [page 7](07-pojarush-api-reference.md) |
| Send a chat message | `chat` | `chat::send` | 24 | [page 7](07-pojarush-api-reference.md) |
| A log line for debugging | none | `log::write` | 0 | [page 1](01-start-here.md) |

`render`, `input`, `ui` and `recipes` are experimental: repeat them in `experimental = [...]` in the manifest.

## Project layout

```
my-mod/
├── Cargo.toml          cdylib crate depending on horizon-mod-sdk
├── horizon-mod.toml    the manifest (page 3)
├── LICENSE.txt         optional, a license text or pointer
├── src/lib.rs          the mod
├── assets/<id>/icon.png    optional icon
├── models/             optional: GeckoLib-style models, capes (page 5, Models)
└── tests/*.toml        test scripts
```

`Cargo.toml`:

```toml
[package]
name = "my-mod"
version = "1.0.0"
edition = "2024"

[lib]
crate-type = ["cdylib"]

[dependencies]
horizon-mod-sdk = { path = "../Pojarush_Test3/horizon/crates/horizon-mod-sdk" }

[profile.release]
opt-level = "s"
lto = true
strip = true

[workspace]
```

The empty `[workspace]` keeps Cargo from joining a parent workspace.

## The `Mod` trait

```rust
use horizon_mod_sdk::{Mod, Registration, chat};

struct Hello { greeted: u32 }

impl Mod for Hello {
    // once, after loading. Err(text) keeps the mod off and shows the text in red
    fn init() -> Result<(Self, Registration), String> {
        Ok((Hello { greeted: 0 }, Registration::new().command("hello")))
    }

    // /hello args. Ok(Some(text)) = feedback, Ok(None) = nothing, Err(text) = red error
    fn command(&mut self, _name: &str, args: &str) -> Result<Option<String>, String> {
        self.greeted += 1;
        chat::show(&format!("Hello {args}! ({} so far)", self.greeted));
        Ok(None)
    }
}

horizon_mod_sdk::export_mod!(Hello);
```

| Method | Called | Ask for it with |
|---|---|---|
| `init()` | once, after loading | always |
| `tick(tick: u64)` | 20 times per second **while in a world** (50 ms per tick) | `Registration::new().on_tick()` |
| `frame(seconds: f32)` | every drawn frame, with the seconds since the last one; budget **0.1 ms** | `.on_frame()` |
| `command(name, args)` | the player types `/name args` | `.command("name")` (a name vanilla already uses is refused) |
| `chat(text)` | a chat line reached the player | `.on_chat()` |
| `ui_select(id, row)` | a button, slider or list row was used (capability `ui`) | automatic |
| `ui_closed()` | the player left the mod's own screen | automatic |
| `ui_settings_opened()` | the player opened the mod's page in Options > Mods | automatic |

Rules that follow from the sandbox:

- The mod is **single-threaded**; state lives in your struct. Do not spawn threads.
- No file system, no network, no wall clock. Count time with `tick` (50 ms each) or with the `seconds` that `frame` gives.
- A panic stops the mod and the game shows why. Prefer returning `Err` from `init` and ignoring failures elsewhere
  (`let _ = storage::set(...)`).
- Do as little as possible in `frame`; skip work when nothing changed (see "Draw only when it changed").
- `render` and `hud` output **stays until you replace or clear it**; you do not redraw every frame.

## Pattern: saved settings (capability `storage`)

`storage` is a per-mod folder of small files. Keys are `[a-z0-9_.-]{1,64}`. Values are bytes.

```rust
use horizon_mod_sdk::storage;

const FILE: &str = "timer.txt";

fn load() -> (bool, usize) {
    let mut enabled = true;
    let mut corner = 0;
    if let Some(text) = storage::get(FILE).and_then(|v| String::from_utf8(v).ok()) {
        for line in text.lines() {
            match line.split_once('=') {
                Some(("enabled", v)) => enabled = v.trim() == "1",
                Some(("corner", v)) => corner = v.trim().parse::<usize>().unwrap_or(0).min(3),
                _ => {}
            }
        }
    }
    (enabled, corner)
}

fn save(enabled: bool, corner: usize) {
    let _ = storage::set(FILE, format!("enabled={}\ncorner={}\n", u8::from(enabled), corner).as_bytes());
}
```

Parse defensively (clamp, default on error) and keep old keys readable when you rename one: Auto Totem 1.0.2 still reads
the `delay` (ticks) of 1.0.1 and converts it to `delay_ms`.

## Pattern: a settings page (capability `ui`, experimental)

The page appears in Options > Mods on the mod's row. Layout and look belong to the game: you say what the widgets hold.

```rust
use horizon_mod_sdk::ui::{self, ButtonWidget, SliderWidget, WidgetV2 as Widget};

const TOGGLE: u32 = 0;
const DELAY: u32 = 1;

fn page(enabled: bool, delay_ms: u32) {
    ui::set_settings_v2(&[
        Widget::Button(ButtonWidget { id: TOGGLE, label: format!("Enabled: {}", if enabled { "On" } else { "Off" }) }),
        Widget::Slider(SliderWidget { id: DELAY, label: format!("Delay: {delay_ms} ms"), steps: 40, position: delay_ms / 25 }),
    ]);
}

// in impl Mod:
fn ui_settings_opened(&mut self) { page(self.enabled, self.delay); }   // push fresh widgets when the page opens

fn ui_select(&mut self, id: u32, row: u32) {
    match id {
        TOGGLE => self.enabled = !self.enabled,        // a button click is row 0
        DELAY => self.delay = row * 25,                // a slider drag: row is the position 0..=steps
        _ => return,
    }
    self.save();
    page(self.enabled, self.delay);                    // update the labels while the page shows
}
```

- Widget `id`s are yours. Reserve `0xFFFFFF00` and above (the game reserves them).
- A slider has `steps + 1` positions (0 to `steps`, at most 100000); you map the position to your value and write the value in
  the label. `ui::set_slider(id, position, label)` updates one slider without resending the page.
- `ui::set_settings_see_through(true)` (level 30) leaves the page without the dark, blurred background, for settings whose
  effect is seen in the world.
- `ui::set_resets(&[ids])` marks buttons and sliders that **Shift + click** puts back to the default. The game then calls
  `ui_select(id, u32::MAX)`; set your default and push the page again.
- Widget kinds: `Text`, `Button`, `Item` (icon and name), `List` (rows), `Slider` (`WidgetV2`); `WidgetV3` adds `Entity`
  (the player or a mob in 3D). `ui::open_screen_v3` opens a screen of the mod's own.
- Translate labels with `ui::language()` (`"en_us"`, `"pt_br"`, `"pt_pt"`...). The usual shape is a table of strings
  per language and an index.
- A settings page of 64 widgets at most; text up to 256 characters.


## Pattern: HUD and drawing (capability `render`, experimental)

Three ways to put things on screen, from simplest to most flexible:

| Tool | Use it for |
|---|---|
| `hud::set_panel(corner, &[Line])` (capability `hud`, not experimental) | up to 16 plain text lines in a corner; the game stacks it with other mods' panels |
| `render::set_corner(corner, w, h, &shapes)` | your own shapes in a `w x h` box that the game places in a corner and stacks with other panels |
| `render::set_hud(&shapes)` | shapes anywhere on the HUD (up to 1024), hidden with F1; with `set_hud_scale`, `set_hud_always`, `set_hud_drag` for size, always-visible and finger-draggable |

Shapes: `Shape::Fill`, `Shape::Quad`, `Shape::Sprite` (a GUI sprite by name), `Shape::Item` (an item icon),
`Shape::Text`. Coordinates are **GUI pixels from the screen's top left**; colors are `0xAARRGGBB` for fills and `0xRRGGBB`
for text. `render::text_width(&text)` measures a line; `render::gui_size()` gives the screen size.

```rust
use horizon_mod_sdk::render::{self, Corner, FillShape, Point, Rect, Shape, TextShape};

let text = format!("Session {}", self.clock());
let w = render::text_width(&text) + 6.0;
render::set_corner(Corner::TopLeft, w, 13.0, &[
    Shape::Fill(FillShape { rect: Rect { x: 0.0, y: 0.0, w, h: 13.0 }, color: 0x80000000 }),
    Shape::Text(TextShape { text, at: Point { x: 3.0, y: 3.0 }, color: 0xFFFFFF, centered: false, shadow: true }),
]);
```

### Draw only when it changed

Remember the last thing drawn and skip the call when it is identical:

```rust
if text == self.shown { return; }   // nothing to resend
self.shown = text.clone();
```

Auto Totem keeps `(count, gui_size)` and redraws its totem counter only when either changes.

### Draggable HUD

```rust
render::set_hud_scale(self.scale);
render::set_hud_always(true);                              // visible over menus too
render::set_hud(&shapes);
render::set_hud_drag(Some(Rect { x, y, w, h }));           // the area a finger or the mouse can drag
// each tick or frame:
if let Some(d) = render::take_hud_drag() { self.x += d.dx; self.y += d.dy; if d.done { self.save(); } }
```

Coordinates passed to `set_hud_drag` are in HUD pixels, before `set_hud_scale`.

## Pattern: a key of the mod's own (capability `input`, experimental)

```rust
use horizon_mod_sdk::input::{self, Event};

// init():
input::register_key("toggle_line", "Toggle the HUD line", "key.keyboard.j")?;   // name, label, default key as options.txt writes it

// tick() or frame():
for event in input::poll() {
    if let Event::KeyDown(name) = event {
        if name == "toggle_line" { /* ... */ }
    }
}
```

- At most 16 keys per mod. An unknown key string is an error. The player can rebind the key in Controls > Key Binds
  (a section per mod) or on the mod's page; that binding wins.
- `key-down` / `key-up` events arrive only while playing with **no screen open**; opening a screen releases every held key.
  The game's own binding on that key still runs.
- Use `key.keyboard.unknown` as the default to register a key that is unbound until the player picks one.
- `input::mapping("key.forward")` reads a vanilla binding (`key.forward/left/back/right/jump/sneak/sprint/attack/use`)
  as the player bound it: `{ label, down }`. `input::clicks_per_second()` gives `(attack, use)` over the last second.
- `input::claim_wheel(true)` takes the mouse wheel (the hotbar stops moving) and delivers `Event::Wheel(f32)`; the game gives it
  back when the mod stops. `input::claim_items(&[ids])` takes over the use button on those items (`Event::UseStart` /
  `UseStop`).
- Events wait for `poll` (at most 256 are kept).

## Pattern: inventory, off hand and screens (level 14 and 15)

```rust
use horizon_mod_sdk::input::{self, ScreenKind};

let stacks = input::inventory();     // slots: 0-8 hotbar, 9-35 inventory, 36-39 armor (feet, legs, chest, head), 40 off hand
input::select_hotbar(2).ok();            // level 16: select hotbar slot 3 (0-8), as the number keys do
input::swap_hands();                  // level 16: swap main and off hand, as the F key does
let totems: u32 = stacks.iter().filter(|s| s.id == "minecraft:totem_of_undying").map(|s| s.count).sum();

input::swap_offhand(slot)?;          // swap slot 0..=35 with the off hand at the end of the tick (like F in the inventory)
match input::current_screen() {      // Playing, Inventory or Other (chat, a chest, the pause menu...)
    ScreenKind::Playing => input::open_inventory(),   // opens the player's inventory screen at the end of the tick
    ScreenKind::Inventory => input::close_inventory(),
    ScreenKind::Other => {}
}
```

The game skips `swap_offhand` while another container is open or the cursor holds a stack, and `open_inventory` /
`close_inventory` while another screen is open, in creative mode or without a player. At most 4 swaps per call.

Auto Totem used these in a **frame-driven state machine** (`Idle -> Waiting(ms) -> Opening -> swap -> Closing(ms)
-> Cooldown -> Idle`) so delays are in milliseconds regardless of frame rate. The shape worth copying:

```rust
enum Step { Idle, Waiting(f32), Opening(f32), Closing(f32), Cooldown(f32) }

fn frame(&mut self, seconds: f32) {
    let ms = seconds * 1000.0;
    self.step = match std::mem::replace(&mut self.step, Step::Idle) {
        Step::Waiting(t) if t + ms < self.delay as f32 => Step::Waiting(t + ms),
        Step::Waiting(_) => { /* do the action, move on */ Step::Cooldown(0.0) }
        Step::Cooldown(t) if t + ms < 300.0 => Step::Cooldown(t + ms),
        _ => Step::Idle,
    };
}
```

Auto Totem has since moved to Horizon's API ([its source](../../horizon/mods/pojarush-autototem/src/lib.rs)), with the same steps.

## Pattern: commands that run vanilla commands (capability `command`)

`command::run("time set day")` runs a vanilla command as the player with the player's permissions after the hook returns
(8 per call). `command::run_quiet(&[...])` runs up to 256 lines with no chat feedback (64 a tick). A mod's own commands are
never run this way.

## Pattern: camera, zoom and shake (capability `render`)

```rust
use horizon_mod_sdk::render::{self, Zoom};
render::set_zoom(Zoom { factor: 4.0, smooth: true, turn: 0.5 });   // factor 1 ends it; 0.25 (wide) to 50
render::shake(0.4, 1.5);                                            // strength 0..1, seconds (at most 10)
```

Zoom applies only while playing; the spyglass wins. With several mods, the strongest zoom counts.

## Pattern: models (capability `render`, level 11)

GeckoLib-style: put `models/<name>.geo.json` (Bedrock geometry), `models/<name>.animation.json` and a PNG (at most 128x128)
in the mod; `cargo horizon-mod build` packs the `models/` folder.

```rust
let id = render::spawn_model("totem.geo.json", "totem.png", ModelPlace { x, y, z, yaw, pitch: 0.0, scale: 1.0 })?;
render::play_animation(id, "totem.animation.json", "animation.totem.spin", true);
render::set_bone(id, "head", (0.0, 45.0, 0.0), true);
render::remove_model(id);
```

At most 64 models per mod. `spawn_model_json` takes geometry text built in code with the texture `"player:skin"`;
`attach_model(id, "head")` hangs it on a part of the player; `hide_player_parts`, `player_skin`, `player_skin_slim` and
`set_player_cape` exist too. Molang expressions in animations count as 0 for now. Examples: `pojarush-geckodemo`,
`pojarush-3dskinlayers`, `acvcape`.

## Pattern: drawing in the world and reading entities (level 13)

```rust
let near = game::entities(32.0);                       // nearest first, as this frame shows them
render::set_world_shapes(&[WorldShape::Cuboid(WorldBox { min, max, color: 0xFFFF0000, width: 2.0 })], &[]);
render::hide_hitboxes(true);                           // leave out the game's own F3+B boxes
```

`set_world_shapes(shapes, on_top)`: `shapes` are hidden by blocks in front; `on_top` draw over everything (8192 each at most).
Example: `combat-hitboxes`.

## Pattern: first-person body and hand animations (capability `render`, level 17 and 18)

```rust
use horizon_mod_sdk::render::{self, HandAnimations};

render::set_first_person_body(true);          // level 17: draw your own body in first person (head and hat left out)
render::set_first_person_hand_hidden(false);  // level 17: true leaves out the vanilla arm (held items still draw)
render::set_hand_size(0.75);                  // level 19: the arms' size, 0.25 to 2 (0.75: PR Punshi's proportions)
render::set_hand_animations(HandAnimations {  // level 18: the game keeps the last call; enabled: false gives vanilla back
    enabled: true,
    arm_holds_items: true,
    sway: 1.0,
    bob: 1.0,
    breathe: 1.0,
    swing: 1.0,
    equip: 1.0,
});
```

Each strength runs from 0 (off) to 2; 1 is the default look. Example:
`pr-punshi`, with a key to turn it off and a strength for each animation on its settings page.

## Pattern: the camera (capability `render`, level 28)

```rust
use horizon_mod_sdk::render::{self, CameraOffset, Perspective};

render::set_perspective(Perspective::ThirdPersonBack);                             // as F5 does
render::set_camera_offset(Some(CameraOffset { right: 0.75, up: 0.15, back: 3.0 })); // over the right shoulder
render::set_camera_offset(None);                                                    // vanilla's camera again
```

The offset is in blocks from the player's eyes, each part from -32 to 32, and first person ignores it. Blocks in the way pull
the camera in, as they do in vanilla.

## Pattern: a settings menu or a performance preset (capability `settings`, level 20)

A mod reads every option of the game and changes any of them as the Options screens do: a Sodium-style video menu of its own,
a "battery saver" key, presets per world.

```rust
use horizon_mod_sdk::settings;

let distance: u32 = settings::get_option("renderDistance").and_then(|v| v.parse().ok()).unwrap_or(8);
settings::set_option("renderDistance", "6")?;         // applied after the hook, then saved
settings::set_option("particles", "2")?;              // 0 all, 1 decreased, 2 minimal
settings::set_option("maxFps", "60")?;
for key in settings::option_keys() { /* every options.txt key */ }
```

`options.txt`'s keys and value forms are vanilla's; enums also take their names. A value the game refuses is written to the log.

## Pattern: sounds (capability `sound`, level 20)

```rust
use horizon_mod_sdk::sound;

sound::play("minecraft:entity.experience_orb.pickup", 1.0, 1.2);   // to the player
sound::play("mymod:alarm", 1.0, 1.0);                               // assets/mymod/sounds.json + .ogg in the package
sound::play_at("minecraft:block.note_block.bell", x, y, z, 2.0, 1.0);
```

## Pattern: a menu of the mod's own (canvas, level 20)

`ui::open_canvas` gives the mod a whole screen: the game draws nothing on it, the mod draws every pixel with `render` shapes
and handles the mouse itself. It also opens on the title screen, so a mod can replace the main menu (call it from `init`).

```rust
use horizon_mod_sdk::{input, render, ui};

ui::open_canvas("My menu");
render::set_hud_always(true);                         // its shapes stay over menus and the title screen
render::set_hud(&shapes);                             // background, buttons, text, sprites, items
for e in input::poll_pointer() {                      // in tick or frame
    if e.pressed && e.button == 0 && button_rect.contains(e.x, e.y) { /* clicked */ }
}
let hover = input::cursor();                          // Some((x, y)) while a screen is open
```

Esc closes it and calls `ui_closed`; `ui::close_screen` closes it from the mod. Needs `ui`, `render` and `input`
(experimental). Not verified on a device.

## Pattern: server mods (`api = "0.3"`, experimental)

The SDK has a `server` module (`ServerMod`, `export_server_mod!`, typed command arguments, player and block events) for mods that
run where the world is simulated: the integrated server in single player, or a server. Set `side = "server"`, `api = "0.3"` and the
capabilities you use. `examples/workshop` is a complete one; it was run through the registry's trial and the engine's tests, **not on a
device**.

### Machines and menus (level 21)

A block of the game is the machine; the mod keeps what it knows in `storage` and listens for `block_used`. A chest-shaped menu is its
screen: the mod fills it with `menus::open` and decides every click, because no click moves an item by itself.

```rust
fn block_used(&mut self, player: &Player, _pos: BlockPos, _face: &str, state: &str, held: Option<&str>) {
    if state.starts_with("minecraft:lodestone") && held.is_none() {
        menus::open(&player.id, "Compactor", 3, &slots(player)).ok();
    }
}

fn menu_clicked(&mut self, player: &Player, slot: i32, _inventory: Option<u32>, _button: u8, _shift: bool) {
    if slot == 13 {
        let taken = items::take(&player.id, "minecraft:iron_ingot", 18);
        items::give(&player.id, "minecraft:iron_block", taken / 9);
        menus::set_items(&player.id, &slots(player)).ok();
    }
}
```

`block_used` hears the click; it does not take it, so use a block that does nothing when clicked (a lodestone, a plain
block) or accept that its own screen also opens. `items` works on plain items (no name, enchantments or damage). `menu_clicked`
counts the menu's slots first (27 for 3 rows), then the player's inventory under it. Capabilities: `players`, `storage`, `items`, `menus`.

### Mobs with behaviour of your own (level 21)

Summon a vanilla mob with a name, then run it from `tick`: `entities::nearby` finds it by its `name`, and
`server_commands::run` changes it (`tp`, `effect`, `data merge entity`, `summon`). The Sentinel of the example is an iron golem named
`Sentinel`; each second the mod gives regeneration to every player within 12 blocks of one.

```rust
fn tick(&mut self, tick: u64) {
    if tick % 20 != 0 { return; }
    for player in players::online() {
        let near = entities::nearby(&player.dimension, player.x, player.y, player.z, 12.0);
        if near.iter().any(|e| e.name.as_deref() == Some("Sentinel")) {
            server_commands::run(&format!("effect give {} minecraft:regeneration 3 0 true", player.id), None, 2).ok();
        }
    }
}
```

At most 64 commands a hook and 2,048 characters a command. The command runs after the hook returns, as the player named (or the first
one online) with the operator level you give. A mob made this way is a vanilla mob: it keeps vanilla's model, sounds and goals; the
mod adds to what it does or takes its AI off (`NoAI:1b`) and moves it itself. It is not a new entity type.

## Gotchas

| Gotcha | Detail |
|---|---|
| `tick` stops outside a world | on the title screen only `frame` runs (if requested). Keep per-world state out of `init` |
| Time | 1 tick = 50 ms. Use the `seconds` of `frame` for millisecond timing, not tick counts |
| Strings | text up to 256 characters per line or label; at most 16 HUD panel lines |
| Colors | text `0xRRGGBB`; fills, quads and sprite tints `0xAARRGGBB` |
| Unknown ids | an unknown item or sprite draws nothing (or a "?"); it is not an error |
| Experimental interfaces | may change in any release; keep the use small and isolated so a fix is one place |
| `render::set_hud` clears | calling it with `&[]` removes your shapes; a mod that shares the HUD with `set_corner` must pick one owner |
| One map, one far terrain | `set_minimap` and `set_far_terrain` show the first loaded mod's |
| Two `Corner` types | `hud::Corner` (for `hud::set_panel`) and `render::Corner` (for `render::set_corner`) are different types; import the right one |
| Library size | `opt-level = "s"`, `lto = true`, `strip = true` keep a mod around 10-40 KB |
