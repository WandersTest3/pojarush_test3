//! First-person hand animations in the style of Punchy, asked for by a mod
//! (`render.set-hand-animations`): the hands lag when the camera turns, bob with the walk,
//! breathe while standing, swing by the kind of item, turn while switching items, and the arm
//! holds every item.
use glam::{Mat4, Vec3};

/// What a mod asked for; strengths 0 to 2.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub(super) struct HandStyle {
    pub arm_holds_items: bool,
    pub sway: f32,
    pub bob: f32,
    pub breathe: f32,
    pub swing: f32,
    pub equip: f32,
}

/// The hands' own state between frames.
#[derive(Default)]
pub(super) struct HandMotion {
    last: Option<std::time::Instant>,
    lag: Option<[f32; 2]>,
    time: f32,
}

fn wrap(d: f32) -> f32 {
    let d = d.rem_euclid(360.0);
    if d >= 180.0 { d - 360.0 } else { d }
}

impl HandMotion {
    /// This frame's motion of both hands in view space, before each hand's pose: the lag of
    /// the turn, the walk's bob and the breathing. `walk` is the interpolated walked distance
    /// and `bob` the interpolated bob amount (as the view bobbing reads them).
    pub(super) fn frame(&mut self, style: &HandStyle, yaw: f32, pitch: f32, walk: f32, bob: f32) -> Mat4 {
        let now = std::time::Instant::now();
        let dt = self.last.map_or(0.0, |l| now.duration_since(l).as_secs_f32()).min(0.1);
        self.last = Some(now);
        self.time = (self.time + dt) % 3600.0;
        let lag = self.lag.get_or_insert([yaw, pitch]);
        let follow = 1.0 - (-dt * 10.0).exp();
        lag[0] += wrap(yaw - lag[0]) * follow;
        lag[1] += (pitch - lag[1]) * follow;
        let turn = wrap(yaw - lag[0]).clamp(-40.0, 40.0) * style.sway;
        let tilt = (pitch - lag[1]).clamp(-40.0, 40.0) * style.sway;
        let phase = walk * std::f32::consts::PI;
        let bob = bob * style.bob;
        let still = 1.0 - (bob * 20.0).min(1.0);
        let breath = (self.time * 1.6).sin() * style.breathe * still;
        Mat4::from_translation(Vec3::new(
            -turn * 0.0025 + phase.sin() * bob * 0.35,
            -tilt * 0.0025 - (phase.cos() * bob * 0.5).abs() + breath * 0.006,
            0.0,
        )) * Mat4::from_rotation_z((-turn * 0.2 + phase.sin() * bob * 4.0).to_radians())
            * Mat4::from_rotation_x((breath * 0.6 - tilt * 0.15).to_radians())
    }
}

/// What a swing looks like for an item: a slash, a chop, a punch or a light push.
#[derive(Clone, Copy, Debug, PartialEq)]
enum Swing {
    Slash,
    Chop,
    Punch,
    Push,
}

fn swing_of(item: Option<&str>) -> Swing {
    let Some(id) = item else { return Swing::Punch };
    let name = id.rsplit(':').next().unwrap_or(id);
    if name.ends_with("_sword") || name == "mace" || name == "trident" {
        Swing::Slash
    } else if ["_pickaxe", "_axe", "_shovel", "_hoe"].iter().any(|s| name.ends_with(s)) {
        Swing::Chop
    } else {
        Swing::Push
    }
}

fn ease(t: f32) -> f32 {
    let t = t.clamp(0.0, 1.0);
    t * t * (3.0 - 2.0 * t)
}

/// A swing's progress (`attack` 0 to 1): a pull back by `wind` (0 to 1), a fast strike to 1 and
/// a slower return to 0.
fn strike(attack: f32, wind: f32) -> f32 {
    if attack < 0.22 {
        -wind * ease(attack / 0.22)
    } else if attack < 0.5 {
        -wind + (1.0 + wind) * ease((attack - 0.22) / 0.28)
    } else {
        1.0 - ease((attack - 0.5) / 0.5)
    }
}

