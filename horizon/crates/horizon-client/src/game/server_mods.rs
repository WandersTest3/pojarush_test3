//! Server mods in the game (`docs/mods.md`, "Server mods"): the game that
//! simulates the world (in-frame single player, the server thread, a LAN
//! host, the dedicated server) runs them. At the end of each tick it tells
//! them who joined and left, then what players said, broke and placed since
//! the last one, then ticks them; a player's command reaches them at once.
//! Their lines go to the players they name. With no server mod on, each hook
//! here is one check.
use super::{Game, lan::LanHost};
#[cfg(not(feature = "mods"))]
use horizon_world::registry::BlockStateId;

/// Who did something a server mod hears about, resolved at the tick's end.
#[cfg_attr(not(feature = "mods"), allow(dead_code))]
pub(super) enum Who {
    /// The window's own player, in-frame.
    Local,
    /// A connection's player (the server thread's owner is one).
    Conn(u32),
    Uuid(u128),
}

/// What players did during a tick, for the server mods at its end.
#[cfg_attr(not(feature = "mods"), allow(dead_code))]
pub(super) enum ModEvent {
    Chat(Who, String),
    Block {
        who: Who,
        pos: [i32; 3],
        state: String,
        placed: bool,
    },
    /// A right click on a block with the main hand (`block-used`).
    Used {
        who: Who,
        pos: [i32; 3],
        face: &'static str,
        state: String,
        held: Option<String>,
    },
}

/// The face a click hit, as `block-used` names it.
#[cfg_attr(not(feature = "mods"), allow(dead_code))]
pub(super) fn face_name(face: [i32; 3]) -> &'static str {
    match face {
        [0, 1, 0] => "up",
        [0, -1, 0] => "down",
        [0, 0, -1] => "north",
        [0, 0, 1] => "south",
        [-1, 0, 0] => "west",
        _ => "east",
    }
}

#[cfg(not(feature = "mods"))]
impl Game<'_> {
    pub(super) fn tick_server_mods(&mut self) {}
    pub(super) fn mod_block_event(&mut self, _pos: [i32; 3], _state: BlockStateId, _placed: bool) {}
    pub(super) fn mod_player_chat(&mut self, _who: Who, _text: &str) {}
    pub(super) fn mod_block_used(&mut self, _pos: [i32; 3], _face: [i32; 3], _held: Option<&str>) {}
    pub(super) fn mod_menu_event(&mut self, _event: horizon_client::lan::menu::NativeMenuEvent) {}
    pub(super) fn local_server_mod_command(&mut self, _line: &str) -> bool {
        false
    }
    pub(super) fn guest_server_mod_command(
        &mut self,
        _host: &mut LanHost,
        _conn: u32,
        _line: &str,
    ) -> bool {
        false
    }
    pub(super) fn apply_mod_block_writes(&mut self) {}
}

#[cfg(feature = "mods")]
mod run {
    use super::{Game, LanHost, ModEvent, Who};
    use horizon_client::items::ItemStack;
    use horizon_client::lan::menu::NativeMenuEvent;
    use horizon_mods::{Carried, MenuStack, ServerEntity};
    use horizon_client::chunk_map::ChunkMap;
    use horizon_client::{
        command::args::GameMode as Mode,
        lan::data::component_nbt,
        text::{self, Text},
    };
    use horizon_mods::{
        ArgumentKind, BlockPos, GameMode, Output, ServerCommand, ServerPlayer, WorldView,
    };
    use horizon_protocol::packets::play::{self, Clientbound as C};
    use horizon_world::registry::{BlockRegistry, BlockStateId};
    use serde_json::{Value, json};

    /// Blocks queued for levels that don't tick (another dimension, in-frame)
    /// are kept up to this many; the oldest go first.
    const MAX_QUEUED_WRITES: usize = 1 << 16;

    /// Capability `world`'s view during a call: the levels' chunks, moved out
    /// of the game for the call and back after it (no copy).
    struct LentWorld {
        registry: &'static BlockRegistry,
        biomes: std::sync::Arc<horizon_client::biome::Biomes>,
        dims: Vec<(&'static str, ChunkMap)>,
    }
    impl WorldView for LentWorld {
        fn block(&self, dimension: &str, x: i32, y: i32, z: i32) -> Option<String> {
            let (_, chunks) = self.dims.iter().find(|(d, _)| *d == dimension)?;
            let chunk = chunks.get(&(x >> 4, z >> 4))?;
            Some(state_string(self.registry, chunk.block(x & 15, y, z & 15)))
        }
        fn biome(&self, dimension: &str, x: i32, y: i32, z: i32) -> Option<String> {
            let (_, chunks) = self.dims.iter().find(|(d, _)| *d == dimension)?;
            let chunk = chunks.get(&(x >> 4, z >> 4))?;
            Some(self.biomes.get(chunk.biome(x, y, z)).name.clone())
        }
        fn has_dimension(&self, dimension: &str) -> bool {
            matches!(
                dimension,
                "minecraft:overworld" | "minecraft:the_nether" | "minecraft:the_end"
            )
        }
        fn check_state(&self, state: &str) -> Result<(), String> {
            crate::game::render_control::parse_state(self.registry, state)
                .map(drop)
                .map_err(|e| format!("{state}: {e}"))
        }
    }

