//! Pojarush's own zoom and FPS counter at work (`horizon_client::pojarush` has what they are set
//! to), its keys, and the Mods button of the title screen and the pause menu.
use super::{
    Game, Screen,
    mod_input::{ModUpscaler, ModZoom},
};
use horizon_client::{
    hud::{HudBatch, rgba},
    options_ui::Page,
    pojarush::{KEYS, Opt, ZOOM_STEPS},
};
use std::time::Duration;

/// The FPS counter's place among the HUD areas a finger or the mouse can drag; the mods' follow
/// their indices.
pub(super) const FPS_AREA: usize = usize::MAX;
/// The least and the most the wheel zooms to.
const ZOOM_RANGE: (f32, f32) = (0.10, 200.0);
const LINE_H: f32 = 10.0;

pub(super) struct Own {
    zooming: bool,
    /// The magnification the view goes to, and the one it is at.
    target: f32,
    zoom: f32,
    /// The counter's top left corner while it is dragged, in its own pixels.
    dragged: Option<(f32, f32)>,
    /// The HUD area held with the mouse, and the cursor's last position in GUI pixels.
    mouse: Option<(usize, f32, f32)>,
}
impl Default for Own {
    fn default() -> Self {
        Self {
            zooming: false,
            target: 1.0,
            zoom: 1.0,
            dragged: None,
            mouse: None,
        }
    }
}

/// The FPS counter as it is drawn, in pixels of its own size.
struct Counter {
    lines: Vec<String>,
    scale: f32,
    pad: f32,
    size: (f32, f32),
    /// The room its top left corner has on the screen.
    room: (f32, f32),
    at: (f32, f32),
}

/// What the counter's colour says about `fps` when it follows it.
fn fps_color(fps: u32) -> u32 {
    match fps {
        75.. => rgba(0xB0, 0x60, 0xFF, 255),
        60.. => rgba(0x55, 0xFF, 0x55, 255),
        30.. => rgba(0xFF, 0xFF, 0x55, 255),
        _ => rgba(0xFF, 0x55, 0x55, 255),
    }
}

/// One frame of the way from `zoom` to `target`: even steps of magnification, quick at first.
fn zoom_step(zoom: f32, target: f32, speed: f32, seconds: f32) -> f32 {
    let part = 1.0 - (-2.4 * speed * seconds).exp();
    let next = (zoom.ln() + (target.ln() - zoom.ln()) * part).exp();
    if (next - target).abs() < 0.005 * target.max(1.0) {
        target
    } else {
        next
    }
}

