//! What Pojarush's mods share.
//!
//! A setting is one line in `register`: it gets a row on the mod's page in the Mods screen, its
//! value is kept by the game, and its texts come from the mod's language files as
//! `<mod>.<key>` and `<mod>.<key>.about`, a choice's as `<mod>.<key>.<option>`.
use mod_api::{KeyRegistration, Registrar, SettingKind, SettingSpec, SettingsRegistrar};

/// The settings and keys of the mod `id`, as it registers them.
pub struct Page<'a> {
    pub id: &'static str,
    pub registrar: &'a mut dyn Registrar,
}

impl Page<'_> {
    fn add(&mut self, key: &str, kind: SettingKind) -> &mut Self {
        let label = format!("{}.{key}", self.id);
        let spec = SettingSpec {
            key: key.to_owned(),
            tooltip: Some(format!("{label}.about")),
            label,
            kind,
        };
        if let Err(e) = self.registrar.register_setting(spec) {
            panic!("{}: the setting {key} was refused: {e:?}", self.id);
        }
        self
    }
    pub fn toggle(&mut self, key: &str, default: bool) -> &mut Self {
        self.add(key, SettingKind::Toggle { default })
    }
    pub fn choice(&mut self, key: &str, options: &[&str], default: usize) -> &mut Self {
        let options = options.iter().map(|o| format!("{}.{key}.{o}", self.id)).collect();
        self.add(key, SettingKind::Choice { options, default })
    }
    pub fn range(&mut self, key: &str, [min, max, step]: [f64; 3], default: f64) -> &mut Self {
        self.add(key, SettingKind::Range { min, max, step, default })
    }
    /// A key on Options > Controls, `key` being its default (`key.keyboard.f6`).
    pub fn key(&mut self, name: &str, key: &str) -> &mut Self {
        let mut mapping = KeyRegistration::new(name, key);
        mapping.label = format!("{}.key.{name}", self.id);
        self.registrar.register_key_mapping(mapping);
        self
    }
}
