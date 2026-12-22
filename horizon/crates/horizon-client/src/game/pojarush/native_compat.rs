//! What Pojarush's built-in mods (Voice Chat) kept from the engine's old native-mod helpers:
//! their keys, their settings files and whether the world is being played.
use super::{Game, Screen};
use std::fs;

impl Game<'_> {
    /// Playing, with nothing over the world: keys and zoom apply.
    pub(in crate::game) fn native_playing(&self) -> bool {
        self.screen == Screen::Playing
            && self.title.is_none()
            && self.sign_edit.is_none()
            && self.book.is_none()
    }
    /// The key the player chose for a mod's key `name`, else `default` (`key.keyboard.z`).
    pub(in crate::game) fn native_mod_key(&self, mod_id: &str, name: &str, default: &str) -> String {
        self.settings.mods.binding(mod_id, name, (default, 0)).0
    }
    /// A built-in mod's setting `key` (one file per key in its data folder).
    pub(in crate::game) fn native_setting(&self, mod_id: &str, key: &str) -> Option<String> {
        let path = self.native_data_dir(mod_id).join(key);
        fs::read_to_string(path).ok().map(|v| v.trim().to_owned())
    }
    /// Keeps a built-in mod's setting `key`.
    pub(in crate::game) fn native_set_setting(&self, mod_id: &str, key: &str, value: &str) {
        let dir = self.native_data_dir(mod_id);
        let _ = fs::create_dir_all(&dir).and_then(|()| fs::write(dir.join(key), value));
    }
    /// A key went down or up: Pojarush's mods' keys and Voice Chat's.
    pub(in crate::game) fn pr_key_event(
        &mut self,
        key: winit::keyboard::KeyCode,
        pressed: bool,
        repeat: bool,
    ) {
        self.pr_mod_key(key, pressed, repeat);
        if !repeat && let Some(name) = horizon_client::keybinds::key_name(key) {
            self.own_key(name, pressed);
            self.voice_chat_key(name, pressed);
        }
    }
}
