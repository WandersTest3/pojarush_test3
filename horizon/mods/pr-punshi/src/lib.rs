use horizon_mod_sdk::{
    Mod, Registration,
    input::{self, Event},
    render::{self, HandAnimations},
    storage,
    ui::{self, ButtonWidget, SliderWidget, WidgetV2 as Widget},
};

const KEY: &str = "toggle";
const FILE: &str = "pr_punshi.txt";
const ENABLED: u32 = 0;
const FIRST_SLIDER: u32 = 2;
const RESET: u32 = 100;
const STEPS: u32 = 40;
const ANGLE_STEPS: u32 = 120;

struct Slider {
    key: &'static str,
    label: [&'static str; 3],
    default: f32,
    min: f32,
    max: f32,
}

const EQUIP: f32 = 2.0;

const SLIDERS: [Slider; 11] = [
    Slider { key: "sway", label: ["Turn sway", "Balanço ao virar", "Balanço ao rodar"], default: 0.60, min: 0.0, max: 1.0 },
    Slider { key: "bob", label: ["Walk bob", "Balanço ao andar", "Balanço ao andar"], default: 0.60, min: 0.0, max: 1.0 },
    Slider { key: "breathe", label: ["Breathing", "Respiração", "Respiração"], default: 1.25, min: 0.0, max: 2.0 },
    Slider { key: "swing", label: ["Swings", "Golpes", "Golpes"], default: 1.20, min: 0.0, max: 2.0 },
    Slider { key: "size", label: ["Arm size", "Tamanho dos braços", "Tamanho dos braços"], default: 0.52, min: 0.10, max: 1.5 },
    Slider { key: "x", label: ["Arms sideways", "Braços para os lados", "Braços para os lados"], default: -0.10, min: -0.5, max: 0.5 },
    Slider { key: "y", label: ["Arms height", "Altura dos braços", "Altura dos braços"], default: 0.10, min: -0.5, max: 0.5 },
    Slider { key: "z", label: ["Arms depth", "Profundidade dos braços", "Profundidade dos braços"], default: -0.30, min: -0.5, max: 0.5 },
    Slider { key: "open", label: ["Arms opening", "Abertura dos braços", "Abertura dos braços"], default: 72.0, min: -90.0, max: 90.0 },
    Slider { key: "tilt", label: ["Arms tilt", "Inclinação dos braços", "Inclinação dos braços"], default: -12.0, min: -90.0, max: 90.0 },
    Slider { key: "twist", label: ["Arms twist", "Giro dos braços", "Rotação dos braços"], default: -4.5, min: -90.0, max: 90.0 },
];
const OFFSETS: usize = 5;
const ANGLES: usize = 8;

const TEXT: [[&str; 5]; 3] = [
    ["PR Punshi", "", "Reset to defaults", "On", "Off"],
    ["PR Punshi", "", "Restaurar padrões", "Ligado", "Desligado"],
    ["PR Punshi", "", "Repor predefinições", "Ligado", "Desligado"],
];

fn lang() -> usize {
    let code = ui::language().to_lowercase();
    match code.as_str() {
        "pt_pt" => 2,
        c if c.starts_with("pt") => 1,
        _ => 0,
    }
}

struct Punshi {
    enabled: bool,
    values: [f32; 11],
}

impl Punshi {
    fn defaults() -> Self {
        Self { enabled: true, values: SLIDERS.map(|s| s.default) }
    }

    fn load() -> Self {
        let text = storage::get(FILE).and_then(|v| String::from_utf8(v).ok()).unwrap_or_default();
        let get = |key: &str| {
            text.lines().filter_map(|l| l.split_once('=')).find(|(k, _)| k.trim() == key).map(|(_, v)| v.trim().to_owned())
        };
        let mut p = Self::defaults();
        p.enabled = get("enabled").is_none_or(|v| v == "1");
        for (i, s) in SLIDERS.iter().enumerate() {
            if let Some(v) = get(s.key).and_then(|v| v.parse::<f32>().ok()) {
                p.values[i] = v.clamp(s.min, s.max);
            }
        }
        p
    }

    fn save(&self) {
        let mut text = format!("enabled={}\n", u32::from(self.enabled));
        for (s, v) in SLIDERS.iter().zip(self.values) {
            text.push_str(&format!("{}={v:.2}\n", s.key));
        }
        let _ = storage::set(FILE, text.as_bytes());
    }

