//! The shader pack list (`Page::ShaderPacks`): a switch over the packs in `shaderpacks/`, one of
//! them chosen, and under it the folder, the chosen pack's own options, and Cancel, Apply and
//! Done. A choice waits for Apply or Done, so trying names out builds no pack.
use super::*;

/// What the page's buttons do.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum ShaderAct {
    /// Shaders on or off.
    Toggle,
    Folder,
    /// The chosen pack's own options.
    Options,
    Cancel,
    Apply,
    /// On the pack's own page: one of its rows, every option at its default, and Apply.
    Item(crate::shader_ui::Item),
    Reset,
    ApplyOptions,
}

/// The pack chosen on the page, by its key, and whether shaders are on.
#[derive(Clone, Debug, PartialEq, Eq)]
pub(super) struct Choice {
    pack: String,
    on: bool,
}
impl Choice {
    /// What runs now; with shaders off, the first pack stands ready.
    fn now(s: &Settings) -> Self {
        let on = !s.horizon.shader_pack.is_empty();
        let pack = if on {
            s.horizon.shader_pack.clone()
        } else {
            s.shader_packs.first().map(|p| p.key.clone()).unwrap_or_default()
        };
        Self { pack, on }
    }
}

impl OptionsUi {
    fn choice(&self, s: &Settings) -> Choice {
        self.shader_choice.clone().unwrap_or_else(|| Choice::now(s))
    }
    /// The page's widgets, and the top, the bottom and the content height of its list.
    pub(super) fn shader_list(&self, s: &Settings, w: f32, h: f32) -> (Vec<Widget>, f32, f32, f32) {
        let cx = (w / 2.0).floor();
        let (top, bottom) = (56.0, h - 58.0);
        let choice = self.choice(s);
        let text = |y: f32, text: Text, color: u32| Widget {
            x: 0.0,
            y,
            w,
            h: 9.0,
            kind: WKind::Text { text, color, centered: true },
            list: false,
            row: 0,
        };
        let press = |x: f32, y: f32, w: f32, key: &str, act: ShaderAct| button(x, y, w, tr(key), Act::Shaders(act));
        let mut out = vec![text(8.0, tr(Self::title(Page::ShaderPacks)), u32::MAX)];
        let state = Text::translate("options.generic_value", &[tr("horizon.shader_packs.shaders"), on_off(choice.on)]);
        out.push(button(cx - 150.0, 28.0, 300.0, state, Act::Shaders(ShaderAct::Toggle)));
        let list_start = out.len();
        let mut y = top + 2.0 - self.scroll;
        if s.shader_packs.is_empty() {
            out.push(text(y + 4.0, tr("horizon.shader_packs.empty"), rgba(0xBA, 0xBA, 0xBA, 255)));
            y += 18.0;
        }
        for (row, pack) in s.shader_packs.iter().enumerate() {
            let chosen = pack.key == choice.pack;
            let mut label = pack.title.clone();
            if pack.kind == crate::shader_pack_list::Kind::Horizon {
                label += &lang::get("horizon.shader_packs.kind_horizon");
            }
            let mut label = Text::literal(label);
            // Iris's list: the pack in use in yellow.
            if chosen && choice.on {
                label = label.with_color(0xFFFF55);
            }
            out.push(Widget {
                x: cx - 160.0,
                y,
                w: 320.0,
                h: 18.0,
                kind: WKind::LanguageRow { label, selected: chosen, code: pack.key.clone() },
                list: false,
                row,
            });
            y += 18.0;
        }
        let content = y + self.scroll - top + 2.0;
        out[list_start..].iter_mut().for_each(|w| w.list = true);
        out.push(press(cx - 154.0, h - 51.0, 150.0, "pack.openFolder", ShaderAct::Folder));
        let options = press(cx + 4.0, h - 51.0, 150.0, "horizon.shader_options.open", ShaderAct::Options);
        let has_pack = choice.on && s.shader_packs.iter().any(|p| p.key == choice.pack);
        out.push(if has_pack { options } else { inactive(options) });
        out.push(press(cx - 154.0, h - 27.0, 98.0, "gui.cancel", ShaderAct::Cancel));
        out.push(press(cx - 49.0, h - 27.0, 98.0, "horizon.shader_packs.apply", ShaderAct::Apply));
        out.push(button(cx + 56.0, h - 27.0, 98.0, tr("gui.done"), Act::Done));
        (out, top, bottom, content)
    }
    /// A press on the row of the pack `key`: it is chosen, shaders on with it.
    pub(super) fn choose_shader_pack(&mut self, key: String) {
        self.shader_choice = Some(Choice { pack: key, on: true });
        self.relayout();
    }
    pub(super) fn shader_act(&mut self, s: &mut Settings, act: ShaderAct) -> Vec<Event> {
        let mut events = Vec::new();
        match act {
            ShaderAct::Toggle => {
                let mut choice = self.choice(s);
                choice.on = !choice.on && !choice.pack.is_empty();
                self.shader_choice = Some(choice);
            }
            ShaderAct::Folder => events.push(Event::OpenShaderPackFolder),
            ShaderAct::Options => {
                events = self.apply_shader_choice(s);
                if !events.contains(&Event::OpenShaderOptions) {
                    events.push(Event::OpenShaderOptions);
                }
                self.push(Page::ShaderOptions);
            }
            ShaderAct::Cancel => {
                self.shader_choice = None;
                events = self.back(s);
            }
            ShaderAct::Apply => events = self.apply_shader_choice(s),
            ShaderAct::Item(item) => self.press_pack_item(s, item, false),
            ShaderAct::Reset => self.press_pack_item(s, crate::shader_ui::Item::Reset, false),
            ShaderAct::ApplyOptions => events = self.apply_pack_options(s),
        }
        self.relayout();
        events
    }
    /// Runs what the page has chosen, when it isn't what runs already.
    pub(super) fn apply_shader_choice(&mut self, s: &mut Settings) -> Vec<Event> {
        let Some(choice) = self.shader_choice.take() else {
            return Vec::new();
        };
        let pack = if choice.on { choice.pack } else { String::new() };
        if pack == s.horizon.shader_pack {
            return Vec::new();
        }
        self.shader.pick_pack(s, pack)
    }
}
