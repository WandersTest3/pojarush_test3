use horizon_mod_sdk::server::{
    BlockPos, MenuStack, Player, Registration, ServerMod, entities, items, menus, players,
    server_commands,
};
use horizon_mod_sdk::storage;

const MACHINE: &str = "minecraft:lodestone";
const INPUT: &str = "minecraft:iron_ingot";
const OUTPUT: &str = "minecraft:iron_block";
const PER_BLOCK: u32 = 9;
const MAX_BLOCKS: u32 = 64;
const BUTTON: i32 = 13;
const SENTINEL: &str = "Sentinel";
const HEAL_EVERY: u64 = 20;
const HEAL_RADIUS: f64 = 12.0;

struct Workshop;

fn stack(item: &str, count: u32, name: &str, lore: &[String]) -> Option<MenuStack> {
    Some(MenuStack {
        item: item.into(),
        count,
        name: Some(name.into()),
        lore: lore.to_vec(),
    })
}

fn made_key(player: &Player) -> String {
    format!("compacted/{}", player.id)
}

fn made(player: &Player) -> u64 {
    storage::get(&made_key(player))
        .and_then(|b| <[u8; 8]>::try_from(b.as_slice()).ok())
        .map_or(0, u64::from_le_bytes)
}

fn blocks_ready(player: &Player) -> u32 {
    (items::count(&player.id, INPUT) / PER_BLOCK).min(MAX_BLOCKS)
}

fn slots(player: &Player) -> Vec<Option<MenuStack>> {
    let ready = blocks_ready(player);
    let mut slots: Vec<Option<MenuStack>> = vec![None; 27];
    slots[11] = stack(
        INPUT,
        (ready * PER_BLOCK).clamp(1, 64),
        "Iron ingots",
        &[format!("You carry {}", items::count(&player.id, INPUT))],
    );
    slots[BUTTON as usize] = stack(
        "minecraft:emerald",
        1,
        "Compact",
        &[
            format!("{PER_BLOCK} ingots make 1 block"),
            format!("Compacted so far: {}", made(player)),
        ],
    );
    slots[15] = stack(
        OUTPUT,
        ready.max(1),
        "Iron blocks",
        &[format!("{ready} ready")],
    );
    slots
}

fn open(player: &Player) {
    if let Err(e) = menus::open(&player.id, "Compactor", 3, &slots(player)) {
        players::tell(&player.id, &e);
    }
}

fn compact(player: &Player) {
    let blocks = blocks_ready(player);
    if blocks == 0 {
        players::tell(
            &player.id,
            &format!("You need {PER_BLOCK} iron ingots for one block"),
        );
        return;
    }
    let taken = items::take(&player.id, INPUT, blocks * PER_BLOCK);
    let whole = taken / PER_BLOCK;
    let gave = items::give(&player.id, OUTPUT, whole);
    let back = taken - gave * PER_BLOCK;
    if back > 0 {
        items::give(&player.id, INPUT, back);
    }
    let total = made(player) + u64::from(gave);
    let _ = storage::set(&made_key(player), &total.to_le_bytes());
    if gave < whole {
        players::tell(&player.id, "Your inventory is full");
    }
}

impl ServerMod for Workshop {
    fn init() -> Result<(Self, Registration), String> {
        Ok((
            Workshop,
            Registration::new().command("sentinel").on_tick().on_blocks(),
        ))
    }

    fn command(
        &mut self,
        player: &Player,
        _name: &str,
        _args: &horizon_mod_sdk::server::Args,
    ) -> Result<Option<String>, String> {
        let line = format!(
            "summon minecraft:iron_golem ~ ~ ~ {{CustomName:\"{SENTINEL}\",PlayerCreated:1b,PersistenceRequired:1b}}"
        );
        server_commands::run(&line, Some(&player.id), 2)?;
        Ok(Some("A Sentinel stands guard".into()))
    }

    fn tick(&mut self, tick: u64) {
        if tick % HEAL_EVERY != 0 {
            return;
        }
        for player in players::online() {
            let near = entities::nearby(
                &player.dimension,
                player.x,
                player.y,
                player.z,
                HEAL_RADIUS,
            );
            if near.iter().any(|e| e.name.as_deref() == Some(SENTINEL)) {
                let line = format!("effect give {} minecraft:regeneration 3 0 true", player.id);
                let _ = server_commands::run(&line, None, 2);
            }
        }
    }

    fn block_used(
        &mut self,
        player: &Player,
        _pos: BlockPos,
        _face: &str,
        state: &str,
        held: Option<&str>,
    ) {
        if state.starts_with(MACHINE) && held.is_none() {
            open(player);
        }
    }

    fn menu_clicked(
        &mut self,
        player: &Player,
        slot: i32,
        _inventory: Option<u32>,
        _button: u8,
        _shift: bool,
    ) {
        if slot == BUTTON {
            compact(player);
            let _ = menus::set_items(&player.id, &slots(player));
        }
    }
}

horizon_mod_sdk::export_server_mod!(Workshop);