/// A hand's own motion around its grip (`left` the hand on the left arm): the swing of the
/// held item (`attack` 0 to 1) and the turn while switching items (`lowered` 0 to 1).
pub(super) fn hand(style: &HandStyle, left: bool, item: Option<&str>, attack: f32, lowered: f32) -> Mat4 {
    let f = if left { -1.0 } else { 1.0 };
    let grip = Vec3::new(f * 0.31, -0.34 - HELD_DROP, -0.62);
    let k = style.swing;
    let swing = match swing_of(item) {
        Swing::Slash => {
            let w = strike(attack, 0.45);
            Mat4::from_translation(Vec3::new(f * -0.12 * w, -0.05 * w, -0.14 * w) * k)
                * Mat4::from_rotation_y((f * -16.0 * w * k).to_radians())
                * Mat4::from_rotation_z((f * 32.0 * w * k).to_radians())
                * Mat4::from_rotation_x((-36.0 * w * k).to_radians())
        }
        Swing::Chop => {
            let w = strike(attack, 0.7);
            Mat4::from_translation(Vec3::new(f * -0.03 * w, -0.08 * w, -0.12 * w) * k)
                * Mat4::from_rotation_z((f * 8.0 * w * k).to_radians())
                * Mat4::from_rotation_x((-52.0 * w * k).to_radians())
        }
        Swing::Punch => {
            let w = strike(attack, 0.3);
            Mat4::from_translation(Vec3::new(f * -0.04 * w, 0.03 * w, -0.3 * w) * k)
                * Mat4::from_rotation_z((f * 8.0 * w * k).to_radians())
                * Mat4::from_rotation_x((-8.0 * w * k).to_radians())
        }
        Swing::Push => {
            let w = strike(attack, 0.35);
            Mat4::from_translation(Vec3::new(f * -0.02 * w, -0.04 * w, -0.14 * w) * k)
                * Mat4::from_rotation_x((-22.0 * w * k).to_radians())
        }
    };
    let e = lowered.clamp(0.0, 1.0) * style.equip;
    let equip = Mat4::from_rotation_x((-e * 35.0).to_radians()) * Mat4::from_rotation_z((f * e * 15.0).to_radians());
    Mat4::from_translation(grip) * swing * equip * Mat4::from_translation(-grip)
}

/// A scale of `k` about `pivot` (in blocks), as the arm shrinks about its shoulder.
pub(super) fn about(pivot: Vec3, k: f32) -> Mat4 {
    Mat4::from_translation(pivot) * Mat4::from_scale(Vec3::splat(k)) * Mat4::from_translation(-pivot)
}

/// How far below the shoulders the forward arms are drawn, in blocks.
const HELD_DROP: f32 = 0.10;
/// The forward arm's pitch: the player model's arm raised level with the view.
pub(super) const HELD_ARM_PITCH: f32 = -std::f32::consts::FRAC_PI_2;

/// The player model seen from its own eyes, facing the view (`LivingEntityRenderer`'s flip and
/// feet offset under the eye), lowered by the switch's `lowered` (0 to 1) as vanilla lowers items.
pub(super) fn held_root(lowered: f32) -> Mat4 {
    Mat4::from_translation(Vec3::new(0.0, -1.62 - HELD_DROP - lowered * 0.6, 0.0))
        * Mat4::from_scale(Vec3::new(-1.0, -1.0, 1.0))
        * Mat4::from_translation(Vec3::new(0.0, -1.501, 0.0))
}

/// The held item on the forward arm under [`held_root`] (`ItemInHandLayer`): the arm's pivot
/// (`pivot`, in pixels) turned to [`HELD_ARM_PITCH`], then the hand's offset.
pub(super) fn held_hand(left: bool, pivot: Vec3) -> Mat4 {
    let f = if left { -1.0 } else { 1.0 };
    Mat4::from_translation(pivot / 16.0)
        * Mat4::from_rotation_x(HELD_ARM_PITCH)
        * Mat4::from_rotation_x(-std::f32::consts::FRAC_PI_2)
        * Mat4::from_rotation_y(std::f32::consts::PI)
        * Mat4::from_translation(Vec3::new(f / 16.0, 2.0 / 16.0, -10.0 / 16.0))
}

