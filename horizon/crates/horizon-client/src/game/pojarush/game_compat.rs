//! Small engine helpers Pojarush's mod runtime reads, kept from before the engine moved them.
use super::Game;
use horizon_client::options_ui::Event;

impl Game<'_> {
    /// One `options.txt` value changed and applied as the Options screens apply a change
    /// (a mod's `settings.set-option`).
    pub(in crate::game) fn apply_option(&mut self, key: &str, value: &str) -> super::Result<()> {
        self.settings = self.settings.with_option(key, value)?;
        self.handle_option_events(vec![Event::Changed])?;
        match key {
            "lang" => self.load_language(&self.settings.language.clone()),
            "resourcePacks" | "incompatibleResourcePacks" => self.reload_packs(),
            _ => {}
        }
        Ok(())
    }
    /// One use click for the server, as the mouse sends one.
    pub(in crate::game) fn remote_press_use(&mut self) {
        if let Some(remote) = self.remote.as_mut() {
            remote.press(horizon_client::interaction_input::Button::Use);
        }
    }
    /// One attack click for the server, as the mouse sends one.
    pub(in crate::game) fn remote_press_attack(&mut self) {
        if let Some(remote) = self.remote.as_mut() {
            remote.press(horizon_client::interaction_input::Button::Attack);
        }
    }
    /// The server's player list as (name, UUID, ping, game mode), in the list's order.
    pub(in crate::game) fn remote_tab_entries(&self) -> Vec<(String, u128, i32, i32)> {
        self.remote.as_ref().map_or_else(Vec::new, |r| r.tab_entries())
    }
    /// The minimap of Pojarush's mods (`render.set-minimap`), as the engine draws one.
    pub(in crate::game) fn pojarush_minimap(&self) -> Option<mod_api::Minimap> {
        self.mod_minimap().map(|m| mod_api::Minimap {
            corner: m.corner,
            size: m.size,
            blocks_per_pixel: m.blocks_per_pixel,
            rotate: m.rotate,
            round: m.round,
        })
    }
    /// The graphics settings with a Pojarush mod's upscaler over them (GGTU's
    /// `render.set-upscaler`): its resolution, temporal upscaling, sharpness and frame
    /// generation, mapped onto the engine's own.
    pub(in crate::game) fn graphics_with_mods(&self) -> horizon_client::graphics::Graphics {
        let mut g = self.settings.horizon.clone();
        if let Some(u) = self.extras.upscaler {
            g.resolution_scale = u.render_scale.clamp(25, 200);
            g.dynamic_resolution = false;
            if u.temporal {
                g.taa = true;
                g.fxaa = false;
                g.msaa4x = false;
            }
            g.upscaling_sharpness = (u.sharpness * 100.0).round().clamp(0.0, 100.0) as u32;
            if (u.frame_generation & 0xFF) > 1 {
                g.frame_generation = horizon_client::graphics::FrameGeneration::Fsr31;
            }
            let flags = |bit: u32| (u.frame_generation & 0xFF) > 1 && u.frame_generation & bit != 0;
            horizon_client::gfx::FRAME_GEN_REAL_ENTITIES.store(flags(0x100), std::sync::atomic::Ordering::Relaxed);
            horizon_client::gfx::FRAME_GEN_ADAPTIVE.store(flags(0x200), std::sync::atomic::Ordering::Relaxed);
        } else {
            horizon_client::gfx::FRAME_GEN_REAL_ENTITIES.store(false, std::sync::atomic::Ordering::Relaxed);
            horizon_client::gfx::FRAME_GEN_ADAPTIVE.store(false, std::sync::atomic::Ordering::Relaxed);
        }
        g
    }
}
