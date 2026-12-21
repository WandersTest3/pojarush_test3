//! Pojarush's first-person body for 0.1 mods (`render.set-first-person-body`,
//! `render.set-first-person-hand-hidden`) and the parts they hide
//! (`render.hide-player-parts`), drawn through the engine's own first-person body.
use super::Game;

/// How far back the first-person body is drawn, in blocks.
const FIRST_PERSON_BODY_BACK: f64 = 0.28;
/// How far behind the eye the neck sits in a horizontal pose, in blocks.
const FIRST_PERSON_BODY_NECK: f64 = 0.35;

fn wrap(d: f32) -> f32 {
    let d = d % 360.0;
    if d >= 180.0 {
        d - 360.0
    } else if d < -180.0 {
        d + 360.0
    } else {
        d
    }
}

impl Game<'_> {
    /// A mod draws the player's own body in first person (`render.set-first-person-body`).
    pub(in crate::game) fn first_person_body_shown(&self) -> bool {
        self.camera_type.is_first_person() && self.sleeping.is_none() && Self::mod_first_person().0
    }
    /// The own model is drawn without its head: the first-person body, or a sleeper seen from
    /// its own eyes, whose camera sits just above the pillow.
    pub(in crate::game) fn own_head_hidden(&self) -> bool {
        self.first_person_body_shown()
            || (self.camera_type.is_first_person() && self.sleeping.is_some())
    }
    /// A mod hides the vanilla first-person arm while it draws the body.
    pub(in crate::game) fn first_person_hand_hidden(&self) -> bool {
        let (body, hand) = Self::mod_first_person();
        self.camera_type.is_first_person() && hand && (body || !self.own_body_in_view())
    }
    /// The camera the first-person body is drawn from: moved forward along the
    /// body's yaw, which moves the body back so its neck stays behind the eye.
    pub(in crate::game) fn first_person_body_camera(
        &self,
        camera: glam::DVec3,
        alpha: f32,
    ) -> glam::DVec3 {
        if !self.first_person_body_shown() {
            return camera;
        }
        let Some(m) = self.player_model.as_ref() else {
            return camera;
        };
        if m.extra.swim.visually || m.extra.fall_flying {
            if let Some(t) = horizon_client::mobs::render::part_transform(
                m,
                alpha,
                camera,
                self.res.mob_data(),
                "head",
            ) {
                let neck = glam::DVec3::new(
                    f64::from(t.w_axis.x),
                    f64::from(t.w_axis.y),
                    f64::from(t.w_axis.z),
                );
                let (yaw, pitch) = (
                    f64::from(self.yaw).to_radians(),
                    f64::from(self.pitch).to_radians(),
                );
                let look = glam::DVec3::new(
                    -yaw.sin() * pitch.cos(),
                    -pitch.sin(),
                    yaw.cos() * pitch.cos(),
                );
                return camera - (look * -FIRST_PERSON_BODY_NECK - neck);
            }
        }
        let yaw = (m.previous_body_yaw + wrap(m.body_yaw - m.previous_body_yaw) * alpha)
            .to_radians();
        let back = if m.extra.crouching {
            FIRST_PERSON_BODY_BACK + 0.10
        } else {
            FIRST_PERSON_BODY_BACK
        };
        let forward = glam::DVec3::new(-f64::from(yaw.sin()), 0.0, f64::from(yaw.cos()));
        camera + forward * back
    }
    /// The first-person body a 0.1 mod asked for, as the engine draws one.
    pub(in crate::game) fn pojarush_first_person_body(
        &self,
        partial: f32,
    ) -> Option<mod_api::FirstPersonBody> {
        if !self.first_person_body_shown()
            || self.own_body_in_view()
            || self.spectator()
            || !self
                .player
                .as_ref()
                .is_some_and(|p| !p.health.dead_or_dying())
        {
            return None;
        }
        let eye = self.eye_position()?;
        let camera = glam::DVec3::new(eye[0], eye[1], eye[2]);
        let moved = self.first_person_body_camera(camera, partial) - camera;
        let mut body = mod_api::FirstPersonBody::default();
        body.show = true;
        body.offset = [-moved.x as f32, -moved.y as f32, -moved.z as f32];
        body.hidden.hide(mod_api::HumanoidPart::Head);
        body.hidden.hide(mod_api::HumanoidPart::Hat);
        self.pojarush_hidden_parts(&mut body.hidden);
        body.hide_layer(mod_api::FirstPersonBodyLayer::Helmet);
        body.hide_layer(mod_api::FirstPersonBodyLayer::HeadItem);
        body.hide_layer(mod_api::FirstPersonBodyLayer::Ears);
        Some(body)
    }
    /// The parts 0.1 mods hide on the own model (`render.hide-player-parts`).
    pub(in crate::game) fn pojarush_hidden_parts(&self, hidden: &mut mod_api::HiddenParts) {
        for name in Self::mod_hidden_part_names() {
            let _ = hidden.hide_named(&name);
        }
    }
}