    /// Server mods' commands as a root of the commands report
    /// (`lan::commands`): a literal per command, then its arguments in a
    /// chain, each node runnable where only optional arguments follow.
    fn command_tree<'a>(commands: impl Iterator<Item = &'a ServerCommand>) -> Value {
        let mut root = serde_json::Map::new();
        for c in commands {
            let mut next: Option<(String, Value)> = None;
            for (i, a) in c.arguments.iter().enumerate().rev() {
                let executable = c.arguments.get(i + 1).is_none_or(|b| b.optional);
                let (parser, properties) = match a.kind {
                    ArgumentKind::Word => ("brigadier:string", json!({"type": "word"})),
                    ArgumentKind::Text => ("brigadier:string", json!({"type": "greedy"})),
                    ArgumentKind::Integer((min, max)) => {
                        let mut p = serde_json::Map::new();
                        if let Some(min) = min {
                            p.insert("min".into(), min.into());
                        }
                        if let Some(max) = max {
                            p.insert("max".into(), max.into());
                        }
                        ("brigadier:integer", Value::Object(p))
                    }
                    ArgumentKind::Number => ("brigadier:double", Value::Null),
                    ArgumentKind::Boolean => ("brigadier:bool", Value::Null),
                    ArgumentKind::Player => (
                        "minecraft:entity",
                        json!({"amount": "single", "type": "players"}),
                    ),
                    ArgumentKind::BlockPos => ("minecraft:block_pos", Value::Null),
                };
                let mut node = json!({
                    "type": "argument",
                    "parser": parser,
                    "properties": properties,
                    "executable": executable,
                });
                if let Some((name, child)) = next.take() {
                    node["children"] = json!({ name: child });
                }
                next = Some((a.name.clone(), node));
            }
            let executable = c.arguments.first().is_none_or(|a| a.optional);
            let mut literal = json!({"type": "literal", "executable": executable});
            if let Some((name, child)) = next {
                literal["children"] = json!({ name: child });
            }
            root.insert(c.name.clone(), literal);
        }
        if root.is_empty() {
            return Value::Null;
        }
        json!({"type": "root", "children": root})
    }

    /// `minecraft:oak_log[axis=y]`.
    fn state_string(registry: &BlockRegistry, state: BlockStateId) -> String {
        let Some(s) = registry.state(state) else {
            return "minecraft:air".into();
        };
        if s.properties.is_empty() {
            return s.name.clone();
        }
        let props: Vec<String> = s
            .properties
            .iter()
            .map(|(k, v)| format!("{k}={v}"))
            .collect();
        format!("{}[{}]", s.name, props.join(","))
    }

    /// `UUID.toString()`.
    fn uuid_string(u: u128) -> String {
        let h = format!("{u:032x}");
        format!(
            "{}-{}-{}-{}-{}",
            &h[..8],
            &h[8..12],
            &h[12..16],
            &h[16..20],
            &h[20..]
        )
    }

    fn mode(id: i32) -> GameMode {
        match id {
            1 => GameMode::Creative,
            2 => GameMode::Adventure,
            3 => GameMode::Spectator,
            _ => GameMode::Survival,
        }
    }

    impl Game<'_> {
        /// The players on this game's server: the window's own player
        /// in-frame, then every connection's. `host` is the hub when it is
        /// out of `self.lan`.
        pub(in crate::game) fn server_players(&self, host: Option<&LanHost>) -> Vec<ServerPlayer> {
            let mut out = Vec::new();
            if self.options.execution_role.is_client()
                && self.remote.is_none()
                && let Some(p) = &self.player
            {
                out.push(ServerPlayer {
                    id: uuid_string(self.player_uuid()),
                    name: crate::game::chat::PLAYER_NAME.to_owned(),
                    x: p.position.x,
                    y: p.position.y,
                    z: p.position.z,
                    dimension: self.dim.id().to_owned(),
                    game_mode: match self.mode {
                        Mode::Survival => GameMode::Survival,
                        Mode::Creative => GameMode::Creative,
                        Mode::Adventure => GameMode::Adventure,
                        Mode::Spectator => GameMode::Spectator,
                    },
                    health: p.health.health(),
                });
            }
            let guests = host
                .or(self.lan.as_ref())
                .into_iter()
                .flat_map(|h| &h.hub.guests);
            out.extend(guests.filter(|g| g.placed).map(|g| ServerPlayer {
                id: uuid_string(g.uuid),
                name: g.name.clone(),
                x: g.position[0],
                y: g.position[1],
                z: g.position[2],
                dimension: g.dimension.clone(),
                game_mode: mode(g.game_mode),
                health: g.health,
            }));
            out
        }