/// The arm under a held item: the empty arm's pose at rest (`arm`), moved so its fist sits on
/// the item's grip (`item`, the item's pose this frame). `fist` is the fist's point in the
/// arm's pose space.
pub(super) fn arm_under_item(arm: Mat4, fist: Vec3, item: Mat4) -> Mat4 {
    let at = arm.transform_point3(fist);
    let grip = item.transform_point3(Vec3::new(0.0, -0.05, 0.05));
    Mat4::from_translation(grip - at) * arm
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hands_rest_where_vanilla_puts_them() {
        let style = HandStyle { arm_holds_items: true, sway: 1.0, bob: 1.0, breathe: 1.0, swing: 1.0, equip: 1.0 };
        let m = hand(&style, false, Some("minecraft:diamond_sword"), 0.0, 0.0);
        assert!(m.abs_diff_eq(Mat4::IDENTITY, 1e-5));
        let mut motion = HandMotion::default();
        let first = motion.frame(&style, 10.0, 5.0, 0.0, 0.0);
        assert!(first.abs_diff_eq(Mat4::IDENTITY, 1e-5));
    }

    #[test]
    fn the_forward_fist_is_low_and_to_the_side() {
        let root = held_root(0.0);
        let fist = (root * held_hand(false, Vec3::new(-5.0, 2.0, 0.0))).transform_point3(Vec3::ZERO);
        assert!(fist.x > 0.2 && fist.x < 0.45, "{fist}");
        assert!(fist.y < -0.15 && fist.y > -0.6, "{fist}");
        assert!(fist.z < -0.5 && fist.z > -0.8, "{fist}");
        let left = (root * held_hand(true, Vec3::new(5.0, 2.0, 0.0))).transform_point3(Vec3::ZERO);
        assert!((left.x + fist.x).abs() < 1e-5 && (left.y - fist.y).abs() < 1e-5);
    }

    #[test]
    fn a_swing_pulls_back_strikes_and_returns() {
        assert_eq!(strike(0.0, 0.5), 0.0);
        assert!(strike(0.15, 0.5) < -0.1);
        assert!((strike(0.5, 0.5) - 1.0).abs() < 1e-5);
        assert!(strike(0.75, 0.5) > 0.0 && strike(0.75, 0.5) < 1.0);
        assert!(strike(1.0, 0.5).abs() < 1e-5);
    }

    #[test]
    fn shrinking_keeps_the_pivot() {
        let pivot = Vec3::new(0.3, 0.1, -0.2);
        let m = about(pivot, 0.75);
        assert!(m.transform_point3(pivot).abs_diff_eq(pivot, 1e-6));
        assert!(m.transform_point3(pivot + Vec3::Y).abs_diff_eq(pivot + Vec3::Y * 0.75, 1e-6));
    }

    #[test]
    fn swings_differ_by_item() {
        assert_eq!(swing_of(Some("minecraft:iron_sword")), Swing::Slash);
        assert_eq!(swing_of(Some("minecraft:stone_pickaxe")), Swing::Chop);
        assert_eq!(swing_of(Some("minecraft:dirt")), Swing::Push);
        assert_eq!(swing_of(None), Swing::Punch);
    }

    #[test]
    fn the_arm_moves_onto_the_grip() {
        let item = Mat4::from_translation(Vec3::new(0.5, -0.5, -0.7));
        let arm = Mat4::from_translation(Vec3::new(0.6, -0.6, -0.7));
        let fist = Vec3::new(0.0, 0.1, 0.0);
        let m = arm_under_item(arm, fist, item);
        let at = m.transform_point3(fist);
        assert!(at.abs_diff_eq(item.transform_point3(Vec3::new(0.0, -0.05, 0.05)), 1e-5));
    }
}
