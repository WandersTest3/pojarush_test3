//! First Person: your own body under the camera, in its real poses.
use mod_api::{
    ClientHost, ClientTickPostEvent, FirstPersonBodyLayer, Hooks, HumanoidPart, LivingRenderState,
    Pose, Registrar, RegistrationContext, RenderFirstPersonBodyEvent, Text,
};
use pojarush_lib::Page;

const ID: &str = "pojarush_firstperson";
/// How far behind the eyes the body stands, in blocks, and how much farther it goes crouched.
const BACK: f32 = 0.28;
const CROUCHED_BACK: f32 = 0.38;
/// How far behind the eyes the neck is while the body lies along the look.
const NECK_BACK: f32 = 0.35;
/// The player model's neck over its feet: 24 of its pixels at its scale.
const NECK_UP: f32 = 1.5 * 0.9375;

#[derive(Default)]
pub struct FirstPerson;

/// Where a lying body's neck is from the model's origin, `[x, y, z]` in blocks: vanilla's turns
/// of a gliding player, and of a swimming one, whose model is moved along itself.
fn lying_neck(body: &LivingRenderState, swimming: bool) -> [f32; 3] {
    let tilt = if swimming && !body.is_in_water { 0.0 } else { body.x_rot };
    let (sin, cos) = (-90.0 - tilt).to_radians().sin_cos();
    let (up, ahead) = if swimming { (NECK_UP - 1.0, 0.3) } else { (NECK_UP, 0.0) };
    let (y, z) = (up * cos - ahead * sin, up * sin + ahead * cos);
    let (sin, cos) = (180.0 - body.body_rot).to_radians().sin_cos();
    [z * sin, y, z * cos]
}

fn look(yaw: f32, pitch: f32) -> [f32; 3] {
    let ((sy, cy), (sp, cp)) = (yaw.to_radians().sin_cos(), pitch.to_radians().sin_cos());
    [-sy * cp, -sp, cy * cp]
}

#[mod_api::horizon_mod]
impl Hooks for FirstPerson {
    fn register(&self, registrar: &mut dyn Registrar, _: &RegistrationContext) {
        Page { id: ID, registrar }
            .toggle("enabled", true)
            .key("toggle", "key.keyboard.f6");
    }

    fn client_tick_post(&self, host: &mut dyn ClientHost, _: &mut ClientTickPostEvent) {
        while host.consume_click(ID, "toggle") {
            let on = !host.setting_bool("enabled").unwrap_or(true);
            host.set_setting(ID, "enabled", if on { "true" } else { "false" });
            let state = if on { "options.on" } else { "options.off" };
            let name = Text::translate("pojarush_firstperson.enabled", vec![]);
            let state = Text::translate(state, vec![]);
            let line = Text::translate("options.generic_value", vec![name, state]);
            let _ = host.show_action_bar(line);
        }
    }

    fn render_first_person_body(
        &self,
        host: &dyn ClientHost,
        event: &mut RenderFirstPersonBodyEvent<'_>,
    ) {
        let Some(living) = &event.player.living else { return };
        if !host.setting_bool("enabled").unwrap_or(true) {
            return;
        }
        let swimming = living.pose == Pose::Swimming;
        let offset = if swimming || living.pose == Pose::FallFlying {
            let (neck, look) = (lying_neck(living, swimming), look(event.player.yaw, event.player.pitch));
            let eye = host.local_player().and_then(|p| p.entity().eye_height(&*host)).unwrap_or(0.4) as f32;
            [0, 1, 2].map(|i| look[i] * -NECK_BACK - neck[i] + if i == 1 { eye } else { 0.0 })
        } else {
            let back = if living.pose == Pose::Crouching { CROUCHED_BACK } else { BACK };
            let (sin, cos) = living.body_rot.to_radians().sin_cos();
            [sin * back, 0.0, -cos * back]
        };
        let body = &mut *event.body;
        body.show = true;
        body.offset = offset;
        body.hidden.hide(HumanoidPart::Head);
        body.hidden.hide(HumanoidPart::Hat);
        for layer in [
            FirstPersonBodyLayer::Helmet,
            FirstPersonBodyLayer::HeadItem,
            FirstPersonBodyLayer::Ears,
        ] {
            body.hide_layer(layer);
        }
    }
}
