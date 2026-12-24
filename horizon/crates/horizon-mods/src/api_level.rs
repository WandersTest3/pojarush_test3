//! Mod API levels: which of the WIT contract's functions a Horizon has
//! (`docs/api/stability.md`). Every function the game offers mods has the
//! level it arrived at; a Horizon serves every level up to its [`LEVEL`].
//! A mod needs the level of the newest function it imports, so a mod that
//! calls a function this Horizon doesn't have is refused with "update
//! Horizon" instead of a linking error, and the registry lists each
//! version's level so the launcher can tell before it installs.

/// The newest level this Horizon serves.
pub const LEVEL: u32 = 31;

/// Every function the game offers mods, as `interface.function`, with its
/// level. Level 0 is the contract of Horizon 0.2.67 to 0.2.69. A new
/// function takes the next level and raises [`LEVEL`] (the `api_reference`
/// test fails until it is listed here).
pub const FUNCTIONS: [(&str, u32); 137] = [
    ("log.write", 0),
    ("game.get-player", 0),
    ("game.get-clock", 0),
    ("chat.show", 0),
    ("hud.set-panel", 0),
    ("hud.clear", 0),
    ("storage.get", 0),
    ("storage.set", 0),
    ("storage.delete", 0),
    ("command.run", 0),
    ("ui.open-screen", 0),
    ("ui.close-screen", 0),
    ("ui.set-settings", 0),
    ("input.claim-items", 0),
    ("input.register-key", 0),
    ("input.held", 0),
    ("input.poll", 0),
    ("input.claim-wheel", 0),
    ("input.mapping", 0),
    ("input.clicks-per-second", 0),
    ("render.set-hud", 0),
    ("render.gui-size", 0),
    ("render.shake", 0),
    ("render.set-corner", 0),
    ("render.clear-corner", 0),
    ("render.text-width", 0),
    ("render.frame-stats", 0),
    ("render.set-zoom", 0),
    ("render.set-minimap", 1),
    ("players.online", 1),
    ("players.tell", 1),
    ("players.broadcast", 1),
    ("game.raycast", 2),
    ("command.run-quiet", 3),
    ("world.get-block", 4),
    ("world.get-biome", 4),
    ("world.set-blocks", 4),
    ("recipes.items", 5),
    ("recipes.all", 5),
    ("recipes.known", 5),
    ("browser.set-items", 6),
    ("browser.poll", 6),
    ("browser.set-recipes", 6),
    ("recipes.place", 6),
    ("recipes.give", 6),
    ("render.set-far-terrain", 7),
    ("render.set-hud-scale", 7),
    ("ui.set-slider", 8),
    ("ui.set-settings-v2", 8),
    ("ui.language", 8),
    ("render.set-hud-always", 9),
    ("render.set-hud-drag", 9),
    ("render.take-hud-drag", 9),
    ("ui.mods", 10),
    ("ui.open-mod-settings", 10),
    ("ui.shader-packs", 10),
    ("ui.shader-pack", 10),
    ("ui.set-shader-pack", 10),
    ("ui.open-shader-options", 10),
    ("ui.open-shader-packs", 10),
    ("ui.reload-shader-pack", 10),
    ("ui.set-title-button", 11),
    ("ui.set-video-button", 11),
    ("ui.open-mod-list", 11),
    ("render.spawn-model", 11),
    ("render.place-model", 11),
    ("render.play-animation", 11),
    ("render.stop-animation", 11),
    ("render.set-bone", 11),
    ("render.remove-model", 11),
    ("render.spawn-model-json", 11),
    ("render.attach-model", 11),
    ("render.hide-player-parts", 11),
    ("render.player-skin-slim", 11),
    ("render.player-skin", 11),
    ("render.set-player-cape", 11),
    ("ui.open-screen-v3", 12),
    ("ui.set-settings-v3", 12),
    ("ui.set-resets", 12),
    ("ui.set-settings-see-through", 30),
    ("render.set-night-vision", 31),
    ("render.set-dynamic-lights", 31),
    ("game.entities", 13),
    ("game.hitboxes-shown", 13),
    ("render.set-world-shapes", 13),
    ("render.hide-hitboxes", 13),
    ("input.inventory", 14),
    ("input.swap-offhand", 14),
    ("input.current-screen", 15),
    ("input.open-inventory", 15),
    ("input.close-inventory", 15),
    ("input.select-hotbar", 16),
    ("input.swap-hands", 16),
    ("render.set-first-person-body", 17),
    ("render.set-first-person-hand-hidden", 17),
    ("render.set-hand-animations", 18),
    ("render.set-hand-size", 19),
    ("game.effects", 20),
    ("settings.option-keys", 20),
    ("settings.get-option", 20),
    ("settings.set-option", 20),
    ("sound.play", 20),
    ("sound.play-at", 20),
    ("ui.open-canvas", 20),
    ("input.poll-pointer", 20),
    ("input.cursor", 20),
    ("server-commands.run", 21),
    ("entities.nearby", 21),
    ("items.count", 21),
    ("items.take", 21),
    ("items.give", 21),
    ("menus.open", 21),
    ("menus.set-items", 21),
    ("menus.close", 21),
    ("input.aim", 22),
    ("input.attack", 22),
    ("render.set-hand-offset", 23),
    ("game.stacks", 24),
    ("game.selected-slot", 24),
    ("game.status", 24),
    ("game.camera", 24),
    ("game.world-info", 24),
    ("game.block", 24),
    ("game.tab-list", 24),
    ("chat.send", 24),
    ("input.press", 24),
    ("input.use-item", 24),
    ("input.drop-item", 24),
    ("input.clipboard", 24),
    ("input.set-clipboard", 24),
    ("input.screenshot", 24),
    ("render.set-upscaler", 25),
    ("render.frame-generation-pictures", 26),
    ("render.set-motion-blur", 27),
    ("render.set-perspective", 28),
    ("render.set-camera-offset", 28),
    ("render.set-hand-rotation", 29),
];

