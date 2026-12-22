//! Pojarush's own features in the game: the zoom, the FPS counter and GGTU (the upscaler). This
//! is what they are set to, kept in `horizon-pojarush.txt`; the graphics screen's Pojarush page
//! shows it (`graphics_ui`) and the game's `pojarush` modules act on it.
use crate::{graphics_style::Cost, lang, text::Text};
use std::{fs, path::Path};

pub const FILE: &str = "horizon-pojarush.txt";

/// The magnification each wheel step multiplies, by [`Opt::ZoomStep`].
pub const ZOOM_STEPS: [f32; 6] = [1.10, 1.25, 1.50, 2.00, 3.00, 4.00];
const ZOOM_STEP_NAMES: [&str; 6] = ["1.10x", "1.25x", "1.50x", "2.00x", "3.00x", "4.00x"];
/// Where [`Opt::FpsCorner`] puts the counter, in thousandths of the free room; past them it is
/// wherever the player moved it.
const CORNERS: [(i32, i32); 5] = [(0, 0), (500, 0), (1000, 0), (0, 1000), (1000, 1000)];
const CORNER_NAMES: [&str; 6] = [
    "pojarush.corner.top_left",
    "pojarush.corner.top",
    "pojarush.corner.top_right",
    "pojarush.corner.bottom_left",
    "pojarush.corner.bottom_right",
    "pojarush.custom",
];
/// The render scales of [`Opt::GgtuPreset`]'s names, in percent.
const PRESETS: [i32; 5] = [77, 67, 58, 50, 33];
const PRESET_NAMES: [&str; 6] = [
    "pojarush.ggtu.preset.ultra_quality",
    "pojarush.ggtu.preset.quality",
    "pojarush.ggtu.preset.balanced",
    "pojarush.ggtu.preset.performance",
    "pojarush.ggtu.preset.ultra_performance",
    "pojarush.custom",
];

/// What an option can be.
#[derive(Clone, Copy)]
enum Kind {
    Switch,
    /// From, to, by, and how the value reads.
    Range(i32, i32, i32, fn(i32) -> String),
    /// One of these, by its place; the last `usize` can't be picked, only reached.
    Choice(&'static [&'static str], usize),
    /// Puts its group's options back at their defaults.
    Reset,
}

macro_rules! options {
    ($($name:ident, $key:literal, $kind:expr, $default:literal, $cost:ident;)*) => {
        #[derive(Clone, Copy, Debug, PartialEq, Eq)]
        pub enum Opt { $($name),* }
        impl Opt {
            pub const ALL: &[Opt] = &[$(Opt::$name),*];
            /// Its name in the file and, after `pojarush.`, in the language files.
            fn key(self) -> &'static str {
                match self { $(Opt::$name => concat!("pojarush.", $key)),* }
            }
            /// The language key of what it does.
            pub fn about(self) -> &'static str {
                match self { $(Opt::$name => concat!("pojarush.", $key, ".about")),* }
            }
            fn kind(self) -> Kind {
                match self { $(Opt::$name => $kind),* }
            }
            fn default(self) -> i32 {
                match self { $(Opt::$name => $default),* }
            }
            pub fn cost(self) -> Cost {
                match self { $(Opt::$name => Cost::$cost),* }
            }
        }
    };
}
options! {
    Zoom, "zoom", Kind::Switch, 1, None;
    ZoomLevel, "zoom.level", Kind::Range(2, 30, 1, |v| format!("{v}x")), 8, None;
    ZoomSpeed, "zoom.speed", Kind::Range(1, 10, 1, |v| v.to_string()), 6, None;
    ZoomStep, "zoom.step", Kind::Choice(&ZOOM_STEP_NAMES, 0), 2, None;
    ZoomKey, "zoom.key", Kind::Choice(&["pojarush.zoom.key.hold", "pojarush.zoom.key.toggle"], 0), 0, None;
    ZoomSteady, "zoom.steady", Kind::Switch, 1, None;
    ZoomReset, "zoom.reset", Kind::Reset, 0, None;
    Fps, "fps", Kind::Switch, 1, None;
    FpsLows, "fps.lows", Kind::Switch, 0, None;
    FpsColor, "fps.color", Kind::Choice(&[
        "pojarush.color.white",
        "pojarush.color.purple",
        "pojarush.color.green",
        "pojarush.color.yellow",
        "pojarush.color.by_fps",
    ], 0), 4, None;
    FpsCorner, "fps.corner", Kind::Choice(&CORNER_NAMES, 1), 5, None;
    FpsX, "fps.x", Kind::Range(0, 1000, 5, |v| format!("{:.1}%", v as f32 / 10.0)), 320, None;
    FpsY, "fps.y", Kind::Range(0, 1000, 5, |v| format!("{:.1}%", v as f32 / 10.0)), 0, None;
    FpsSize, "fps.size", Kind::Range(25, 200, 5, |v| format!("{:.2}x", v as f32 / 100.0)), 100, None;
    FpsBackground, "fps.background", Kind::Switch, 1, None;
    FpsPad, "fps.pad", Kind::Range(0, 32, 1, |v| format!("{:.1}", v as f32 / 2.0)), 4, None;
    FpsOpacity, "fps.opacity", Kind::Range(0, 100, 1, |v| format!("{v}%")), 50, None;
    FpsReset, "fps.reset", Kind::Reset, 0, None;
    Ggtu, "ggtu", Kind::Switch, 0, Saves;
    GgtuPreset, "ggtu.preset", Kind::Choice(&PRESET_NAMES, 1), 3, None;
    GgtuScale, "ggtu.scale", Kind::Range(25, 100, 1, |v| format!("{v}%")), 50, None;
    GgtuRebuild, "ggtu.rebuild", Kind::Choice(&["pojarush.ggtu.rebuild.pixelated", "pojarush.ggtu.rebuild.temporal"], 0), 0, Low;
    GgtuSharpness, "ggtu.sharpness", Kind::Range(0, 100, 1, |v| format!("{v}%")), 100, None;
    GgtuFrames, "ggtu.frames", Kind::Choice(&["Off", "Auto", "x2", "x3", "x4", "x5", "x6"], 0), 2, Medium;
    GgtuEntities, "ggtu.entities", Kind::Switch, 0, None;
    GgtuAdaptive, "ggtu.adaptive", Kind::Switch, 1, None;
    GgtuReset, "ggtu.reset", Kind::Reset, 0, None;
}