        /// Whether what players do now reaches server mods: one is running
        /// and this game simulates the world.
        fn hears_players(&self) -> bool {
            self.mods.server && self.remote.is_none()
        }

        /// The tick's end: joins and leaves, the tick's events, the tick hook.
        pub(in crate::game) fn tick_server_mods(&mut self) {
            if !self.options.execution_role.is_client() {
                // A server has no frames to check its dev mods in.
                self.reload_dev_mods();
            }
            self.send_server_mod_commands();
            if !self.mods.server {
                return;
            }
            let players = self.server_players(None);
            let snapshot = self.mod_snapshot_with(players.clone());
            self.mods.mods.set_snapshot(snapshot);
            self.lend_world();
            let before = std::mem::take(&mut self.mods.players);
            for p in before
                .iter()
                .filter(|p| !players.iter().any(|q| q.id == p.id))
            {
                self.mods.mods.player_left(p);
            }
            for p in players
                .iter()
                .filter(|p| !before.iter().any(|q| q.id == p.id))
            {
                self.mods.mods.player_joined(p);
            }
            for event in std::mem::take(&mut self.mods.events) {
                let who = |w: &Who| {
                    let id = match w {
                        Who::Local => uuid_string(self.player_uuid()),
                        Who::Uuid(u) => uuid_string(*u),
                        Who::Conn(c) => {
                            let guests = self.lan.iter().flat_map(|h| &h.hub.guests);
                            let g = guests.into_iter().find(|g| g.conn == *c);
                            g.map_or_else(String::new, |g| uuid_string(g.uuid))
                        }
                    };
                    players.iter().chain(&before).find(|p| p.id == id).cloned()
                };
                match event {
                    ModEvent::Chat(w, text) => {
                        if let Some(p) = who(&w) {
                            self.mods.mods.player_chat(&p, &text);
                        }
                    }
                    ModEvent::Used {
                        who: w,
                        pos,
                        face,
                        state,
                        held,
                    } => {
                        let Some(p) = who(&w) else { continue };
                        let pos = BlockPos {
                            x: pos[0],
                            y: pos[1],
                            z: pos[2],
                        };
                        self.mods
                            .mods
                            .block_used(&p, pos, face, &state, held.as_deref());
                    }
                    ModEvent::Block {
                        who: w,
                        pos,
                        state,
                        placed,
                    } => {
                        let Some(p) = who(&w) else { continue };
                        let pos = BlockPos {
                            x: pos[0],
                            y: pos[1],
                            z: pos[2],
                        };
                        if placed {
                            self.mods.mods.block_placed(&p, pos, &state);
                        } else {
                            self.mods.mods.block_broken(&p, pos, &state);
                        }
                    }
                }
            }
            self.mods.mods.server_tick(self.ticks);
            self.return_world();
            self.mods.players = players;
            self.show_mod_output();
            self.apply_mod_block_writes();
            self.apply_mod_server_actions();
        }

        /// Players' command trees list the running server mods' commands
        /// after vanilla's, whenever they change (or a hub opens).
        fn send_server_mod_commands(&mut self) {
            let key = self.mods.mods.generation();
            let Some(host) = self.lan.as_mut() else {
                return;
            };
            if host.hub.mod_commands_key() == Some(key) {
                return;
            }
            let tree = command_tree(self.mods.mods.server_commands());
            host.hub.set_mod_commands(key, tree);
        }

        /// Lends the levels' chunks to capability `world` for the calls up to
        /// [`Game::return_world`], when a running server mod has it.
        fn lend_world(&mut self) {
            if !self.mods.world {
                return;
            }
            let mut dims = vec![(self.dim.id(), std::mem::take(&mut self.world.chunks))];
            for (dim, chunks) in self.levels.parked_chunks() {
                dims.push((dim.id(), std::mem::take(chunks)));
            }
            let registry = self.pack.assets.registry;
            let biomes = self.res.biomes().clone();
            self.mods.mods.lend_world(Box::new(LentWorld {
                registry,
                biomes,
                dims,
            }));
        }

        /// Puts back the chunks [`Game::lend_world`] lent.
        fn return_world(&mut self) {
            let Some(view) = self.mods.mods.take_world() else {
                return;
            };
            let view: Box<dyn std::any::Any> = view;
            let Ok(lent) = view.downcast::<LentWorld>() else {
                return;
            };
            let mut dims = lent.dims;
            if let Some(i) = dims.iter().position(|(d, _)| *d == self.dim.id()) {
                self.world.chunks = dims.swap_remove(i).1;
            }
            for (dim, chunks) in self.levels.parked_chunks() {
                if let Some(i) = dims.iter().position(|(d, _)| *d == dim.id()) {
                    *chunks = dims.swap_remove(i).1;
                }
            }
        }