impl Game<'_> {
    /// One of Pojarush's keys went down or up, on the keyboard or the mouse.
    pub(super) fn own_key(&mut self, name: &str, pressed: bool) {
        let Some(at) = KEYS.iter().position(|(key, ..)| self.settings.keys.get(key) == name) else {
            return;
        };
        if !pressed {
            if at == 0 && !self.settings.own.on(Opt::ZoomKey) {
                self.stop_zoom();
            }
            return;
        }
        if !self.native_playing() {
            return;
        }
        match at {
            0 if self.own.zooming => {
                if self.settings.own.on(Opt::ZoomKey) {
                    self.stop_zoom();
                }
            }
            0 if self.settings.own.on(Opt::Zoom) => {
                self.own.zooming = true;
                self.own.target = self.settings.own.get(Opt::ZoomLevel) as f32;
            }
            1 => self.open_shader_page(Page::ShaderPacks),
            2 => self.reload_shader_pack(),
            3 => self.open_mod_list(),
            _ => {}
        }
    }
    fn stop_zoom(&mut self) {
        self.own.zooming = false;
        self.own.target = 1.0;
    }
    /// The wheel while zoomed: farther in or out. Whether it was taken.
    pub(super) fn own_wheel(&mut self, steps: f32) -> bool {
        if self.own.zooming {
            let step = ZOOM_STEPS[self.settings.own.get(Opt::ZoomStep) as usize];
            self.own.target = (self.own.target * step.powf(steps)).clamp(ZOOM_RANGE.0, ZOOM_RANGE.1);
        }
        self.own.zooming
    }
    /// Once a frame: the title's Mods button, the fingers on HUD areas, and the zoom's way to where it goes. A screen over
    /// the world lets the key go.
    pub(super) fn own_frame(&mut self, elapsed: Duration) {
        if self.title.is_some() {
            let icon = self.mods_button_icon();
            if let Some(title) = self.title.as_mut() {
                title.mod_icon = icon;
            }
        }
        #[cfg(target_os = "android")]
        {
            crate::android::set_hud_drag_areas(self.hud_areas());
            for (area, dx, dy, done) in crate::android::take_hud_drag_moves() {
                self.drag_hud_area(area, dx, dy, done);
            }
        }
        let own = &self.settings.own;
        let released = !own.on(Opt::ZoomKey) && !self.native_playing();
        if self.own.zooming && (released || !own.on(Opt::Zoom)) {
            self.stop_zoom();
        }
        if self.own.zoom != self.own.target {
            let speed = self.settings.own.get(Opt::ZoomSpeed) as f32;
            self.own.zoom = zoom_step(self.own.zoom, self.own.target, speed, elapsed.as_secs_f32());
        }
    }
    /// The zoom while playing: Pojarush's, else the strongest one a mod asks for. The spyglass's
    /// own view wins.
    pub(super) fn mod_zoom(&self) -> Option<ModZoom> {
        if !self.native_playing() || self.scoping() {
            return None;
        }
        let factor = self.own.zoom;
        if factor != 1.0 {
            let steady = self.settings.own.on(Opt::ZoomSteady);
            let turn = if steady { (1.0 / factor).min(1.0) } else { 1.0 };
            return Some(ModZoom { factor, smooth: false, turn });
        }
        #[cfg(feature = "mods")]
        return self.pmods.mods.zoom().map(|z| ModZoom {
            factor: z.factor,
            smooth: z.smooth,
            turn: z.turn,
        });
        #[cfg(not(feature = "mods"))]
        None
    }

    fn fps_counter(&self, width: f32, height: f32) -> Option<Counter> {
        let own = &self.settings.own;
        if !own.on(Opt::Fps) {
            return None;
        }
        let (fps, min, low) = self.frame_reading();
        let mut lines = vec![format!("{fps} fps")];
        if own.on(Opt::FpsLows) {
            lines.extend([format!("min {min}"), format!("1% low {low}")]);
        }
        let scale = own.get(Opt::FpsSize) as f32 / 100.0;
        let pad = own.get(Opt::FpsPad) as f32 / 2.0;
        let text_w = lines
            .iter()
            .map(|l| HudBatch::text_width(&self.gui.atlas, l))
            .fold(0.0, f32::max);
        let size = (text_w + pad * 2.0, lines.len() as f32 * LINE_H + pad * 2.0 - 1.0);
        let room = ((width / scale - size.0).max(0.0), (height / scale - size.1).max(0.0));
        let part = |opt| own.get(opt) as f32 / 1000.0;
        let at = self.own.dragged.unwrap_or((room.0 * part(Opt::FpsX), room.1 * part(Opt::FpsY)));
        Some(Counter { lines, scale, pad, size, room, at })
    }
    /// The FPS counter, over everything the game draws; not in a screenshot, which is of the game
    /// and not of its frame rate.
    pub(super) fn draw_fps_counter(&self, batch: &mut HudBatch) {
        if self.renderer.as_ref().is_some_and(|r| r.screenshot.is_some()) {
            return;
        }
        let Some(c) = self.fps_counter(batch.width, batch.height) else {
            return;
        };
        let (own, atlas) = (&self.settings.own, &self.gui.atlas);
        let start = batch.vertices.len();
        let (x, y) = c.at;
        if own.on(Opt::FpsBackground) {
            let alpha = (own.get(Opt::FpsOpacity) * 255 / 100) as u8;
            batch.fill(atlas, x, y, c.size.0, c.size.1, rgba(0, 0, 0, alpha));
        }
        let color = match own.get(Opt::FpsColor) {
            0 => u32::MAX,
            1 => rgba(0xB9, 0x8C, 0xF2, 255),
            2 => rgba(0x55, 0xFF, 0x55, 255),
            3 => rgba(0xFF, 0xFF, 0x55, 255),
            _ => fps_color(self.frame_reading().0),
        };
        for (row, line) in c.lines.iter().enumerate() {
            let color = if row == 0 { color } else { u32::MAX };
            let line = horizon_client::text::Text::literal(line.clone());
            batch.text_styled(atlas, &line, x + c.pad, y + c.pad + row as f32 * LINE_H, color, true);
        }
        batch.scale_since(start, 0.0, 0.0, c.scale, c.scale);
    }
    /// Where the FPS counter can be taken to be moved, `[x, y, width, height]` on the screen.
    pub(super) fn fps_area(&self) -> Option<[f32; 4]> {
        let (width, height) = self.gui_size();
        let c = self.fps_counter(width, height)?;
        Some([c.at.0, c.at.1, c.size.0, c.size.1].map(|v| v * c.scale))
    }
    /// The held FPS counter moved by `(dx, dy)` on the screen; `done` when it is let go.
    pub(super) fn drag_fps(&mut self, dx: f32, dy: f32, done: bool) {
        let (width, height) = self.gui_size();
        let Some(c) = self.fps_counter(width, height) else {
            return;
        };
        let x = (c.at.0 + dx / c.scale).clamp(0.0, c.room.0);
        let y = (c.at.1 + dy / c.scale).clamp(0.0, c.room.1);
        self.own.dragged = (!done).then_some((x, y));
        let part = |at: f32, room: f32| (at / room.max(1.0) * 1000.0).round() as i32;
        self.settings.own.set(Opt::FpsX, part(x, c.room.0));
        self.settings.own.set(Opt::FpsY, part(y, c.room.1));
        if done {
            self.settings.save(&Self::options_path());
        }
    }

    /// The HUD areas that can be dragged: the FPS counter's and the mods'.
    fn hud_areas(&self) -> Vec<(usize, [f32; 4])> {
        #[cfg(feature = "mods")]
        let mut areas = self.pmods.mods.hud_drag_areas();
        #[cfg(not(feature = "mods"))]
        let mut areas = Vec::new();
        areas.extend(self.fps_area().map(|area| (FPS_AREA, area)));
        areas
    }
    fn drag_hud_area(&mut self, area: usize, dx: f32, dy: f32, done: bool) {
        if area == FPS_AREA {
            self.drag_fps(dx, dy, done);
            return;
        }
        #[cfg(feature = "mods")]
        self.pmods.mods.push_hud_drag(area, dx, dy, done);
    }
    /// The left button over a HUD area while the cursor is free, in any screen: the drag starts
    /// and the click goes no further. Release ends it. True when the event is taken.
    pub(super) fn hud_mouse(&mut self, pressed: bool) -> bool {
        let (x, y) = self.cursor.input();
        if !pressed {
            let held = self.own.mouse.take();
            if let Some((area, last_x, last_y)) = held {
                self.drag_hud_area(area, x - last_x, y - last_y, true);
            }
            return held.is_some();
        }
        if self.captured {
            return false;
        }
        let within = |at: f32, start: f32, length: f32| (start - 2.0..=start + length + 2.0).contains(&at);
        let mut areas = self.hud_areas().into_iter().rev();
        let hit = areas.find(|(_, r)| within(x, r[0], r[2]) && within(y, r[1], r[3]));
        self.own.mouse = hit.map(|(area, _)| (area, x, y));
        self.own.mouse.is_some()
    }
    /// The cursor moved: a held HUD area follows it.
    pub(super) fn hud_mouse_move(&mut self) {
        let (x, y) = self.cursor.input();
        if let Some((area, last_x, last_y)) = self.own.mouse {
            self.drag_hud_area(area, x - last_x, y - last_y, false);
            self.own.mouse = Some((area, x, y));
        }
    }

    /// The upscaler the first mod running one asks for (`render.set-upscaler`).
    pub(super) fn mod_upscaler(&self) -> Option<ModUpscaler> {
        #[cfg(feature = "mods")]
        return self.pmods.mods.upscaler().map(|u| ModUpscaler {
            render_scale: u.render_scale,
            temporal: u.temporal,
            sharpness: u.sharpness,
            frame_generation: u.frame_generation,
        });
        #[cfg(not(feature = "mods"))]
        None
    }

    /// The shader pack list, or the running pack's options over it, from anywhere.
    pub(super) fn open_shader_page(&mut self, page: Page) {
        let from = self.pmods.settings_from.take();
        #[cfg(feature = "mods")]
        {
            self.pmods.screen = None;
        }
        if self.screen == Screen::Playing && self.title.is_none() {
            self.capture(false);
        }
        match from {
            Some(from) => self.open_options_at(self.title.is_some(), from),
            None => self.open_options(self.title.is_some()),
        }
        self.ui.options.show(Page::ShaderPacks);
        self.settings.shader_packs =
            horizon_client::shader_pack_list::scan(&Self::shader_packs_dir());
        if page == Page::ShaderOptions {
            self.settings.shader_options = None;
            self.ui.options.show(Page::ShaderOptions);
        }
    }
    /// Reads the running shader pack again from its files.
    pub(super) fn reload_shader_pack(&mut self) {
        self.pack_ids = None;
        if let Some(renderer) = &mut self.renderer {
            renderer.unload_shader_pack();
        }
    }
    /// The Mods screen, from the game, the pause menu or the title.
    pub(super) fn open_mod_list(&mut self) {
        if self.screen == Screen::Playing && self.title.is_none() {
            self.capture(false);
        }
        self.open_options_at(self.title.is_some(), Page::Mods);
    }
    /// The picture on the Mods button, in the GUI's atlas.
    pub(super) fn mods_button_icon(&mut self) -> Option<[f32; 4]> {
        self.model_texture(std::path::Path::new(super::mod_models::OWN), "mod_menu.png")
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::game::native_entity_refs::tests::with_client_game;
    use winit::keyboard::KeyCode;

    #[test]
    fn the_zoom_gets_there_at_any_frame_rate() {
        for fps in [20.0, 60.0, 240.0] {
            let mut zoom = 1.0;
            for _ in 0..(fps as usize) {
                let next = zoom_step(zoom, 8.0, 6.0, 1.0 / fps);
                assert!(next >= zoom);
                zoom = next;
            }
            assert_eq!(zoom, 8.0);
        }
    }

    #[test]
    fn holding_the_key_zooms_and_the_wheel_goes_farther() {
        with_client_game(|game| {
            game.screen = Screen::Playing;
            let second = Duration::from_secs(1);
            game.pr_key_event(KeyCode::KeyC, true, false);
            assert!(game.own_wheel(1.0));
            game.own_frame(second);
            let zoom = game.mod_zoom().unwrap();
            assert!(zoom.factor > 11.0 && zoom.turn < 0.1);
            game.pr_key_event(KeyCode::KeyC, false, false);
            game.own_frame(second);
            assert!(game.mod_zoom().is_none() && !game.own_wheel(1.0));
            // Alternating, the key's release changes nothing and a second press ends it.
            game.settings.own.set(Opt::ZoomKey, 1);
            for zoomed in [true, false] {
                game.pr_key_event(KeyCode::KeyC, true, false);
                game.pr_key_event(KeyCode::KeyC, false, false);
                game.own_frame(second);
                assert_eq!(game.mod_zoom().is_some(), zoomed);
            }
        });
    }

    #[test]
    fn the_counter_follows_the_finger_and_stays_on_the_screen() {
        with_client_game(|game| {
            game.settings.own.set(Opt::FpsSize, 150);
            let before = game.fps_area().unwrap();
            for _ in 0..10 {
                game.drag_fps(0.7, 0.0, false);
            }
            let after = game.fps_area().unwrap();
            assert!((after[0] - before[0] - 7.0).abs() < 0.01, "{before:?} {after:?}");
            game.drag_fps(9999.0, 9999.0, true);
            let (width, height) = game.gui_size();
            let [x, y, w, h] = game.fps_area().unwrap();
            assert!((x + w - width).abs() < 0.01 && (y + h - height).abs() < 0.01);
            assert_eq!(game.settings.own.get(Opt::FpsCorner), 4);
        });
    }
    #[test]
    #[ignore = "daily"]
    fn combos_click_one_slot_after_the_other() {
        with_client_game(|game| {
            game.screen = Screen::Playing;
            game.start_combo([2, 6], 3, true).unwrap();
            assert_eq!(game.selected, 2);
            // A tap meanwhile changes nothing.
            game.start_combo([4, 5], 1, true).unwrap();
            for _ in 0..2 {
                game.next_combo_click().unwrap();
                assert_eq!(game.selected, 2);
            }
            game.next_combo_click().unwrap();
            assert_eq!((game.selected, game.combo.len()), (6, 0));
            // Nobody in the crosshair: no hit, and the slot stays.
            game.start_combo([0, 1], 1, false).unwrap();
            for _ in 0..40 {
                game.next_combo_click().unwrap();
            }
            assert_eq!((game.selected, game.combo.len()), (6, 0));
            // A screen that opens in the middle ends it.
            game.start_combo([2, 6], 9, true).unwrap();
            game.screen = Screen::Paused;
            game.next_combo_click().unwrap();
            assert!(game.combo.is_empty());
        });
    }

    #[test]
    #[ignore = "daily"]
    fn a_new_atlas_gets_the_mods_button_picture_again() {
        with_client_game(|game| {
            game.map_patches.clear();
            if game.mods_button_icon().is_none() {
                // The test's atlas has no room for pictures.
                return;
            }
            assert_eq!(game.map_patches.len(), 1);
            game.map_patches.clear();
            game.mods_button_icon();
            assert!(game.map_patches.is_empty());
            game.forget_atlas_slots();
            assert!(game.mods_button_icon().is_some());
            assert_eq!(game.map_patches.len(), 1);
        });
    }
}
