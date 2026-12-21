// game-module-cfg: feature = "mods"
//! Capability `game-read`'s player and world reads of API level 24 (stacks with their wear, the
//! bars, the camera, the world, blocks, the player list) and the actions `chat.send` and
//! `input`'s presses, uses, drops and screenshots ask for.
use super::{Game, Screen};
use horizon_client::chunk_map::ChunkMap;
use horizon_mods::{ModGameMode, ModStack, ModStatus, ModTabEntry, ModWorldInfo, WorldView};
use horizon_world::registry::BlockRegistry;
use std::sync::Arc;
use winit::keyboard::KeyCode;

/// The client's chunks of the player's dimension, lent to `game.block` for a call.
struct LentChunks {
    registry: &'static BlockRegistry,
    dimension: &'static str,
    chunks: ChunkMap,
}

impl WorldView for LentChunks {
    fn block(&self, dimension: &str, x: i32, y: i32, z: i32) -> Option<String> {
        if dimension != self.dimension {
            return None;
        }
        let chunk = self.chunks.get(&(x >> 4, z >> 4))?;
        let state = chunk.block(x & 15, y, z & 15);
        let s = self.registry.state(state)?;
        if s.properties.is_empty() {
            return Some(s.name.clone());
        }
        let props: Vec<String> = s.properties.iter().map(|(k, v)| format!("{k}={v}")).collect();
        Some(format!("{}[{}]", s.name, props.join(",")))
    }
    fn biome(&self, _dimension: &str, _x: i32, _y: i32, _z: i32) -> Option<String> {
        None
    }
    fn has_dimension(&self, dimension: &str) -> bool {
        dimension == self.dimension
    }
    fn check_state(&self, _state: &str) -> Result<(), String> {
        Err("the client's chunks are read only".into())
    }
}

/// `UUID.toString()`.
fn uuid_string(u: u128) -> String {
    let h = format!("{u:032x}");
    format!("{}-{}-{}-{}-{}", &h[..8], &h[8..12], &h[12..16], &h[16..20], &h[20..])
}

fn mode_of(id: i32) -> ModGameMode {
    match id {
        1 => ModGameMode::Creative,
        2 => ModGameMode::Adventure,
        3 => ModGameMode::Spectator,
        _ => ModGameMode::Survival,
    }
}

/// The key each mapping `input.press` holds is read as.
fn pressed_key(mapping: &str) -> Option<KeyCode> {
    Some(match mapping {
        "key.forward" => KeyCode::KeyW,
        "key.left" => KeyCode::KeyA,
        "key.back" => KeyCode::KeyS,
        "key.right" => KeyCode::KeyD,
        "key.jump" => KeyCode::Space,
        "key.sneak" => KeyCode::ShiftLeft,
        "key.sprint" => KeyCode::ControlLeft,
        _ => return None,
    })
}

