// game-module-cfg: feature = "mods"
//! A mod's entity and cape boxes (`ui.entity-widget`): an entity or a cape drawn in a box.
use super::{Game, perspective::player_preview_quads};
use horizon_client::{hud::HudBatch, mobs::Mob};

impl Game<'_> {
    /// A cape alone in `[x0, y0, x1, y1]`, its texture at `uv` in the GUI
    /// atlas, swinging slowly to show its sides (a mod's `cape:` entity box).
    pub(in crate::game) fn draw_cape_box(&self, batch: &mut HudBatch, [x0, y0, x1, y1]: [f32; 4], uv: [f32; 4]) {
        let Some(kind) = self.res.player_type().clone() else {
            return;
        };
        let mut m = Mob::new(0, kind, horizon_core::geometry::Vec3::new(0.0, 0.0, 0.0), 0.0);
        let seconds = self.started.elapsed().as_secs_f32();
        m.body_yaw = (seconds * 0.9).sin() * 40.0;
        m.previous_body_yaw = m.body_yaw;
        m.yaw = m.body_yaw;
        m.head_yaw = m.body_yaw;
        m.previous_head_yaw = m.head_yaw;
        m.previous = m.position;
        let camera = glam::DVec3::new(m.position.x, m.position.y, m.position.z);
        let base = horizon_client::mobs::render::base_transform(&m, 1.0, camera);
        let mut verts = Vec::new();
        let sprites = &self.gui.atlas.sprites;
        horizon_client::mobs::render::cape(
            &m,
            1.0,
            base,
            uv,
            240 | 240 << 8,
            self.res.mob_data(),
            &|name| sprites.get(name).map(|r| [r.u0, r.v0, r.u1, r.v1]),
            &mut verts,
        );
        if verts.is_empty() {
            return;
        }
        let (cx, cy) = ((x0 + x1) / 2.0, (y0 + y1) / 2.0);
        let size = ((y1 - y0) * 0.9 / 1.05).min((x1 - x0) * 0.9 / 0.7);
        let gui = glam::Mat4::from_translation(glam::Vec3::new(cx, cy, 0.0))
            * glam::Mat4::from_scale(glam::Vec3::new(size, size, -size))
            * glam::Mat4::from_translation(glam::Vec3::new(0.0, 1.4 - 0.5, 0.0))
            * glam::Mat4::from_rotation_z(std::f32::consts::PI);
        let quads = player_preview_quads(verts, gui, None, &self.gui.atlas.sprites);
        let start = batch.vertices.len();
        for (_, p, uv, color, _) in quads {
            batch.quad_3d(p, uv, color);
        }
        batch.depth_since(start, [x0, y0, x1, y1]);
    }
    /// A mod's entity box (`ui.entity-widget`): the player as they look, or an entity of
    /// type `entity` standing still, in `[x0, x1) x [y0, y1)`, turned toward the cursor when
    /// `follow` (else facing out).
    #[allow(clippy::too_many_arguments)]
    pub(in crate::game) fn draw_entity_box(
        &self,
        batch: &mut HudBatch,
        x0: f32,
        y0: f32,
        x1: f32,
        y1: f32,
        entity: &str,
        follow: bool,
    ) {
        let (cx, cy) = ((x0 + x1) / 2.0, (y0 + y1) / 2.0);
        let look = if follow { self.cursor.input() } else { (cx, cy) };
        if entity == "player" || entity == "player:back" {
            let size = ((y1 - y0) / 2.3).min((x1 - x0) / 1.2);
            self.draw_player_preview_at(batch, x0, y0, x1, y1, size, 0.0625, look, entity == "player:back");
            return;
        }
        if entity == "column" {
            return;
        }
        let kind = if entity.contains(':') {
            entity.to_owned()
        } else {
            format!("minecraft:{entity}")
        };
        let Some(t) = self.res.mob_types().get(&kind).cloned() else {
            return;
        };
        let (height, width) = (t.height.max(0.2) as f32, t.width.max(0.2) as f32);
        let size = ((y1 - y0) * 0.8 / height).min((x1 - x0) * 0.8 / width.max(height * 0.5));
        let mut m = horizon_client::mobs::Mob::new(0, t, horizon_core::geometry::Vec3::new(0.0, 0.0, 0.0), 0.0);
        let x_angle = ((cx - look.0) / 40.0).atan();
        let y_angle = ((cy - look.1) / 40.0).atan();
        m.body_yaw = 180.0 + x_angle * 20.0;
        m.previous_body_yaw = m.body_yaw;
        m.yaw = m.body_yaw;
        m.head_yaw = m.body_yaw + x_angle * 20.0;
        m.previous_head_yaw = m.head_yaw;
        m.head_pitch = -y_angle * 20.0;
        m.previous_head_pitch = m.head_pitch;
        m.previous = m.position;
        let camera = glam::DVec3::new(m.position.x, m.position.y, m.position.z);
        let atlas = &self.gui.atlas;
        let lookup = |name: &str| atlas.sprites.get(name).map(|r| [r.u0, r.v0, r.u1, r.v1]);
        let mut verts = Vec::new();
        horizon_client::mobs::render::render(
            &m,
            1.0,
            camera,
            &lookup,
            240 | 240 << 8,
            self.res.mob_data(),
            &mut verts,
        );
        let gui = glam::Mat4::from_translation(glam::Vec3::new(cx, cy, 0.0))
            * glam::Mat4::from_scale(glam::Vec3::new(size, size, -size))
            * glam::Mat4::from_translation(glam::Vec3::new(0.0, height / 2.0, 0.0))
            * glam::Mat4::from_rotation_z(std::f32::consts::PI)
            * glam::Mat4::from_rotation_x((y_angle * 20.0).to_radians());
        let quads = player_preview_quads(verts, gui, None, &atlas.sprites);
        let start = batch.vertices.len();
        for (_, p, uv, color, _) in quads {
            batch.quad_3d(p, uv, color);
        }
        batch.depth_since(start, [x0, y0, x1, y1]);
    }
}
