use horizon_mod_sdk::{
    Mod, Registration,
    input::{self, Event},
    render, storage,
    ui::{self, ButtonWidget, WidgetV2 as Widget},
};

const KEY: &str = "toggle";
const FILE: &str = "pojarush_firstperson.txt";
const ENABLED: u32 = 1;
const HIDE_HAND: u32 = 2;
const RESET: u32 = 3;

const LANGS: [(&str, [&str; 5]); 3] = [
    ("en", ["First person body", "Hide vanilla hand", "Reset to defaults", "On", "Off"]),
    ("pt_br", ["Corpo em primeira pessoa", "Esconder mão vanilla", "Restaurar padrões", "Ligado", "Desligado"]),
    ("pt_pt", ["Corpo na primeira pessoa", "Esconder mão vanilla", "Repor predefinições", "Ligado", "Desligado"]),
];

fn strings() -> &'static [&'static str; 5] {
    let code = ui::language().to_lowercase();
    let find = |c: &str| LANGS.iter().find(|(l, _)| *l == c).map(|(_, s)| s);
    find(&code)
        .or_else(|| code.starts_with("pt").then(|| find("pt_br")).flatten())
        .unwrap_or(&LANGS[0].1)
}

struct FirstPerson {
    enabled: bool,
    hide_hand: bool,
}

impl FirstPerson {
    fn load() -> Self {
        let text = storage::get(FILE).and_then(|v| String::from_utf8(v).ok()).unwrap_or_default();
        let get = |key: &str, default: bool| {
            text.lines()
                .filter_map(|l| l.split_once('='))
                .find(|(k, _)| k.trim() == key)
                .map_or(default, |(_, v)| v.trim() == "1")
        };
        Self { enabled: get("enabled", true), hide_hand: get("hide_hand", false) }
    }

    fn save(&self) {
        let text = format!("enabled={}\nhide_hand={}\n", u32::from(self.enabled), u32::from(self.hide_hand));
        let _ = storage::set(FILE, text.as_bytes());
    }

    fn apply(&self) {
        render::set_first_person_body(self.enabled);
        render::set_first_person_hand_hidden(self.enabled && self.hide_hand);
    }

    fn page(&self) {
        let t = strings();
        let state = |on: bool| if on { t[3] } else { t[4] };
        ui::set_settings_v2(&[
            Widget::Button(ButtonWidget { id: ENABLED, label: format!("{}: {}", t[0], state(self.enabled)) }),
            Widget::Button(ButtonWidget { id: HIDE_HAND, label: format!("{}: {}", t[1], state(self.hide_hand)) }),
            Widget::Button(ButtonWidget { id: RESET, label: t[2].into() }),
        ]);
        ui::set_resets(&[ENABLED, HIDE_HAND]);
    }

    fn changed(&self) {
        self.save();
        self.apply();
        self.page();
    }
}

impl Mod for FirstPerson {
    fn init() -> Result<(Self, Registration), String> {
        input::register_key(KEY, "First person body", "key.keyboard.f6")?;
        let fp = Self::load();
        fp.apply();
        fp.page();
        Ok((fp, Registration::new().on_frame()))
    }

    fn frame(&mut self, _seconds: f32) {
        let mut toggled = false;
        for event in input::poll() {
            if matches!(event, Event::KeyDown(ref k) if k == KEY) {
                self.enabled = !self.enabled;
                toggled = true;
            }
        }
        if toggled {
            self.changed();
        }
    }

    fn ui_select(&mut self, id: u32, row: u32) {
        let reset = row == u32::MAX;
        match id {
            ENABLED => self.enabled = reset || !self.enabled,
            HIDE_HAND => self.hide_hand = !reset && !self.hide_hand,
            RESET => {
                self.enabled = true;
                self.hide_hand = false;
            }
            _ => return,
        }
        self.changed();
    }

    fn ui_settings_opened(&mut self) {
        self.page();
    }
}

horizon_mod_sdk::export_mod!(FirstPerson);