impl Opt {
    /// The switch of the feature this option belongs to.
    fn feature(self) -> Opt {
        match self.key().split('.').nth(1) {
            Some("zoom") => Opt::Zoom,
            Some("fps") => Opt::Fps,
            _ => Opt::Ggtu,
        }
    }
    /// The options of a feature, its switch first.
    pub fn of(feature: Opt) -> impl Iterator<Item = Opt> {
        Self::ALL.iter().copied().filter(move |o| o.feature() == feature)
    }
    fn keeps(self) -> bool {
        !matches!(self.kind(), Kind::Reset)
    }
    fn held(self, value: i32) -> i32 {
        match self.kind() {
            Kind::Switch | Kind::Reset => value.clamp(0, 1),
            Kind::Range(from, to, by, _) => from + (value.clamp(from, to) - from + by / 2) / by * by,
            Kind::Choice(names, _) => value.clamp(0, names.len() as i32 - 1),
        }
    }
    pub fn slider_steps(self) -> Option<u32> {
        match self.kind() {
            Kind::Range(from, to, by, _) => Some(((to - from) / by) as u32),
            _ => None,
        }
    }
    /// Whether pressing it does something once instead of changing a value it shows.
    pub fn presses(self) -> bool {
        matches!(self.kind(), Kind::Reset)
    }
}

/// Pojarush's key mappings: the zoom's, the shader pack list's, the one that reads the shader pack
/// again and the Mods screen's. Their bindings are kept in [`FILE`].
pub const KEYS: &[(&str, &str, &str)] = crate::keybinds::POJARUSH_MAPPINGS;

/// What Pojarush's features are set to.
#[derive(Clone, Debug, PartialEq, Eq, Hash)]
pub struct Own {
    values: [i32; Opt::ALL.len()],
    /// The bindings of [`KEYS`] as the file has them; while the game runs they are among its
    /// others (`Settings::keys`).
    pub keys: [String; KEYS.len()],
}
impl Default for Own {
    fn default() -> Self {
        Self {
            values: std::array::from_fn(|i| Opt::ALL[i].default()),
            keys: std::array::from_fn(|i| KEYS[i].1.to_owned()),
        }
    }
}

