//! Pojarush: the settings as Pojarush comes, which a Shift click on an option goes back to. The
//! launcher keeps its own (`assets/game-defaults`) in the folder [`DIR`] names; without it they
//! are the game's.
use crate::{extras, graphics, settings::Settings};
use std::{fs, path::Path, sync::OnceLock};

const DIR: &str = "POJARUSH_DEFAULTS_DIR";
/// The most steps between two values of a setting that is stepped through.
pub(crate) const STEPS: usize = 64;

pub(crate) fn settings() -> &'static Settings {
    static DEFAULTS: OnceLock<Settings> = OnceLock::new();
    DEFAULTS.get_or_init(|| std::env::var_os(DIR).map_or_else(Settings::default, |dir| read(Path::new(&dir))))
}

fn read(dir: &Path) -> Settings {
    let text = |file: &str| fs::read_to_string(dir.join(file)).ok();
    let mut s = text("options.txt").map_or_else(Settings::default, |t| Settings::parse(&t));
    if let Some(t) = text(graphics::FILE) {
        s.horizon = graphics::Graphics::parse(&t);
    }
    if let Some(t) = text(extras::FILE) {
        s.extras = extras::Extras::parse(&t);
        s.better_grass = s.extras.better_grass;
    }
    s
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_launchers_files_are_the_defaults_and_a_missing_one_is_the_games() {
        let dir = tempfile::tempdir().unwrap();
        assert_eq!(read(dir.path()).render_distance, Settings::default().render_distance);
        fs::write(dir.path().join("options.txt"), "renderDistance:2\nparticles:1\n").unwrap();
        fs::write(dir.path().join(graphics::FILE), "fog:false\n").unwrap();
        let s = read(dir.path());
        assert_eq!((s.render_distance, s.particles), (2, 1));
        assert!(!s.horizon.fog && s.horizon.sky);
    }
}
