# 8. Porting a mod to Pojarush

A "port" is a **rewrite**: Pojarush cannot load a `.jar`. What can be carried over is the mod's data, assets and ideas; the
logic is written again against the Pojarush mod API ([page 5](05-pojarush-api-mods.md)). Do this in order.

## Step 0: is the license compatible?

Before copying anything, read the original's license.

- **Data and assets** (textures, models, sounds, lang): copy only if the license allows redistribution, and keep the credits.
- **Code**: a port rewrites the code in Rust against another API; it is a derivative work. Keep the original author in
  `authors`, the original license text in `LICENSE.txt` / `NOTICE.txt` when it requires it, and a link to the original in
  `[contact].homepage`. Example: `keystrokes-port` (MIT original, kept with a `NOTICE.txt`).
- The Pojarush Mods site makes the uploader confirm that the mod does not violate the rights of any ported Java mod. If the
  license forbids ports, **do not port it**; offer an original mod with the same idea instead.
- Never copy Mojang's assets. Never invent a license for someone else's work.

## Step 1: choose the route

| The Java mod mostly... | Route | Possible |
|---|---|---|
| adds blocks, items, recipes, loot, tags or textures | [Content mod](06-content-mods.md) | Yes, when each block and item can copy a vanilla one |
| changes terrain or biomes with data files | Content mod with `worldgen` | Yes, with files in the 26.3 format |
| draws a HUD, or adds keys, zoom, toggles or shortcuts | Either API | Yes |
| adds screens and settings | Either API | Yes: from the game's widgets with Pojarush's API, more freely with Horizon's |
| adds capes, models or skin layers | Pojarush's API | Yes: see `acvcape` and `pojarush-3dskinlayers` |
| moves items in the inventory | Horizon's API | Yes: see `pojarush-autototem` |
| adds machines, containers or blocks that work by themselves | [Horizon's API](04-horizon-api-mods.md) | Yes, with block entity types and menus |
| adds mobs | Horizon's API | Yes, with entity types, goals and renderers |
| has a client half and a server half that talk | Horizon's API | Yes, with its networking |
| adds shaders | A shader pack ([making shaders](../making-shaders.md)) | Not as a mod |
| makes the game faster by rewriting its renderer (Sodium, Lithium) | None | No: it patches Java code this game doesn't have |
| changes vanilla with mixins | A hook, when there is one for it | Only then: mixins don't run on a phone |

If only a part is possible, say so before starting. Don't ship something that only looks like the original.

## Step 2: map the concepts

For Pojarush's API. For Horizon's, its manual lists the counterparts, starting with
[hooks and the host](../../horizon/docs/modding/src/concepts/hooks-and-the-host.md).

| Java (Fabric / Forge / NeoForge) | Pojarush |
|---|---|
| `ClientModInitializer`, `@Mod` | `impl Mod for MyMod { fn init() }` |
| `ClientTickEvents.END_CLIENT_TICK` | `fn tick(&mut self, tick: u64)` with `.on_tick()` |
| `HudRenderCallback`, `RenderGuiLayerEvent` | `render::set_hud` / `set_corner` / `hud::set_panel` |
| `KeyBindingHelper.registerKeyBinding` | `input::register_key(name, label, "key.keyboard.x")` + `input::poll()` |
| `ClientCommandRegistrationCallback` | `Registration::new().command("name")` + `fn command` |
| `Minecraft.getInstance().player` position, health | `game::get_player()` |
| `player.getInventory()` | `input::inventory()` |
| `MinecraftClient.setScreen(new MyScreen())` | `ui::open_screen_v3(...)` with widgets (no custom drawing code) |
| Cloth Config / owo-lib config screens | `ui::set_settings_v2` page + `storage` file (or the `pojarush-lib` helper) |
| `Language` / `I18n` | `ui::language()` + a table of strings, `[translations.*]` in the manifest |
| Config file in `config/` | `storage::get` / `storage::set` (a per-mod folder, `[a-z0-9_.-]{1,64}` keys) |
| `ChatHud.addMessage` | `chat::show` |
| `ClientPlayerEntity.sendCommand` | `command::run` (capability `command`) |
| Data pack / resource pack inside the jar | the same `data/` and `assets/` inside the `.hmod` (content) |
| `fabric.mod.json` / `mods.toml` | `horizon-mod.toml` |
| Mod icon | `icon = "assets/<id>/icon.png"` |
| `Identifier("modid", "path")` | `modid:path`; the id is `[a-z0-9_]` |
| GeckoLib models and animations | `render::spawn_model` with `models/*.geo.json` and `*.animation.json` |

With no equivalent in Pojarush's API: mixins, reflection, threads, files, the network, and any game state that `game`, `input`
and `ui` don't give. Horizon's API covers some of these.

## Step 3: port workflow

1. **Inventory the source.** List its features, the events it listens to, the data it ships, its settings and its
   keybinds. Write a one-line verdict per feature (feasible, partial, not possible) using the table above.
2. **Create the project** with `cargo horizon-mod new <id> --template code --sdk-path <sdk>` (or `--template content`).
3. **Carry over data first.** Copy lang, textures and models you are allowed to reuse into `assets/<id>/` or `models/`.
4. **Port one feature at a time**, smallest first, building and running `check` after each.
5. **Keep the original's behavior and numbers**, but follow Pojarush's conventions: settings on a page in Options > Mods,
   keys in Controls > Key Binds, saved settings through `storage`, texts in English with `pt_br` / `pt_pt` translations.
6. **Test**: `cargo horizon-mod test` for commands, ticks, chat and panels; a device for keys, screens and drawing.
7. **Document**: README or description with what was ported, what was left out, and why. Credit the original.

## Bringing a mod made for Horizon

- **With `mod.wasm` inside:** install it. If the game refuses it, it was built for another version of the mod API: compile it
  again from its source against this repository.
- **Native, with only source code:** if it uses hooks alone, it compiles to WebAssembly without changes. The launcher does it
  on the phone (**Compile** on the Packs page), and on a computer:

  ```sh
  python3 tools/mods/compile_mods.py one --engine horizon --tool <cargo-horizon-mod> --url <https://...hmod> --out built
  ```

- **Native, with `[[native.mixin]]`, other `[[native.*]]` rows or `internals`:** it changes the game's own functions and can't
  be compiled this way.
- **`.hnmod`:** an old format no game reads any more. Look for the mod's current version.

Horizon's catalog already opens in the launcher's Packs page, with the versions compiled for Pojarush.

## Porting checklist

- [ ] License checked, credits and license text kept.
- [ ] Each feature classified; impossible ones listed in the README, not faked.
- [ ] `id` is `[a-z0-9_]` and different from every existing mod (look on the site).
- [ ] The manifest has the keys of its API only ([page 3](03-manifest.md)).
- [ ] No Mojang assets in the file.
- [ ] Settings page, key bindings and saved settings use the patterns of page 4.
- [ ] Translations: English plus `pt_br` and `pt_pt` for name and description.
- [ ] `cargo horizon-mod check` passes, and `cargo horizon-mod test` for Pojarush's API.
- [ ] The report states what was and what was **not** tested on a device.
