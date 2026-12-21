# Horizon mods

The mod docs live in the modding book: [introduction](modding/src/introduction.md), [installing and using mods](modding/src/start/installing.md), [making a content mod](modding/src/how-to/content-mods.md) and [publishing](modding/src/how-to/publish.md).

| Kind | File | What it is | Where it runs |
|---|---|---|---|
| **Content mod** | `.hmod` | Data and assets: blocks, items, recipes, loot, tags, models, textures, structures. No code. | Read when the game starts |
| **Native mod** | `.hnmod` | A [horizon-mixins](https://github.com/horizon-rust/horizon-mixins) bundle: Rust that changes the game's own source before it is compiled. | In a game the launcher builds for the player ([native-mods.md](native-mods.md)) |

Fabric and NeoForge jars do **not** run as they are: their code calls and patches Minecraft's Java classes, and
Horizon has none. What carries over is the data and assets inside a jar ([modpacks.md](modpacks.md)).

Mods are **off by default**. A fresh install has no `horizon-mods` folder and plays exactly like vanilla 26.3.

## Playing with mods

1. Install a mod from the launcher's Mods page ([mod-browser.md](mod-browser.md)), or put its files by hand in the
   game folder (the one holding `options.txt`): a content mod's `.hmod` (or a folder holding `horizon-mod.toml`) in
   `horizon-mods/`. Native mods go in `horizon-native-mods/`, and the launcher builds them
   ([native-mods.md](native-mods.md)).
2. Options > **Mods** lists them with what each may do ("May add blocks and items to your worlds") and a switch.
   They start off. The choice is kept in `horizon-mods.txt` (`mod.<id>:true`).
3. A content mod's blocks and items load once, when the game starts: restart the game after a switch.
4. A mod that can't load shows why, in red, on its row.

Two turned-on content mods never own the same namespace: the first by file name loads, and the other stays out with
the reason in the log.

Benchmarks (`--benchmark`) never load mods.

## Making a content mod

```sh
cargo install --git https://github.com/horizon-rust/horizon cargo-horizon-mod
cargo horizon-mod new my-mod        # a content mod: manifest, one block with its model, loot and recipe
cd my-mod
cargo horizon-mod run               # build my-mod.hmod, then start the game with it turned on
cargo horizon-mod build             # only build: target/horizon-mod/my_mod.hmod
cargo horizon-mod check target/horizon-mod/my_mod.hmod   # the registry's checks; --json for JSON
```

- `new <path> [--name "Name"]` writes the template. It makes content mods only: any other `--template` is refused.
- `build` packs `horizon-mod.toml`, `assets/` and `data/` into `target/horizon-mod/<id>.hmod`, with the same checks
  the game makes when it reads the content. It refuses a folder with a `Cargo.toml` (code is native now) and a
  manifest without capability `registries`.
- `run` builds, then starts `horizon-client` (on `PATH`, or `--game PATH`, or `HORIZON_CLIENT`) with
  `--dev-mod target/horizon-mod/<id>.hmod`, always on. Arguments after `--` go to the game. The game reads content once
  at start, so rebuild and run again after an edit.
- `check <file>` runs what the registry runs: the file's size and SHA-256, its manifest and content, and a signature
  with `--key <public key> --signature <file>.minisig`. It reads `.hmod`, `.hnmod`, `.hpack`, resource pack `.zip`
  and `.hshader` files.
- `registry build|review|check|list|release|page` is the registry repository's CI ([api/mod-index.md](api/mod-index.md)).

### The manifest

```toml
id = "my_mod"                # [a-z0-9_]{1,64}: settings key, log name
name = "My mod"
version = "0.1.0"
description = "..."
authors = ["..."]
api = "0.2"                  # content mods
side = "both"
capabilities = ["registries"]
namespaces = []              # optional: more namespaces the mod's files use (below)
minecraft = "26.3"           # optional: Minecraft versions, as fabric.mod.json writes them ("26.3", "26.x", ">=26.3", "*")
license = "MIT"              # optional: shown in mod lists
icon = "assets/my_mod/icon.png"  # optional: a PNG in the .hmod, shown in mod lists (not content)

[contact]                    # optional: links shown in mod lists
homepage = "https://..."
sources = "https://..."
issues = "https://..."
```

Unknown keys are refused, so a typo is an error, not a silently ignored permission. A mod whose
`minecraft` does not take this Horizon's version is refused with the version it was made for.
`cargo horizon-mod build` packs the icon beside `mod.wasm`.

Mods that list or open other mods (API level 10, capability `ui`): `ui::mods()` returns every
installed mod's manifest and whether it runs, `ui::open_mod_settings(id)` opens one's page.
Shader packs: `ui::shader_packs()`, `ui::shader_pack()`, `ui::set_shader_pack(name)`,
`ui::open_shader_options()`, `ui::open_shader_packs()` and `ui::reload_shader_pack()`.
API level 11 adds `ui::set_title_button(label)` (an icon in the title screen's and pause menu's
icon rows), `ui::set_video_button(label)` (a button at the top of Video Settings),
`ui::open_mod_list()` (the game's Mod Menu screen), the model calls `render::spawn_model`,
`render::play_animation`, `render::set_bone`, `render::place_model`, `render::remove_model`,
and for models built in code and hung on the local player `render::spawn_model_json`,
`render::attach_model`, `render::hide_player_parts`, `render::player_skin` and
`render::player_skin_slim`.
API level 12 adds `ui::open_screen_v3` and `ui::set_settings_v3`, which take every widget kind
(sliders on a mod's own screen too) and `entity`: the player as they look (`"player"`) or an
entity type (`"minecraft:zombie"`) drawn in 3D in a box of `height` GUI pixels, turned toward the
cursor when `follow_cursor`. `ui::set_resets(ids)` names the buttons and sliders that Shift + click
puts back at the mod's default: the game calls `ui_select(id, u32::MAX)` for them.
API level 13 draws in the world and reads the entities around the player:
`game::entities(distance)` lists them nearest first as this frame shows them (id, type, position,
hitbox, eye height, where they look, hurt time, the vehicle, whether the crosshair is on them),
`game::hitboxes_shown()` says whether F3+B is on, `render::set_world_shapes(shapes, on_top)` draws
lines, arrows, boxes and points in the world every frame until the next call, and
`render::hide_hitboxes(true)` leaves out the game's own F3+B boxes for a mod that draws its own
(`mods/combat-hitboxes` ports Combat Hitboxes this way). An `entity` widget 64 pixels high or less
is a tile, four to a row; `"cape:FILE"` draws a cape from the mod's `models/` in 3D; a click on an
`entity` widget is `ui_select(id, 0)`. A mod that opens its own screen (or `ui::open_shader_packs`)
in `ui_settings_opened` shows it in place of its settings page.

### Content mods (API 0.2)

A content mod has capability `registries` and carries `assets/` and `data/` in the `.hmod`. It adds blocks and items
by declaring them in `data/<id>/horizon/block/*.json` and `data/<id>/horizon/item/*.json`, each copying a vanilla
template ([modpacks.md](modpacks.md#registries-02-data-driven-blocks-and-items)):

```json
{ "template": "minecraft:iron_block",
  "properties": { "hardness": 4.0, "light": 3, "sounds": "minecraft:amethyst_block" },
  "item": true }
```

An item copies its template's data components, with `max_stack_size` and
`rarity` changed, and any other 26.3 component set or removed in
`components`, written as a data component patch is: `minecraft:<type>` sets
one, `!minecraft:<type>` with `{}` removes it. That is how a modded sword
gets its own damage and durability, or a tool its mining speed:

```json
{ "template": "minecraft:iron_sword",
  "components": {
    "minecraft:max_damage": 900,
    "minecraft:attribute_modifiers": [{ "type": "minecraft:attack_damage",
      "id": "minecraft:base_attack_damage", "amount": 7.0,
      "operation": "add_value", "slot": "mainhand" }],
    "!minecraft:repairable": {} } }
```

A component type no vanilla item has is refused, so a misspelt one fails
the load instead of doing nothing. Behaviour the game ties to a vanilla
item's id doesn't come along yet: a copy of the trident doesn't throw
([#3305](https://github.com/horizon-rust/horizon/issues/3305)).

The fence: files go in the mod's own namespaces (`assets/<id>/`,
`data/<id>/`, and those its manifest lists), plus additions to vanilla tags
(`data/minecraft/tags/`) and to the convention tags NeoForge and Fabric mods
share (`data/c/tags/`).
Templates and `sounds` name vanilla blocks; unknown keys are refused.

Some Java mods ship their files under other names than their mod id (Towns and Towers, mod id `t_and_t`, under
`kaisyn` and `towns_and_towers`). A content mod lists those in its manifest:

```toml
id = "t_and_t"
api = "0.2"
capabilities = ["registries"]
namespaces = ["kaisyn", "towns_and_towers"]
```

A listed namespace is the mod's as its id is: its `assets/` and `data/` files load, and the game reads its tags,
recipes, names and loot. Blocks and items are still declared under `data/<id>/horizon/` only. `minecraft`, `c` and
`horizon` cannot be listed. Two mods that are on may not own the same namespace (one's id or listed namespace being
the other's): the game keeps the first in load order and leaves the other's content out, with "mods A and B both use
the namespace N; turn one of them off" in the log. Paths use vanilla's resource characters, at most 65,536 files, 16
MiB each and 512 MiB in all. A mod whose content is refused is left out, with the reason in the log. The game reads
this content into its block and item tables (`horizon_client::mod_content`, [modpacks.md](modpacks.md)). A tag entry
naming an id nobody registers (a block a port left out, another mod's item) is dropped, so the rest of the tag still
loads; vanilla would drop the whole tag.

Tags merge as a data pack's do. Every mod's file for one tag (vanilla's `data/minecraft/tags/`, the convention
`data/c/tags/`, or another mod's) adds its values after vanilla's and the mods' before it, in load order. A file with
`"replace": true` first drops what came before it, vanilla's entries and the earlier mods', and the mods after it
still add theirs, as a higher data pack does. Since the result depends on load order, the game says so in the log:
"mod towns replaces data/minecraft/tags/worldgen/biome/has_structure/village_plains.json: vanilla's entries and those
of adds are left out, ...". Tags are the only `minecraft` files a mod may hold: its other content stays in its own
namespaces.

A mod adds to structure sets and template pools that are not its own (vanilla's villages, another mod's houses) with
a set or pool file in its own namespace holding `horizon:add_to`, a key vanilla data never has. Its entries are
appended to each set or pool named, after every mod's own files, in mod and file order; the file is no set or pool
itself. A name nobody defines is skipped.

```json
{ "horizon:add_to": "minecraft:villages",
  "structures": [ { "structure": "mymod:village_beach", "weight": 10 } ] }
```

A pool addition holds `"elements"` as a pool does. `horizon-port-pack carry` writes these from the Lithostitched
modifiers `add_structure_set_entries` and `add_template_pool_elements`.

A structure (and any of its pool elements, in place of the structure's) may hold
`horizon:enhanced_terrain_adaptation`: MoogsStructureLib's terrain kernel, which carves or buries terrain around the
pieces on top of vanilla's `terrain_adaptation`. `kernel_size` and `kernel_distance` shape the kernel; `top` and
`bottom` (`carve`, `bury` or `none`) act above and below a piece's floor; `bottom_offset`, `padding` (`x`, `top`,
`bottom`, `z`) and MoogsStructureLib's `band` (`bottom`, `top`, `piece_heights`) move the box it measures from. On a
structure, `rigid_junctions` adds rigid pieces' junctions as well and `inflate` grows the start's box by the kernel
radius. `kernel_size` 0 is none.

```json
{ "horizon:enhanced_terrain_adaptation": { "kernel_size": 24, "kernel_distance": 24,
    "top": "carve", "bottom": "none", "rigid_junctions": true, "inflate": true } }
```

A mod with capability `worldgen` (API level 20, alongside `registries`) may also replace vanilla's world generation
files: `data/minecraft/worldgen/` (noise settings, density functions, noises, biomes, features, carvers, material
rules, structures), `data/minecraft/dimension/` and `data/minecraft/dimension_type/`. Its worldgen files of every kind,
vanilla's or its own, join the generator's bundles (a file for a vanilla id takes that entry's place); its level stems
and dimension types become a data pack of the mod's own (`mod-datapacks/datapacks/<id>/` in the resource root) under
each world's data packs, which still win. Biome files in any namespace join the game's biome table after vanilla's,
so a mod's biomes have their colours and the generator keeps them. Without `worldgen`, a mod's terrain and biome
files stay out of the generator, as before. New dimensions besides the three vanilla ones are not supported.

### Machines, menus and mobs of your own (API level 21, server mods)

A server mod (`side = "server"`, `api = "0.3"`) with the capabilities below can give blocks a behaviour and
mobs a mind of their own. The mod keeps its own state and the server carries it out at the end of each tick;
`docs/api/mods-reference.md` has every call, and `crates/horizon-mod-sdk/examples/workshop` is a working
mod (a compactor machine with a menu, and a Sentinel that heals the players near it).

| Capability | What the mod gets |
| --- | --- |
| `server-commands` | `server_commands::run(line, player, level)`: any vanilla command, quietly, with operator `level` (summon, move or change mobs, give effects, edit the world). |
| `entities` | `entities::nearby(dimension, x, y, z, radius)`: the mobs the server simulates, with their position, speed, health, `CustomName` and `NoAI`. Read only. |
| `items` | `items::count`, `take` and `give` on the plain items a player carries. |
| `menus` | `menus::open`, `set_items` and `close`: a chest-shaped menu (1 to 6 rows) a mod fills; each click reaches the mod's `menu_clicked`, and nothing moves unless the mod moves it. |

The mod also hears `block_used` (a right click on a block with the main hand; the block's own use still
happens), `menu_clicked` and `menu_closed`. A mod built for an older level still loads: the new hooks are a
second export that only mods built with this SDK have.

What this does not cover, so a mod does not promise it: a mob is a vanilla mob that the mod names and drives
with commands every tick, not a new entity type with its own model or goals; a machine is a block of the game
plus state the mod keeps in `storage` (a block has no block entity of the mod's own); a custom screen is a
chest-shaped menu, not a window drawn by the mod; and new dimensions are not supported (the engine knows the
Overworld, the Nether and the End). Messages between a mod on the server and code in a player's game are not
part of this level.

## Native mods

Behaviour that needs code (a new key, a HUD, a tool that changes how mining works) is a native mod. It is a bundle of
a `horizon-mixin.toml` and a few `.rs` helpers that hook into named functions of the game. Start from
[horizon-native-mod-template](https://github.com/horizon-rust/horizon-native-mod-template). How the launcher builds
one, what it pins and why it is not sandboxed: [native-mods.md](native-mods.md).

## Publish your mod

Horizon's registry lists mods, modpacks (`.hpack`) and resource packs made for Horizon. **A project is reviewed
once, when it is listed; its later releases are checked by machine, not read by a person.** Players find them at
[playhorizon.dev/mods](https://playhorizon.dev/mods) and in the launcher (Mods, then **Horizon** beside Modrinth),
which checks every file before it installs it.

1. Run `cargo horizon-mod check` on the file (above): the registry runs the same checks.
2. Put the source in a public GitHub repository, under a licence that lets players run it. A native mod's `.hnmod` is
   its source.
3. Publish a **GitHub release** in it with the file as an asset (`.hmod`, `.hnmod`, `.hpack`, `.hshader`, or a resource
   pack's `.zip`), and its `.minisig` beside it if you sign. The release notes are the changelog.
4. List the project once: open [playhorizon.dev/mods/submit](https://playhorizon.dev/mods/submit), sign in with GitHub
   and give the repository and the page (name, summary, licence, optionally a minisign public key). It opens a pull
   request in [horizon-rust/horizon-mods](https://github.com/horizon-rust/horizon-mods) adding `mods/<id>.toml`, with
   you as owner. A reviewer reads the repository and its source and merges it.

**Releasing a version is only step 3.** Publish a GitHub release (not a draft or a pre-release); within the hour the
registry reads it, runs the checks a submission runs (the file's own, the signature, the id and the version in the
file's manifest), and lists it. A release that fails is skipped and reported in an issue of the registry, never
published. Nobody opens a pull request and nobody reviews it. The version is the one in the file's manifest (the tag
when the file has none), the date and the changelog are the release's, the SHA-256 is computed by the registry, and
the launcher downloads the asset from your repository and refuses any other bytes. A published file never changes:
publish a new version. `revoked.toml` takes a bad one down.

Once it is published, its page and its card in the launcher show its rating: players signed in with GitHub on its
page give it 1 to 5 stars, one rating per account, which they can change. Its owners can't rate it, and nobody sees
who rated.

Your page can live in your repository too: a `horizon-registry.toml` at its root (on the newest release's tag) with
`name`, `summary`, `description`, `authors` and `license` fills what the registry's entry leaves out; the entry's own
words win. Its owners, key, kind and icon are the registry's, changed by a pull request. Projects listed before this
(`versions` in their entry) keep their hosted versions. The formats: [api/mod-index.md](api/mod-index.md).

### Integrity and signing

- **Integrity.** Every download is checked against the SHA-256 the index lists before the file reaches the game
  folder.
- **Signing.** Authors sign files with an Ed25519 key (minisign format: a `.minisig` beside the file); the index pins
  each project's public key, so an update signed by another key is refused. Unsigned local files stay allowed, with an
  "unsigned" mark.
- **Takedowns.** A file the registry takes down (`revoked.toml`) is refused by the launcher and turned off where
  installed.

## Horizon's official mods

Horizon's own mods are native. They live in
[horizon-rust/horizon-mods](https://github.com/horizon-rust/horizon-mods) under `native/<name>/`:

| Mod | Folder | Replaces |
|---|---|---|
| FPS Counter | `native/fps-overlay` | Extras > FPS counter |
| Keystrokes | `native/keystrokes` | Extras > Keystrokes |
| Zoom | `native/zoom` | Extras > Zoom |
| Minimap | `native/minimap` | Extras > Minimap |
| Recipes | `native/recipes` | The Recipes mod (item panel and recipe pages, on hook points version 2) |
| Coordinates HUD | `native/coords-hud` | A small example mod (position and facing, `/where`, `/coords`) |

The game keeps the parts that must be fast, such as drawing the minimap's map, and a native mod picks the options
([extras.md](extras.md)). Far View is not a mod any more: its distance and detail are Graphics > LOD Distance and Far
Detail ([graphics.md](graphics.md)).
Running Java mods unchanged needs a Java bridge, which is only ever a separate, optional download, never installed or enabled by default. The player decides whether to enable it. Promotion out of beta requires MSPT and memory benchmarks against the Java client with the same mods ([horizon-rust/horizon#13914](https://github.com/horizon-rust/horizon/issues/13914)).
