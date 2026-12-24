# 6. Content mods

A content mod has **no code**. It is a `.hmod` holding `horizon-mod.toml`, `assets/` and `data/`. It runs on the 64-bit and the
32-bit APK. The game reads the content **once when it starts**, so restart the game after installing or changing one.

Start from the template:

```sh
cargo horizon-mod new my-blocks --template content --name "My Blocks"
cd my-blocks
cargo horizon-mod build
cargo horizon-mod check target/horizon-mod/my_blocks.hmod
```

A working copy is [`examples/content-glowing-block`](examples/content-glowing-block).

## Manifest

```toml
id = "content_glowing_block"
name = "Example Glowing Block"
version = "1.0.0"
description = "A glowing amethyst block."
authors = ["Wanders_Test3"]
api = "0.2"
side = "both"
capabilities = ["registries"]
license = "Mod Test3 License V1.0"
```

A content mod uses Horizon's manifest: `minecraft`, `icon` and `[contact]` are refused in it ([page 3](03-manifest.md)). Its icon is
`icon.png` at the root of the project.

## Files

| Path in the `.hmod` | Purpose |
|---|---|
| `data/<id>/horizon/block/<name>.json` | declares a block from a vanilla template |
| `data/<id>/horizon/item/<name>.json` | declares an item from a vanilla template |
| `assets/<id>/blockstates/<name>.json` | which model for which state (resource-pack format) |
| `assets/<id>/models/block/<name>.json` | the block model |
| `assets/<id>/models/item/<name>.json`, `assets/<id>/items/<name>.json` | the item's look (26.3 item definition) |
| `assets/<id>/textures/...` | PNG textures |
| `assets/<id>/lang/en_us.json` | names: `"block.<id>.<name>": "Name"`, `"item.<id>.<name>": "Name"` |
| `data/<id>/recipe/<name>.json` | recipes (26.3 data-pack format) |
| `data/<id>/loot_table/blocks/<name>.json` | what the block drops |
| `data/minecraft/tags/block/mineable/pickaxe.json` | **adds** to a vanilla tag (the only `minecraft` files allowed) |
| `data/c/tags/...` | adds to the convention tags Fabric and NeoForge mods share |

## Declaring a block

A block copies a vanilla block (its behaviour class, state properties and shapes) and overrides numbers:

```json
{
  "template": "minecraft:amethyst_block",
  "properties": { "hardness": 2.0, "light": 7 }
}
```

Some properties: `hardness`, `light`, `explosion_resistance`, `map_color`, `requires_tool`, `sounds` (a vanilla block's sound set;
`cargo horizon-mod check` refuses unknown keys), and `"item": true` to create the block item at the same time.
A block may set `shapes` (up to 16 boxes per template state value, in block units), and `default_state`
(`{"facing": "north"}`) to change the template's default state.

## Declaring an item

An item copies a vanilla item. `max_stack_size` and `rarity` change directly; any other 26.3 data component is set or
removed in `components`, written as a data component patch (`minecraft:<type>` sets, `!minecraft:<type>` with `{}` removes):

```json
{
  "template": "minecraft:iron_sword",
  "components": {
    "minecraft:max_damage": 900,
    "minecraft:attribute_modifiers": [{ "type": "minecraft:attack_damage",
      "id": "minecraft:base_attack_damage", "amount": 7.0,
      "operation": "add_value", "slot": "mainhand" }],
    "!minecraft:repairable": {}
  }
}
```

A component type that no vanilla item has is **refused** (a misspelling fails the load instead of doing nothing).
Behaviour the game ties to a vanilla item's id does not come along: a copy of the trident does not throw.

## Rules

- Files go in the mod's own namespaces (`assets/<id>/`, `data/<id>/`, and any listed in `namespaces = [...]`), plus additions
  to vanilla tags (`data/minecraft/tags/`) and convention tags (`data/c/tags/`).
- Tags merge as a data pack's do: a mod's file adds its values after vanilla's. `"replace": true` drops what came before.
  An entry naming an id nobody registers is dropped; the rest of the tag still loads.
- Two mods that are on cannot own the same namespace; the first by file name loads.
- Paths use vanilla's resource characters; at most 65,536 files, 16 MiB each and 512 MiB in all.
- A mod whose content is refused is left out, with the reason in the log. A blockstate that does not bind, a model that is
  missing or does not parse, or a recipe that does not parse is logged and skipped; the rest loads.
