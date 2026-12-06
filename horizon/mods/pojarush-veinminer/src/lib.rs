use horizon_mod_sdk::server::{
    Args, BlockPos, Player, Registration, ServerMod, players, server_commands, world,
};
use horizon_mod_sdk::storage;
use std::collections::{HashSet, VecDeque};

const MORE: usize = 63;
const SEARCHED: usize = 512;

struct VeinMiner;

#[derive(Clone, Copy, PartialEq, Debug)]
enum Kind {
    Tree,
    Vein,
}

fn id_of(state: &str) -> &str {
    state.split('[').next().unwrap_or(state)
}

fn family(id: &str) -> Option<(Kind, String)> {
    let name = id.rsplit(':').next().unwrap_or(id);
    if name.ends_with("_log") || name.ends_with("_stem") || name.ends_with("_wood") || name.ends_with("_hyphae") {
        let base = name
            .trim_start_matches("stripped_")
            .trim_end_matches("_log")
            .trim_end_matches("_stem")
            .trim_end_matches("_wood")
            .trim_end_matches("_hyphae");
        return Some((Kind::Tree, base.to_string()));
    }
    if name.ends_with("_ore") || name == "ancient_debris" {
        let base = name.trim_start_matches("deepslate_").trim_start_matches("nether_");
        let base = if base == "quartz_ore" && name.starts_with("nether_") { "nether_quartz_ore" } else { base };
        return Some((Kind::Vein, base.to_string()));
    }
    None
}

fn tool_tag(kind: Kind) -> &'static str {
    match kind {
        Kind::Tree => "#minecraft:axes",
        Kind::Vein => "#minecraft:pickaxes",
    }
}

fn off_key(player: &Player) -> String {
    format!("off/{}", player.id)
}

fn is_off(player: &Player) -> bool {
    storage::get(&off_key(player)).is_some_and(|v| v.first() == Some(&1))
}

fn vein(dimension: &str, start: BlockPos, kind: Kind, base: &str) -> Vec<BlockPos> {
    let mut seen: HashSet<(i32, i32, i32)> = HashSet::new();
    let mut queue: VecDeque<(i32, i32, i32)> = VecDeque::new();
    let mut found = Vec::new();
    seen.insert((start.x, start.y, start.z));
    queue.push_back((start.x, start.y, start.z));
    let mut looked = 0;
    while let Some((x, y, z)) = queue.pop_front() {
        for dx in -1..=1 {
            for dy in -1..=1 {
                for dz in -1..=1 {
                    if dx == 0 && dy == 0 && dz == 0 {
                        continue;
                    }
                    let p = (x + dx, y + dy, z + dz);
                    if !seen.insert(p) {
                        continue;
                    }
                    looked += 1;
                    if looked > SEARCHED {
                        return found;
                    }
                    let Some(state) = world::get_block(dimension, p.0, p.1, p.2) else {
                        continue;
                    };
                    let same = family(id_of(&state)).is_some_and(|(k, b)| k == kind && b == base);
                    if same {
                        found.push(BlockPos { x: p.0, y: p.1, z: p.2 });
                        if found.len() >= MORE {
                            return found;
                        }
                        queue.push_back(p);
                    }
                }
            }
        }
    }
    found
}

impl ServerMod for VeinMiner {
    fn init() -> Result<(Self, Registration), String> {
        Ok((VeinMiner, Registration::new().command("veinminer").on_blocks()))
    }

    fn command(&mut self, player: &Player, _name: &str, _args: &Args) -> Result<Option<String>, String> {
        let off = !is_off(player);
        storage::set(&off_key(player), &[u8::from(off)]).map_err(|e| e.to_string())?;
        Ok(Some(if off { "Vein Miner: off".into() } else { "Vein Miner: on".into() }))
    }

    fn block_broken(&mut self, player: &Player, pos: BlockPos, state: &str) {
        if is_off(player) || player.game_mode == players::GameMode::Creative || player.game_mode == players::GameMode::Spectator {
            return;
        }
        let Some((kind, base)) = family(id_of(state)) else {
            return;
        };
        let blocks = vein(&player.dimension, pos, kind, &base);
        let tag = tool_tag(kind);
        for b in blocks {
            let line = format!(
                "execute in {} as {} if items entity @s weapon.mainhand {} run setblock {} {} {} minecraft:air destroy",
                player.dimension, player.id, tag, b.x, b.y, b.z
            );
            if server_commands::run(&line, None, 2).is_err() {
                break;
            }
        }
    }
}

horizon_mod_sdk::export_server_mod!(VeinMiner);

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn families() {
        assert_eq!(family("minecraft:oak_log"), Some((Kind::Tree, "oak".into())));
        assert_eq!(family("minecraft:stripped_oak_log"), Some((Kind::Tree, "oak".into())));
        assert_eq!(family("minecraft:crimson_stem"), Some((Kind::Tree, "crimson".into())));
        assert_eq!(family("minecraft:deepslate_iron_ore"), family("minecraft:iron_ore"));
        assert_eq!(family("minecraft:nether_gold_ore"), Some((Kind::Vein, "gold_ore".into())));
        assert_eq!(family("minecraft:nether_quartz_ore"), Some((Kind::Vein, "nether_quartz_ore".into())));
        assert_eq!(family("minecraft:stone"), None);
        assert_eq!(id_of("minecraft:oak_log[axis=y]"), "minecraft:oak_log");
    }
}
