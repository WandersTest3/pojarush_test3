//! What Pojarush's mods share.
//!
//! A setting is one line in `register`: it gets a row on the mod's page in the Mods screen, its
//! value is kept by the game, and its texts come from the mod's language files as
//! `<mod>.<key>` and `<mod>.<key>.about`, a choice's as `<mod>.<key>.<option>`.
use mod_api::{KeyRegistration, Registrar, SettingSpec};

/// The settings and keys of the mod `id`, as it registers them.
pub struct Page<'a> {
    pub id: &'static str,
    pub registrar: &'a mut dyn Registrar,
}

impl Page<'_> {
    fn text(&self, key: &str) -> String {
        format!("{}.{key}", self.id)
    }
    fn add(&mut self, key: &str, spec: SettingSpec) -> &mut Self {
        let about = self.text(&format!("{key}.about"));
        if let Err(e) = self.registrar.register_setting(spec.tooltip(about)) {
            panic!("{}: the setting {key} was refused: {e:?}", self.id);
        }
        self
    }
    pub fn toggle(&mut self, key: &str, default: bool) -> &mut Self {
        self.add(key, SettingSpec::toggle(key, self.text(key), default))
    }
    pub fn choice(&mut self, key: &str, options: &[&str], default: usize) -> &mut Self {
        let options = options.iter().map(|o| self.text(&format!("{key}.{o}")));
        self.add(key, SettingSpec::choice(key, self.text(key), options, default))
    }
    pub fn range(&mut self, key: &str, [min, max, step]: [f64; 3], default: f64) -> &mut Self {
        self.add(key, SettingSpec::range(key, self.text(key), min, max, step, default))
    }
    /// A key on Options > Controls, `key` being its default (`key.keyboard.f6`).
    pub fn key(&mut self, name: &str, key: &str) -> &mut Self {
        let mut mapping = KeyRegistration::new(name, key);
        mapping.label = self.text(&format!("key.{name}"));
        self.registrar.register_key_mapping(mapping);
        self
    }
}