- Mod block states are appended after vanilla's, so vanilla ids never move. Saves store block names.
- Not available yet: syncing mod registries in multiplayer, redefining vanilla ids (refused), mod biomes and density functions.
- Blocks and items only get behaviour that the **template** has. For new behaviour (a machine, a custom GUI) write code with
  [Horizon's API](04-horizon-api-mods.md), which carries the same `data/` and `assets/`.

## Textures and assets

Do **not** put Mojang's textures or sounds in a mod. Reference vanilla textures by id (`"minecraft:block/amethyst_block"` in a
model), draw your own PNGs, or use assets you own or that are licensed for reuse, and say so in the description and license.

## Adding to structures

To add to structure sets or template pools that are not the mod's own, a set or pool file in the mod's namespace holds
`horizon:add_to`:

```json
{ "horizon:add_to": "minecraft:villages",
  "structures": [ { "structure": "mymod:village_beach", "weight": 10 } ] }
```

Structures and worldgen JSON from the mod join the game's worldgen bundles. The formats in full are in Horizon's
[content mods](../../horizon/docs/modding/src/how-to/content-mods.md) page.

## Terrain, biomes and world height (capability `worldgen`)

With `capabilities = ["registries", "worldgen"]` (Pojarush 2.1.8, level 20) a content mod may also **replace** vanilla's own
world generation files, the way data packs such as Tectonic, Terralith or Biomes O' Plenty's biomes do on Java:

| Folder | What it changes | Example mod |
|---|---|---|
| `data/minecraft/worldgen/noise_settings/`, `density_function/`, `noise/` | the shape of the terrain: mountains, oceans, rivers, caves, sea level | Tectonic-style terrain |
| `data/minecraft/worldgen/biome/` | a vanilla biome's colours, features, mobs | biome tweaks |
| `data/<id>/worldgen/biome/` | **new biomes** with their own grass, foliage, water and sky colours | Biomes O' Plenty-style biomes |
| `data/minecraft/dimension/overworld.json` | which biomes the overworld places and where (a `multi_noise` biome source listing yours with climate parameters) | Terralith-style biome mods |
| `data/minecraft/dimension_type/` | the world's height (`min_y`, `height`, `logical_height`) | taller worlds |
| `data/minecraft/worldgen/configured_feature/`, `feature/`, `placed_feature/`, `carver/` and the structure folders | ores, trees, plants, caves, structures | ore, tree and structure mods |
| `data/<id>/worldgen/...` | the mod's own features, trees, carvers and structures, which its biomes list | |

How it works: the mod's files take the place of vanilla's in the game's world generator, and its level stems and dimension
types become a data pack of the mod's own under every world's data packs (a world's own data packs still win). Only **new
chunks** use them: explore past the generated area or make a new world. New biomes join the game's biome list after the
vanilla ones; the vanilla ids never move.

A Tectonic-style terrain mod, in short:

```text
my_terrain/
  horizon-mod.toml        # id = "my_terrain", api = "0.2", capabilities = ["registries", "worldgen"]
  data/minecraft/worldgen/noise_settings/overworld.json
  data/minecraft/worldgen/density_function/overworld/...   # the shapes your noise settings use
  data/minecraft/dimension_type/overworld.json             # optional: a taller world
```

A biome mod adds `data/<id>/worldgen/biome/<name>.json` (the 26.3 biome format: `temperature`, `downfall`, `effects` with the
colours, `attributes`, `features` per step, spawns), the features its biomes list, its blocks, and
`data/minecraft/dimension/overworld.json` with a `minecraft:multi_noise` biome source that names every biome (vanilla's
and yours) with its climate parameters.

Rules: files must be in the **26.3** format (a file from an older Minecraft version may stop the world from loading: the
game says which pack and file); a world's own data packs override the mods; the generator log (`logs/latest.log`, "data
pack worldgen") lists what it left out. Not yet: new dimensions besides the three vanilla ones. Not verified on a device.

## Check it

```sh
cargo horizon-mod check target/horizon-mod/<id>.hmod
```

It prints the size, SHA-256 and "may add blocks, items, mob effects and entity types to your worlds"; a refused file
prints the reason.
