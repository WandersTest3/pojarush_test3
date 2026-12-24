<!-- Generated from crates/horizon-mod-sdk/wit/horizon.wit and the manifest's capabilities by crates/horizon-mods/tests/api_reference.rs; a test fails when this file is out of date. Update it with: HORIZON_WRITE_DOCS=1 cargo test -p horizon-mods --features pack --test api_reference -->
# Mod API reference

The contract between Horizon and its mods: the WIT package `horizon:mods@0.1.0`, every interface, type, function and hook in it, and the capabilities a manifest may list. The guide is [mods.md](../mods.md); stability and versions: [stability.md](stability.md). Manifest `api` lines this game serves: `0.1`, `0.2`, `0.3`.

## Capabilities

| In `capabilities` | Grants | The player reads "May …" |
| --- | --- | --- |
| `game-read` | [`game`](#game) | see your position, health and the time |
| `chat` | [`chat`](#chat) | show you chat messages |
| `hud` | [`hud`](#hud) | draw text on your screen |
| `storage` | [`storage`](#storage) | save its own settings to disk |
| `command` | [`command`](#command) | run commands as you, with your permissions |
| `registries` | data files (`assets/`, `data/`), no interface | add blocks, items, mob effects and entity types to your worlds |
| `ui` | [`ui`](#ui) | show its own screens and a settings page |
| `render` | [`render`](#render) | draw on your screen, and move, shake and zoom the camera |
| `input` | [`input`](#input) | see the keys you hold and your clicks, take over the use button on its own items and the mouse wheel, and add keys |
| `players` | [`players`](#players) | see who is on the server and message them |
| `world` | [`world`](#world) | read and change the world's blocks |
| `recipes` | [`recipes`](#recipes) | read the game's recipes and items and which recipes you know, place recipes in your crafting grid and, in creative mode, give you items |
| `settings` | [`settings`](#settings) | read and change the game's options |
| `sound` | [`sound`](#sound) | play sounds to you |
| `worldgen` | data files (`assets/`, `data/`), no interface | change how new terrain, biomes and structures are generated in your worlds |
| `server-commands` | [`server-commands`](#server-commands) | run any vanilla command on the server with operator rights: summon and move mobs, change the world, give effects |
| `entities` | [`entities`](#entities) | see the mobs the server simulates and where they are |
| `items` | [`items`](#items) | count, take and give the plain items players carry |
| `menus` | [`menus`](#menus) | open chest-shaped menus for players and hear their clicks |

## World `horizon-mod`

A client mod: runs in the player's game.

- Imports (what the game offers): `log`, `game`, `chat`, `hud`, `storage`, `command`
- Exports (what the mod provides): `events`

## World `horizon-server-mod`

A server mod (manifest `side = "server"`, `api = "0.3"`, experimental): runs where the world is simulated, on the dedicated server, a LAN host and single player's own server.

- Imports (what the game offers): `log`, `storage`, `players`, `world`, `server-commands`, `entities`, `items`, `menus`
- Exports (what the mod provides): `server-events`

## World `server-host-v2`

The game's side of `server-events-v2`: a world of its own, so a server mod built before it (no export) still instantiates as `horizon-server-mod`.

- Imports (what the game offers): `players`, `server-events`
- Exports (what the mod provides): `server-events-v2`

## World `horizon-server-mod-v2`

What the SDK builds a server mod against: `horizon-server-mod` and the hooks of `server-events-v2`.

- Imports (what the game offers): `log`, `storage`, `players`, `world`, `server-commands`, `entities`, `items`, `menus`
- Exports (what the mod provides): `server-events`, `server-events-v2`

## World `horizon-ui-mod`

A mod with widgets (capability `ui`): the SDK builds every mod against this world. Mods built for `horizon-mod` alone (no `ui-events` export) still load and simply hear nothing of their widgets.

- Imports (what the game offers): `ui`, `render`, `input`, `recipes`, `browser`, `settings`, `sound`, `log`, `game`, `chat`, `hud`, `storage`, `command`
- Exports (what the mod provides): `ui-events`, `events`

## World `ui-host`

The game's side of `horizon-ui-mod` beyond `horizon-mod`.

- Imports (what the game offers): `ui`
- Exports (what the mod provides): `ui-events`

## World `render-host`

The game's side of capability `render` (imports only), with `settings` and `sound`.

- Imports (what the game offers): `render`, `input`, `settings`, `sound`
- Exports (what the mod provides): 

## World `recipes-host`

The game's side of capability `recipes` (imports only).

- Imports (what the game offers): `recipes`, `browser`
- Exports (what the mod provides): 

## `log`

Access: always granted.

The mod's log, in the game's log under the mod's id. Always granted.

### enum `level`

| Case | |
| --- | --- |
| `debug` |  |
| `info` |  |
| `warn` |  |
| `error` |  |

| Function | Signature | What it does |
| --- | --- | --- |
| `write` | `func(level: level, message: string)` | One line in the game's log as `[mod <id>] message`, at that level. |

## `game`

Access: capability `game-read`.

Capability `game-read`: the local player, the world clock and the block the player looks at.

### record `player`

| Field | Type | |
| --- | --- | --- |
| `x` | `f64` | Feet position, in blocks. |
| `y` | `f64` |  |
| `z` | `f64` |  |
| `yaw` | `f32` | Degrees, as F3 shows them. |
| `pitch` | `f32` | Degrees: -90 looks straight up, 90 straight down. |
| `health` | `f32` | Hit points as vanilla counts them: 20 is full health without effects. |
| `food` | `u32` | 0 to 20, as the hunger bar. |
| `dimension` | `string` | `minecraft:overworld`, `minecraft:the_nether`, ... |

### record `clock`

| Field | Type | |
| --- | --- | --- |
| `game-time` | `u64` | Ticks since the world was created. |
| `day-time` | `u64` | 24000 ticks per day; 0 is 6:00 on the first day. |

### record `hit`

A block along the player's view.

| Field | Type | |
| --- | --- | --- |
| `block-x` | `s32` | The block hit. |
| `block-y` | `s32` |  |
| `block-z` | `s32` |  |
| `x` | `f64` | The point on its face where the view meets it. |
| `y` | `f64` |  |
| `z` | `f64` |  |
| `block` | `string` | `minecraft:stone`, ... |

### record `entity`

An entity near the player as this frame draws it, with the hitbox F3+B shows.

| Field | Type | |
| --- | --- | --- |
| `id` | `u32` | The game's id for it (`Entity.getId`); 0 for the ones the client keeps without one (items, projectiles, vehicles). |
| `kind` | `string` | `minecraft:zombie`, `minecraft:item`, `minecraft:player`, ... |
| `x` | `f64` | Its position between the last two ticks, as this frame shows it. |
| `y` | `f64` |  |
| `z` | `f64` |  |
| `min-x` | `f64` | Its hitbox's corners. |
| `min-y` | `f64` |  |
| `min-z` | `f64` |  |
| `max-x` | `f64` |  |
| `max-y` | `f64` |  |
| `max-z` | `f64` |  |
| `eye-height` | `f32` | Eye height above the hitbox's bottom. |
| `living` | `bool` | A living entity (mobs, players, armor stands). |
| `yaw` | `f32` | Where it looks, in degrees, as `player`'s. |
| `pitch` | `f32` |  |
| `hurt-time` | `s32` | Ticks left of its red flash after a hit (10 down to 0). |
| `vehicle` | `option<u32>` | The id of the entity it rides. |
| `targeted` | `bool` | The crosshair is on it (`Minecraft.hitResult`). |
| `mine` | `bool` | The player's own. |

### record `effect`

A status effect on the player (API level 20).

| Field | Type | |
| --- | --- | --- |
| `id` | `string` | `minecraft:speed`, `minecraft:poison`, ... |
| `amplifier` | `u32` | 0 for level I. |
| `duration` | `s32` | Ticks left; -1 for an infinite one. |
| `ambient` | `bool` | From a beacon or a conduit. |
| `visible` | `bool` | Shows its particles. |

### record `stack`

A stack of the player's inventory with its wear (API level 24).

| Field | Type | |
| --- | --- | --- |
| `slot` | `u32` | 0 to 8 the hotbar, 9 to 35 the rest, 36 to 39 the armour (feet, legs, chest, head), 40 the off hand. |
| `id` | `string` | `minecraft:diamond_chestplate`. |
| `count` | `u32` |  |
| `damage` | `u32` | Durability used up: 0 is as new. |
| `max-damage` | `u32` | The durability it has when new; 0 for an item that does not wear. |
| `name` | `option<string>` | The name given at an anvil or by a command, as plain text. |
| `enchanted` | `bool` | It carries enchantments. |

### enum `game-mode`

| Case | |
| --- | --- |
| `survival` |  |
| `creative` |  |
| `adventure` |  |
| `spectator` |  |

### record `player-status`

What the player's own bars and movement show (API level 24).

| Field | Type | |
| --- | --- | --- |
| `health` | `f32` |  |
| `max-health` | `f32` |  |
| `absorption` | `f32` | The golden hearts. |
| `food` | `u32` | 0 to 20. |
| `saturation` | `f32` |  |
| `air` | `s32` | Ticks of breath left, and the most (300 for a player). |
| `max-air` | `s32` |  |
| `armor` | `u32` | The armour bar's points, 0 to 30. |
| `xp-level` | `u32` |  |
| `xp-progress` | `f32` | 0 to 1 towards the next level. |
| `mode` | `game-mode` |  |
| `on-ground` | `bool` |  |
| `sneaking` | `bool` |  |
| `sprinting` | `bool` |  |
| `swimming` | `bool` |  |
| `flying` | `bool` |  |
| `gliding` | `bool` | Gliding with an elytra. |
| `in-water` | `bool` |  |
| `in-lava` | `bool` |  |
| `on-fire` | `bool` |  |
| `sleeping` | `bool` |  |
| `velocity-x` | `f64` | Blocks per tick. |
| `velocity-y` | `f64` |  |
| `velocity-z` | `f64` |  |
| `fall-distance` | `f32` |  |

### enum `perspective`

| Case | |
| --- | --- |
| `first-person` |  |
| `third-person-back` | Behind the player (F5 once). |
| `third-person-front` | In front of the player, looking at them (F5 twice). |

### record `camera-view`

| Field | Type | |
| --- | --- | --- |
| `perspective` | `perspective` |  |
| `fov` | `f32` | The Field of View option, in degrees. |

### record `world-state`

| Field | Type | |
| --- | --- | --- |
| `dimension` | `string` | `minecraft:overworld`, ... |
| `raining` | `bool` |  |
| `thundering` | `bool` |  |
| `hardcore` | `bool` |  |
| `multiplayer` | `bool` | A server or another player's world, not the player's own. |
| `server` | `option<string>` | The address of the server joined, as typed. |

### record `tab-entry`

A player on the player list (Tab).

| Field | Type | |
| --- | --- | --- |
| `name` | `string` |  |
| `uuid` | `string` | `0f3c1a9e-...`. |
| `ping` | `s32` | Milliseconds, as the server says. |
| `mode` | `game-mode` |  |

| Function | Signature | What it does |
| --- | --- | --- |
| `get-player` | `func() -> option<player>` | None on the title screen. |
| `get-clock` | `func() -> option<clock>` | None on the title screen. |
| `raycast` | `func(distance: f32) -> option<hit>` | The first block along the player's view (fluids pass), up to `distance` blocks (at most 1024; past the loaded chunks, across the distant terrain when LOD Distance is on), as of this tick. None when nothing is hit, and on the title screen. |
| `entities` | `func(distance: f32) -> list<entity>` | The entities whose position lies within `distance` blocks (at most 256) of the player, nearest first, as of this frame; empty on the title screen. The game gathers them only while a mod calls this. |
| `hitboxes-shown` | `func() -> bool` | The hitboxes are shown (F3+B). |
| `effects` | `func() -> list<effect>` | The player's status effects as of this tick (API level 20); empty on the title screen. |
| `stacks` | `func() -> list<stack>` | The player's stacks as of this tick, with their wear (API level 24); empty slots are left out, as `input.inventory`. |
| `selected-slot` | `func() -> u32` | The selected hotbar slot, 0 to 8 (API level 24). |
| `status` | `func() -> option<player-status>` | None on the title screen (API level 24). |
| `camera` | `func() -> camera-view` | How the player looks at the world (API level 24). |
| `world-info` | `func() -> option<world-state>` | None on the title screen (API level 24). |
| `block` | `func(x: s32, y: s32, z: s32) -> option<string>` | The block at a position in the player's dimension as the client has it, `minecraft:oak_log[axis=y]`, during the mod's calls; none where no chunk is loaded, and on the title screen (API level 24). |
| `tab-list` | `func() -> list<tab-entry>` | The player list as of this tick, in its order (API level 24). |

## `chat`

Access: capability `chat`.

Capability `chat`: messages only the local player sees, and what the player says.

| Function | Signature | What it does |
| --- | --- | --- |
| `show` | `func(text: string)` | Shown in chat after the mod's name, like a system message. |
| `send` | `func(text: string)` | Says `text` as the player typing it in chat does, at the end of the tick: a message, or a command with `/`. Up to 256 characters, one a tick (the last wins), and only what the Chat option allows (API level 24). |

## `hud`

Access: capability `hud`.

Capability `hud`: one panel of text lines per mod, drawn by the game every frame until the mod changes or clears it (no call per frame).

### enum `corner`

| Case | |
| --- | --- |
| `top-left` |  |
| `top-right` |  |
| `bottom-left` |  |
| `bottom-right` |  |

### record `line`

| Field | Type | |
| --- | --- | --- |
| `text` | `string` | Plain text, up to 256 characters. |
| `color` | `u32` | 0xRRGGBB. |

| Function | Signature | What it does |
| --- | --- | --- |
| `set-panel` | `func(corner: corner, lines: list<line>)` | Replaces the mod's panel: up to 16 lines in that corner of the screen. |
| `clear` | `func()` | Removes the mod's panel. |

## `storage`

Access: capability `storage`.

Capability `storage`: a per-mod folder of small key/value files, quota'd (docs/mods.md). Keys are `[a-z0-9_.-]{1,64}`, one path segment.

| Function | Signature | What it does |
| --- | --- | --- |
| `get` | `func(key: string) -> option<list<u8>>` | None if `key` has never been `set`, or the key is not well-formed. |
| `set` | `func(key: string, value: list<u8>) -> result<_, string>` | Errs on a malformed key or over quota (bytes for the whole mod). |
| `delete` | `func(key: string)` | No error if `key` was already absent. |

## `command`

Access: capability `command`.

Capability `command`: vanilla commands run as the player, with the player's permissions, after the hook call returns (8 per call). A mod's own commands are not run this way.

| Function | Signature | What it does |
| --- | --- | --- |
| `run` | `func(line: string)` | `line` without its slash; its feedback goes to the chat as if typed. |
| `run-quiet` | `func(lines: list<string>)` | `lines` (each without its slash, at most 256 a call) as `run` does, but with nothing in the chat: no feedback and no failure. In single player and on Horizon's servers, each runs exactly as the player typing it would (the same rights), in order, 64 a tick, and the server logs one line a batch; one that carries a chat message (`say`, `msg`) is refused. On any other server they go as chat commands, and there their feedback shows: a mod running many should say so. |

## `ui`

Access: capability `ui`.

Capability `ui`: widgets the game draws with its own menus' widgets, for a screen the mod owns and a settings page in Options > Mods. Layout and drawing are the game's: a mod says what its widgets hold, never where they sit or how they look, and the game clips everything it is handed.

### record `text-widget`

A line of text.

| Field | Type | |
| --- | --- | --- |
| `id` | `u32` | The mod's own name for the widget; `ui-events` calls echo it. |
| `text` | `string` | Up to 256 characters. |
| `color` | `u32` | 0xRRGGBB; 0 is the menus' white. |

### record `item-widget`

An item's icon and a name beside it, as recipe viewers show them.

| Field | Type | |
| --- | --- | --- |
| `id` | `u32` | The mod's own name for the widget. |
| `item` | `string` | `minecraft:diamond`, `<mod>:<path>`; an unknown id draws a "?". |
| `name` | `string` | The name shown beside the icon (empty: the item's own). |

### record `list-widget`

Rows the player picks one of, as an options page lists choices: a pick is `ui-events::select`, `selected` is the row to mark now.

| Field | Type | |
| --- | --- | --- |
| `id` | `u32` | The mod's own name for the widget; `ui-events::select` echoes it. |
| `rows` | `list<string>` | The rows' texts, at most 512, each up to 256 characters. |
| `selected` | `option<u32>` | The row to mark as the current choice, if any. |

### record `button-widget`

A thing on a mod's screen or settings page. A button as the options pages have them (200 × 20): a click is `ui-events::select(id, 0)`. Mods cycle its label for a choice ("Corner: Top Left").

| Field | Type | |
| --- | --- | --- |
| `id` | `u32` | The mod's own name for the widget. |
| `label` | `string` | Up to 256 characters. |

### record `slider-widget`

A slider as the options pages have them (200 × 20) with `steps + 1` positions from 0 to `steps`: dragging it is `ui-events::select(id, position)`, one call each time the position changes. The mod maps a position to its own value and shows it in `label`.

| Field | Type | |
| --- | --- | --- |
| `id` | `u32` | The mod's own name for the widget. |
| `label` | `string` | Up to 256 characters, drawn over the track. |
| `steps` | `u32` | The last position, 1 to 100000. |
| `position` | `u32` | Where the handle sits now, 0 to `steps`. |

### variant `widget`

| Case | Payload | |
| --- | --- | --- |
| `text` | `text-widget` | Text the player reads. |
| `button` | `button-widget` | A button. |
| `item` | `item-widget` | An item's icon and name. |
| `list` | `list-widget` | Rows the player picks from. |

### variant `widget-v2`

`widget` with the kinds added since: what new mods send, while `widget` stays as the mods built before them linked it.

| Case | Payload | |
| --- | --- | --- |
| `text` | `text-widget` | Text the player reads. |
| `button` | `button-widget` | A button. |
| `item` | `item-widget` | An item's icon and name. |
| `list` | `list-widget` | Rows the player picks from. |
| `slider` | `slider-widget` | A slider. |

### record `entity-widget`

A player or an entity drawn in 3D in a box, lit as the inventory's player is (API level 12).

| Field | Type | |
| --- | --- | --- |
| `id` | `u32` | The mod's own name for the widget. |
| `entity` | `string` | `player`: the player as they look now (skin, armour, held items, the cape), on the title screen too; `player:back`: the same seen from behind, the cape facing out; `column`: no box, it splits the screen as Mod Menu's is, the widgets before it in a left column that stays put and the ones after it in a right column that scrolls; `cape:FILE`: a cape alone, its texture a PNG in the mod's `models/` folder (64 by 32, as a player's cape), swinging slowly; else an entity type, `minecraft:zombie`. An unknown type draws nothing. A click on the box is `ui-events::select(id, 0)`. |
| `height` | `u32` | The box's height in GUI pixels, 24 to 200. Up to 64 it is a tile, four to a row; higher, it is as wide as its column. |
| `follow-cursor` | `bool` | The head and body turn toward the cursor, as in the inventory; else the model faces the player. |

### variant `widget-v3`

`widget-v2` with the entity box (API level 12).

| Case | Payload | |
| --- | --- | --- |
| `text` | `text-widget` | Text the player reads. |
| `button` | `button-widget` | A button. |
| `item` | `item-widget` | An item's icon and name. |
| `list` | `list-widget` | Rows the player picks from. |
| `slider` | `slider-widget` | A slider. |
| `entity` | `entity-widget` | A player or an entity in 3D. |

### record `screen-v3`

`screen` with the newer widget kinds (API level 12).

| Field | Type | |
| --- | --- | --- |
| `title` | `string` | Its title, up to 256 characters. |
| `widgets` | `list<widget-v3>` | Its widgets, in order, at most 64. |

### record `screen`

A screen the mod owns: a title over widgets stacked down the middle, the Done button the game adds, and Esc to leave it.

| Field | Type | |
| --- | --- | --- |
| `title` | `string` | Its title, up to 256 characters. |
| `widgets` | `list<widget>` | Its widgets, in order, at most 64. |

### record `mod-info`

A mod the game has, as a mod list shows it: its manifest and whether it runs.

| Field | Type | |
| --- | --- | --- |
| `id` | `string` |  |
| `name` | `string` |  |
| `version` | `string` |  |
| `description` | `string` |  |
| `authors` | `list<string>` |  |
| `minecraft` | `string` | The Minecraft versions it is for (`26.3`, `>=26.3`), empty when unsaid. |
| `api` | `string` | The API line it was built for (`0.1`). |
| `license` | `string` |  |
| `homepage` | `string` |  |
| `sources` | `string` |  |
| `issues` | `string` |  |
| `icon` | `string` | Its icon inside the `.hmod` (`assets/<id>/icon.png`), empty for none. |
| `running` | `bool` |  |
| `has-settings` | `bool` | It has a page in Options > Mods. |

| Function | Signature | What it does |
| --- | --- | --- |
| `open-screen` | `func(screen: screen)` | Show `screen` over the game; a second call while it is open replaces it. Only the last call of one hook counts. |
| `close-screen` | `func()` | Close the mod's screen when it is open (the mod hears no `closed` for this: it was its own doing). |
| `set-settings` | `func(widgets: list<widget>)` | The mod's page in Options > Mods, reached from a settings button on its row: the widgets it shows, an empty list for no page. The player opening the page is `ui-events::settings-opened`: push fresh widgets then; later calls update the page while it shows. |
| `set-settings-v2` | `func(widgets: list<widget-v2>)` | `set-settings` taking the newer widget kinds too. |
| `open-screen-v3` | `func(screen: screen-v3)` | `open-screen` taking every widget kind, sliders and entity boxes too (API level 12). |
| `set-settings-v3` | `func(widgets: list<widget-v3>)` | `set-settings` taking every widget kind (API level 12). |
| `set-resets` | `func(ids: list<u32>)` | The buttons and sliders, by id, that Shift + click puts back at the mod's default (API level 12): the game calls `ui-events::select(id, 4294967295)` (`0xFFFFFFFF`) for them, and the mod sets its default and pushes fresh widgets. Others take Shift + click as a plain click. |
| `set-settings-see-through` | `func(see-through: bool)` | Whether the mod's settings page lets the world show through, neither darkened nor blurred, to see what the settings change while they are set (API level 30). Off until the mod turns it on. |
| `language` | `func() -> string` | The game's selected language code, lowercase (`en_us`, `pt_br`), for mods that translate their widgets. |
| `set-slider` | `func(id: u32, position: u32, label: string)` | Move the handle and change the label of the slider `id` on the screen and the settings page without sending every widget again. |
| `mods` | `func() -> list<mod-info>` | Every mod installed, in the order Options > Mods lists them. |
| `open-mod-settings` | `func(id: string) -> bool` | Opens the settings page of the mod `id` once this hook returns; false when it has none. |
| `shader-packs` | `func() -> list<string>` | The shader packs in the `shaderpacks` folder, by file name. |
| `shader-pack` | `func() -> string` | The shader pack in use, empty when shaders are off. |
| `set-shader-pack` | `func(name: string)` | Picks the shader pack `name` (empty: shaders off) once this hook returns. |
| `open-shader-options` | `func() -> bool` | Opens the Shader Options page of the pack in use; false when none is. |
| `open-shader-packs` | `func()` | Opens Options > Shader Packs. |
| `reload-shader-pack` | `func()` | Loads the shader pack in use again, from its files. |
| `set-title-button` | `func(label: string)` | An icon button (the mod's icon, this label as its name) in the title screen's and pause menu's icon rows, as Mod Menu adds; empty takes it away. A click calls `ui-events.select` with id 4294967040 (`0xFFFFFF00`), and a screen the mod opens then shows over the title screen. |
| `set-video-button` | `func(label: string)` | A button at the top of Options > Video Settings with this label (as Iris's "Shader Packs..."); empty takes it away. Each mod can have one; two mods' buttons share a row. A click calls `ui-events.select` with id 4294967041 (`0xFFFFFF01`) on the mod whose button it is. |
| `open-mod-list` | `func()` | Opens the game's Mod Menu screen (API level 11): the installed mods in a list with their icons, the picked one's details, links and settings. |
| `open-canvas` | `func(title: string)` | Opens a screen that is all the mod's (API level 20), for menus of its own: the game draws nothing on it, the mod draws it with `render.set-hud` and `render.set-hud-always(true)`, and hears the mouse through `input.poll-pointer` and `input.cursor`. Esc leaves it (`ui-events.closed`); `close-screen` closes it. It opens on the title screen too, so a mod can replace the main menu. `title` is read out by narration. |

## `ui-events`

Access: exported by the mod: the game calls it.

What the game calls on a mod that shows widgets (capability `ui`): what the player did with them.

| Function | Signature | What it does |
| --- | --- | --- |
| `select` | `func(id: u32, row: u32)` | A row of one of the mod's `list` widgets was picked: the widget's `id` and the row, on the screen or the settings page that showed it. |
| `closed` | `func()` | The player left the mod's screen (Esc or Done); not for a screen the mod closed itself or one that went away with the mod. |
| `settings-opened` | `func()` | The player opened the mod's settings page in Options > Mods: call `ui::set-settings` now to fill it with fresh widgets. |

## `input`

Access: capability `input`.

Capability `input` (experimental: the manifest needs `experimental = ["input"]`): the use button on items the mod claims, and the mod's own keys. Events wait for `poll`, at most 256.

### record `held-item`

The main hand's stack.

| Field | Type | |
| --- | --- | --- |
| `id` | `string` | `minecraft:spyglass`, `<mod>:<path>`. |
| `count` | `u32` |  |
| `slot` | `u32` | The hotbar slot, 0 to 8. |

### record `item-use`

| Field | Type | |
| --- | --- | --- |
| `item` | `held-item` |  |
| `ticks` | `u32` | Game ticks the button was held (0 on `use-start`). |

### variant `event`

| Case | Payload | |
| --- | --- | --- |
| `use-start` | `item-use` | The use button went down with a claimed item in the main hand. The game does nothing else with the click: no placing, no eating, no swing. |
| `use-stop` | `item-use` | It came up again, or the item left the hand, or a screen opened. |
| `key-down` | `string` | A key `register-key` named went down or up while playing (no screen open). The game's own mapping on that key still runs. A screen opening lets every held key up. |
| `key-up` | `string` |  |
| `wheel` | `f32` | Mouse wheel steps while the mod holds the wheel (`claim-wheel`): positive away from the player, as the hotbar reads them. |

### record `mapping-state`

A mapping as the player has bound it.

| Field | Type | |
| --- | --- | --- |
| `label` | `string` | The bound key's name as Controls shows it: `W`, `Space`, `LMB`. |
| `down` | `bool` | Held down now (as of this frame for a mod with a `frame` hook, else this tick). |

### record `inventory-stack`

A stack of the player's inventory.

| Field | Type | |
| --- | --- | --- |
| `slot` | `u32` | 0 to 8 the hotbar, 9 to 35 the rest, 36 to 39 the armour (feet, legs, chest, head), 40 the off hand. |
| `id` | `string` | `minecraft:totem_of_undying`. |
| `count` | `u32` |  |

### enum `screen-kind`

What the game shows: playing, the player's own inventory screen, or another screen (chat, a container, the pause menu...).

| Case | |
| --- | --- |
| `playing` |  |
| `inventory` |  |
| `other` |  |

### record `pointer-event`

A mouse button on the mod's canvas (`ui.open-canvas`), pressed or let go, where the cursor was, in GUI pixels as `render` shapes use them (API level 20). A tap on a touch screen is the left button.

| Field | Type | |
| --- | --- | --- |
| `x` | `f32` |  |
| `y` | `f32` |  |
| `button` | `u32` | 0 the left button, 1 the right one, 2 the middle one. |
| `pressed` | `bool` |  |

| Function | Signature | What it does |
| --- | --- | --- |
| `claim-items` | `func(ids: list<string>)` | The items whose use the mod handles instead of the game, by id (at most 64). Replaces the previous list. |
| `register-key` | `func(name: string, label: string, key: string) -> result<_, string>` | A key of the mod's: `name` comes back in `key-down` and `key-up`, `label` says what it does, `key` is the key as options.txt writes it (`key.keyboard.r`), the default: the player can bind another one on the mod's page in Options > Mods, and that one wins. At most 16; an unknown key is an error. |
| `held` | `func() -> option<held-item>` | The main hand's stack, as of this tick; none when it is empty. |
| `poll` | `func() -> list<event>` | The events since the last call, oldest first. |
| `claim-wheel` | `func(on: bool)` | Takes the mouse wheel while playing (true) or gives it back: while taken, its steps are the mod's `wheel` events and the hotbar doesn't move. The game gives it back when the mod stops. |
| `mapping` | `func(name: string) -> option<mapping-state>` | A movement or click mapping as the player has bound it: `key.forward`, `key.left`, `key.back`, `key.right`, `key.jump`, `key.sneak`, `key.sprint`, `key.attack` or `key.use`. None for another name. |
| `clicks-per-second` | `func() -> tuple<u32, u32>` | Clicks of the attack and use buttons in the last second. |
| `inventory` | `func() -> list<inventory-stack>` | The player's stacks as of this tick; empty slots are left out. |
| `swap-offhand` | `func(slot: u32) -> result<_, string>` | Swaps inventory slot `slot` (0 to 35) with the off hand at the end of the tick, as F over it in the inventory screen does (`ServerboundContainerClickPacket`, SWAP with button 40, on the player's own menu). The game skips it while another container is open or the cursor holds a stack. At most 4 a call. |
| `current-screen` | `func() -> screen-kind` | The screen as of this tick (or frame, for a mod with a `frame` hook). |
| `open-inventory` | `func()` | Opens the player's inventory screen at the end of the tick, as the inventory key does (vanilla opens it without a packet). The game skips it while another screen is open, in creative or without a player. |
| `select-hotbar` | `func(slot: u32) -> result<_, string>` | Selects hotbar slot `slot` (0 to 8) at the end of the tick, as the number keys do (the server learns of it with the next `ServerboundSetCarriedItemPacket`). The game skips it while a screen is open, for a spectator or without a player. The last call of a tick wins. |
| `swap-hands` | `func()` | Swaps the main hand with the off hand at the end of the tick, as the swap-hands key (F) does: on a server it sends `ServerboundPlayerActionPacket` SWAP_ITEM_WITH_OFFHAND and the server answers with both slots. The game skips it while a screen is open or for a spectator. At most one a tick. |
| `close-inventory` | `func()` | Closes the player's inventory screen at the end of the tick, as Esc does (`ServerboundContainerClosePacket` for the player's menu). The game skips it while another screen is open. |
| `poll-pointer` | `func() -> list<pointer-event>` | The mouse buttons on the mod's canvas since the last call, oldest first, at most 256 (API level 20). |
| `cursor` | `func() -> option<tuple<f32, f32>>` | Where the cursor is in GUI pixels while a screen is open; none while playing (API level 20). |
| `aim` | `func(yaw: f32, pitch: f32)` | Turns the player's view to `yaw` and `pitch` (degrees, as `game.player` reads them; pitch is limited to -90 to 90) at the end of the tick, as a mouse move does. The game skips it while a screen is open, while the player rides a vehicle that steers by the view or without a player. The last call of a tick wins (API level 22). |
| `attack` | `func()` | Clicks the attack button once at the end of the tick, as the player's left click does: it hits what the crosshair is on, or digs the block it starts to break, with the item in the main hand and the usual cooldowns. The game skips it while a screen is open, for a spectator or without a player. At most one a tick (API level 22). |
| `press` | `func(mapping: string, down: bool) -> result<_, string>` | Holds a movement mapping down (`down` true) or lets it go, as its key does: `key.forward`, `key.left`, `key.back`, `key.right`, `key.jump`, `key.sneak` or `key.sprint`. It stays held until the mod lets it go or stops; a screen stops it as it stops keys. Unknown names are an error (API level 24). |
| `use-item` | `func()` | Clicks the use button once at the end of the tick, as the right click does: places, eats, opens or uses what the main hand holds. Skipped while a screen is open or without a player. At most one a tick (API level 24). |
| `drop-item` | `func(all: bool)` | Drops the selected stack's item (`all` false) or the whole stack, as Q and Ctrl+Q do, at the end of the tick (API level 24). |
| `clipboard` | `func() -> string` | The text the game would paste (API level 24). |
| `set-clipboard` | `func(text: string)` | Copies `text` (up to 4096 characters), as the game's own copy does (API level 24). |
| `screenshot` | `func()` | Takes a screenshot into `screenshots/` at the end of the frame, as F2 does (API level 24). |

## `render`

Access: capability `render`.

Capability `render` (experimental: the manifest needs `experimental = ["render"]`): shapes the game draws for the mod with its own renderer, kept until the mod replaces them (no call per frame). A mod never supplies shader code.

### enum `corner`

A corner of the screen, as `hud`'s panels use them.

| Case | |
| --- | --- |
| `top-left` |  |
| `top-right` |  |
| `bottom-left` |  |
| `bottom-right` |  |

### record `rect`

A rectangle in GUI pixels: the top left corner and the size.

| Field | Type | |
| --- | --- | --- |
| `x` | `f32` |  |
| `y` | `f32` |  |
| `w` | `f32` |  |
| `h` | `f32` |  |

### record `point`

A point in GUI pixels from the screen's top left.

| Field | Type | |
| --- | --- | --- |
| `x` | `f32` |  |
| `y` | `f32` |  |

### record `fill-shape`

| Field | Type | |
| --- | --- | --- |
| `rect` | `rect` |  |
| `color` | `u32` | 0xAARRGGBB. |

### record `quad-shape`

Any four-cornered shape (a wheel's segment, an arrow): the corners in order round it.

| Field | Type | |
| --- | --- | --- |
| `corners` | `tuple<point, point, point, point>` |  |
| `color` | `u32` | 0xAARRGGBB. |

### record `sprite-shape`

| Field | Type | |
| --- | --- | --- |
| `sprite` | `string` | One of the game's GUI sprites, as `gui/sprites/` names them (`hud/heart/full`, `widget/button`), the resource packs' versions included, drawn over `rect` as vanilla draws it: nine-sliced when its `gui.scaling` says so (`tooltip/frame`, `widget/button`: the borders keep their size), stretched otherwise. An unknown one draws nothing. |
| `rect` | `rect` |  |
| `color` | `u32` | A tint, 0xAARRGGBB: 0xFFFFFFFF draws it as it is. |

### record `item-shape`

| Field | Type | |
| --- | --- | --- |
| `item` | `string` | `minecraft:diamond`, `<mod>:<path>`; an unknown one draws nothing. |
| `at` | `point` | The icon's top left. |
| `scale` | `f32` | 1.0 is the hotbar's 16 × 16. |

### record `text-shape`

| Field | Type | |
| --- | --- | --- |
| `text` | `string` | Up to 256 characters, one line. |
| `at` | `point` |  |
| `color` | `u32` | 0xRRGGBB, as `hud`'s lines. |
| `centered` | `bool` | Centred on `at.x` instead of starting there. |
| `shadow` | `bool` |  |

### variant `shape`

| Case | Payload | |
| --- | --- | --- |
| `fill` | `fill-shape` |  |
| `quad` | `quad-shape` |  |
| `sprite` | `sprite-shape` |  |
| `item` | `item-shape` |  |
| `text` | `text-shape` |  |

### record `hud-drag`

A move of the mod's draggable area, in its HUD pixels (before `set-hud-scale`).

| Field | Type | |
| --- | --- | --- |
| `dx` | `f32` |  |
| `dy` | `f32` |  |
| `done` | `bool` | The finger or the mouse let go. |

### record `frame-rate`

| Field | Type | |
| --- | --- | --- |
| `fps` | `u32` | Frames drawn in the last second. |
| `min` | `u32` | The slowest frame's rate, and the 1% low (the 99th percentile frame time's rate), over the last 5 seconds. |
| `low` | `u32` |  |

### record `zoom`

| Field | Type | |
| --- | --- | --- |
| `factor` | `f32` | The field of view is divided by it: 1 is none, from 0.25 (a wider view, never past 140 degrees) to 50. A smooth zoom stops at 10. |
| `smooth` | `bool` | Ease in and out through the game's field-of-view easing, as the spyglass does, instead of at once. |
| `turn` | `f32` | Mouse turning is multiplied by it while zoomed: 1 keeps the player's sensitivity, at least 0.05. |

### enum `perspective`

Where the camera looks from, as F5 cycles it (`game.camera` reads it).

| Case | |
| --- | --- |
| `first-person` |  |
| `third-person-back` | Behind the player (F5 once). |
| `third-person-front` | In front of the player, looking at them (F5 twice). |

### record `camera-offset`

Where the third-person camera stands, in blocks from the player's eyes, in the camera's own space: `right` to the right of the view, `up` above it, `back` behind it. In front view the camera faces the player, so its right is the player's left.

| Field | Type | |
| --- | --- | --- |
| `right` | `f32` |  |
| `up` | `f32` |  |
| `back` | `f32` |  |

### record `dynamic-lights`

Where a mod's model stands: its feet in world coordinates, its yaw and pitch in degrees, and its size (1 = as modelled). First-person hand animations in the style of PR Punshi (API level 18). Each strength is 0 (off) to 2, 1 the default look. What `set-dynamic-lights` lights, and how much work it may take.

| Field | Type | |
| --- | --- | --- |
| `enabled` | `bool` |  |
| `updates-per-second` | `u32` | How many times a second the lights are looked for, 1 to 60; 0 is every frame. |
| `most` | `u32` | The most lights drawn at once, the nearest ones, 1 to 16. |
| `strength` | `f32` | The light against the item's own light level, 0.1 to 2. A level is never over 15. |
| `underwater` | `bool` | Lights keep shining under water. |
| `player` | `bool` | What the player at this device holds and wears. |
| `entities` | `bool` | What other players, mobs and armor stands hold and wear, and mobs that glow by themselves. |
| `items` | `bool` | Dropped items, framed items and falling blocks. |
| `fire` | `bool` | Whatever is on fire. |

### record `hand-animations`

| Field | Type | |
| --- | --- | --- |
| `enabled` | `bool` | Turns every animation below on or off. |
| `arm-holds-items` | `bool` | The arm is drawn holding every item, not only when the hand is empty. |
| `sway` | `f32` | The hands lag behind when the camera turns. |
| `bob` | `f32` | The hands bob as the player walks. |
| `breathe` | `f32` | The hands rise and fall gently while standing still. |
| `swing` | `f32` | Swings that depend on the item: slashes, chops and punches. |
| `equip` | `f32` | The hand lowers and turns while switching items. |

### record `model-place`

| Field | Type | |
| --- | --- | --- |
| `x` | `f64` |  |
| `y` | `f64` |  |
| `z` | `f64` |  |
| `yaw` | `f32` |  |
| `pitch` | `f32` |  |
| `scale` | `f32` |  |

### record `minimap`

| Field | Type | |
| --- | --- | --- |
| `corner` | `corner` |  |
| `size` | `f32` | Its side in GUI pixels, 16 to 256. |
| `blocks-per-pixel` | `f32` | World blocks per map pixel, 0.5 to 4; the map is 128 × 128 pixels. |
| `rotate` | `bool` | The map turns with the player, who faces up, and an N on its rim marks north. Otherwise north is up and the player's arrow turns. |
| `round` | `bool` | Round, the corners left clear; otherwise square. |

### record `far-terrain`

| Field | Type | |
| --- | --- | --- |
| `distance` | `u32` | How far the distant terrain reaches, in chunks: 64 to 1024. On integrated graphics other than Apple's the game caps it lower. |
| `reduced` | `bool` | Coarser far tiles, as the Far Detail setting's Reduced: 2 to 4 ms less GPU time per frame on integrated graphics. |

### record `world-pos`

A point in the world, in blocks.

| Field | Type | |
| --- | --- | --- |
| `x` | `f64` |  |
| `y` | `f64` |  |
| `z` | `f64` |  |

### record `world-line`

A line in the world: ARGB colour, width in pixels (0.5 to 16).

| Field | Type | |
| --- | --- | --- |
| `start` | `world-pos` |  |
| `end` | `world-pos` |  |
| `color` | `u32` |  |
| `width` | `f32` |  |

### record `world-box`

The twelve edges of a box in the world.

| Field | Type | |
| --- | --- | --- |
| `min` | `world-pos` |  |
| `max` | `world-pos` |  |
| `color` | `u32` |  |
| `width` | `f32` |  |

### record `world-point`

A small mark in the world, `size` pixels thick.

| Field | Type | |
| --- | --- | --- |
| `at` | `world-pos` |  |
| `color` | `u32` |  |
| `size` | `f32` |  |

### variant `world-shape`

What `set-world-shapes` draws, as vanilla's gizmos (`Gizmos.line`, `arrow`, `cuboid`, `point`).

| Case | Payload | |
| --- | --- | --- |
| `line` | `world-line` |  |
| `arrow` | `world-line` |  |
| `cuboid` | `world-box` |  |
| `point` | `world-point` |  |

### record `upscaler`

| Field | Type | |
| --- | --- | --- |
| `render-scale` | `u32` | The world's drawn size against the screen's, in percent: 25 to 100. |
| `temporal` | `bool` | Rebuilds the full picture from several frames drawn a fraction of a pixel apart (true), or stretches the one frame (false). |
| `sharpness` | `f32` | Sharpening once the picture has the screen's size: 0 (off) to 1. |
| `frame-generation` | `u32` | Pictures shown per drawn frame: 0 picks them from the frame time and the display's refresh rate, 1 is off, 2 to 6 that many. The pictures between two drawn frames move the camera between them. Flags over the count: 0x100 keeps entities as the drawn frame has them (no smearing), 0x200 pauses the generation while the drawn frame rate is too low for it to pay off. |

| Function | Signature | What it does |
| --- | --- | --- |
| `set-hud` | `func(shapes: list<shape>)` | Replaces the mod's HUD shapes: up to 1024, drawn every frame in order over the HUD (after the hotbar, under chat and screens), hidden with the HUD (F1). An empty list removes them. |
| `set-hud-scale` | `func(scale: f32)` | Draws the mod's HUD shapes `scale` times larger from the screen's top left (0.25 to 16; 1 is as given), the text included. |
| `set-hud-always` | `func(on: bool)` | Draws the mod's HUD shapes over everything, menus and the title screen included, and keeps them with the HUD hidden (true), or only with the HUD (false, the default). |
| `set-hud-drag` | `func(area: option<rect>)` | The part of the mod's HUD the player can drag with a touch, in its HUD pixels (before `set-hud-scale`); none ends it. |
| `take-hud-drag` | `func() -> option<hud-drag>` | The drag since the last call, if any. |
| `gui-size` | `func() -> tuple<f32, f32>` | The screen's size in GUI pixels (width, height), as of this tick. |
| `shake` | `func(strength: f32, seconds: f32)` | Shakes the camera: a jolt of `strength` (0 to 1, 1 the hardest) that fades out over `seconds` (at most 10). Jolts add up to 1. The view turns, the player doesn't, and the player's Distortion Effects option scales it (0 turns it off). |
| `set-corner` | `func(corner: corner, width: f32, height: f32, shapes: list<shape>)` | Replaces the mod's corner panel: shapes in GUI pixels from the top left of a `width` × `height` box that the game places in `corner`, stacked with the game's overlays and the other mods' panels (under the status effects at the top right), as `hud`'s panels are. |
| `clear-corner` | `func()` | Removes the mod's corner panel. |
| `text-width` | `func(text: string) -> f32` | The width of one line of text in GUI pixels, in the HUD's font: exact for Latin letters (U+0000 to U+024F), 6 per other character. |
| `frame-stats` | `func() -> frame-rate` | The game's frame counter, recomputed twice a second. |
| `set-zoom` | `func(zoom: zoom)` | Zooms the camera until the next call (`factor` 1 ends it), only while playing: a screen opening or the spyglass's own view (which wins) leave the camera vanilla's. With several mods, the strongest zoom counts. |
| `set-perspective` | `func(perspective: perspective)` | Switches the camera to `perspective`, as F5 does, at the end of the mod's call; F5 goes on cycling from it (API level 28). |
| `set-camera-offset` | `func(offset: option<camera-offset>)` | Puts the third-person camera (both views) at `offset` until the next call, in place of the camera distance; none gives the vanilla camera back. Blocks in the way pull it in towards the eyes, as they pull in the vanilla camera. First person ignores it. Each part is clamped to -32 to 32 blocks. With several mods, the first loaded mod's offset counts (API level 28). |
| `spawn-model` | `func(geometry: string, texture: string, place: model-place) -> result<u32, string>` | GeckoLib-style models (API level 11): a Bedrock geometry from the mod's `models/` folder (`models/<name>.geo.json`, GeckoLib's format) drawn with a PNG of at most 128x128 from the same folder, in the world. Returns the model's id; at most 64 per mod. |
| `place-model` | `func(id: u32, place: model-place)` | Moves, turns and scales model `id` to `place`. |
| `play-animation` | `func(id: u32, file: string, name: string, looping: bool)` | Plays animation `name` of `models/<file>.animation.json` (Bedrock animations, GeckoLib's format) on the model, from its start. |
| `stop-animation` | `func(id: u32)` | Stops the animation playing on model `id`; it keeps its pose. |
| `set-bone` | `func(id: u32, bone: string, rotation: tuple<f32, f32, f32>, visible: bool)` | Turns a bone by `rotation` (degrees, Bedrock axes) on top of the animation, and shows or hides it with its children (GeckoLib's `getBone(...).setRot` and `setHidden`). |
| `remove-model` | `func(id: u32)` | Takes model `id` away. |
| `spawn-model-json` | `func(geometry: string, texture: string, place: model-place) -> result<u32, string>` | A model from Bedrock geometry text the mod builds itself (as 3D Skin Layers builds voxels), textured by a PNG in `models/` or by `player:skin`, the local player's skin. |
| `attach-model` | `func(id: u32, part: string)` | Hangs the model on a part of the local player's model (`head`, `body`, `right_arm`, `left_arm`, `right_leg`, `left_leg`), drawn with it in third person and moving with it; empty puts it back in the world. In the part's own space a Bedrock point (x, y, z) is (-x, 24 - y, z) in Java's. |
| `hide-player-parts` | `func(parts: list<string>)` | Hides these parts of the local player's model (`hat`, `jacket`, `left_sleeve`, ...), as 3D Skin Layers hides the flat second layer. |
| `set-first-person-body` | `func(on: bool)` | Draws the local player's own body in first person: its head and hat (and anything worn on the head) are left out and the body moves back so it does not cover the camera. Custom entity models (`player.jem`) and the parts hidden with `hide-player-parts` apply to it. |
| `set-first-person-hand-hidden` | `func(hidden: bool)` | Leaves out the vanilla first-person arm (the held items still draw), for a mod that shows the arms of the body instead. |
| `set-hand-animations` | `func(animations: hand-animations)` | Animates the first-person hands (API level 18). The game keeps the last call's values; `enabled: false` gives vanilla's hands back. |
| `set-hand-size` | `func(scale: f32)` | Sizes the first-person arms and what they hold (API level 19), from 0.05 to 2; 0.75 leaves them as they are (with the arm holding items it gives PR Punshi's proportions). It applies to vanilla's hands too. The game keeps the last call's value. |
| `set-hand-offset` | `func(x: f32, y: f32, z: f32)` | Moves the first-person arms and what they hold by `x` (outwards), `y` (up) and `z` (backwards), in blocks from -1 to 1, the right arm's way; the left arm mirrors it. It applies to vanilla's hands too. The game keeps the last call's value (API level 23). |
| `set-hand-rotation` | `func(pitch: f32, yaw: f32, roll: f32)` | Turns the first-person arms and what they hold about their shoulders, in degrees from -90 to 90, the right arm's way (the left one mirrors it): `pitch` raises the arm, `yaw` opens it outwards (negative brings it in, straighter), `roll` twists it outwards. It applies to vanilla's hands too. The game keeps the last call's value (API level 29). |
| `set-night-vision` | `func(strength: f32)` | Brightens the world as the Night Vision effect does (API level 31), from 0 (not at all) to 1. It draws only: the effect isn't given. On another player's server the game leaves it off, as it does Fullbright. The game keeps the last call's value. |
| `set-dynamic-lights` | `func(lights: dynamic-lights)` | Lets what gives off light, held, worn, dropped, framed or alive, light what is around it (API level 31). It draws only: mobs spawn and plants grow as they would without it. The game keeps the last call's values; `enabled: false` leaves it to the game's own Dynamic Lights setting. |
| `player-skin-slim` | `func() -> bool` | Whether the local player's skin has slim (3 pixel) arms. |
| `player-skin` | `func() -> option<list<u8>>` | The local player's skin as drawn: 64x64 RGBA, row by row; none before a world is open. |
| `set-player-cape` | `func(texture: string) -> result<_, string>` | Gives the local player this cape, a 64x32 PNG in the mod's `models/` (also drawn on its elytra), in place of its account's; empty gives the account's back. |
| `set-minimap` | `func(minimap: option<minimap>)` | Shows a map of the world around the player in `corner`, stacked with the game's overlays and the mods' panels, until the next call (none hides it). It looks like a map item: vanilla's map colours with their height shading and water depth, and the player's arrow. Underground, under a roof and in the Nether it maps the floor around the player's height. The game keeps the map's tiles and refreshes them within its own frame budget; hidden, they are dropped. One map shows at a time: the first loaded mod's. |
| `set-far-terrain` | `func(far-terrain: option<far-terrain>)` | Draws the world beyond the render distance as distant terrain, out to `distance` chunks, until the next call (none ends it). The game builds it on its own workers, from the chunks already loaded or saved and, where nobody has been, from the world's generator; the simulation distance doesn't change. Only worlds whose generator the game has (single player and a LAN world you host) show it. The player's own LOD Distance setting, when on, wins. One far terrain shows at a time: the first loaded mod's. |
| `set-world-shapes` | `func(shapes: list<world-shape>, on-top: list<world-shape>)` | Draws lines in the world every frame until the next call: `shapes` hidden by the blocks in front of them, `on-top` over everything. At most 8192 of each; the rest are dropped. Empty lists clear them. |
| `hide-hitboxes` | `func(hide: bool)` | Leaves out the game's own hitboxes (F3+B) while true, for a mod that draws its own with `set-world-shapes`. |
| `set-upscaler` | `func(upscaler: option<upscaler>)` | Draws the world smaller and rebuilds it at the screen's size, sharpens it and shows generated pictures between the drawn frames, in place of the player's Resolution Scale, FXAA, TAA and Upscaling settings, until the next call (none gives them back). Under a shader pack the pack's own anti-aliasing replaces the temporal rebuild and the sharpening: `temporal` then draws at the screen's size, and the frame generation still applies. One upscaler runs at a time: the first loaded mod's (API level 25). |
| `frame-generation-pictures` | `func() -> u32` | How many pictures the screen shows per drawn frame right now: 1 without frame generation, at most the count asked for, and fewer when the display cannot show that many (API level 26). |
| `set-motion-blur` | `func(amount: f32)` | Does nothing: the motion blur of generated frames was taken out (API level 27, kept for the mods built for it). |

## `events`

Access: exported by the mod: the game calls it.

What the game calls. Only the hooks `init` asks for are ever called.

### record `registration`

| Field | Type | |
| --- | --- | --- |
| `commands` | `list<string>` | Chat commands, without the slash. A name vanilla already uses is refused (vanilla's command runs). |
| `tick` | `bool` | Call `tick` every game tick (20 per second while playing). |
| `frame` | `bool` | Call `frame` every rendered frame. Budget: 0.1 ms. |
| `chat` | `bool` | Call `chat` for each chat line the player receives. |

| Function | Signature | What it does |
| --- | --- | --- |
| `init` | `func() -> result<registration, string>` | Once, after loading. An error keeps the mod off and is shown. |
| `tick` | `func(tick: u64)` | Each game tick while in a world, with the game's tick counter. |
| `frame` | `func(seconds: f32)` | Each rendered frame, with the seconds since the last one. |
| `command` | `func(name: string, args: string) -> result<option<string>, string>` | `/name args`: ok(some(text)) is shown as feedback, err(text) in red. |
| `chat` | `func(text: string)` | Each chat line the player receives, as plain text. |

## `recipes`

Access: capability `recipes`.

Capability `recipes` (experimental): the recipes and items the game knows, for recipe viewers. In single player and on Horizon's servers they are the world's; on any other server they are vanilla 26.3's (a client is sent no others), while `known` follows that server's book.

### record `stack`

An item of `items`, by its index there, with a count and the components it has beyond the item's own, in vanilla's item syntax (`[potion_contents={potion:"minecraft:swiftness"}]`), or "".

| Field | Type | |
| --- | --- | --- |
| `item` | `u32` |  |
| `count` | `u32` |  |
| `components` | `string` |  |

### enum `kind`

The station a recipe is made at.

| Case | |
| --- | --- |
| `crafting-shaped` |  |
| `crafting-shapeless` |  |
| `smelting` |  |
| `blasting` |  |
| `smoking` |  |
| `campfire` |  |
| `stonecutting` |  |
| `smithing` |  |
| `brewing` |  |

### record `recipe`

| Field | Type | |
| --- | --- | --- |
| `id` | `string` | `minecraft:oak_planks`. |
| `kind` | `kind` |  |
| `category` | `string` | The recipe book's tab (`crafting_building_blocks`, `furnace_food`), or "". |
| `group` | `string` | Recipes the book shows on one button share a group, or "". |
| `width` | `u32` | A shaped recipe's grid: `slots` holds its cells row by row. 0 for the other kinds. |
| `height` | `u32` |  |
| `slots` | `list<list<stack>>` | Each slot's stacks, any one of which fits; an empty list is an empty cell. Cooking and stonecutting: the input. Smithing: the template, the base, the addition. Brewing: the bottle, the reagent. |
| `results` | `list<stack>` | What it makes; several when that varies (a trim on any armour). |
| `cooking-time` | `u32` | Cooking: game ticks and experience; 0 for the other kinds. |
| `experience` | `f32` |  |
| `book-id` | `s32` | The recipe book's id for it (one per way the book shows it), as `known` lists them; -1 for the kinds the book doesn't show (campfire, stonecutting, smithing, brewing). |

### record `item`

| Field | Type | |
| --- | --- | --- |
| `id` | `string` | `minecraft:diamond`, `<mod>:<path>`. |
| `name` | `string` | In the player's language. |
| `tags` | `list<string>` | Its item tags, without the `#`. |

| Function | Signature | What it does |
| --- | --- | --- |
| `items` | `func() -> list<item>` | Every item, in the registry's order: `stack.item` indexes this list. |
| `all` | `func() -> list<recipe>` | Every recipe: the book's in its order, then campfire, stonecutting, smithing and brewing. They don't change while a world is open. |
| `known` | `func() -> list<s32>` | The `book-id`s of the recipes the player's recipe book holds now. |
| `place` | `func(book-id: s32, all: bool) -> result<_, string>` | Places a recipe in the open screen's grid as a click in the recipe book does (`ServerboundPlaceRecipePacket`): the inventory's grid or a crafting table. `all` places as many as the items allow, as with Shift. Refused while no such screen is open, for a recipe the player's book doesn't hold and for one that can't be placed; one missing items shows as a ghost in the grid, as in the book. |
| `give` | `func(stack: stack) -> result<_, string>` | Creative mode only: gives the player the stack, as taking it from the creative inventory does (`ServerboundSetCreativeModeSlot`): the selected slot first, then the hotbar, then the inventory. The count is cut to one stack of the item (64, 16 or 1). |

## `browser`

Access: not granted by any capability.

Capability `ui` (experimental): a recipe viewer's panel beside the game's inventory and container screens (not the creative inventory), on the right of the screen. The game draws it with its own widgets and slots, pages it and keeps its search box; the mod says what it holds. The first loaded mod with a panel shows.

### record `stack`

An item to show: its id, a count (1 draws none) and its components beyond the item's own, in vanilla's item syntax, or "".

| Field | Type | |
| --- | --- | --- |
| `item` | `string` |  |
| `count` | `u32` |  |
| `components` | `string` |  |

### record `click`

A click on an item of the panel, by its index in `set-items`'s list.

| Field | Type | |
| --- | --- | --- |
| `index` | `u32` |  |
| `right` | `bool` |  |

### record `item-key`

A key the mod registered (`input.register-key`) went down while the pointer was on an item: a slot of the screen's, or the panel's.

| Field | Type | |
| --- | --- | --- |
| `key` | `string` |  |
| `stack` | `stack` |  |

### record `slot-click`

A click on a slot of a recipe the panel shows (`set-recipes`).

| Field | Type | |
| --- | --- | --- |
| `recipe` | `u32` | The recipe's index in `set-recipes`'s list and the slot's in it; the results come after the slots. |
| `slot` | `u32` |  |
| `stack` | `stack` | The stack the slot showed at that moment. |
| `right` | `bool` |  |

### variant `event`

| Case | Payload | |
| --- | --- | --- |
| `clicked` | `click` |  |
| `search` | `string` | The search box's text, each time the player changes it. |
| `key` | `item-key` |  |
| `slot-clicked` | `slot-click` |  |
| `action` | `u32` | The action button of the recipe at this index in `set-recipes`'s list. |
| `page` | `u32` | The player turned the recipes' page (`set-recipes`): the index of the first recipe now shown. |
| `back` |  | The back button of `set-recipes`. |
| `tab` | `u32` | The player picked the tab at this index of `set-recipes`' tabs. |

### enum `layout`

How the game lays out a recipe of `set-recipes`.

| Case | |
| --- | --- |
| `grid` | A crafting grid of `width` x `height` slots, an arrow and the result. |
| `cooking` | One input over a flame, an arrow and the result (furnaces, smokers, campfires). |
| `single` | One input, an arrow and the result (the stonecutter). |
| `smithing` | Template, base and addition, an arrow and the result. |
| `brewing` | A potion and an ingredient, an arrow and the result. |

### record `recipe-view`

A recipe to show. Each slot, and the result, cycles through its stacks, one a second; an empty slot shows nothing.

| Field | Type | |
| --- | --- | --- |
| `layout` | `layout` |  |
| `width` | `u32` | The grid's size (`grid` only), at most 3 x 3. |
| `height` | `u32` |  |
| `slots` | `list<list<stack>>` |  |
| `results` | `list<stack>` |  |
| `note` | `string` | A short line under the recipe (a cooking time), or "". |
| `action` | `option<bool>` | The action button beside it: none, enabled, or shown greyed. |

| Function | Signature | What it does |
| --- | --- | --- |
| `set-items` | `func(items: list<stack>)` | The panel's items, at most 8192 (an empty list hides the panel). |
| `set-recipes` | `func(title: string, tabs: list<stack>, tab: u32, recipes: list<recipe-view>)` | Shows these recipes in the panel instead of its items, as many as fit a page, under `title` and a back button, with a row of `tabs` (each an icon; `tab` is the selected one) between them; an empty list of recipes shows the items again. At most 256 recipes and 16 tabs. |
| `poll` | `func() -> list<event>` | What the player did on the panel since the last poll, at most 256 kept. |

## `players`

Access: capability `players`.

Capability `players`, server mods only (manifest `api = "0.3"`, experimental): the players on the server, and messages to them.

### enum `game-mode`

| Case | |
| --- | --- |
| `survival` |  |
| `creative` |  |
| `adventure` |  |
| `spectator` |  |

### record `player`

| Field | Type | |
| --- | --- | --- |
| `id` | `string` | The player's UUID, `xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx`. |
| `name` | `string` |  |
| `x` | `f64` | Feet position, in blocks. |
| `y` | `f64` |  |
| `z` | `f64` |  |
| `dimension` | `string` | `minecraft:overworld`, `minecraft:the_nether`, ... |
| `game-mode` | `game-mode` |  |
| `health` | `f32` | Hit points as vanilla counts them: 20 is full health without effects. |

| Function | Signature | What it does |
| --- | --- | --- |
| `online` | `func() -> list<player>` | The players online, in the order they joined. |
| `tell` | `func(player: string, text: string) -> bool` | A system message to one player, after the mod's name; false when no player with that id is online. Up to 8 messages per call. |
| `broadcast` | `func(text: string)` | A system message to every player and the server's log, after the mod's name. Counts toward the same 8 per call. |

## `world`

Access: capability `world`.

Capability `world`, server mods only (manifest `api = "0.3"`, experimental): the blocks of the server's loaded chunks, and changes to them through the server's own block updates.

### record `block-change`

| Field | Type | |
| --- | --- | --- |
| `x` | `s32` |  |
| `y` | `s32` |  |
| `z` | `s32` |  |
| `state` | `string` | `minecraft:oak_log[axis=y]`; properties left out take the block's defaults, `minecraft:stone` alone is the default state. |

| Function | Signature | What it does |
| --- | --- | --- |
| `get-block` | `func(dimension: string, x: s32, y: s32, z: s32) -> option<string>` | The block state at a position in a dimension (`minecraft:overworld`, ...), as `minecraft:oak_log[axis=y]`, as of this call: none where the server has no chunk loaded there. |
| `get-biome` | `func(dimension: string, x: s32, y: s32, z: s32) -> option<string>` | The biome at a position (`minecraft:plains`, ...), as the server stores it (one per 4 x 4 x 4 cell): none where no chunk is loaded. |
| `set-blocks` | `func(dimension: string, blocks: list<block-change>) -> result<_, string>` | Sets blocks as `/setblock` does: the old block entity removed, neighbours and shapes updated, light, and every player told. Every state is checked now (an error queues nothing); the changes are made in order after this call returns, before that dimension's next tick; one in a chunk not loaded then is skipped. At most 4096 per call. |

## `server-commands`

Access: capability `server-commands`.

Capability `server-commands` (API level 21), server mods only: vanilla commands run for the mod by the server. A command is the whole of the game's rules (`summon`, `data merge entity`, `execute`, `tp`, `give`, `effect`, `attribute`, `particle`, `playsound`, `scoreboard`, `title`, `bossbar`, `fill`, `setblock`, `place`...), so this is the widest power a server mod has: new mobs (a vanilla body summoned with its own name, attributes and equipment, `NoAI` and moved by the mod every tick), effects, structures. The server owner turns the mod on knowing it.

| Function | Signature | What it does |
| --- | --- | --- |
| `run` | `func(line: string, as-player: option<string>, level: u8) -> result<_, string>` | Queues one vanilla command (without the slash, at most 2,048 characters) to run after the hook returns, in the order queued, quietly (no chat feedback), as `as-player`: the UUID of a player online (their position, dimension and rotation are the command's `~ ~ ~`, `@s` and `execute in` default), or none for the first player online. It runs with operator `level` (0 to 4), whatever the player's own. An error for an empty or long line, a level above 4, a player not online, no player online at all or more than 64 commands in one hook; a command the game then refuses is logged as `[mod <id>] /<line>: <why>`. |

## `entities`

Access: capability `entities`.

Capability `entities` (API level 21), server mods only: the mobs the server simulates, to decide what a custom mob does next. Read only: act with `server-commands`.

### record `entity`

| Field | Type | |
| --- | --- | --- |
| `id` | `s32` | The number `@e[...]` and the network know it by. |
| `uuid` | `string` | `xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx`: `execute as <uuid>` and `data merge entity <uuid>` name it. |
| `kind` | `string` | `minecraft:zombie`. |
| `dimension` | `string` | `minecraft:overworld`, ... |
| `x` | `f64` | Feet position. |
| `y` | `f64` |  |
| `z` | `f64` |  |
| `yaw` | `f32` |  |
| `pitch` | `f32` |  |
| `vx` | `f64` | Blocks per tick. |
| `vy` | `f64` |  |
| `vz` | `f64` |  |
| `health` | `f32` |  |
| `name` | `option<string>` | `CustomName` as plain text: how a mod marks the mobs it made. |
| `on-ground` | `bool` |  |
| `no-ai` | `bool` | `NoAI`: the mob's own goals and movement are off. |

| Function | Signature | What it does |
| --- | --- | --- |
| `nearby` | `func(dimension: string, x: f64, y: f64, z: f64, radius: f64) -> list<entity>` | The mobs within `radius` blocks (at most 128) of a point in a dimension the server has loaded, nearest first, at most 256, as of this call. Players are in `players`, not here. |

## `items`

Access: capability `items`.

Capability `items` (API level 21), server mods only: the plain items a player carries (no components: a named, enchanted or damaged item is left as it is).

| Function | Signature | What it does |
| --- | --- | --- |
| `count` | `func(player: string, item: string) -> u32` | How many of `item` (`minecraft:diamond`, `<mod>:<path>`) the 36 slots of the player (UUID) hold; 0 for a player not online. |
| `take` | `func(player: string, item: string, count: u32) -> u32` | Takes up to `count` of `item` from the player, hotbar first, and returns how many were taken. |
| `give` | `func(player: string, item: string, count: u32) -> u32` | Gives up to `count` of `item`, onto matching stacks first; returns how many fit. What does not fit stays with the mod. |

## `menus`

Access: capability `menus`.

Capability `menus` (API level 21), server mods only: a chest-shaped menu (1 to 6 rows of 9 slots) a mod opens for a player and fills, in place of a container screen of its own: a machine's inputs, fuel and output, a shop, a kit chooser. No click moves anything by itself: each reaches the mod (`server-events-v2.menu-clicked`) and the mod decides, changing the menu with `set-items` and the player's items with `items`. A stock client shows it.

### record `stack`

| Field | Type | |
| --- | --- | --- |
| `item` | `string` | `minecraft:diamond`, `<mod>:<path>`. |
| `count` | `u32` |  |
| `name` | `option<string>` | Shown in place of the item's own name. |
| `lore` | `list<string>` | Lines under the name. |

| Function | Signature | What it does |
| --- | --- | --- |
| `open` | `func(player: string, title: string, rows: u8, slots: list<option<stack>>) -> result<_, string>` | Opens the menu for the player (UUID), in place of the one they had open: `slots` fills it from the first slot (a shorter list leaves the rest empty; more than `rows` x 9 is an error). The mod hears its clicks and closing. An error for a player not online, rows outside 1 to 6, an item the game does not know or a title over 256 characters. |
| `set-items` | `func(player: string, slots: list<option<stack>>) -> result<_, string>` | Replaces what the player's open menu shows, when it is the mod's. |
| `close` | `func(player: string)` | Closes the player's menu, when it is the mod's. |

## `server-events`

Access: exported by the mod: the game calls it.

What the server calls in a server mod (manifest `api = "0.3"`, experimental). Only the hooks `init` asks for are ever called. The player in each event is as the server saw them when it happened.

### type `player`

`type player = player`

### record `block-pos`

| Field | Type | |
| --- | --- | --- |
| `x` | `s32` |  |
| `y` | `s32` |  |
| `z` | `s32` |  |

### variant `argument-kind`

What an argument of a command takes. The server sends each command and its arguments to players' games, whose chat box completes and colours them as vanilla's; the server parses them before the mod's `command` hook gets their values.

| Case | Payload | |
| --- | --- | --- |
| `word` |  | One word: letters, digits and `_ - . +`. |
| `text` |  | The rest of the line, spaces included: only last. |
| `integer` | `tuple<option<s32>, option<s32>>` | A whole number, within the bounds given. |
| `number` |  | A number with or without decimals. |
| `boolean` |  | `true` or `false`. |
| `player` |  | One online player: a name, or `@s` or `@p` (whoever typed it, as vanilla picks for a player). |
| `block-pos` |  | A block position: three whole numbers, each one also `~` or `~n`, relative to whoever typed it. |

### record `argument`

| Field | Type | |
| --- | --- | --- |
| `name` | `string` | Shown in the chat box's hint (`<height>`) and the key of its value. |
| `kind` | `argument-kind` |  |
| `optional` | `bool` | Optional arguments come after every required one. |

### record `server-command`

| Field | Type | |
| --- | --- | --- |
| `name` | `string` | Without the slash. A name vanilla already uses is refused (vanilla's command runs). |
| `arguments` | `list<argument>` | In order; none: the command takes nothing after its name. Free text is one optional `text` argument. |

### variant `argument-value`

An argument's value, parsed as its kind says.

| Case | Payload | |
| --- | --- | --- |
| `word` | `string` |  |
| `text` | `string` |  |
| `integer` | `s32` |  |
| `number` | `f64` |  |
| `boolean` | `bool` |  |
| `player` | `player` |  |
| `block-pos` | `block-pos` |  |

### record `registration`

| Field | Type | |
| --- | --- | --- |
| `commands` | `list<server-command>` | Commands players may type. |
| `tick` | `bool` | Call `tick` every server tick (20 per second). |
| `joins` | `bool` | Call `player-joined` and `player-left`. |
| `chat` | `bool` | Call `chat` for each chat message a player sends. |
| `blocks` | `bool` | Call `block-broken` and `block-placed`. |

| Function | Signature | What it does |
| --- | --- | --- |
| `init` | `func() -> result<registration, string>` | Once, after loading. An error keeps the mod off and is logged. |
| `tick` | `func(tick: u64)` | Each server tick, with the server's tick counter. |
| `player-joined` | `func(player: player)` | A player joined the server; they are in `players.online` already. |
| `player-left` | `func(player: player)` | A player left the server; they are no longer in `players.online`. |
| `chat` | `func(player: player, text: string)` | A chat message a player sent, as plain text. |
| `command` | `func(player: player, name: string, args: string, values: list<tuple<string, argument-value>>) -> result<option<string>, string>` | `/name args` typed by `player`: ok(some(text)) is their feedback, err(text) their error in red. `values` holds each argument given, by name, in order (an optional one left out isn't there); a line that doesn't parse never reaches the mod: the player gets vanilla's error. |
| `block-broken` | `func(player: player, pos: block-pos, state: string)` | A player broke the block at `pos` in their dimension: `state` is what was there, as `minecraft:oak_log[axis=y]`. |
| `block-placed` | `func(player: player, pos: block-pos, state: string)` | A player placed `state` at `pos` in their dimension. |

## `server-events-v2`

Access: exported by the mod: the game calls it.

More of what the server tells a server mod (API level 21): the hooks that came after `server-events`, a second export so a mod built before it still loads and simply hears none of them. Every one is called for a mod with this export; leave the ones it does not need empty.

### type `player`

`type player = player`

### type `block-pos`

`type block-pos = block-pos`

| Function | Signature | What it does |
| --- | --- | --- |
| `block-used` | `func(player: player, pos: block-pos, face: string, state: string, held: option<string>)` | A player right-clicked the block at `pos` with the main hand (a chest or a door still opens: this hears the click, it does not take it). `face` is `up`, `down`, `north`, `south`, `west` or `east`; `state` is the block, `minecraft:oak_log[axis=y]`; `held` is the item in hand, none when empty. |
| `menu-clicked` | `func(player: player, slot: s32, inventory: option<u32>, button: u8, shift: bool)` | A click on a menu the mod opened: `slot` counts the menu's slots first, then the player's inventory under it (27, then the 9 of the hotbar), as vanilla's chest menu does; `inventory` is the player's own slot (0 to 8 hotbar, 9 to 35 the rest) when the click landed there; `button` is 0 left, 1 right; `shift` is a Shift click. |
| `menu-closed` | `func(player: player)` | The player's menu of the mod closed, by them or by the mod. |

## `settings`

Access: capability `settings`.

Capability `settings` (API level 20): the game's options, as `options.txt` names and writes them (`renderDistance`, `graphicsMode`, `maxFps`, `particles`, `key_key.jump`...). A mod reads every option and changes any of them as the Options screens do: video presets, performance packs, a whole settings menu of its own.

| Function | Signature | What it does |
| --- | --- | --- |
| `option-keys` | `func() -> list<string>` | Every option's key, as `options.txt` writes it. |
| `get-option` | `func(key: string) -> option<string>` | An option's value as `options.txt` writes it (`12`, `true`, `"fancy"`, `key.keyboard.w`), as of this tick; none for a key the game lacks. |
| `set-option` | `func(key: string, value: string) -> result<_, string>` | Changes an option as the Options screens do: the game applies it after the hook (reloading what it needs) and saves `options.txt`. The value is written as `options.txt` writes it; enums also by name, lists as JSON. An error for a key the game lacks or more than 64 changes in one hook; a value the game refuses is logged. |

## `sound`

Access: capability `sound`.

Capability `sound` (API level 20): sounds only this player hears. Events are vanilla's (`minecraft:entity.experience_orb.pickup`) or the mod's own, from `assets/<mod>/sounds.json` and `.ogg` files in its package.

| Function | Signature | What it does |
| --- | --- | --- |
| `play` | `func(event: string, volume: f32, pitch: f32)` | Plays `event` to the player without distance (as menus play their clicks), at `volume` (0 to 4) and `pitch` (0.5 to 2). At most 64 sounds a hook. |
| `play-at` | `func(event: string, x: f64, y: f64, z: f64, volume: f32, pitch: f32)` | Plays `event` from a point in the world, quieter with distance. |
