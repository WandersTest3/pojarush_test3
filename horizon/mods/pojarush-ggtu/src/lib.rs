use horizon_mod_sdk::{
    Mod, Registration,
    render::{self, Upscaler},
    storage,
    ui::{self, ButtonWidget, SliderWidget, WidgetV2 as Widget},
};

const FILE: &str = "pojarush_ggtu.txt";

const ENABLE: u32 = 1;
const MODE: u32 = 3;
const FRAMES: u32 = 4;
const RESET: u32 = 5;
const PRESET: u32 = 6;
const ENTITIES: u32 = 7;
const ADAPTIVE: u32 = 8;
const S_SCALE: u32 = 20;
const S_SHARP: u32 = 21;
const VIDEO: u32 = 0xFFFF_FF01;

const SCALE_MIN: u32 = 25;
const SCALE_MAX: u32 = 100;
const FRAME_CYCLE: [u32; 7] = [1, 0, 2, 3, 4, 5, 6];
/// The quality presets' render scales (as the original GGTU's): ultra quality, quality,
/// balanced, performance, ultra performance.
const PRESETS: [u32; 5] = [77, 67, 58, 50, 33];
/// `render.set-upscaler`'s frame generation flags.
const REAL_ENTITIES: u32 = 0x100;
const ADAPTIVE_FRAMES: u32 = 0x200;

const LANGS: [(&str, [&str; 20]); 3] = [
    ("en", [
        "PR GGTU",
        "Render scale",
        "Rebuild",
        "From several frames",
        "Pixelated",
        "Sharpness",
        "Frame generation",
        "Off",
        "Auto",
        "On",
        "Reset to defaults",
        "Quality",
        "Custom",
        "Ultra quality",
        "Quality",
        "Balanced",
        "Performance",
        "Ultra performance",
        "Frame generation on entities",
        "Adaptive frame generation",
    ]),
    ("pt_br", [
        "PR GGTU",
        "Escala de renderização",
        "Reconstrução",
        "De vários quadros",
        "Pixelado",
        "Nitidez",
        "Geração de quadros",
        "Desligada",
        "Auto",
        "Ligado",
        "Restaurar padrões",
        "Qualidade",
        "Personalizada",
        "Ultra qualidade",
        "Qualidade",
        "Equilibrada",
        "Desempenho",
        "Ultra desempenho",
        "Geração de quadros nas entidades",
        "Geração de quadros adaptativa",
    ]),
    ("pt_pt", [
        "PR GGTU",
        "Escala de renderização",
        "Reconstrução",
        "De vários fotogramas",
        "Pixelado",
        "Nitidez",
        "Geração de fotogramas",
        "Desligada",
        "Auto",
        "Ligado",
        "Repor predefinições",
        "Qualidade",
        "Personalizada",
        "Ultra qualidade",
        "Qualidade",
        "Equilibrada",
        "Desempenho",
        "Ultra desempenho",
        "Geração de fotogramas nas entidades",
        "Geração de fotogramas adaptativa",
    ]),
];

fn strings() -> &'static [&'static str; 20] {
    let code = ui::language().to_lowercase();
    let find = |c: &str| LANGS.iter().find(|(l, _)| *l == c).map(|(_, s)| s);
    find(&code)
        .or_else(|| match code.split('_').next() {
            Some("pt") => find("pt_br"),
            _ => None,
        })
        .unwrap_or(&LANGS[0].1)
}

fn button(id: u32, label: String) -> Widget {
    Widget::Button(ButtonWidget { id, label })
}

fn slider(id: u32, label: String, steps: u32, position: u32) -> Widget {
    Widget::Slider(SliderWidget { id, label, steps, position })
}

#[derive(Clone, Copy, PartialEq)]
struct Settings {
    enabled: bool,
    scale: u32,
    temporal: bool,
    sharpness: u32,
    /// 0 automatic, 1 off, 2 to 6.
    frames: u32,
    /// Entities moved by the made frames too (off: shown as drawn, no smearing).
    entities: bool,
    /// Frame generation pauses while the drawn frame rate is too low for it.
    adaptive: bool,
}

