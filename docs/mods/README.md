# Mod tutorials for Pojarush

Everything about making mods for Pojarush, in one place: the guide, ready examples and the publishing rules. It is for
people and for AI assistants. It describes **Pojarush 3.0.2** (Minecraft 26.3, mod API level 30). The same pages are on
the [site](https://wanderstest3.github.io/Pojarush_Test3/docs.html).

New here? Read [1. Start here](01-start-here.md). An AI assistant starts with the [AI playbook](11-ai-playbook.md).

| # | Page | Read it to |
|---|---|---|
| 1 | [Start here](01-start-here.md) | Know what kinds of mod there are and pick one |
| 2 | [Setup and workflow](02-setup-and-workflow.md) | Install the tools, build, test and install, on a computer, on GitHub or on the phone |
| 3 | [The manifest](03-manifest.md) | Write `horizon-mod.toml`, which has different keys in each API |
| 4 | [Mods with Horizon's API](04-horizon-api-mods.md) | Make a code mod with `api = "0.2"`, the same as Horizon's own mods |
| 5 | [Mods with Pojarush's API](05-pojarush-api-mods.md) | Make a code mod with `api = "0.1"`, or a server mod with `"0.3"` |
| 6 | [Content mods](06-content-mods.md) | Add blocks, items, recipes, textures and terrain without code |
| 7 | [Pojarush API reference](07-pojarush-api-reference.md) | Find a function of the 0.1 API and the level it needs |
| 8 | [Porting a mod](08-porting.md) | Bring over a mod made for Fabric, Forge, NeoForge or Horizon |
| 9 | [Publishing](09-publishing.md) | Put a mod on the Pojarush Mods site, update it and delete it |
| 10 | [Limits](10-limits.md) | Know what can't be done, and how to ask for it |
| 11 | [AI playbook](11-ai-playbook.md) | Give an AI assistant the rules and the order of work |
| 12 | [Resource pack features](12-resource-pack-features.md) | Use OptiFine's and Entity Model Features' formats in a resource pack |

## Examples

Six small mods in [`examples/`](examples), each built and checked with the tools of this version:

| Folder | Kind | Shows |
|---|---|---|
| [`horizon-coords`](examples/horizon-coords) | Horizon's API (0.2) | HUD text, a setting, a key and translated texts |
| [`hello-command`](examples/hello-command) | Pojarush's API (0.1) | Commands, chat and a test script |
| [`hud-session-timer`](examples/hud-session-timer) | Pojarush's API (0.1) | HUD, a settings page and saved settings |
| [`key-toggle`](examples/key-toggle) | Pojarush's API (0.1) | A key the player can change |
| [`workshop`](examples/workshop) | Server mod (0.3) | A machine with a menu, and a mob with a behaviour |
| [`content-glowing-block`](examples/content-glowing-block) | Content (0.2) | A block, its item, recipe, loot and tag, without code |

## Larger mods

In [`horizon/mods/`](../../horizon/mods):

| Mod | API | Good example of |
|---|---|---|
| `pojarush-autototem` | 0.2 | Reading the inventory, swapping slots, a sequence with delays, a counter on the HUD |
| `keystrokes-port` | 0.2 | A HUD layer, reading the player's keys |
| `crosshair-indicator` | 0.2 | Very little code: what the crosshair is on |
| `pojarush-firstperson` | 0.2 | The body in first person, a key and a setting |
| `pojarush-veinminer` | 0.2 | A server mod: breaking blocks as the player, a command, a file for each player |
| `pojarush-lib` | 0.2 | The library those share: one line for each setting or key |
| `acvcape` | 0.1 | Capes, a screen with two columns |
| `combat-hitboxes` | 0.1 | Drawing in the world, reading entities |
| `pr-punshi` | 0.1 | First-person hand animations |
| `pojarush-3dskinlayers` | 0.1 | Models built in code and attached to the player |
| `pojarush-geckodemo` | 0.1 | Models and animations in GeckoLib's format |
| `pojarush-autocrystal` | 0.1 | Turning the view and clicking |
