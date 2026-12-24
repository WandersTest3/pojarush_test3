# 3. The manifest

`horizon-mod.toml` is at the root of every `.hmod`. **Unknown keys are refused**, so a key of one API in the manifest of
the other keeps the mod from loading. That is the most common mistake: `minecraft`, `icon`, `experimental`, `[contact]`
and `[translations.*]` belong only to Pojarush's API.

## Content mods and Horizon's API (`api = "0.2"`)

```toml
id = "my_mod"                    # a-z, 0-9 and _, up to 64. Never change it after a release
name = "My Mod"
version = "1.0.0"
description = "What it does."
authors = ["Your name"]
license = "MIT"
license_url = "https://..."      # optional
credits = "..."                  # optional
homepage = "https://..."         # optional
issues = "https://..."           # optional
api = "0.2"
side = "client"                  # "client", "server" or "both"
capabilities = ["registries"]    # code mods list it too

[dependencies]                   # optional: other mods it can't run without
my_library = ">=1.0"
```

- The icon is a file named `icon.png` at the root of the project. There is no key for it.
- Texts in other languages go in `assets/<id>/lang/`.
- `cargo horizon-mod build --wasm` writes the `[wasm]` table. Don't write or edit it.
- A content mod that changes vanilla's terrain also lists `worldgen` ([page 6](06-content-mods.md)).
- Every key: [Horizon's manifest reference](../../horizon/docs/modding/src/reference/manifest.md).

## Pojarush's API (`api = "0.1"` and `"0.3"`)

```toml
id = "my_mod"
name = "My Mod"
version = "1.0.0"
description = "What it does."
authors = ["Your name"]
api = "0.1"                      # "0.3" for a server mod, with side = "server"
side = "client"
capabilities = ["chat", "ui"]    # what the mod may do, below
experimental = ["ui"]            # repeats each experimental capability it uses
minecraft = "26.3"               # "26.3", "26.x", ">=26.3" or "*"
license = "MIT"
icon = "assets/my_mod/icon.png"  # a PNG inside the .hmod

[contact]
homepage = "https://..."
sources  = "https://..."
issues   = "https://..."

[translations.pt_br]
name = "Meu Mod"
description = "O que ele faz."
```

## Capabilities of Pojarush's API

The player reads the right column before turning a mod on. List only what the mod needs.

| Capability | Experimental | Grants | Player reads "May ..." |
|---|---|---|---|
| `game-read` | no | `game`: player, clock, block under the crosshair, entities | see your position, health and the time |
| `chat` | no | `chat::show`: messages only the local player sees | show you chat messages |
| `hud` | no | `hud`: one text panel in a screen corner | draw text on your screen |
| `storage` | no | `storage`: small key/value files in the mod's own folder | save its own settings to disk |
| `command` | no | `command::run`: vanilla commands as the player | run commands as you, with your permissions |
| `ui` | **yes** | `ui`: screens, a settings page, mod list, shader packs | show its own screens and a settings page |
| `render` | **yes** | `render`: shapes, HUD, zoom, shake, models, world shapes | draw on your screen, shake and zoom the camera |
| `input` | **yes** | `input`: own keys, mouse wheel, held item, inventory, screens | see the keys you hold and your clicks, take over the use button on its own items and the mouse wheel, and add keys |
| `recipes` | **yes** | `recipes`: recipes and items for recipe viewers | read the game's recipes and items and which recipes you know, place recipes in your crafting grid and, in creative mode, give you items |
| `settings` | no | `settings`: read and change the game's options (level 20) | read and change the game's options |
| `sound` | no | `sound`: play sounds to the player (level 20) | play sounds to you |
| `players` | no | server mods: see and message players | see who is on the server and message them |
| `world` | no | server mods: read and change blocks | read and change the world's blocks |
| `server-commands` | no | server mods (level 21): `server_commands::run` runs any vanilla command with operator rights | run any vanilla command on the server with operator rights: summon and move mobs, change the world, give effects |
| `entities` | no | server mods (level 21): `entities::nearby` lists the mobs the server simulates | see the mobs the server simulates and where they are |
| `items` | no | server mods (level 21): count, take and give the plain items players carry | count, take and give the plain items players carry |
| `menus` | no | server mods (level 21): chest-shaped menus a mod fills and hears | open chest-shaped menus for players and hear their clicks |

`log::write` needs no capability.

## The API level a mod needs

Each function the game offers has the **level** it arrived at. A mod needs the level of the newest function it calls; if
the installed game is older, it is refused with "update Horizon" instead of failing to link. `cargo horizon-mod check`
prints `needs mod API level N or newer`. The level table is in the [API reference](07-pojarush-api-reference.md). Using only
old functions keeps a mod working on more game versions, so avoid calling a newer function when an older one will do.

## Common manifest mistakes

| Symptom | Cause | Fix |
|---|---|---|
| "capability ui is experimental..." | `ui` in `capabilities` but not in `experimental` | add `experimental = ["ui"]` |
| Refused: version | `minecraft` does not include 26.3 | set `minecraft = "26.3"` |
| "unknown field `minecraft`" (or `icon`, `contact`...) | a key of Pojarush's API in an `api = "0.2"` manifest | take it out; see the top of this page |
| Mod listed but nothing happens | the hook was not requested | add `.on_tick()` / `.on_frame()` / `.command("x")` to the `Registration` |
| The mod is refused or a call fails | the interface's capability is missing from `capabilities` | add it (and to `experimental` if it is experimental) |
| Site rejects the upload | `id` has capitals or `-` | use `[a-z0-9_]` |