        /// Makes the blocks server mods set in the level in place, in order,
        /// as `/setblock` does. Those of other dimensions wait for their level.
        pub(in crate::game) fn apply_mod_block_writes(&mut self) {
            if self.mods.block_writes.is_empty() {
                return;
            }
            let dim = self.dim.id();
            let (now, later): (Vec<_>, Vec<_>) = std::mem::take(&mut self.mods.block_writes)
                .into_iter()
                .partition(|(d, _)| d == dim);
            self.mods.block_writes = later;
            let registry = self.pack.assets.registry;
            for (_, b) in now {
                let state = match crate::game::render_control::parse_state(registry, &b.state) {
                    Ok(state) => state,
                    Err(e) => {
                        log::warn!("Horizon: a server mod set {}: {e}", b.state);
                        continue;
                    }
                };
                if let Err(e) = self.place_state([b.x, b.y, b.z], state, false) {
                    log::debug!(
                        "Horizon: a server mod's block at {} {} {}: {e:?}",
                        b.x,
                        b.y,
                        b.z
                    );
                }
            }
        }

        /// A player broke (or placed) `state` at `pos`: the player acting now.
        pub(in crate::game) fn mod_block_event(
            &mut self,
            pos: [i32; 3],
            state: BlockStateId,
            placed: bool,
        ) {
            if !self.hears_players() {
                return;
            }
            let who = self.lan_acting.map_or(Who::Local, Who::Conn);
            let state = self.state_string(state);
            self.mods.events.push(ModEvent::Block {
                who,
                pos,
                state,
                placed,
            });
        }

        /// A chat message a player sent.
        pub(in crate::game) fn mod_player_chat(&mut self, who: Who, text: &str) {
            if self.hears_players() {
                self.mods.events.push(ModEvent::Chat(who, text.to_owned()));
            }
        }

        /// `/line` typed by the window's own player in-frame: true when a
        /// server mod owns it.
        pub(in crate::game) fn local_server_mod_command(&mut self, line: &str) -> bool {
            if !self.hears_players() {
                return false;
            }
            let players = self.server_players(None);
            let Some(me) = players.first().cloned() else {
                return false;
            };
            let snapshot = self.mod_snapshot_with(players);
            self.mods.mods.set_snapshot(snapshot);
            self.lend_world();
            let owned = self.mods.mods.server_command(&me, line);
            self.return_world();
            self.show_mod_output();
            self.apply_mod_block_writes();
            owned
        }

        /// `/line` typed by a connection's player: true when a server mod
        /// owns it, whatever the player's permission level.
        pub(in crate::game) fn guest_server_mod_command(
            &mut self,
            host: &mut LanHost,
            conn: u32,
            line: &str,
        ) -> bool {
            if !self.hears_players() {
                return false;
            }
            let Some(g) = host.hub.guest(conn) else {
                return false;
            };
            let id = uuid_string(g.uuid);
            let players = self.server_players(Some(host));
            let Some(me) = players.iter().find(|p| p.id == id).cloned() else {
                return false;
            };
            let snapshot = self.mod_snapshot_with(players);
            self.mods.mods.set_snapshot(snapshot);
            self.lend_world();
            let owned = self.mods.mods.server_command(&me, line);
            self.return_world();
            if !owned {
                return false;
            }
            self.route_mod_output(Some(host));
            self.apply_mod_block_writes();
            true
        }

        /// Sends a server mod's line to the player with this id: the
        /// window's own chat for the local player, a system message for a
        /// connection's. `host` is the hub when it is out of `self.lan`.
        pub(in crate::game) fn tell_server_player(
            &mut self,
            host: Option<&mut LanHost>,
            id: &str,
            line: Text,
        ) {
            let local = self.options.execution_role.is_client()
                && self.remote.is_none()
                && self.player.is_some();
            if local && uuid_string(self.player_uuid()) == id {
                self.add_mod_chat_line(line);
                return;
            }
            let Some(host) = host.or(self.lan.as_mut()) else {
                return;
            };
            let to = host
                .hub
                .guests
                .iter()
                .find(|g| g.placed && uuid_string(g.uuid) == id);
            if let Some(conn) = to.map(|g| g.conn) {
                host.hub.send_to(
                    conn,
                    &C::SystemChat(play::SystemChat {
                        content: component_nbt(&line.component()),
                        overlay: false,
                    }),
                );
            }
        }

