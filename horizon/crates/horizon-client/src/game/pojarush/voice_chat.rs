//! Voice Chat: the Simple Voice Chat client engine (`horizon-voice-chat`, by
//! JKearnsl, MIT) joined to the game: the server's `voicechat:` payloads, the
//! tick, the keys, the menu screen and the HUD. It is all at rest until the Voice Chat mod
//! (`mods/pojarush-voicechat`) is installed and on: a phone's sandbox gives a mod no microphone
//! and no sockets, so the game keeps the engine and the mod is what brings it in.
use super::{Game, Screen};
use horizon_client::mod_list::{NativePage, NativeSetting, NativeSettingValue};
use horizon_client::{extras::Corner, extras_hud::Corners, hud::HudBatch, keybinds};
use horizon_protocol::packets::{configuration::CustomPayload, play::Serverbound as S};
use horizon_voice_chat::engine::{self as vc, Key, World, mix::Listener, ui::Draw};
use std::{
    collections::HashSet,
    time::{Duration, Instant},
};
use winit::{
    event::{ElementState, KeyEvent},
    keyboard::{KeyCode, PhysicalKey},
};

/// What its settings and pictures are kept under.
const ID: &str = vc::ID;
/// The mod that turns it on.
const PACKAGE: &str = "pojarush_voicechat";
const LOCAL: &str = "local";
const MICROPHONE_ASK: Duration = Duration::from_secs(20);

#[derive(Default)]
pub(super) struct VoiceChat {
    held: HashSet<String>,
    from_pause: bool,
    started: bool,
    asked_microphone: Option<Instant>,
}

