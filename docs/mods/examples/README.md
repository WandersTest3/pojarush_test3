# Example mods

Six small mods. Each one was built and passed `cargo horizon-mod check`; the client mods with Pojarush's API also passed
`cargo horizon-mod test`. They were **not** run on a device: what draws, what keys do and how the settings page looks
still needs a phone or the PC game.

| Folder | Kind | Needs API level | Shows |
|---|---|---|---|
| `horizon-coords` | Horizon's API (0.2) | - | text on the HUD with `gui_layer_post`, a setting, a key (K) and texts in two languages. Copy it to `horizon/mods/` to build it |
| `hello-command` | code | 0 | `/hello [name]` and `/hellocount`, state in the struct, `chat::show`, command feedback, a test script |
| `hud-session-timer` | code | 8 | a timer drawn with `render::set_corner`, a settings page (`ui::set_settings_v2`) with a toggle and a corner button, settings saved with `storage`, `/timer` and `/timer reset` |
| `key-toggle` | code | 0 | `input::register_key` (J, rebindable), `input::poll` in `tick`, a `hud::set_panel` line |
| `content-glowing-block` | content | - | a block and its item from a vanilla template, model, blockstate, name, recipe, loot table and a tag addition |
| `workshop` | server code | 21 | a compactor machine (`block_used`, a chest-shaped menu with `menu_clicked`, `items`, state in `storage`) and `/sentinel`, an iron golem that heals nearby players (`entities`, `server_commands`, `tick`). Its hooks are tested in the game's own tests (`horizon/crates/horizon-mods/tests/server_v21.rs`), not on a device |

## Build one

```sh
cd docs/mods/examples/hello-command
cargo horizon-mod build                    # target/horizon-mod/example_hello_command.hmod
cargo horizon-mod test
cargo horizon-mod check target/horizon-mod/example_hello_command.hmod
```

`horizon-coords` uses Horizon's API, so it is built inside the game's folder:

```sh
cp -r docs/mods/examples/horizon-coords horizon/mods/my-mod
cd horizon/mods/my-mod
cargo horizon-mod build --wasm
```

Installing the tool: [Setup and workflow](../02-setup-and-workflow.md).

## Use one as a template

Copy the folder and change the name in `Cargo.toml`; the `id`, `name`, `description` and `authors` in `horizon-mod.toml`; the
path of the SDK in `Cargo.toml`; and the code. Keep `[workspace]` at the end of `Cargo.toml`.