        /// Routes a server mod's output: `Tell` and `Reply` to their player,
        /// `Broadcast` to everyone and the log.
        pub(in crate::game) fn route_server_output(
            &mut self,
            mut host: Option<&mut LanHost>,
            output: Output,
        ) {
            let named = |name: &str, text: String| {
                let mut line = Text::literal(format!("[{name}] ")).with_color(text::GRAY);
                line.push(Text::literal(text));
                line
            };
            match output {
                Output::Tell { name, player, text } => {
                    self.tell_server_player(host, &player, named(&name, text));
                }
                Output::Reply {
                    player,
                    text,
                    error,
                } => {
                    let line = Text::literal(text);
                    let line = if error {
                        line.with_color(text::RED)
                    } else {
                        line
                    };
                    self.tell_server_player(host, &player, line);
                }
                Output::Broadcast { name, text } => {
                    let plain = format!("[{name}] {text}");
                    if self.options.dedicated.is_some() {
                        super::super::dedicated::log("INFO", &plain);
                    } else {
                        log::info!("{plain}");
                    }
                    for p in self.server_players(host.as_deref()) {
                        let line = named(&name, text.clone());
                        self.tell_server_player(host.as_deref_mut(), &p.id, line);
                    }
                }
                Output::SetBlocks {
                    name,
                    dimension,
                    blocks,
                } => {
                    let queued = &mut self.mods.block_writes;
                    queued.extend(blocks.into_iter().map(|b| (dimension.clone(), b)));
                    if queued.len() > MAX_QUEUED_WRITES {
                        let over = queued.len() - MAX_QUEUED_WRITES;
                        queued.drain(..over);
                        log::warn!(
                            "Horizon: mod {name} set more blocks than wait for their level: {over} dropped"
                        );
                    }
                }
                action @ (Output::ServerCommand { .. }
                | Output::TakeItems { .. }
                | Output::GiveItems { .. }
                | Output::MenuOpen { .. }
                | Output::MenuSet { .. }
                | Output::MenuClose { .. }) => self.mods.actions.push(action),
                _ => {}
            }
        }
    }

    /// A user-visible text as an SNBT string.
    fn snbt_string(text: &str) -> String {
        let mut out = String::with_capacity(text.len() + 2);
        out.push('"');
        for c in text.chars() {
            match c {
                '"' | '\\' => {
                    out.push('\\');
                    out.push(c);
                }
                '\n' => out.push_str("\\n"),
                c if c.is_control() => {}
                c => out.push(c),
            }
        }
        out.push('"');
        out
    }

    /// A menu item as the SNBT `ItemStack.CODEC` reads: the name and the lore
    /// as plain, upright text components.
    fn menu_stack_snbt(s: &MenuStack) -> String {
        let mut components = Vec::new();
        if let Some(name) = &s.name {
            components.push(format!(
                "\"minecraft:custom_name\":{{text:{},italic:0b}}",
                snbt_string(name)
            ));
        }
        if !s.lore.is_empty() {
            let lines: Vec<String> = s
                .lore
                .iter()
                .map(|l| format!("{{text:{},italic:0b}}", snbt_string(l)))
                .collect();
            components.push(format!("\"minecraft:lore\":[{}]", lines.join(",")));
        }
        format!(
            "{{id:{},count:{},components:{{{}}}}}",
            snbt_string(&s.item),
            s.count.max(1),
            components.join(",")
        )
    }

    /// A UUID the game keeps as four ints, as the one number the hub uses.
    fn uuid_of_ints(u: [i32; 4]) -> u128 {
        horizon_client::lan::playerdata::ints_uuid(u)
    }

    /// Mobs the snapshot lists, at most.
    const MOBS_LISTED: usize = 2048;
    /// How far from a player a mob is still listed.
    const MOBS_NEAR: f64 = 160.0;

    impl Game<'_> {
        /// The mobs near the players, for `entities.nearby`: gathered only
        /// while a running server mod reads them.
        pub(in crate::game) fn mod_mobs(&mut self) -> std::sync::Arc<[ServerEntity]> {
            if !self.mods.server || !self.mods.mods.wants_mobs() {
                return std::sync::Arc::from([]);
            }
            let players = self.server_players(None);
            if players.is_empty() {
                return std::sync::Arc::from([]);
            }
            struct Row {
                id: u32,
                dim: &'static str,
                kind: String,
                at: [f64; 3],
                look: (f32, f32),
                velocity: [f64; 3],
                health: f32,
                name: Option<String>,
                on_ground: bool,
                no_ai: bool,
            }
            let near = |dim: &str, at: [f64; 3]| {
                players.iter().any(|p| {
                    p.dimension == dim
                        && (p.x - at[0]).powi(2) + (p.y - at[1]).powi(2) + (p.z - at[2]).powi(2)
                            <= MOBS_NEAR * MOBS_NEAR
                })
            };
            let mut rows: Vec<Row> = Vec::new();
            let mut take = |dim: &'static str, mobs: &[horizon_client::mobs::Mob]| {
                for m in mobs.iter().filter(|m| !m.removed && m.health > 0.0) {
                    let at = [m.position.x, m.position.y, m.position.z];
                    if rows.len() >= MOBS_LISTED || !near(dim, at) {
                        continue;
                    }
                    let kind = if m.kind.id.contains(':') {
                        m.kind.id.clone()
                    } else {
                        format!("minecraft:{}", m.kind.id)
                    };
                    rows.push(Row {
                        id: m.id,
                        dim,
                        kind,
                        at,
                        look: (m.yaw, m.head_pitch),
                        velocity: [m.velocity.x, m.velocity.y, m.velocity.z],
                        health: m.health,
                        name: m.custom_name.clone(),
                        on_ground: m.on_ground,
                        no_ai: m.no_ai,
                    });
                }
            };
            take(self.dim.id(), &self.mobs);
            for dim in self.levels.parked_dims() {
                if let Some(mobs) = self.levels.parked_mobs(dim) {
                    take(dim.id(), mobs);
                }
            }
            rows.into_iter()
                .map(|r| {
                    let uuid = uuid_string(uuid_of_ints(self.uuid_for(r.id)));
                    ServerEntity {
                        id: r.id as i32,
                        uuid,
                        kind: r.kind,
                        dimension: r.dim.to_owned(),
                        x: r.at[0],
                        y: r.at[1],
                        z: r.at[2],
                        yaw: r.look.0,
                        pitch: r.look.1,
                        vx: r.velocity[0],
                        vy: r.velocity[1],
                        vz: r.velocity[2],
                        health: r.health,
                        name: r.name,
                        on_ground: r.on_ground,
                        no_ai: r.no_ai,
                    }
                })
                .collect()
        }

        /// The items each player carries, for `items`: gathered only while a
        /// running server mod uses them.
        pub(in crate::game) fn mod_carried(&mut self) -> std::sync::Arc<[Carried]> {
            if !self.mods.server || !self.mods.mods.wants_carried() {
                return std::sync::Arc::from([]);
            }
            let sizes = self.mod_stack_sizes();
            let max = |item: &str| sizes.get(item).copied().unwrap_or(64).max(1);
            let Some(host) = self.lan.as_ref() else {
                return std::sync::Arc::from([]);
            };
            host.hub
                .guests
                .iter()
                .filter(|g| g.placed && !g.dead)
                .map(|g| {
                    let mut c = Carried {
                        player: uuid_string(g.uuid),
                        ..Carried::default()
                    };
                    let mut inventory = g.inventory.clone();
                    inventory.resize(36, None);
                    c.empty = inventory.iter().filter(|s| s.is_none()).count() as u32;
                    for s in inventory.iter().chain(std::iter::once(&g.offhand)).flatten() {
                        if !crate::game::native_server::plain(s) {
                            continue;
                        }
                        let item = s.item.to_string();
                        match c.counts.iter_mut().find(|(i, _)| *i == item) {
                            Some((_, n)) => *n += s.count,
                            None => c.counts.push((item.clone(), s.count)),
                        }
                        let room = max(&item).saturating_sub(s.count);
                        if room > 0 {
                            match c.room.iter_mut().find(|(i, _)| *i == item) {
                                Some((_, n)) => *n += room,
                                None => c.room.push((item, room)),
                            }
                        }
                    }
                    c
                })
                .collect()
        }

        /// The items that stack to other than 64, once a mod gives items.
        pub(in crate::game) fn mod_stack_sizes(
            &mut self,
        ) -> std::sync::Arc<std::collections::HashMap<String, u32>> {
            if !self.mods.server || !self.mods.mods.wants_carried() {
                return Default::default();
            }
            if self.mods.stack_sizes.is_none() {
                let sizes = self
                    .res
                    .items()
                    .items
                    .iter()
                    .filter(|(_, i)| i.max_stack != 64)
                    .map(|(id, i)| (id.to_string(), i.max_stack))
                    .collect();
                self.mods.stack_sizes = Some(std::sync::Arc::new(sizes));
            }
            self.mods.stack_sizes.clone().unwrap_or_default()
        }

        /// A right click on a block with the main hand: the acting player's.
        pub(in crate::game) fn mod_block_used(
            &mut self,
            pos: [i32; 3],
            face: [i32; 3],
            held: Option<&str>,
        ) {
            if !self.hears_players() || !self.mods.mods.wants_block_uses() {
                return;
            }
            let who = self.lan_acting.map_or(Who::Local, Who::Conn);
            let block = self.world.block(pos[0], pos[1], pos[2]);
            let state = self.state_string(block);
            self.mods.events.push(ModEvent::Used {
                who,
                pos,
                face: super::face_name(face),
                state,
                held: held.map(str::to_owned),
            });
        }

        /// A click on a menu or its closing, told to the server mod that
        /// opened it, with the hub back in `self.lan`.
        pub(in crate::game) fn mod_menu_event(&mut self, event: NativeMenuEvent) {
            if !self.hears_players() {
                return;
            }
            let (uuid, window) = match event {
                NativeMenuEvent::Click { uuid, window, .. }
                | NativeMenuEvent::Closed { uuid, window } => (uuid, window),
            };
            let id = uuid_string(uuid);
            let Some((mod_id, size, open)) = self.mods.menu_owner.get(&id).cloned() else {
                return;
            };
            // An old menu's click or closing, after another opened.
            if window != open {
                return;
            }
            let players = self.server_players(None);
            let Some(me) = players.iter().find(|p| p.id == id).cloned() else {
                self.mods.menu_owner.remove(&id);
                return;
            };
            let snapshot = self.mod_snapshot_with(players);
            self.mods.mods.set_snapshot(snapshot);
            self.lend_world();
            match event {
                NativeMenuEvent::Click {
                    slot, button, mode, ..
                } => {
                    let inventory =
                        crate::game::native_menus::native_menu_inventory_slot(size, slot).map(|i| i as u32);
                    self.mods.mods.menu_clicked(
                        &mod_id,
                        &me,
                        slot,
                        inventory,
                        button.clamp(0, 255) as u8,
                        mode == 1,
                    );
                }
                NativeMenuEvent::Closed { .. } => {
                    self.mods.menu_owner.remove(&id);
                    self.mods.mods.menu_closed(&mod_id, &me);
                }
            }
            self.return_world();
            self.show_mod_output();
            self.apply_mod_server_actions();
        }

        /// An item of a mod's menu as the game's stack, or None for an item
        /// the game does not know.
        fn menu_item(&self, s: &MenuStack) -> Option<ItemStack> {
            self.res.items().get(s.item.as_str())?;
            horizon_client::item_data::parse_stack(&menu_stack_snbt(s))
                .ok()
                .flatten()
        }

        fn menu_items(&self, mod_id: &str, slots: &[Option<MenuStack>]) -> Vec<Option<ItemStack>> {
            slots
                .iter()
                .map(|slot| {
                    let s = slot.as_ref()?;
                    let stack = self.menu_item(s);
                    if stack.is_none() {
                        log::warn!("Horizon: mod {mod_id}'s menu item {} is unknown", s.item);
                    }
                    stack
                })
                .collect()
        }

        /// A guest's items by UUID, for a change made now.
        fn with_guest_items<R>(
            &mut self,
            player: &str,
            f: impl FnOnce(&mut Vec<Option<ItemStack>>, &mut Option<ItemStack>, usize) -> R,
        ) -> Option<R> {
            let acting = self.lan_acting;
            let host = self.lan.as_mut()?;
            let g = host
                .hub
                .guests
                .iter_mut()
                .find(|g| g.placed && !g.dead && uuid_string(g.uuid) == player)?;
            if acting == Some(g.conn) {
                return None;
            }
            g.inventory.resize(36, None);
            let selected = g.selected.min(35);
            Some(f(&mut g.inventory, &mut g.offhand, selected))
        }

        /// What server mods asked for beyond blocks, made now in the order
        /// asked: the commands, the items, the menus. What a command or a
        /// click they run makes mods ask for is made after, a few rounds at
        /// most.
        pub(in crate::game) fn apply_mod_server_actions(&mut self) {
            for _ in 0..4 {
                let actions = std::mem::take(&mut self.mods.actions);
                if actions.is_empty() {
                    return;
                }
                for action in actions {
                    self.apply_mod_server_action(action);
                }
            }
            if !self.mods.actions.is_empty() {
                log::warn!(
                    "Horizon: server mods keep asking for more: {} dropped",
                    self.mods.actions.len()
                );
                self.mods.actions.clear();
            }
        }

        fn apply_mod_server_action(&mut self, action: Output) {
            use crate::game::native_server::{add_to, slots, take_from};
            match action {
                Output::ServerCommand {
                    mod_id,
                    player,
                    level,
                    line,
                } => self.run_mod_command(&mod_id, &player, level, &line),
                Output::TakeItems {
                    mod_id,
                    player,
                    item,
                    count,
                } => {
                    let took = self.with_guest_items(&player, |inventory, offhand, selected| {
                        take_from(slots(inventory, offhand), selected, &item, count)
                    });
                    if took != Some(count) {
                        log::warn!(
                            "Horizon: mod {mod_id} took {took:?} of {count} {item} from {player}"
                        );
                    }
                }
                Output::GiveItems {
                    mod_id,
                    player,
                    item,
                    count,
                } => {
                    let Some(max) = self.res.items().get(item.as_str()).map(|i| i.max_stack) else {
                        log::warn!("Horizon: mod {mod_id} gave {item}, which the game does not know");
                        return;
                    };
                    let gave = self.with_guest_items(&player, |inventory, offhand, selected| {
                        add_to(slots(inventory, offhand), selected, &item, max.max(1), count)
                    });
                    if gave != Some(count) {
                        log::warn!(
                            "Horizon: mod {mod_id} gave {gave:?} of {count} {item} to {player}"
                        );
                    }
                }
                Output::MenuOpen {
                    mod_id,
                    player,
                    title,
                    rows,
                    slots,
                } => {
                    let items = self.menu_items(&mod_id, &slots);
                    let Some(uuid) = self.guest_uuid(&player) else {
                        return;
                    };
                    let window = self.native_open_menu(uuid, rows, Text::literal(title), items);
                    match window {
                        Some(w) => {
                            self.mods
                                .menu_owner
                                .insert(player, (mod_id, usize::from(rows) * 9, w));
                        }
                        None => log::warn!("Horizon: mod {mod_id}'s menu did not open for {player}"),
                    }
                }
                Output::MenuSet {
                    mod_id,
                    player,
                    slots,
                } => {
                    if self
                        .mods
                        .menu_owner
                        .get(&player)
                        .is_some_and(|(owner, _, _)| *owner == mod_id)
                        && let Some(uuid) = self.guest_uuid(&player)
                    {
                        let items = self.menu_items(&mod_id, &slots);
                        self.native_set_menu_items(uuid, items);
                    }
                }
                Output::MenuClose { mod_id, player } => {
                    if self
                        .mods
                        .menu_owner
                        .get(&player)
                        .is_some_and(|(owner, _, _)| *owner == mod_id)
                        && let Some(uuid) = self.guest_uuid(&player)
                    {
                        self.native_close_menu(uuid);
                    }
                }
                _ => {}
            }
        }

        /// The UUID of the guest with this UUID text, when they are here.
        fn guest_uuid(&self, player: &str) -> Option<u128> {
            let host = self.lan.as_ref()?;
            host.hub
                .guests
                .iter()
                .find(|g| g.placed && !g.dead && uuid_string(g.uuid) == player)
                .map(|g| g.uuid)
        }

        /// One queued command, quietly, as the player with operator `level`.
        fn run_mod_command(&mut self, mod_id: &str, player: &str, level: u8, line: &str) {
            let guest = self.lan.as_ref().and_then(|h| {
                let g = h
                    .hub
                    .guests
                    .iter()
                    .find(|g| g.placed && !g.dead && uuid_string(g.uuid) == player)?;
                Some((g.conn, h.hub.config.integrated))
            });
            // A command carrying a chat message would need the player's
            // signature: refused, as `command.run-quiet` refuses it.
            let ok = if !self.signable_arguments(level, line).is_empty() {
                false
            } else if let Some((conn, integrated)) = guest {
                self.run_guest_command(crate::game::lan_actions::GuestCommand {
                    conn,
                    command: line.to_owned(),
                    permission: level,
                    integrated,
                    quiet: true,
                })
            } else if self.options.execution_role.is_client()
                && self.remote.is_none()
                && self.player.is_some()
                && uuid_string(self.player_uuid()) == player
            {
                let before = std::mem::replace(&mut self.ui.registries.permission, level);
                let ok = self.run_command_quietly(line);
                self.ui.registries.permission = before;
                ok
            } else {
                false
            };
            if !ok {
                log::warn!("Horizon: mod {mod_id}: /{line} was refused or failed for {player}");
            }
        }
    }

    #[cfg(test)]
    mod tests {
        use super::*;
        use horizon_client::{item_data::parse_stack, item_tooltip::lore_texts};

        fn menu(name: Option<&str>, lore: &[&str]) -> MenuStack {
            MenuStack {
                item: "minecraft:emerald".into(),
                count: 3,
                name: name.map(str::to_owned),
                lore: lore.iter().map(|l| (*l).to_owned()).collect(),
            }
        }

        #[test]
        fn a_menu_item_keeps_its_name_and_lore_as_text() {
            let s = menu(Some("Say \"hi\" \\ now"), &["one", "two: 2"]);
            let stack = parse_stack(&menu_stack_snbt(&s)).unwrap().unwrap();
            assert_eq!(&*stack.item, "minecraft:emerald");
            assert_eq!(stack.count, 3);
            assert_eq!(stack.custom_name().as_deref(), Some("Say \"hi\" \\ now"));
            let lore: Vec<String> = lore_texts(&stack).iter().map(|t| t.plain()).collect();
            assert_eq!(lore, ["one", "two: 2"]);
        }

        #[test]
        fn a_plain_menu_item_has_no_components() {
            let stack = parse_stack(&menu_stack_snbt(&menu(None, &[]))).unwrap().unwrap();
            assert_eq!(stack.custom_name(), None);
            assert!(lore_texts(&stack).is_empty());
        }

        #[test]
        fn control_characters_are_dropped_from_text() {
            assert_eq!(snbt_string("a\u{7}b\nc"), "\"ab\\nc\"");
        }

        #[test]
        fn faces_are_named_for_block_used() {
            let faces = [
                ([0, 1, 0], "up"),
                ([0, -1, 0], "down"),
                ([0, 0, -1], "north"),
                ([0, 0, 1], "south"),
                ([-1, 0, 0], "west"),
                ([1, 0, 0], "east"),
            ];
            for (face, name) in faces {
                assert_eq!(crate::game::server_mods::face_name(face), name);
            }
        }
    }
}
