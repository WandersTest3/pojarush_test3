use horizon_mod_sdk::{
    Mod, Registration,
    render::{self, Point, Shape, TextShape, Upscaler},
    storage,
    ui::{self, ButtonWidget, SliderWidget, WidgetV2 as Widget},
};

const FILE: &str = "pojarush_ggtu.txt";

const ENABLE: u32 = 1;
const MODE: u32 = 3;
const FRAMES: u32 = 4;
const RESET: u32 = 5;
const COUNTER: u32 = 6;
const S_SCALE: u32 = 20;
const S_SHARP: u32 = 21;
const S_BLUR: u32 = 22;
const BLUR: u32 = 7;
const VIDEO: u32 = 0xFFFF_FF01;

const SCALE_MIN: u32 = 25;
const SCALE_MAX: u32 = 100;
const FRAME_CYCLE: [u32; 7] = [1, 0, 2, 3, 4, 5, 6];

const LANGS: [(&str, [&str; 14]); 3] = [
    ("en", [
        "PR GGTU v1.1",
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
        "Total FPS",
        "FPS counter",
        "Motion blur",
    ]),
    ("pt_br", [
        "PR GGTU v1.1",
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
        "FPS total",
        "Contador de FPS",
        "Desfoque de movimento",
    ]),
    ("pt_pt", [
        "PR GGTU v1.1",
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
        "FPS total",
        "Contador de FPS",
        "Desfocagem de movimento",
    ]),
];

fn strings() -> &'static [&'static str; 14] {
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
    counter: bool,
    blur: bool,
    blur_level: u32,
}

const DEFAULTS: Settings = Settings {
    enabled: true,
    scale: 50,
    temporal: false,
    sharpness: 100,
    frames: 2,
    counter: true,
    blur: false,
    blur_level: 100,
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
                "counter" => s.counter = v != 0,
                "blur" => s.blur = v != 0,
                "blur_level" => s.blur_level = v.clamp(1, 100),
                _ => {}
            }
        }
        s
    }

    fn text(&self) -> String {
        format!(
            "enabled={}\nscale={}\ntemporal={}\nsharpness={}\nframes={}\ncounter={}\nblur={}\nblur_level={}\n",
            u32::from(self.enabled),
            self.scale,
            u32::from(self.temporal),
            self.sharpness,
            self.frames,
            u32::from(self.counter),
            u32::from(self.blur),
            self.blur_level,
        )
    }

    /// The render scale in percent.
    fn render_scale(&self) -> u32 {
        self.scale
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
    sent: Option<Option<(u32, bool, u32, u32, u32)>>,
    seen: String,
    wait: f32,
    shown: Option<String>,
}

impl Ggtu {
    fn send(&mut self) {
        let s = &self.settings;
        let wanted = s.enabled.then(|| {
            let temporal = s.temporal && !self.pack;
            (s.render_scale(), temporal, s.sharpness, s.frames, if s.blur { s.blur_level } else { 0 })
        });
        if self.sent == Some(wanted) {
            return;
        }
        self.sent = Some(wanted);
        render::set_motion_blur(wanted.map_or(0.0, |w| w.4 as f32 / 100.0));
        render::set_upscaler(wanted.map(|(scale, temporal, sharpness, frames, _)| Upscaler {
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
            S_BLUR => (format!("{}: {}%", t[13], s.blur_level), 99, s.blur_level - 1),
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
        ui::set_settings_v2(&[
            button(ENABLE, format!("{}: {}", t[0], if s.enabled { t[9] } else { t[7] })),
            self.slider_widget(S_SCALE),
            button(MODE, format!("{}: {}", t[2], if s.temporal { t[3] } else { t[4] })),
            self.slider_widget(S_SHARP),
            button(FRAMES, format!("{}: {}", t[6], s.frames_label())),
            button(BLUR, format!("{}: {}", t[13], if s.blur { t[9] } else { t[7] })),
            self.slider_widget(S_BLUR),
            button(COUNTER, format!("{}: {}", t[12], if s.counter { t[9] } else { t[7] })),
            button(RESET, t[10].into()),
        ]);
        ui::set_resets(&[ENABLE, S_SCALE, MODE, S_SHARP, FRAMES, BLUR, S_BLUR, COUNTER]);
    }

    fn reset(&mut self, id: u32) {
        let s = &mut self.settings;
        match id {
            ENABLE => s.enabled = DEFAULTS.enabled,
            S_SCALE => s.scale = DEFAULTS.scale,
            MODE => s.temporal = DEFAULTS.temporal,
            S_SHARP => s.sharpness = DEFAULTS.sharpness,
            FRAMES => s.frames = DEFAULTS.frames,
            COUNTER => s.counter = DEFAULTS.counter,
            BLUR => s.blur = DEFAULTS.blur,
            S_BLUR => s.blur_level = DEFAULTS.blur_level,
            _ => return,
        }
        self.changed(true);
    }

    fn hud(&mut self) {
        let text = (self.settings.counter && self.settings.enabled).then(|| {
            let fps = render::frame_stats().fps;
            let t = strings();
            format!("{}: {}", t[11], fps * render::frame_generation_pictures())
        });
        if text == self.shown {
            return;
        }
        match &text {
            Some(line) => render::set_hud(&[Shape::Text(TextShape {
                text: line.clone(),
                at: Point { x: 4.0, y: 4.0 },
                color: 0xFFFFFF,
                centered: false,
                shadow: true,
            })]),
            None => render::set_hud(&[]),
        }
        render::set_hud_always(true);
        self.shown = text;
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
            shown: None,
        };
        ggtu.save();
        ggtu.send();
        ggtu.page();
        ui::set_video_button("PR GGTU...");
        Ok((ggtu, Registration::new().on_frame()))
    }

    fn frame(&mut self, seconds: f32) {
        self.reread(seconds);
        self.hud();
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
            S_BLUR => {
                s.blur_level = (row + 1).clamp(1, 100);
                let (label, _, position) = self.slider_label(id);
                ui::set_slider(id, position, &label);
                self.changed(false);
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
            COUNTER => s.counter = !s.counter,
            BLUR => s.blur = !s.blur,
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