const DEFAULTS: Settings = Settings {
    enabled: true,
    scale: 50,
    temporal: false,
    sharpness: 100,
    frames: 2,
    entities: false,
    adaptive: true,
};

impl Settings {
    fn load() -> Self {
        let Some(text) = storage::get(FILE).and_then(|v| String::from_utf8(v).ok()) else {
            return DEFAULTS;
        };
        Self::parse(&text)
    }

    fn parse(text: &str) -> Self {
        let mut s = DEFAULTS;
        for line in text.lines() {
            let Some((k, v)) = line.split_once('=') else { continue };
            let Ok(v) = v.trim().parse::<u32>() else { continue };
            match k.trim() {
                "enabled" => s.enabled = v != 0,
                "scale" => s.scale = v.clamp(SCALE_MIN, SCALE_MAX),
                "temporal" => s.temporal = v != 0,
                "sharpness" => s.sharpness = v.min(100),
                "frames" => s.frames = v.min(6),
                "entities" => s.entities = v != 0,
                "adaptive" => s.adaptive = v != 0,
                _ => {}
            }
        }
        s
    }

    fn text(&self) -> String {
        format!(
            "enabled={}\nscale={}\ntemporal={}\nsharpness={}\nframes={}\nentities={}\nadaptive={}\n",
            u32::from(self.enabled),
            self.scale,
            u32::from(self.temporal),
            self.sharpness,
            self.frames,
            u32::from(self.entities),
            u32::from(self.adaptive),
        )
    }

    /// The render scale in percent.
    fn render_scale(&self) -> u32 {
        self.scale
    }

    fn preset_label(&self) -> &'static str {
        let t = strings();
        PRESETS.iter().position(|&p| p == self.scale).map_or(t[12], |i| t[13 + i])
    }

    /// The pictures per frame with the generation's flags.
    fn frame_generation(&self) -> u32 {
        let mut v = self.frames;
        if v != 1 {
            if !self.entities {
                v |= REAL_ENTITIES;
            }
            if self.adaptive {
                v |= ADAPTIVE_FRAMES;
            }
        }
        v
    }

    fn frames_label(&self) -> String {
        let t = strings();
        match self.frames {
            1 => t[7].into(),
            0 => t[8].into(),
            n => format!("x{n}"),
        }
    }
}

struct Ggtu {
    settings: Settings,
    pack: bool,
    sent: Option<Option<(u32, bool, u32, u32)>>,
    seen: String,
    wait: f32,
}

impl Ggtu {
    fn send(&mut self) {
        let s = &self.settings;
        let wanted = s.enabled.then(|| {
            let temporal = s.temporal && !self.pack;
            (s.render_scale(), temporal, s.sharpness, s.frame_generation())
        });
        if self.sent == Some(wanted) {
            return;
        }
        self.sent = Some(wanted);
        render::set_upscaler(wanted.map(|(scale, temporal, sharpness, frames)| Upscaler {
            render_scale: scale,
            temporal,
            sharpness: sharpness as f32 / 100.0,
            frame_generation: frames,
        }));
    }

    fn save(&mut self) {
        let text = self.settings.text();
        let _ = storage::set(FILE, text.as_bytes());
        self.seen = text;
    }

    fn slider_label(&self, id: u32) -> (String, u32, u32) {
        let t = strings();
        let s = &self.settings;
        match id {
            S_SCALE => {
                let scale = s.render_scale();
                (format!("{}: {scale}%", t[1]), SCALE_MAX - SCALE_MIN, scale - SCALE_MIN)
            }
            _ => (format!("{}: {}%", t[5], s.sharpness), 100, s.sharpness),
        }
    }

    fn slider_widget(&self, id: u32) -> Widget {
        let (label, steps, position) = self.slider_label(id);
        slider(id, label, steps, position)
    }