impl Game<'_> {
    /// Lends the client's chunks to `game.block` for the mods' calls up to
    /// [`Game::return_mod_chunks`], when a running mod reads blocks.
    pub(super) fn lend_mod_chunks(&mut self) {
        if !self.pmods.mods.wants_blocks() || self.player.is_none() {
            return;
        }
        let chunks = std::mem::take(&mut self.world.chunks);
        self.pmods.mods.lend_world(Box::new(LentChunks {
            registry: self.pack.assets.registry,
            dimension: self.dim.id(),
            chunks,
        }));
    }
    /// Puts back the chunks [`Game::lend_mod_chunks`] lent.
    pub(super) fn return_mod_chunks(&mut self) {
        let Some(view) = self.pmods.mods.take_world() else {
            return;
        };
        let view: Box<dyn std::any::Any> = view;
        if let Ok(lent) = view.downcast::<LentChunks>() {
            self.world.chunks = lent.chunks;
        }
    }
    /// `game.stacks`.
    pub(super) fn mod_stacks(&self) -> Arc<[ModStack]> {
        let stacks = self.inventory.iter().take(36).enumerate().map(|(i, s)| (i as u32, s.as_ref()));
        let armor = self.armor.iter().enumerate().map(|(i, s)| (36 + i as u32, s.as_ref()));
        stacks
            .chain(armor)
            .chain(std::iter::once((40, self.offhand.as_ref())))
            .filter_map(|(slot, s)| {
                let s = s?;
                let data = s.data();
                Some(ModStack {
                    slot,
                    id: s.item.to_string(),
                    count: s.count,
                    damage: s.damage,
                    max_damage: self.items().get(&s.item).map_or(0, |i| i.max_damage as u32),
                    name: data.and_then(|d| d.custom_name_plain()),
                    enchanted: data.is_some_and(|d| !d.enchantments.is_empty()),
                })
            })
            .collect()
    }
    /// `game.status`.
    pub(super) fn pr_mod_status(&mut self) -> Option<ModStatus> {
        let mode = match self.mode {
            horizon_client::command::args::GameMode::Survival => ModGameMode::Survival,
            horizon_client::command::args::GameMode::Creative => ModGameMode::Creative,
            horizon_client::command::args::GameMode::Adventure => ModGameMode::Adventure,
            horizon_client::command::args::GameMode::Spectator => ModGameMode::Spectator,
        };
        let (level, progress) = (self.experience.level, self.experience.progress);
        let sleeping = self.sleeping.is_some();
        let p = self.player.as_mut()?;
        Some(ModStatus {
            health: p.health.health(),
            max_health: p.attribute("minecraft:max_health").unwrap_or(20.0) as f32,
            absorption: p.health.absorption(),
            food: p.health.food.food.max(0) as u32,
            saturation: p.health.food.saturation,
            air: p.air,
            max_air: 300,
            armor: p.attribute("minecraft:armor").unwrap_or(0.0).max(0.0) as u32,
            xp_level: level.max(0) as u32,
            xp_progress: progress,
            mode,
            on_ground: p.ground.on_ground,
            sneaking: p.local_crouching,
            sprinting: p.sprinting,
            swimming: p.swimming,
            flying: p.flying,
            gliding: p.fall_flying,
            in_water: p.fluids.was_touching_water,
            in_lava: p.is_in_lava(),
            on_fire: p.fire_ticks > 0,
            sleeping,
            velocity_x: f64::from(p.velocity.x),
            velocity_y: f64::from(p.velocity.y),
            velocity_z: f64::from(p.velocity.z),
            fall_distance: p.fall_distance as f32,
        })
    }
    /// `game.world-info`.
    pub(super) fn mod_world_info(&self) -> Option<ModWorldInfo> {
        self.player.as_ref()?;
        let (rain, thunder) = self.world.weather.levels(1.0);
        Some(ModWorldInfo {
            dimension: self.dim.id().to_owned(),
            raining: rain > 0.2,
            thundering: thunder > 0.9,
            hardcore: self.level.hardcore,
            multiplayer: self.remote.is_some() && self.integrated.is_none(),
            server: self.server_address().map(str::to_owned),
        })
    }
    /// `game.tab-list`, only while a running mod reads it.
    pub(super) fn mod_tab_list(&self) -> Arc<[ModTabEntry]> {
        if !self.pmods.mods.wants_tab_list() {
            return Arc::from([]);
        }
        self.remote_tab_entries()
            .into_iter()
            .map(|(name, uuid, ping, mode)| ModTabEntry { name, uuid: uuid_string(uuid), ping, mode: mode_of(mode) })
            .collect()
    }
    /// `chat.send`: as the chat screen sends what was typed.
    pub(super) fn mod_say(&mut self, text: &str) {
        if self.player.is_none() {
            log::debug!("chat.send: skipped without a player");
            return;
        }
        self.handle_chat_input(text);
    }
    /// `input.press`: the mapping's key held or let go, as the keyboard holds it.
    pub(super) fn mod_press(&mut self, mapping: &str, down: bool) {
        let Some(key) = pressed_key(mapping) else { return };
        if down {
            if self.screen == Screen::Playing && self.player.is_some() {
                self.keys.insert(key);
                if !self.pmods.held_keys.contains(&key) {
                    self.pmods.held_keys.push(key);
                }
            }
        } else if let Some(i) = self.pmods.held_keys.iter().position(|k| *k == key) {
            self.pmods.held_keys.swap_remove(i);
            self.keys.remove(&key);
        }
    }
    /// Lets go of every key mods hold: a screen opened, or the mods restarted.
    pub(super) fn release_mod_keys(&mut self) {
        for key in std::mem::take(&mut self.pmods.held_keys) {
            self.keys.remove(&key);
        }
    }
    /// `input.use-item`: one click of the use button.
    pub(super) fn mod_use_item(&mut self) {
        if self.player.is_none() || self.screen != Screen::Playing || self.mod_screen_kind() != 0 {
            log::debug!("input.use-item: skipped");
            return;
        }
        if self.remote.is_some() {
            self.remote_press_use();
        } else if self.using.is_none() {
            if let Err(e) = self.use_with_hand() {
                log::warn!("input.use-item: {e}");
            }
            self.use_delay = 4;
        }
    }
    /// `input.drop-item`: Q, or Ctrl+Q.
    pub(super) fn mod_drop_item(&mut self, all: bool) {
        if self.player.is_none() || self.screen != Screen::Playing || self.spectator() {
            log::debug!("input.drop-item: skipped");
            return;
        }
        self.drop_held(all);
    }
}