impl Game<'_> {
    fn voice_key(&self, name: &str) -> String {
        let default = vc::HOTKEYS
            .iter()
            .find(|h| h.0 == name)
            .map_or("key.keyboard.unknown", |h| h.2);
        // Keys chosen while it was part of the game are kept under its old name.
        self.native_mod_key(PACKAGE, name, &self.native_mod_key(ID, name, default))
    }
    /// The Voice Chat mod is installed and on.
    fn voice_chat_on(&self) -> bool {
        let mods = &self.settings.mods;
        self.native_window()
            && mods.installed.iter().position(|m| m.id == PACKAGE).is_some_and(|i| mods.is_on(i))
    }
    fn voice_chat_ready(&self) -> bool {
        self.voice_chat_on()
            && self
                .remote
                .as_ref()
                .is_some_and(|r| r.is_joined() && r.session.address != LOCAL)
    }
    pub(super) fn voice_chat_tick(&mut self) {
        if !self.voice_chat_on() {
            if std::mem::take(&mut self.voice_chat.started) {
                vc::tick(None, &|_| None);
            }
            return;
        }
        if !self.voice_chat.started {
            self.voice_chat.started = true;
            horizon_voice_chat::install_sound_card();
            if cfg!(target_os = "android") && self.native_setting(ID, "mode").is_none() {
                self.native_set_setting(ID, "mode", "voice");
            }
        }
        vc::set_language(&self.settings.language);
        let done = match self
            .remote
            .as_ref()
            .filter(|r| r.is_joined() && r.session.address != LOCAL)
        {
            Some(r) => {
                let address = r.session.address.clone();
                let players: Vec<(u128, [f64; 3])> = r
                    .level_player_ids()
                    .filter_map(|(id, uuid)| {
                        let id = u32::try_from(id).ok()?;
                        let mob = self.mobs.iter().find(|m| m.id == id)?;
                        Some((
                            uuid,
                            [
                                mob.position.x,
                                mob.position.y + vc::EYE_HEIGHT,
                                mob.position.z,
                            ],
                        ))
                    })
                    .collect();
                let listener = self.native_player().map(|p| Listener {
                    eye: [p.x, p.y + vc::EYE_HEIGHT, p.z],
                    yaw: p.yaw,
                });
                let world = World {
                    address: &address,
                    listener,
                    players,
                    redirect: horizon_protocol::server_redirect,
                };
                let get = |key: &str| self.native_setting(ID, key);
                vc::tick(Some(world), &get)
            }
            None => vc::tick(None, &|_| None),
        };
        for (channel, data) in done.payloads {
            self.send(S::CustomPayload(CustomPayload { channel, data }));
        }
        for line in done.chat {
            self.native_chat(&line);
        }
        for (key, value) in done.store {
            self.native_set_setting(ID, &key, &value);
        }
        let open = self.screen == Screen::Voice;
        vc::menu_sync(open);
        if open && vc::menu_take_close() {
            self.close_voice_menu();
        }
        if vc::take_ui_click() {
            self.audio.play_button_click();
        }
        if self.voice_chat_ready() {
            let held = |game: &Self, name: &str| game.voice_chat.held.contains(&game.voice_key(name));
            vc::key(Key::PushToTalk, held(self, vc::KEY_PTT));
            vc::key(Key::Whisper, held(self, vc::KEY_WHISPER));
            self.voice_chat_microphone();
        }
    }
    fn voice_chat_microphone(&mut self) {
        if !cfg!(target_os = "android") || !vc::wants_microphone() {
            return;
        }
        let due = self
            .voice_chat
            .asked_microphone
            .is_none_or(|at| at.elapsed() >= MICROPHONE_ASK);
        if !due {
            return;
        }
        self.voice_chat.asked_microphone = Some(Instant::now());
        if let Some(home) = std::env::var_os("HORIZON_HOME") {
            let _ = std::fs::write(std::path::Path::new(&home).join("voice-chat-mic"), b"1");
        }
    }
    pub(super) fn voice_chat_payload(&mut self, channel: &str, data: &[u8]) {
        if self.voice_chat_on() {
            vc::payload(channel, data);
        }
    }
    pub(super) fn voice_chat_key(&mut self, key: &str, pressed: bool) {
        if pressed {
            self.voice_chat.held.insert(key.to_owned());
        } else {
            self.voice_chat.held.remove(key);
        }
        if !pressed || !self.native_playing() || !self.voice_chat_ready() {
            return;
        }
        if key == self.voice_key(vc::KEY_MENU) {
            self.open_voice_menu(false);
        } else if key == self.voice_key(vc::KEY_MUTE) {
            vc::key(Key::Mute, true);
        } else if key == self.voice_key(vc::KEY_DISABLE) {
            vc::key(Key::Disable, true);
        }
    }
    fn open_voice_menu(&mut self, from_pause: bool) {
        let key = self.voice_key(vc::KEY_MENU);
        vc::menu_open(vc::key_char(&key));
        self.voice_chat.from_pause = from_pause;
        self.screen = Screen::Voice;
        self.capture(false);
    }
    pub(super) fn close_voice_menu(&mut self) {
        vc::menu_sync(false);
        if self.voice_chat.from_pause {
            self.screen = Screen::Paused;
        } else {
            self.screen = Screen::Playing;
            self.capture(true);
        }
    }
    /// The Mods page of the Voice Chat mod: its keys and its settings, each a button that steps
    /// its value.
    pub(super) fn voice_chat_page(&mut self) {
        if !self.voice_chat_on() {
            return;
        }
        let page = NativePage {
            mappings: vc::HOTKEYS
                .iter()
                .map(|(name, what, default)| horizon_client::mod_list::KeyMapping {
                    id: (*name).to_owned(),
                    label: vc::i18n::game_translation(what).unwrap_or_else(|| (*what).to_owned()),
                    key: (*default).to_owned(),
                    modifiers: 0,
                    context: horizon_client::mod_list::KeyConflictContext::InGame,
                    category: vc::NAME.to_owned(),
                })
                .collect(),
            settings: voice_chat_settings(),
        };
        if let Some(row) = self.settings.mods.installed.iter_mut().find(|m| m.id == PACKAGE) {
            row.native = Some(page);
        }
    }
    /// Setting `j` of the Mods page row `i` was clicked: Voice Chat's buttons step their value.
    /// False when the row isn't Voice Chat's.
    pub(super) fn voice_chat_setting_event(&mut self, i: usize, j: usize) -> bool {
        if self.settings.mods.installed.get(i).is_none_or(|m| m.id != PACKAGE) {
            return false;
        }
        vc::settings_click(j);
        self.voice_chat_settings_refresh(i);
        true
    }
    /// Voice Chat's page opened or changed: its buttons' labels read again. False when the row
    /// isn't Voice Chat's.
    pub(super) fn voice_chat_settings_refresh(&mut self, i: usize) -> bool {
        let Some(row) = self.settings.mods.installed.get_mut(i).filter(|m| m.id == PACKAGE) else {
            return false;
        };
        if let Some(page) = row.native.as_mut() {
            page.settings = voice_chat_settings();
        }
        true
    }
    pub(super) fn draw_voice_screen(&mut self, batch: &mut HudBatch) {
        if vc::menu_take_close() {
            self.close_voice_menu();
            return;
        }
        let (width, height) = self.gui_size();
        let hotkeys = vc::HOTKEYS
            .iter()
            .map(|(name, what, _)| {
                (
                    vc::i18n::game_translation(what).unwrap_or_else(|| (*what).to_owned()),
                    vc::key_label(&self.voice_key(name)),
                )
            })
            .collect();
        let commands = {
            let measure = |text: &str| HudBatch::text_width(&self.gui.atlas, text);
            vc::menu_draw(
                [width, height],
                [self.cursor.input().0, self.cursor.input().1],
                &measure,
                hotkeys,
            )
        };
        for command in commands {
            match command {
                Draw::Fill(rect, argb) => self.native_fill(batch, rect, argb),
                Draw::Text(text, at, rgb, shadow) => self.native_text(batch, &text, at, 0xFF00_0000 | rgb, shadow),
                Draw::Sprite { name, src, dst } => {
                    self.native_sprite(batch, name, src, dst, None);
                }
            }
        }
    }
    pub(super) fn voice_screen_click(&mut self) {
        vc::menu_click([self.cursor.input().0, self.cursor.input().1]);
    }
    pub(super) fn voice_screen_drag(&mut self) {
        vc::menu_drag([self.cursor.input().0, self.cursor.input().1]);
    }
    pub(super) fn voice_screen_release(&mut self) {
        vc::menu_release();
    }
    pub(super) fn voice_screen_scroll(&mut self, delta: f32) {
        vc::menu_scroll(f64::from(delta));
    }
    pub(super) fn voice_screen_key(&mut self, event: &KeyEvent) {
        let PhysicalKey::Code(code) = event.physical_key else {
            return;
        };
        let pressed = event.state == ElementState::Pressed;
        let Some(name) = keybinds::key_name(code) else {
            return;
        };
        if !event.repeat {
            if pressed {
                self.voice_chat.held.insert(name.to_owned());
            } else {
                self.voice_chat.held.remove(name);
            }
        }
        if !pressed {
            return;
        }
        let shift = self.keys.raw(&KeyCode::ShiftLeft);
        let menu = self.voice_key(vc::KEY_MENU);
        vc::menu_key(name, shift, &menu);
        if let Some(text) = &event.text {
            for c in text.chars().filter(|c| !c.is_control()) {
                vc::menu_char(c);
            }
        }
    }
    pub(super) fn voice_chat_hud(&mut self, batch: &mut HudBatch, corners: &mut Corners) {
        if !self.voice_chat_ready() {
            return;
        }
        if self.native_corner_shown(Corner::TopLeft) {
            self.voice_chat_roster(batch, corners);
        }
        if !self.native_corner_shown(Corner::BottomLeft) {
            return;
        }
        for line in vc::hud() {
            let icon = line
                .icon
                .filter(|name| self.gui.atlas.sprites.contains_key(*name));
            let icon_w = if icon.is_some() { 12.0 } else { 0.0 };
            let w = icon_w + HudBatch::text_width(&self.gui.atlas, &line.text) + 4.0;
            let (x, y) = corners.place(Corner::BottomLeft, w, 12.0);
            self.native_fill(batch, [x, y, w, 12.0], 0x9000_0000);
            if let Some(name) = icon {
                self.native_sprite(
                    batch,
                    name,
                    [0.0, 0.0, 16.0, 16.0],
                    [x + 1.0, y + 1.0, 10.0, 10.0],
                    None,
                );
            }
            self.native_text(
                batch,
                &line.text,
                [x + icon_w + 2.0, y + 2.0],
                line.rgb | 0xFF00_0000,
                true,
            );
        }
    }
    fn voice_chat_roster(&mut self, batch: &mut HudBatch, corners: &mut Corners) {
        if let Some(group) = vc::hud_group() {
            let icon = group
                .icon
                .filter(|name| self.gui.atlas.sprites.contains_key(*name));
            let icon_w = if icon.is_some() { 12.0 } else { 0.0 };
            let w = icon_w + HudBatch::text_width(&self.gui.atlas, &group.text) + 4.0;
            let (x, y) = corners.place(Corner::TopLeft, w, 12.0);
            self.native_fill(batch, [x, y, w, 12.0], 0x9000_0000);
            if let Some(name) = icon {
                self.native_sprite(
                    batch,
                    name,
                    [0.0, 0.0, 16.0, 16.0],
                    [x + 1.0, y + 1.0, 10.0, 10.0],
                    None,
                );
            }
            self.native_text(
                batch,
                &group.text,
                [x + icon_w + 2.0, y + 2.0],
                group.rgb | 0xFF00_0000,
                true,
            );
        }
        let mute_badge = self
            .gui
            .atlas
            .sprites
            .contains_key("voice_chat:gui/icon_mute");
        let max_heads = (batch.height / 32.0).floor().max(3.0) as usize;
        let heads = vc::hud_heads(max_heads);
        if heads.is_empty() {
            return;
        }
        let mut tab_skins = self
            .remote_tab_players()
            .map(|(players, _, _)| {
                players
                    .into_iter()
                    .map(|p| (p.uuid, p.skin))
                    .collect::<std::collections::HashMap<_, _>>()
            })
            .unwrap_or_default();
        for head in heads {
            let w = HudBatch::text_width(&self.gui.atlas, &head.name) + 24.0;
            let (x, y) = corners.place(Corner::TopLeft, w, 16.0);
            self.native_fill(batch, [x, y, w, 16.0], 0x7000_0000);
            let own = self.remote.as_ref().is_some_and(|r| r.profile() == head.uuid);
            let skin = if own {
                self.player_model.as_ref().and_then(|m| m.skin.clone())
            } else {
                tab_skins.remove(&head.uuid).or_else(|| {
                    self.remote
                        .as_ref()
                        .and_then(|r| r.player_entity(head.uuid))
                        .and_then(|id| self.mobs.iter().find(|m| m.id == id))
                        .and_then(|m| m.skin.clone())
                })
            }
            .unwrap_or_else(|| horizon_client::tab_list::default_skin(head.uuid).to_owned());
            let skin = self.face_skin(head.uuid, &skin);
            if let Some(base) = self.gui.atlas.sprites.get(&skin).copied() {
                let du = (base.u1 - base.u0) / 64.0;
                let dv = (base.v1 - base.v0) / 64.0;
                for u in [8.0, 40.0] {
                    let mut face = base;
                    face.u0 = base.u0 + u * du;
                    face.u1 = base.u0 + (u + 8.0) * du;
                    face.v0 = base.v0 + 8.0 * dv;
                    face.v1 = base.v0 + 16.0 * dv;
                    batch.rect_uv(x + 1.0, y + 1.0, 14.0, 14.0, face, u32::MAX);
                }
            }
            if !head.talking {
                self.native_fill(batch, [x + 1.0, y + 1.0, 14.0, 14.0], 0x4000_0000);
            }
            let frame = if head.talking { 0xFFFF_FFFF } else { 0x70AA_AAAA };
            self.native_fill(batch, [x, y, 16.0, 1.0], frame);
            self.native_fill(batch, [x, y + 15.0, 16.0, 1.0], frame);
            self.native_fill(batch, [x, y, 1.0, 16.0], frame);
            self.native_fill(batch, [x + 15.0, y, 1.0, 16.0], frame);
            if head.muted && mute_badge {
                self.native_fill(batch, [x + 8.0, y + 8.0, 8.0, 8.0], 0xB010_1014);
                self.native_sprite(
                    batch,
                    "voice_chat:gui/icon_mute",
                    [0.0, 0.0, 16.0, 16.0],
                    [x + 8.0, y + 8.0, 8.0, 8.0],
                    None,
                );
            }
            self.native_text(
                batch,
                &head.name,
                [x + 20.0, y + 4.0],
                if head.talking { 0xFFFF_FFFF } else { 0xFFAA_AAAA },
                true,
            );
        }
    }
}

/// Voice Chat's settings buttons as page rows: `Label: value`, a click steps the value.
fn voice_chat_settings() -> Vec<NativeSetting> {
    vc::settings_buttons()
        .into_iter()
        .enumerate()
        .map(|(i, text)| {
            let (label, value) = text.split_once(": ").map_or((text.clone(), String::new()), |(l, v)| (l.to_owned(), v.to_owned()));
            NativeSetting {
                key: format!("button{i}"),
                label,
                tooltip: None,
                value: NativeSettingValue::Choice { options: vec![value], index: 0 },
                category: None,
                show_when: None,
            }
        })
        .collect()
}
