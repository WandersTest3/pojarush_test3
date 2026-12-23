//! A shader pack's own options (`Page::ShaderOptions`), over the shader pack list they open from:
//! the pack's screens in the columns it asks for, a button or a slider an option, its texts in its
//! own colours. A Shift click puts an option back at the pack's default. The changes wait for
//! Apply, Done or leaving, so trying values out builds no pack.
use super::*;
use crate::settings_shell::Screen as _;
use super::shader_list::ShaderAct;
use crate::shader_ui::{self, Item};

/// The widest a row of more than two columns gets, and the room between two of its widgets.
const WIDE_ROW: f32 = 400.0;
const GAP: f32 = 4.0;

impl OptionsUi {
    /// The page's widgets, and the top, the bottom and the content height of its list.
    pub(super) fn pack_page(&self, s: &Settings, w: f32, h: f32) -> (Vec<Widget>, f32, f32, f32) {
        let cx = (w / 2.0).floor();
        let (top, bottom) = (33.0, h - 33.0);
        let page = shader_ui::laid_out(s, self.shader.at());
        let title = page.as_ref().map_or_else(|| tr(Self::title(Page::ShaderOptions)), |p| p.title.clone());
        let text = |y: f32, text: Text, color: u32| Widget {
            x: 0.0,
            y,
            w,
            h: 9.0,
            kind: WKind::Text { text, color, centered: true },
            list: false,
            row: 0,
        };
        let mut out = vec![text(12.0, title, u32::MAX)];
        let list_start = out.len();
        let mut y = top + 2.0 - self.scroll;
        if let Some(page) = &page {
            let columns = page.columns.max(1);
            let (row_w, gap) = match columns {
                1 | 2 => (310.0, 10.0),
                _ => (WIDE_ROW.min(w - 24.0), GAP),
            };
            let cell_w = ((row_w - gap * (columns - 1) as f32) / columns as f32).floor();
            let left = cx - (row_w / 2.0).floor();
            for (row, cells) in page.cells.chunks(columns).enumerate() {
                for (column, item) in cells.iter().enumerate() {
                    let Some(item) = *item else { continue };
                    let x = left + column as f32 * (cell_w + gap);
                    let label = shader_ui::label(item, s);
                    let mut widget = button(x, y + 2.0, cell_w, label.clone(), Act::Shaders(ShaderAct::Item(item)));
                    if let Some(value) = shader_ui::slider(item, s) {
                        widget.kind = WKind::PackSlider { label, value, item };
                    }
                    widget.row = row;
                    out.push(widget);
                }
                y += 25.0;
            }
        } else {
            out.push(text(y + 6.0, tr("horizon.shader_options.loading"), rgba(0xBA, 0xBA, 0xBA, 255)));
            y += 20.0;
        }
        let content = y + self.scroll - top + 2.0;
        out[list_start..].iter_mut().for_each(|w| w.list = true);
        let act = |x: f32, key: &str, act: ShaderAct, active: bool| {
            let widget = button(x, h - 27.0, 98.0, tr(key), Act::Shaders(act));
            if active { widget } else { inactive(widget) }
        };
        out.push(act(cx - 154.0, "controls.reset", ShaderAct::Reset, page.is_some()));
        out.push(act(cx - 49.0, "horizon.shader_packs.apply", ShaderAct::ApplyOptions, self.shader.pending(s)));
        out.push(button(cx + 56.0, h - 27.0, 98.0, tr("gui.done"), Act::Done));
        (out, top, bottom, content)
    }

    /// A press on one of the pack's rows (`back`: the other mouse button): a link opens its screen,
    /// an option steps, or goes back to the pack's default with Shift held.
    pub(super) fn press_pack_item(&mut self, s: &mut Settings, item: Item, back: bool) {
        if let Item::Link(at) = item {
            self.shader.path.push(at);
            self.scroll = 0.0;
        } else if !(self.shift && self.shader.to_default(s, item)) {
            self.shader.press(s, item, back);
        }
        self.relayout();
    }
    /// The held slider of the pack's option `item` moved to `at`.
    pub(super) fn slide_pack_item(&mut self, s: &mut Settings, item: Item, at: f32) {
        self.pack_dragging = Some((item, at));
        self.shader.slide(s, item, at);
        self.relayout();
    }
    /// A press on a slider: it follows the pointer, or with Shift goes back to the default.
    pub(super) fn press_pack_slider(&mut self, s: &mut Settings, item: Item, at: f32) -> Vec<Event> {
        if self.shift && self.shader.to_default(s, item) {
            self.relayout();
            return vec![Event::ButtonClick];
        }
        self.slide_pack_item(s, item, at);
        Vec::new()
    }
    /// The focused slider one stop on, or back.
    pub(super) fn step_pack_slider(&mut self, s: &mut Settings, item: Item, forward: bool) {
        if let (Some(at), Some(steps)) = (shader_ui::slider(item, s), shader_ui::slider_steps(item, s)) {
            let step = 1.0 / steps as f32;
            self.shader.slide(s, item, (at + if forward { step } else { -step }).clamp(0.0, 1.0));
            self.relayout();
        }
    }
    /// Back from a screen of the pack to the one that opened it. False on its main screen.
    pub(super) fn leave_pack_screen(&mut self) -> bool {
        let left = self.shader.path.pop().is_some();
        if left {
            self.scroll = 0.0;
            self.focus = None;
        }
        left
    }
    pub(super) fn apply_pack_options(&mut self, s: &mut Settings) -> Vec<Event> {
        let outputs = self.shader.apply(s);
        self.shell_events(s, outputs)
    }
}