impl Own {
    pub fn parse(text: &str) -> Self {
        let mut own = Self::default();
        for line in text.lines() {
            let Some((key, value)) = line.split_once(':') else {
                continue;
            };
            let opt = Opt::ALL.iter().find(|o| o.keeps() && o.key().strip_prefix("pojarush.") == Some(key.trim()));
            if let (Some(&opt), Ok(value)) = (opt, value.trim().parse()) {
                own.values[opt as usize] = opt.held(value);
            } else if let Some(at) = KEYS.iter().position(|k| k.0 == key.trim())
                && value.trim().starts_with("key.")
            {
                own.keys[at] = value.trim().to_owned();
            }
        }
        own.set(Opt::FpsX, own.get(Opt::FpsX));
        own.set(Opt::GgtuScale, own.get(Opt::GgtuScale));
        own
    }
    pub fn load(dir: &Path) -> Self {
        fs::read_to_string(dir.join(FILE)).map_or_else(|_| Self::default(), |t| Self::parse(&t))
    }
    pub fn save(&self, dir: &Path) {
        let options = Opt::ALL.iter().filter(|o| o.keeps());
        let options = options.map(|o| format!("{}:{}\n", &o.key()["pojarush.".len()..], self.get(*o)));
        let keys = KEYS.iter().zip(&self.keys).map(|(k, key)| format!("{}:{key}\n", k.0));
        let text: String = options.chain(keys).collect();
        if let Err(e) = fs::write(dir.join(FILE), text) {
            log::warn!("Horizon: {FILE} is not saved: {e}");
        }
    }