/// What the game's program carries so the launcher can read its level
/// without running it: `horizon-mod-api-level:0001;` (four digits). A
/// program from before the mark serves level 0.
pub const MARK: [u8; 27] = {
    let mut mark = *b"horizon-mod-api-level:0000;";
    let mut level = LEVEL;
    let mut i = 25;
    while level > 0 {
        mark[i] = b'0' + (level % 10) as u8;
        level /= 10;
        i -= 1;
    }
    mark
};

/// The level a program's bytes carry in their [`MARK`], if any.
pub fn read_mark(program: &[u8]) -> Option<u32> {
    let prefix = &MARK[..22];
    program
        .windows(MARK.len())
        .filter(|w| w.starts_with(prefix) && w[26] == b';')
        .find_map(|w| std::str::from_utf8(&w[22..26]).ok()?.parse().ok())
}

/// A function's level; None for one this Horizon doesn't have.
pub fn level_of(function: &str) -> Option<u32> {
    FUNCTIONS
        .iter()
        .find(|(name, _)| *name == function)
        .map(|&(_, level)| level)
}

/// The level a mod needs, from the functions it imports (as [`imports`]
/// names them): its newest function's. A function this Horizon doesn't
/// know comes from a newer one, so it needs more than [`LEVEL`]; that
/// function is returned with it, for the message.
pub fn needed<'a>(imports: impl IntoIterator<Item = &'a str>) -> (u32, Option<&'a str>) {
    let mut needed = (0, None);
    for name in imports {
        match level_of(name) {
            Some(level) if level > needed.0 => needed = (level, Some(name)),
            Some(_) => {}
            None => return (LEVEL + 1, Some(name)),
        }
    }
    needed
}

/// Why this Horizon can't run a mod that needs `level`, or None when it can.
pub fn too_new(level: u32, function: Option<&str>) -> Option<String> {
    (level > LEVEL).then(|| {
        let uses = function.map_or(String::new(), |f| format!(" (it uses {f})"));
        format!("made for a newer Horizon{uses}: update Horizon to run it")
    })
}

/// The functions a mod's component imports from Horizon (`horizon:mods/*`),
/// as `interface.function`, in the component's order.
#[cfg(any(feature = "runtime", feature = "index"))]
pub fn imports(wasm: &[u8]) -> Result<Vec<String>, String> {
    use wasmparser::{
        Parser, Payload, Validator, WasmFeatures, component_types::ComponentEntityType,
    };
    let types = Validator::new_with_features(WasmFeatures::all())
        .validate_all(wasm)
        .map_err(|e| format!("not a component: {e}"))?;
    let types = types.as_ref();
    let mut out = Vec::new();
    for payload in Parser::new(0).parse_all(wasm) {
        let Payload::ComponentImportSection(section) = payload.map_err(|e| e.to_string())? else {
            continue;
        };
        for import in section {
            let name = import.map_err(|e| e.to_string())?.name.name;
            // `horizon:mods/render@0.1.0` → `render`.
            let Some(interface) = name.strip_prefix("horizon:mods/") else {
                continue;
            };
            let interface = interface.split('@').next().unwrap_or(interface);
            let Some(item) = types.component_item_for_import(name) else {
                continue;
            };
            if let ComponentEntityType::Instance(id) = item.ty {
                for (function, export) in &types[id].exports {
                    if matches!(export.ty, ComponentEntityType::Func(_)) {
                        out.push(format!("{interface}.{function}"));
                    }
                }
            }
        }
    }
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn levels_are_listed_once_and_up_to_this_horizons() {
        for (i, (name, level)) in FUNCTIONS.iter().enumerate() {
            assert!(*level <= LEVEL, "{name}");
            assert!(
                FUNCTIONS[..i].iter().all(|(other, _)| other != name),
                "{name} twice"
            );
        }
        assert!(FUNCTIONS.iter().any(|&(_, level)| level == LEVEL));
    }

    #[test]
    fn the_mark_carries_the_level() {
        assert_eq!(read_mark(&MARK), Some(LEVEL));
        let mut program = b"\0\x7fELF horizon-mod-api-level: horizon-mod-api-level:".to_vec();
        program.extend_from_slice(&MARK);
        program.extend_from_slice(b"\0rest");
        assert_eq!(read_mark(&program), Some(LEVEL));
        assert_eq!(read_mark(b"horizon-mod-api-level:12;"), None);
        assert_eq!(read_mark(b"no mark"), None);
    }

    #[test]
    fn a_mod_needs_its_newest_function() {
        assert_eq!(needed(["log.write", "hud.set-panel"]), (0, None));
        assert_eq!(
            needed(["log.write", "render.set-minimap", "hud.clear"]),
            (1, Some("render.set-minimap"))
        );
        assert_eq!(
            needed(["render.set-minimap", "render.set-sky"]),
            (LEVEL + 1, Some("render.set-sky"))
        );
        assert_eq!(too_new(LEVEL, None), None);
        assert_eq!(
            too_new(LEVEL + 1, Some("render.set-sky")).as_deref(),
            Some("made for a newer Horizon (it uses render.set-sky): update Horizon to run it")
        );
    }
}
