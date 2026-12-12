pub mod engine;
pub mod textures;

pub use engine::{Protocol, Settings, audio, buf, crypt, i18n, mix, net, opus, proto, ui};

#[cfg(feature = "sound-card")]
mod cpal_audio;
#[cfg(feature = "sound-card")]
pub use cpal_audio::ensure_installed as install_sound_card;

#[cfg(not(feature = "sound-card"))]
pub fn install_sound_card() {}
