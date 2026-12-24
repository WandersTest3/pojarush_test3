use horizon_mod_sdk::{
    Mod, Registration,
    input::{self, Event},
    render, storage,
    ui::{self, ButtonWidget, SliderWidget, WidgetV2 as Widget},
};

const KEY: &str = "toggle";
const FILE: &str = "pr_nightvision.txt";
const ENABLED: u32 = 0;
const STRENGTH: u32 = 1;
const RESET: u32 = 2;
const STEPS: u32 = 18;
const LEAST: f32 = 0.10;
const FADE_SECONDS: f32 = 0.35;

const TEXT: [[&str; 5]; 3] = [
    ["Night Vision", "Strength", "Reset to defaults", "On", "Off"],
    ["Visão Noturna", "Intensidade", "Restaurar padrões", "Ligada", "Desligada"],
    ["Visão Noturna", "Intensidade", "Repor predefinições", "Ligada", "Desligada"],
];

fn text() -> &'static [&'static str; 5] {
    match ui::language().to_lowercase().as_str() {
        "pt_pt" => &TEXT[2],
        code if code.starts_with("pt") => &TEXT[1],
        _ => &TEXT[0],
    }
}

struct NightVision {
    enabled: bool,
    strength: f32,
    shown: f32,
}

impl NightVision {
    fn load() -> Self {
        let text = storage::get(FILE).and_then(|v| String::from_utf8(v).ok()).unwrap_or_default();
        let get = |key: &str| text.lines().filter_map(|l| l.split_once('=')).find(|(k, _)| k.trim() == key).map(|(_, v)| v.trim());
        let strength = get("strength").and_then(|v| v.parse::<f32>().ok()).filter(|v| v.is_finite()).unwrap_or(1.0);
        Self { enabled: get("enabled") == Some("1"), strength: strength.clamp(LEAST, 1.0), shown: 0.0 }
    }

    fn save(&self) {
        let text = format!("enabled={}\nstrength={:.2}\n", u32::from(self.enabled), self.strength);
        let _ = storage::set(FILE, text.as_bytes());
    }

    fn label(&self) -> String {
        format!("{}: {}%", text()[1], (self.strength * 100.0).round() as u32)
    }

    fn page(&self) {
        let t = text();
        let position = ((self.strength - LEAST) / (1.0 - LEAST) * STEPS as f32).round() as u32;
        ui::set_settings_v2(&[
            Widget::Button(ButtonWidget { id: ENABLED, label: format!("{}: {}", t[0], if self.enabled { t[3] } else { t[4] }) }),
            Widget::Slider(SliderWidget { id: STRENGTH, label: self.label(), steps: STEPS, position }),
            Widget::Button(ButtonWidget { id: RESET, label: t[2].into() }),
        ]);
        ui::set_resets(&[ENABLED, STRENGTH]);
    }
}

impl Mod for NightVision {
    fn init() -> Result<(Self, Registration), String> {
        input::register_key(KEY, text()[0], "key.keyboard.g")?;
        ui::set_settings_see_through(true);
        let mod_ = Self::load();
        render::set_night_vision(0.0);
        mod_.page();
        Ok((mod_, Registration::new().on_frame()))
    }

    fn frame(&mut self, seconds: f32) {
        let presses = input::poll().into_iter().filter(|e| matches!(e, Event::KeyDown(k) if k == KEY)).count();
        if presses % 2 == 1 {
            self.enabled = !self.enabled;
            self.save();
            self.page();
        }
        let wanted = if self.enabled { self.strength } else { 0.0 };
        if self.shown != wanted {
            let step = seconds.max(0.0) / FADE_SECONDS;
            self.shown = if self.shown < wanted { (self.shown + step).min(wanted) } else { (self.shown - step).max(wanted) };
            render::set_night_vision(self.shown);
        }
    }

    fn ui_select(&mut self, id: u32, row: u32) {
        let reset = row == u32::MAX;
        match id {
            ENABLED => self.enabled = !reset && !self.enabled,
            STRENGTH => {
                self.strength = if reset { 1.0 } else { LEAST + row.min(STEPS) as f32 / STEPS as f32 * (1.0 - LEAST) };
                self.save();
                if !reset {
                    ui::set_slider(STRENGTH, row.min(STEPS), &self.label());
                    return;
                }
            }
            RESET => (self.enabled, self.strength) = (false, 1.0),
            _ => return,
        }
        self.save();
        self.page();
    }

    fn ui_settings_opened(&mut self) {
        self.page();
    }
}

horizon_mod_sdk::export_mod!(NightVision);