    fn apply(&self) {
        if !self.enabled {
            render::set_hand_size(0.75);
            render::set_hand_offset(0.0, 0.0, 0.0);
            render::set_hand_rotation(0.0, 0.0, 0.0);
            render::set_hand_animations(HandAnimations {
                enabled: false,
                arm_holds_items: false,
                sway: 0.0,
                bob: 0.0,
                breathe: 0.0,
                swing: 0.0,
                equip: 0.0,
            });
            return;
        }
        let [sway, bob, breathe, swing, size, x, y, z, open, tilt, twist] = self.values;
        render::set_hand_size(size);
        render::set_hand_offset(x, y, z);
        render::set_hand_rotation(tilt, open, twist);
        render::set_hand_animations(HandAnimations {
            enabled: true,
            arm_holds_items: true,
            sway,
            bob,
            breathe,
            swing,
            equip: EQUIP,
        });
    }

    fn slider_label(&self, i: usize) -> String {
        if i >= ANGLES {
            let v = self.values[i];
            return if v.fract().abs() < 0.01 {
                format!("{}: {:+}°", SLIDERS[i].label[lang()], v.round() as i32)
            } else {
                format!("{}: {:+.1}°", SLIDERS[i].label[lang()], v)
            };
        }
        if i >= OFFSETS {
            return format!("{}: {:+.2}", SLIDERS[i].label[lang()], self.values[i]);
        }
        format!("{}: {}%", SLIDERS[i].label[lang()], (self.values[i] * 100.0).round() as u32)
    }

    fn steps(i: usize) -> u32 {
        if i >= ANGLES { ANGLE_STEPS } else { STEPS }
    }

    fn position(i: usize, value: f32) -> u32 {
        let s = &SLIDERS[i];
        ((value - s.min) / (s.max - s.min) * Self::steps(i) as f32).round() as u32
    }

    fn value(i: usize, row: u32) -> f32 {
        let s = &SLIDERS[i];
        let steps = Self::steps(i);
        s.min + row.min(steps) as f32 / steps as f32 * (s.max - s.min)
    }

    fn page(&self) {
        let t = TEXT[lang()];
        let state = |on: bool| if on { t[3] } else { t[4] };
        let mut widgets = vec![
            Widget::Button(ButtonWidget { id: ENABLED, label: format!("{}: {}", t[0], state(self.enabled)) }),
        ];
        for i in 0..SLIDERS.len() {
            widgets.push(Widget::Slider(SliderWidget {
                id: FIRST_SLIDER + i as u32,
                label: self.slider_label(i),
                steps: Self::steps(i),
                position: Self::position(i, self.values[i]),
            }));
        }
        widgets.push(Widget::Button(ButtonWidget { id: RESET, label: t[2].into() }));
        ui::set_settings_v2(&widgets);
        let mut resets = vec![ENABLED];
        resets.extend((0..SLIDERS.len() as u32).map(|i| FIRST_SLIDER + i));
        ui::set_resets(&resets);
    }
}

impl Mod for Punshi {
    fn init() -> Result<(Self, Registration), String> {
        input::register_key(KEY, "PR Punshi", "key.keyboard.f8")?;
        ui::set_settings_see_through(true);
        let p = Self::load();
        p.apply();
        p.page();
        Ok((p, Registration::new().on_frame()))
    }

    fn frame(&mut self, _seconds: f32) {
        let toggled = input::poll().into_iter().filter(|e| matches!(e, Event::KeyDown(k) if k == KEY)).count();
        if toggled % 2 == 1 {
            self.enabled = !self.enabled;
            self.save();
            self.apply();
            self.page();
        }
    }

    fn ui_select(&mut self, id: u32, row: u32) {
        let reset = row == u32::MAX;
        match id {
            ENABLED => self.enabled = reset || !self.enabled,
            RESET => *self = Self::defaults(),
            _ if (FIRST_SLIDER..FIRST_SLIDER + SLIDERS.len() as u32).contains(&id) => {
                let i = (id - FIRST_SLIDER) as usize;
                self.values[i] = if reset { SLIDERS[i].default } else { Self::value(i, row) };
                self.save();
                self.apply();
                if reset {
                    self.page();
                } else {
                    ui::set_slider(id, row.min(Self::steps(i)), &self.slider_label(i));
                }
                return;
            }
            _ => return,
        }
        self.save();
        self.apply();
        self.page();
    }

    fn ui_settings_opened(&mut self) {
        self.page();
    }
}

horizon_mod_sdk::export_mod!(Punshi);