    pub fn get(&self, opt: Opt) -> i32 {
        self.values[opt as usize]
    }
    pub fn on(&self, opt: Opt) -> bool {
        self.get(opt) != 0
    }
    /// Sets an option, and the ones that show the same thing another way.
    pub fn set(&mut self, opt: Opt, value: i32) {
        let value = opt.held(value);
        self.values[opt as usize] = value;
        match opt {
            Opt::FpsCorner => {
                if let Some(&(x, y)) = CORNERS.get(value as usize) {
                    self.values[Opt::FpsX as usize] = x;
                    self.values[Opt::FpsY as usize] = y;
                }
            }
            Opt::FpsX | Opt::FpsY => {
                let at = (self.get(Opt::FpsX), self.get(Opt::FpsY));
                let corner = CORNERS.iter().position(|c| *c == at).unwrap_or(CORNERS.len());
                self.values[Opt::FpsCorner as usize] = corner as i32;
            }
            Opt::GgtuPreset => {
                if let Some(&scale) = PRESETS.get(value as usize) {
                    self.values[Opt::GgtuScale as usize] = scale;
                }
            }
            Opt::GgtuScale => {
                let preset = PRESETS.iter().position(|p| *p == value).unwrap_or(PRESETS.len());
                self.values[Opt::GgtuPreset as usize] = preset as i32;
            }
            _ => {}
        }
    }
    /// The next value, or the one before: what a press on a switch or a choice does.
    pub fn cycle(&mut self, opt: Opt, back: bool) {
        match opt.kind() {
            Kind::Switch => self.set(opt, 1 - self.get(opt)),
            Kind::Choice(names, unpicked) => {
                let n = (names.len() - unpicked) as i32;
                let now = self.get(opt);
                let next = match (now >= n, back) {
                    (true, true) => n - 1,
                    (true, false) => 0,
                    (false, true) => (now + n - 1) % n,
                    (false, false) => (now + 1) % n,
                };
                self.set(opt, next);
            }
            Kind::Reset => {
                let defaults = Self::default();
                let feature = opt.feature();
                for o in Opt::of(feature).filter(|o| *o != feature) {
                    self.values[o as usize] = defaults.get(o);
                }
            }
            Kind::Range(..) => {}
        }
    }
    pub fn switch(&self, opt: Opt) -> Option<bool> {
        matches!(opt.kind(), Kind::Switch).then(|| self.on(opt))
    }
    pub fn slider(&self, opt: Opt) -> Option<f32> {
        match opt.kind() {
            Kind::Range(from, to, ..) => Some((self.get(opt) - from) as f32 / (to - from) as f32),
            _ => None,
        }
    }
    pub fn set_slider(&mut self, opt: Opt, position: f32) {
        if let Kind::Range(from, to, by, _) = opt.kind() {
            let steps = (to - from) / by;
            self.set(opt, from + (position * steps as f32).round() as i32 * by);
        }
    }
    pub fn label(&self, opt: Opt) -> Text {
        let name = Text::literal(lang::get(opt.key()));
        let value = match opt.kind() {
            Kind::Switch => Text::literal(lang::get(if self.on(opt) { "On" } else { "Off" })),
            Kind::Range(_, _, _, read) => Text::literal(read(self.get(opt))),
            Kind::Choice(names, _) => Text::literal(lang::get(names[self.get(opt) as usize])),
            Kind::Reset => return name,
        };
        Text::option_name_value(name, value)
    }
    /// Why the option can't be used now, as a language key: its feature is off, or a shader pack
    /// draws the frame GGTU would rebuild from several.
    pub fn blocked(&self, opt: Opt, shader_pack: bool) -> Option<&'static str> {
        let feature = opt.feature();
        if opt != feature && !self.on(feature) {
            return Some("pojarush.off");
        }
        (opt == Opt::GgtuRebuild && shader_pack).then_some("pojarush.ggtu.rebuild.shaders")
    }
    /// The frames GGTU shows for each one drawn, as the renderer takes it: 0 as many as fit, 1
    /// none made, 2 to 6; with the bits for entities left as drawn and for pausing when the
    /// drawn rate is low.
    pub fn frame_generation(&self) -> u32 {
        const REAL_ENTITIES: u32 = 0x100;
        const ADAPTIVE: u32 = 0x200;
        let frames = match self.get(Opt::GgtuFrames) {
            0 => return 1,
            1 => 0,
            n => n as u32,
        };
        let entities = if self.on(Opt::GgtuEntities) { 0 } else { REAL_ENTITIES };
        let adaptive = if self.on(Opt::GgtuAdaptive) { ADAPTIVE } else { 0 };
        frames | entities | adaptive
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_option_comes_back_from_the_file() {
        let dir = tempfile::tempdir().unwrap();
        assert_eq!(Own::load(dir.path()), Own::default());
        let mut own = Own::default();
        for &opt in Opt::ALL.iter().filter(|o| o.keeps()) {
            own.cycle(opt, false);
            own.set_slider(opt, 0.4);
        }
        own.keys[1] = "key.keyboard.unknown".into();
        assert_ne!(own, Own::default());
        own.save(dir.path());
        assert_eq!(Own::load(dir.path()), own);
        let odd = Own::parse("zoom.level:999\nfps.x:-5\nfps.size:63\nzoom.speed:fast\nnoise");
        assert_eq!(odd.get(Opt::ZoomLevel), 30);
        assert_eq!(odd.get(Opt::FpsX), 0);
        assert_eq!(odd.get(Opt::FpsSize), 65);
        assert_eq!(odd.get(Opt::ZoomSpeed), 6);
    }

    #[test]
    fn the_corner_and_the_preset_follow_what_they_stand_for() {
        let mut own = Own::default();
        assert_eq!(CORNER_NAMES[own.get(Opt::FpsCorner) as usize], "pojarush.custom");
        own.cycle(Opt::FpsCorner, false);
        assert_eq!((own.get(Opt::FpsX), own.get(Opt::FpsY)), (0, 0));
        own.set(Opt::FpsX, 1000);
        assert_eq!(own.get(Opt::FpsCorner), 2);
        own.set(Opt::FpsY, 300);
        assert_eq!(own.get(Opt::FpsCorner), 5);
        assert_eq!(own.get(Opt::GgtuPreset), 3);
        own.cycle(Opt::GgtuPreset, true);
        assert_eq!(own.get(Opt::GgtuScale), 58);
        own.set(Opt::GgtuScale, 60);
        assert_eq!(own.get(Opt::GgtuPreset), 5);
        own.cycle(Opt::GgtuPreset, false);
        assert_eq!(own.get(Opt::GgtuScale), 77);
    }

    #[test]
    fn a_reset_puts_back_its_own_group_and_leaves_the_switch() {
        let mut own = Own::default();
        own.set(Opt::Fps, 0);
        own.set(Opt::FpsX, 900);
        own.set(Opt::ZoomLevel, 20);
        own.cycle(Opt::FpsReset, false);
        assert!(!own.on(Opt::Fps));
        assert_eq!(own.get(Opt::FpsX), 320);
        assert_eq!(own.get(Opt::ZoomLevel), 20);
        assert!(own.blocked(Opt::FpsX, false).is_some() && own.blocked(Opt::Fps, false).is_none());
    }

    #[test]
    fn made_frames_carry_their_flags() {
        let mut own = Own::default();
        assert_eq!(own.frame_generation(), 0x302);
        own.set(Opt::GgtuFrames, 1);
        own.set(Opt::GgtuEntities, 1);
        assert_eq!(own.frame_generation(), 0x200);
        own.set(Opt::GgtuFrames, 0);
        assert_eq!(own.frame_generation(), 1);
    }
}
