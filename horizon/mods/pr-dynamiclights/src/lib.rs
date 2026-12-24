use horizon_mod_sdk::{
    Mod, Registration,
    input::{self, Event},
    render::{self, DynamicLights},
    storage,
    ui::{self, ButtonWidget, SliderWidget, WidgetV2 as Widget},
};

const KEY: &str = "toggle";
const FILE: &str = "pr_dynamiclights.txt";
const RATE: u32 = 20;
const MOST: u32 = 21;
const STRENGTH: u32 = 22;
const RESET: u32 = 30;
/// Updates a second; 0 is every frame.
const RATES: [u32; 8] = [2, 5, 10, 15, 20, 30, 60, 0];
const LIGHTS: u32 = 16;
const STRENGTH_STEPS: u32 = 19;

/// The switches, by their id: what the file calls them and what the page does.
const SWITCHES: [(&str, [&str; 3]); 6] = [
    ("enabled", ["Dynamic Lights", "Luz Dinâmica", "Luz Dinâmica"]),
    ("underwater", ["Under water", "Embaixo d'água", "Debaixo de água"]),
    ("player", ["My items", "Meus itens", "Os meus itens"]),
    ("entities", ["Players and mobs", "Jogadores e mobs", "Jogadores e mobs"]),
    ("items", ["Dropped and framed items", "Itens no chão e molduras", "Itens no chão e molduras"]),
    ("fire", ["Things on fire", "O que pega fogo", "O que arde"]),
];

const TEXT: [[&str; 7]; 3] = [
    ["Updates a second", "every frame", "Lights at once", "Strength", "Reset to defaults", "On", "Off"],
    ["Atualizações por segundo", "todo quadro", "Luzes ao mesmo tempo", "Força", "Restaurar padrões", "Sim", "Não"],
    ["Atualizações por segundo", "cada fotograma", "Luzes ao mesmo tempo", "Força", "Repor predefinições", "Sim", "Não"],
];

fn lang() -> usize {
    match ui::language().to_lowercase().as_str() {
        "pt_pt" => 2,
        code if code.starts_with("pt") => 1,
        _ => 0,
    }
}

struct Lights {
    switches: [bool; SWITCHES.len()],
    rate: usize,
    most: u32,
    strength: f32,
}

impl Lights {
    fn defaults() -> Self {
        Self { switches: [true; SWITCHES.len()], rate: 5, most: LIGHTS, strength: 1.0 }
    }

    fn load() -> Self {
        let text = storage::get(FILE).and_then(|v| String::from_utf8(v).ok()).unwrap_or_default();
        let get = |key: &str| text.lines().filter_map(|l| l.split_once('=')).find(|(k, _)| k.trim() == key).map(|(_, v)| v.trim());
        let mut l = Self::defaults();
        for (on, (key, _)) in l.switches.iter_mut().zip(SWITCHES) {
            *on = get(key).is_none_or(|v| v == "1");
        }
        if let Some(rate) = get("updates_per_second").and_then(|v| v.parse().ok()) {
            l.rate = RATES.iter().position(|r| *r == rate).unwrap_or(l.rate);
        }
        if let Some(most) = get("lights").and_then(|v| v.parse::<u32>().ok()) {
            l.most = most.clamp(1, LIGHTS);
        }
        if let Some(strength) = get("strength").and_then(|v| v.parse::<f32>().ok()).filter(|v| v.is_finite()) {
            l.strength = strength.clamp(0.1, 2.0);
        }
        l
    }

    fn save(&self) {
        let mut text = String::new();
        for (on, (key, _)) in self.switches.iter().zip(SWITCHES) {
            text.push_str(&format!("{key}={}\n", u32::from(*on)));
        }
        text.push_str(&format!("updates_per_second={}\nlights={}\nstrength={:.2}\n", RATES[self.rate], self.most, self.strength));
        let _ = storage::set(FILE, text.as_bytes());
    }

    fn apply(&self) {
        let [enabled, underwater, player, entities, items, fire] = self.switches;
        render::set_dynamic_lights(DynamicLights {
            enabled,
            updates_per_second: RATES[self.rate],
            most: self.most,
            strength: self.strength,
            underwater,
            player,
            entities,
            items,
            fire,
        });
    }

    fn label(&self, id: u32) -> String {
        let t = TEXT[lang()];
        match id {
            RATE if RATES[self.rate] == 0 => format!("{}: {}", t[0], t[1]),
            RATE => format!("{}: {}", t[0], RATES[self.rate]),
            MOST => format!("{}: {}", t[2], self.most),
            _ => format!("{}: {}%", t[3], (self.strength * 100.0).round() as u32),
        }
    }

    /// The slider's steps and where it is.
    fn slider(&self, id: u32) -> (u32, u32) {
        match id {
            RATE => (RATES.len() as u32 - 1, self.rate as u32),
            MOST => (LIGHTS - 1, self.most - 1),
            _ => (STRENGTH_STEPS, (self.strength * 10.0).round() as u32 - 1),
        }
    }

    fn page(&self) {
        let t = TEXT[lang()];
        let switch = |i: usize| {
            let state = if self.switches[i] { t[5] } else { t[6] };
            Widget::Button(ButtonWidget { id: i as u32, label: format!("{}: {state}", SWITCHES[i].1[lang()]) })
        };
        let slider = |id: u32| {
            let (steps, position) = self.slider(id);
            Widget::Slider(SliderWidget { id, label: self.label(id), steps, position })
        };
        let mut widgets = vec![switch(0), slider(RATE), slider(MOST), slider(STRENGTH)];
        widgets.extend((1..SWITCHES.len()).map(switch));
        widgets.push(Widget::Button(ButtonWidget { id: RESET, label: t[4].into() }));
        ui::set_settings_v2(&widgets);
        let mut resets: Vec<u32> = (0..SWITCHES.len() as u32).collect();
        resets.extend([RATE, MOST, STRENGTH]);
        ui::set_resets(&resets);
    }
}

impl Mod for Lights {
    fn init() -> Result<(Self, Registration), String> {
        input::register_key(KEY, SWITCHES[0].1[lang()], "key.keyboard.unknown")?;
        ui::set_settings_see_through(true);
        let l = Self::load();
        l.apply();
        l.page();
        Ok((l, Registration::new().on_frame()))
    }

    fn frame(&mut self, _seconds: f32) {
        let presses = input::poll().into_iter().filter(|e| matches!(e, Event::KeyDown(k) if k == KEY)).count();
        if presses % 2 == 1 {
            self.switches[0] = !self.switches[0];
            self.save();
            self.apply();
            self.page();
        }
    }

    fn ui_select(&mut self, id: u32, row: u32) {
        let reset = row == u32::MAX;
        let normal = Self::defaults();
        match id {
            RESET => *self = normal,
            _ if (id as usize) < SWITCHES.len() => {
                let on = &mut self.switches[id as usize];
                *on = reset || !*on;
            }
            RATE => self.rate = if reset { normal.rate } else { (row as usize).min(RATES.len() - 1) },
            MOST => self.most = if reset { normal.most } else { (row + 1).min(LIGHTS) },
            STRENGTH => self.strength = if reset { normal.strength } else { (row.min(STRENGTH_STEPS) + 1) as f32 / 10.0 },
            _ => return,
        }
        self.save();
        self.apply();
        if !reset && matches!(id, RATE | MOST | STRENGTH) {
            ui::set_slider(id, self.slider(id).1, &self.label(id));
        } else {
            self.page();
        }
    }

    fn ui_settings_opened(&mut self) {
        self.page();
    }
}

horizon_mod_sdk::export_mod!(Lights);
