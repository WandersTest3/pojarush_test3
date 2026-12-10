use horizon_mod_sdk::{
    Mod, Registration,
    render::{self, Upscaler},
    storage,
    ui::{self, ButtonWidget, SliderWidget, WidgetV2 as Widget},
};

const FILE: &str = "pojarush_ggtu.txt";

const ENABLE: u32 = 1;
const PRESET: u32 = 2;
const MODE: u32 = 3;
const FRAMES: u32 = 4;
const RESET: u32 = 5;
const S_SCALE: u32 = 20;
const S_SHARP: u32 = 21;
const VIDEO: u32 = 0xFFFF_FF01;

const SCALE_MIN: u32 = 25;
const SCALE_MAX: u32 = 100;
const CUSTOM: u32 = 5;
const PRESETS: [u32; 5] = [100, 67, 59, 50, 33];
const FRAME_CYCLE: [u32; 5] = [1, 0, 2, 3, 4];

const LANGS: [(&str, [&str; 17]); 3] = [
    ("en", [
        "PR GGTU",
        "Preset",
        "Render scale",
        "Rebuild",
        "From several frames",
        "Stretched",
        "Sharpness",
        "Frame generation",
        "Off",
        "Auto",
        "On",
        "Reset to defaults",
        "Native",
        "Quality",
        "Balanced",
        "Performance",
        "Ultra performance",
    ]),
    ("pt_br", [
        "PR GGTU",
        "Predefinição",
        "Escala de renderização",
        "Reconstrução",
        "De vários quadros",
        "Esticada",
        "Nitidez",
        "Geração de quadros",
        "Desligada",
        "Auto",
        "Ligado",
        "Restaurar padrões",
        "Nativa",
        "Qualidade",
        "Equilibrada",
        "Desempenho",
        "Desempenho máximo",
    ]),
    ("pt_pt", [
        "PR GGTU",
        "Predefinição",
        "Escala de renderização",
        "Reconstrução",
        "De vários fotogramas",
        "Esticada",
        "Nitidez",
        "Geração de fotogramas",
        "Desligada",
        "Auto",
        "Ligado",
        "Repor predefinições",
        "Nativa",
        "Qualidade",
        "Equilibrada",
        "Desempenho",
        "Desempenho máximo",
    ]),
];

fn strings() -> &'static [&'static str; 17] {
    let code = ui::language().to_lowercase();
    let find = |c: &str| LANGS.iter().find(|(l, _)| *l == c).map(|(_, s)| s);
    find(&code)
        .or_else(|| match code.split('_').next() {
            Some("pt") => find("pt_br"),
            _ => None,
        })
        .unwrap_or(&LANGS[0].1)
}

fn custom_label() -> &'static str {
    match ui::language().to_lowercase().as_str() {
        "pt_br" | "pt_pt" => "Personalizada",
        _ => "Custom",
    }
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
    /// 0 to 4 one of `PRESETS`, `CUSTOM` the slider's `scale`.
    preset: u32,
    scale: u32,
    temporal: bool,
    sharpness: u32,
    /// 0 automatic, 1 off, 2 to 4.
    frames: u32,
}

const DEFAULTS: Settings = Settings {
    enabled: true,
    preset: 1,
    scale: 67,
    temporal: true,
    sharpness: 50,
    frames: 1,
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
                "preset" => s.preset = v.min(CUSTOM),
                "scale" => s.scale = v.clamp(SCALE_MIN, SCALE_MAX),
                "temporal" => s.temporal = v != 0,
                "sharpness" => s.sharpness = v.min(100),
                "frames" => s.frames = v.min(4),
                _ => {}
            }
        }
        s
    }

    fn text(&self) -> String {
        format!(
            "enabled={}\npreset={}\nscale={}\ntemporal={}\nsharpness={}\nframes={}\n",
            u32::from(self.enabled),
            self.preset,
            self.scale,
            u32::from(self.temporal),
            self.sharpness,
            self.frames,
        )
    }

    /// The render scale in percent, the preset's or the slider's.
    fn render_scale(&self) -> u32 {
        PRESETS.get(self.preset as usize).copied().unwrap_or(self.scale)
    }

    fn preset_label(&self) -> &'static str {
        if self.preset == CUSTOM {
            custom_label()
        } else {
            strings()[12 + self.preset as usize]
        }
    }

    fn frames_label(&self) -> String {
        let t = strings();
        match self.frames {
            1 => t[8].into(),
            0 => t[9].into(),
            n => format!("x{n}"),
        }
    }
}

struct Ggtu {
    settings: Settings,
    /// Whether a shader pack is on: its own anti-aliasing then replaces the rebuild.
    pack: bool,
    /// What was last asked of the game, and the file's text last seen.
    sent: Option<Option<(u32, bool, u32, u32)>>,
    seen: String,
    wait: f32,
}

impl Ggtu {
    fn send(&mut self) {
        let s = &self.settings;
        let wanted = s.enabled.then(|| {
            let temporal = s.temporal && !self.pack;
            (s.render_scale(), temporal, s.sharpness, s.frames)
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
                (format!("{}: {scale}%", t[2]), SCALE_MAX - SCALE_MIN, scale - SCALE_MIN)
            }
            _ => (format!("{}: {}%", t[6], s.sharpness), 100, s.sharpness),
        }
    }

    fn slider_widget(&self, id: u32) -> Widget {
        let (label, steps, position) = self.slider_label(id);
        slider(id, label, steps, position)
    }

    fn page(&self) {
        let t = strings();
        let s = &self.settings;
        ui::set_settings_v2(&[
            button(ENABLE, format!("{}: {}", t[0], if s.enabled { t[10] } else { t[8] })),
            button(PRESET, format!("{}: {}", t[1], s.preset_label())),
            self.slider_widget(S_SCALE),
            button(MODE, format!("{}: {}", t[3], if s.temporal { t[4] } else { t[5] })),
            self.slider_widget(S_SHARP),
            button(FRAMES, format!("{}: {}", t[7], s.frames_label())),
            button(RESET, t[11].into()),
        ]);
        ui::set_resets(&[ENABLE, PRESET, S_SCALE, MODE, S_SHARP, FRAMES]);
    }

    /// Shift + click: one setting back at its default.
    fn reset(&mut self, id: u32) {
        let s = &mut self.settings;
        match id {
            ENABLE => s.enabled = DEFAULTS.enabled,
            PRESET | S_SCALE => {
                s.preset = DEFAULTS.preset;
                s.scale = DEFAULTS.scale;
            }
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
                s.preset = PRESETS.iter().position(|&p| p == scale).map_or(CUSTOM, |i| i as u32);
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
            PRESET => {
                s.preset = (s.preset + 1) % PRESETS.len() as u32;
                s.scale = PRESETS[s.preset as usize];
            }
            MODE => s.temporal = !s.temporal,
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