    fn page(&self) {
        let t = strings();
        let s = &self.settings;
        let on = |v: bool| if v { t[9] } else { t[7] };
        ui::set_settings_v2(&[
            button(ENABLE, format!("{}: {}", t[0], on(s.enabled))),
            button(PRESET, format!("{}: {}", t[11], s.preset_label())),
            self.slider_widget(S_SCALE),
            button(MODE, format!("{}: {}", t[2], if s.temporal { t[3] } else { t[4] })),
            self.slider_widget(S_SHARP),
            button(FRAMES, format!("{}: {}", t[6], s.frames_label())),
            button(ENTITIES, format!("{}: {}", t[18], on(s.entities))),
            button(ADAPTIVE, format!("{}: {}", t[19], on(s.adaptive))),
            button(RESET, t[10].into()),
        ]);
        ui::set_resets(&[ENABLE, PRESET, S_SCALE, MODE, S_SHARP, FRAMES, ENTITIES, ADAPTIVE]);
    }

    fn reset(&mut self, id: u32) {
        let s = &mut self.settings;
        match id {
            ENABLE => s.enabled = DEFAULTS.enabled,
            S_SCALE | PRESET => s.scale = DEFAULTS.scale,
            ENTITIES => s.entities = DEFAULTS.entities,
            ADAPTIVE => s.adaptive = DEFAULTS.adaptive,
            MODE => s.temporal = DEFAULTS.temporal,
            S_SHARP => s.sharpness = DEFAULTS.sharpness,
            FRAMES => s.frames = DEFAULTS.frames,
            _ => return,
        }
        self.changed(true);
    }

    fn changed(&mut self, page: bool) {
        self.save();
        self.send();
        if page {
            self.page();
        }
    }

    /// Once a second: the settings file (another copy of the game, or the launcher,
    /// may have changed it) and whether a shader pack is on.
    fn reread(&mut self, seconds: f32) {
        self.wait += seconds;
        if self.wait < 1.0 {
            return;
        }
        self.wait = 0.0;
        self.pack = !ui::shader_pack().is_empty();
        if let Some(text) = storage::get(FILE).and_then(|v| String::from_utf8(v).ok())
            && text != self.seen
        {
            self.settings = Settings::parse(&text);
            self.seen = text;
            self.page();
        }
        self.send();
    }
}

impl Mod for Ggtu {
    fn init() -> Result<(Self, Registration), String> {
        let mut ggtu = Ggtu {
            settings: Settings::load(),
            pack: !ui::shader_pack().is_empty(),
            sent: None,
            seen: String::new(),
            wait: 0.0,
        };
        ggtu.save();
        ggtu.send();
        ggtu.page();
        ui::set_video_button("PR GGTU...");
        Ok((ggtu, Registration::new().on_frame()))
    }

    fn frame(&mut self, seconds: f32) {
        self.reread(seconds);
    }

    fn ui_select(&mut self, id: u32, row: u32) {
        if id == VIDEO {
            ui::open_mod_settings("pojarush_ggtu");
            return;
        }
        if row == u32::MAX {
            self.reset(id);
            return;
        }
        let s = &mut self.settings;
        match id {
            S_SCALE => {
                let scale = (SCALE_MIN + row).min(SCALE_MAX);
                s.scale = scale;
                let (label, _, position) = self.slider_label(id);
                ui::set_slider(id, position, &label);
                self.save();
                self.send();
                self.page();
                return;
            }
            S_SHARP => {
                s.sharpness = row.min(100);
                let (label, _, position) = self.slider_label(id);
                ui::set_slider(id, position, &label);
                self.changed(false);
                return;
            }
            ENABLE => s.enabled = !s.enabled,
            MODE => s.temporal = !s.temporal,
            ENTITIES => s.entities = !s.entities,
            ADAPTIVE => s.adaptive = !s.adaptive,
            PRESET => {
                let next = PRESETS.iter().position(|&p| p == s.scale).map_or(0, |i| (i + 1) % PRESETS.len());
                s.scale = PRESETS[next];
            }
            FRAMES => {
                let at = FRAME_CYCLE.iter().position(|&f| f == s.frames).unwrap_or(0);
                s.frames = FRAME_CYCLE[(at + 1) % FRAME_CYCLE.len()];
            }
            RESET => *s = DEFAULTS,
            _ => return,
        }
        self.changed(true);
    }

    fn ui_settings_opened(&mut self) {
        self.page();
    }
}

horizon_mod_sdk::export_mod!(Ggtu);
