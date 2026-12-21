//! First-person hand animations in the style of PR Punshi, asked for by a mod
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

/// A swing's phase (`attack` 0 to 1): from rest to the wind-up (-1), a fast strike to 1, then a
/// slower return to rest.
fn phase(attack: f32) -> f32 {
    if attack < 0.22 {
        -ease(attack / 0.22)
    } else if attack < 0.5 {
        -1.0 + 2.0 * ease((attack - 0.22) / 0.28)
    } else {
        1.0 - ease((attack - 0.5) / 0.5)
    }
}

/// A swing's progress for vanilla's own poses: the wind-up pulls back by `wind` (0 to 1).
fn strike(attack: f32, wind: f32) -> f32 {
    let w = phase(attack);
    if w < 0.0 { w * wind } else { w }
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

/// PR Punshi's arm at rest, the right one (the left mirrors it), in view space at the hand's 70°
/// field of view: the shoulder below and beside the view, the arm reaching up and inwards. Matched
/// to PR Punshi's own first-person view at the mod's default arm size.
const SHOULDER: Vec3 = Vec3::new(0.80, -0.55, -0.45);
const ARM_YAW: f32 = 30.0;
const ARM_PITCH: f32 = 30.0;
const ARM_ROLL: f32 = 14.0;
/// The arm size (`render.set-hand-size`) that gives PR Punshi's proportions.
const PUNSHI_SIZE: f32 = 0.75;

pub(super) fn shrink(left: bool, size: f32) -> Mat4 {
    let k = (size / PUNSHI_SIZE).clamp(0.05, 3.0);
    if (k - 1.0).abs() < 1e-3 {
        return Mat4::IDENTITY;
    }
    let f = if left { -1.0 } else { 1.0 };
    let anchor = Vec3::new(f * 0.56, -0.52, -0.72);
    Mat4::from_translation(anchor) * Mat4::from_scale(Vec3::splat(k)) * Mat4::from_translation(-anchor)
}
/// Vanilla's arms turned about their shoulder by `turn` (pitch up, yaw outwards, roll outwards,
/// in degrees: `render.set-hand-rotation`), the right arm's way; the left one mirrors it.
pub(super) fn turn(left: bool, turn: [f32; 3]) -> Mat4 {
    if turn == [0.0; 3] {
        return Mat4::IDENTITY;
    }
    let f = if left { -1.0 } else { 1.0 };
    let anchor = Vec3::new(f * 0.56, -0.52, -0.72) + Vec3::new(0.0, 0.0, 0.45);
    Mat4::from_translation(anchor)
        * Mat4::from_rotation_y((-f * turn[1]).to_radians())
        * Mat4::from_rotation_x(turn[0].to_radians())
        * Mat4::from_rotation_z((-f * turn[2]).to_radians())
        * Mat4::from_translation(-anchor)
}
/// From the shoulder to the fist of the forward arm: a smaller or bigger arm keeps its fist here.
const FOREARM: Vec3 = Vec3::new(0.0, 0.0, -10.0 / 16.0);
/// Moves the hands by `offset` (blocks, the right hand's; the left one mirrors it).
pub(super) fn offset(left: bool, offset: [f32; 3]) -> Mat4 {
    let f = if left { -1.0 } else { 1.0 };
    Mat4::from_translation(Vec3::new(f * offset[0], offset[1], offset[2]))
}
/// The swing strength that gives PR Punshi's swings.
const PUNSHI_SWING: f32 = 1.5;

/// An arm away from its rest: turned about its shoulder (degrees, up and inwards), pushed along
/// itself, moved with the body (blocks), and the wrist bent forward and rolled inwards (degrees).
#[derive(Clone, Copy, Debug, Default, PartialEq)]
struct Pose {
    pitch: f32,
    yaw: f32,
    reach: f32,
    shift: Vec3,
    wrist: f32,
    roll: f32,
}

impl Pose {
    const fn new(pitch: f32, yaw: f32, reach: f32, shift: [f32; 3], wrist: f32, roll: f32) -> Self {
        Self { pitch, yaw, reach, shift: Vec3::from_array(shift), wrist, roll }
    }
    fn scaled(self, k: f32) -> Self {
        Self {
            pitch: self.pitch * k,
            yaw: self.yaw * k,
            reach: self.reach * k,
            shift: self.shift * k,
            wrist: self.wrist * k,
            roll: self.roll * k,
        }
    }
    fn plus(self, o: Self) -> Self {
        Self {
            pitch: self.pitch + o.pitch,
            yaw: self.yaw + o.yaw,
            reach: self.reach + o.reach,
            shift: self.shift + o.shift,
            wrist: self.wrist + o.wrist,
            roll: self.roll + o.roll,
        }
    }
}

/// Each swing's wind-up and strike, matched to PR Punshi's: a tool is raised, then chopped inwards
/// and down at the block; a sword is cocked out, then slashed across; a fist punches at the
/// crosshair; anything else is pushed towards it.
fn swing_poses(swing: Swing) -> [Pose; 2] {
    match swing {
        Swing::Chop => [
            Pose::new(26.0, 10.0, 0.10, [0.0, 0.0, 0.0], -20.0, 0.0),
            Pose::new(-18.0, 41.0, 0.0, [-0.10, 0.20, 0.0], 55.0, 0.0),
        ],
        Swing::Slash => [
            Pose::new(18.0, -12.0, 0.05, [0.0, 0.0, 0.0], -25.0, -30.0),
            Pose::new(-10.0, 45.0, 0.05, [-0.10, 0.15, 0.0], 40.0, 50.0),
        ],
        Swing::Punch => [
            Pose::new(-4.0, 0.0, 0.0, [0.0, 0.0, 0.06], 0.0, 0.0),
            Pose::new(-6.0, 12.0, 0.10, [-0.04, 0.0, -0.22], 0.0, 0.0),
        ],
        Swing::Push => [
            Pose::new(-3.0, 0.0, 0.0, [0.0, 0.0, 0.04], 0.0, 0.0),
            Pose::new(-4.0, 14.0, 0.06, [-0.03, 0.02, -0.16], 10.0, 0.0),
        ],
    }
}

/// PR Punshi's arm and the frame of the item in its fist.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) struct Held {
    /// Moves the eye-rooted forward arm ([`held_root`] at rest, the arm at [`HELD_ARM_PITCH`])
    /// to PR Punshi's place.
    pub arm: Mat4,
    /// The same with the wrist's turn: the item frame stays upright in the fist.
    pub item: Mat4,
}

/// PR Punshi's arm for `left` or the right one, holding `item` (`None`: an empty hand), with the
/// swing (`attack` 0 to 1), the switch (`lowered` 0 to 1) and the arm size (`size`, 1 normal).
/// `shoulder` is the arm's pivot under [`held_root`] at rest.
#[cfg(test)]
pub(super) fn punshi(
    style: &HandStyle,
    left: bool,
    item: Option<&str>,
    attack: f32,
    lowered: f32,
    size: f32,
    shoulder: Vec3,
) -> Held {
    punshi_turned(style, left, item, attack, lowered, size, shoulder, [0.0; 3])
}

/// [`punshi`] with the arm turned about its shoulder by `turn` (pitch up, yaw outwards, roll
/// outwards, in degrees: `render.set-hand-rotation`).
#[allow(clippy::too_many_arguments)]
pub(super) fn punshi_turned(
    style: &HandStyle,
    left: bool,
    item: Option<&str>,
    attack: f32,
    lowered: f32,
    size: f32,
    shoulder: Vec3,
    turn: [f32; 3],
) -> Held {
    let f = if left { -1.0 } else { 1.0 };
    let [up, hit] = swing_poses(swing_of(item));
    let w = phase(attack);
    let swing = if w < 0.0 { up.scaled(-w) } else { hit.scaled(w) };
    let swing = swing.scaled(style.swing / PUNSHI_SWING);
    let e = lowered.clamp(0.0, 1.0) * style.equip * 0.5;
    let pose = swing.plus(Pose::new(-40.0 * e, 0.0, 0.0, [0.0, -0.25 * e, 0.0], 30.0 * e, 15.0 * e));
    let at = Vec3::new(f * (SHOULDER.x + pose.shift.x), SHOULDER.y + pose.shift.y, SHOULDER.z + pose.shift.z);
    let arm = Mat4::from_translation(at)
        * Mat4::from_rotation_y((f * (ARM_YAW - turn[1])).to_radians())
        * Mat4::from_rotation_x((ARM_PITCH + turn[0]).to_radians())
        * Mat4::from_rotation_z((f * (ARM_ROLL - turn[2])).to_radians())
        * Mat4::from_translation(Vec3::new(0.0, 0.0, -pose.reach))
        * Mat4::from_rotation_y((f * pose.yaw).to_radians())
        * Mat4::from_rotation_x(pose.pitch.to_radians())
        * Mat4::from_translation(FOREARM)
        * Mat4::from_scale(Vec3::splat(size / PUNSHI_SIZE))
        * Mat4::from_translation(-FOREARM)
        * Mat4::from_translation(-shoulder);
    let fist = shoulder + FOREARM;
    let wrist = Mat4::from_translation(fist)
        * Mat4::from_rotation_x((-ARM_PITCH - pose.wrist).to_radians())
        * Mat4::from_rotation_z((f * pose.roll).to_radians())
        * Mat4::from_translation(-fist);
    Held { arm, item: arm * wrist }
}

/// How an item sits in PR Punshi's fist.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) enum Grip {
    /// A block (an item lit like a block), turned to show its top and two sides.
    Block,
    /// A tool or weapon: the handle in the fist, the head up.
    Tool,
    /// A flat item, standing in the fist.
    Flat,
    /// Strapped to the forearm as the player model holds it (shields, the trident): the item's
    /// third-person transform on the arm.
    Strapped,
}

/// The grip of an item by its id; `block_lit` the item's model is lit like a block.
pub(super) fn grip_of(item: &str, block_lit: bool) -> Grip {
    let name = item.rsplit(':').next().unwrap_or(item);
    if name == "shield" || name == "trident" {
        Grip::Strapped
    } else if ["_sword", "_pickaxe", "_axe", "_shovel", "_hoe", "_spear"].iter().any(|s| name.ends_with(s))
        || [
            "stick",
            "blaze_rod",
            "breeze_rod",
            "bone",
            "fishing_rod",
            "carrot_on_a_stick",
            "warped_fungus_on_a_stick",
            "mace",
            "debug_stick",
            "brush",
        ]
        .contains(&name)
    {
        Grip::Tool
    } else if block_lit {
        Grip::Block
    } else {
        Grip::Flat
    }
}

/// The item as vanilla's first person holds it at rest (`vanilla`, its first-person pose), moved
/// onto PR Punshi's fist (`fist`, view space) and made smaller about it: a tool's handle in the
/// fist, a flat item standing on it, a block a little ahead and to the side of it.
/// How big a tool (or a weapon with a handle) is in PR Punshi's fist against vanilla's view.
const TOOL_SCALE: f32 = 0.62 * 1.15;

pub(super) fn in_fist(grip: Grip, left: bool, fist: Vec3, vanilla: Mat4) -> Mat4 {
    let f = if left { -1.0 } else { 1.0 };
    let (k, shift) = match grip {
        Grip::Tool => (TOOL_SCALE, Vec3::ZERO),
        Grip::Flat => (0.55, Vec3::new(0.0, -0.05, 0.0)),
        Grip::Block => (0.80, Vec3::new(f * 0.12, 0.02, -0.15)),
        Grip::Strapped => (1.0, Vec3::ZERO),
    };
    let anchor = vanilla.transform_point3(Vec3::ZERO);
    Mat4::from_translation(fist)
        * Mat4::from_scale(Vec3::splat(k))
        * Mat4::from_translation(-fist)
        * Mat4::from_translation(fist + shift - anchor)
        * vanilla
}

/// The middle of the hand in the held item's frame ([`held_hand`]): back from the fist towards
/// the shoulder and down into the arm, where a tool's handle passes through the hand.
pub(super) const PALM: Vec3 = Vec3::new(0.0, -2.0 / 16.0, 2.0 / 16.0);

/// Where the hand grips an item with a handle, in its model's units (0 to 1, the sprite's
/// lower left corner at 0): a spear in the middle of its shaft, a tool a little up its handle.
pub(super) fn handle_of(item: &str) -> Option<Vec3> {
    let name = item.rsplit(':').next().unwrap_or(item);
    if name.ends_with("_spear") {
        Some(Vec3::new(7.0 / 16.0, 7.0 / 16.0, 0.5))
    } else if matches!(grip_of(item, false), Grip::Tool) {
        Some(Vec3::new(4.0 / 16.0, 4.0 / 16.0, 0.5))
    } else {
        None
    }
}

/// The item as vanilla's first person holds it at rest (`vanilla`), moved so its handle
/// (`handle`, in the pose's space: the display transform already applied) sits at `palm`
/// (view space), and made smaller about it as [`in_fist`] makes tools.
pub(super) fn on_handle(palm: Vec3, handle: Vec3, vanilla: Mat4) -> Mat4 {
    let anchor = vanilla.transform_point3(handle);
    Mat4::from_translation(palm)
        * Mat4::from_scale(Vec3::splat(TOOL_SCALE))
        * Mat4::from_translation(-palm)
        * Mat4::from_translation(palm - anchor)
        * vanilla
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

    fn screen(p: Vec3) -> (f32, f32) {
        let focal = 288.0 / 35.0_f32.to_radians().tan();
        (512.0 + focal * p.x / -p.z, 288.0 - focal * p.y / -p.z)
    }

    fn style() -> HandStyle {
        HandStyle { arm_holds_items: true, sway: 0.5, bob: 0.75, breathe: 1.0, swing: 1.5, equip: 2.0 }
    }

    const RIGHT: Vec3 = Vec3::new(0.3125, -0.344, 0.0);

    fn fist(held: &Held, shoulder: Vec3) -> Vec3 {
        held.arm.transform_point3(shoulder + Vec3::new(0.0, 0.0, -10.0 / 16.0))
    }

    #[test]
    fn the_resting_fist_sits_where_punshi_puts_it() {
        let held = punshi(&style(), false, Some("minecraft:diamond_pickaxe"), 0.0, 0.0, 0.75, RIGHT);
        let (x, y) = screen(fist(&held, RIGHT));
        assert!((730.0..800.0).contains(&x) && (330.0..400.0).contains(&y), "{x} {y}");
        let shoulder = held.arm.transform_point3(RIGHT);
        let (sx, sy) = screen(shoulder);
        assert!(sx > 1024.0 || sy > 576.0, "the shoulder stays off screen: {sx} {sy}");
        let left = Vec3::new(-RIGHT.x, RIGHT.y, RIGHT.z);
        let other = punshi(&style(), true, Some("minecraft:diamond_pickaxe"), 0.0, 0.0, 0.75, left);
        let a = fist(&held, RIGHT);
        let b = fist(&other, left);
        assert!((a.x + b.x).abs() < 1e-5 && (a.y - b.y).abs() < 1e-5 && (a.z - b.z).abs() < 1e-5);
    }

    #[test]
    fn the_arm_size_scales_about_the_fist() {
        let normal = punshi(&style(), false, None, 0.0, 0.0, 0.75, RIGHT);
        let small = punshi(&style(), false, None, 0.0, 0.0, 0.375, RIGHT);
        assert!(fist(&small, RIGHT).abs_diff_eq(fist(&normal, RIGHT), 1e-5));
        let reach = |h: &Held| (fist(h, RIGHT) - h.arm.transform_point3(RIGHT)).length();
        assert!((reach(&small) * 2.0 - reach(&normal)).abs() < 1e-4);
    }

    #[test]
    fn the_shrink_keeps_the_hand_and_scales_the_rest() {
        assert!(shrink(false, 0.75).abs_diff_eq(Mat4::IDENTITY, 1e-6));
        let m = shrink(true, 0.375);
        let anchor = Vec3::new(-0.56, -0.52, -0.72);
        assert!(m.transform_point3(anchor).abs_diff_eq(anchor, 1e-5));
        let far = anchor + Vec3::new(0.4, 0.2, 0.0);
        assert!(((m.transform_point3(far) - anchor).length() * 2.0 - 0.4472136).abs() < 1e-4);
    }

    #[test]
    #[ignore]
    fn dump_punshi_scene() {
        let out = std::env::var("HORIZON_HAND_DUMP").unwrap_or_else(|_| "/tmp/hand.json".into());
        let size: f32 = std::env::var("HORIZON_HAND_SIZE").ok().and_then(|v| v.parse().ok()).unwrap_or(0.75);
        let pivot = Vec3::new(-5.0, 2.0, 0.0);
        let shoulder = held_root(0.0).transform_point3(pivot / 16.0);
        let mut text = String::from("{");
        let pt = |v: Vec3| format!("[{:.4},{:.4},{:.4}]", v.x, v.y, v.z);
        for (name, item) in [("empty", None), ("apple", Some("minecraft:apple")), ("axe", Some("minecraft:diamond_axe")), ("spear", Some("minecraft:netherite_spear")), ("bed", Some("minecraft:white_bed"))] {
            let held = punshi(&style(), false, item, 0.0, 0.0, size, shoulder);
            let arm = held.arm * held_root(0.0) * Mat4::from_translation(pivot / 16.0) * Mat4::from_rotation_x(HELD_ARM_PITCH);
            let mut corners = Vec::new();
            for x in [-3.0, 1.0] {
                for y in [-2.0, 10.0] {
                    for z in [-2.0, 2.0] {
                        corners.push(pt(arm.transform_point3(Vec3::new(x, y, z) / 16.0)));
                    }
                }
            }
            text.push_str(&format!("\"{name}\":{{\"arm\":[{}]", corners.join(",")));
            if let Some(id) = item {
                let grip = grip_of(id, id.ends_with("_bed"));
                let hand = held_root(0.0) * held_hand(false, pivot);
                let fist = held.item.transform_point3(hand.transform_point3(Vec3::ZERO));
                let m = in_fist(grip, false, fist, Mat4::from_translation(Vec3::new(0.56, -0.52, -0.72)));
                let quad: Vec<String> = [[-0.5, -0.5], [0.5, -0.5], [0.5, 0.5], [-0.5, 0.5]].iter().map(|c| pt(m.transform_point3(Vec3::new(c[0], c[1], 0.0)))).collect();
                let cube: Vec<String> = [-0.5f32, 0.5].iter().flat_map(|&x| [-0.5f32, 0.5].map(move |y| (x, y))).flat_map(|(x, y)| [-0.5f32, 0.5].map(move |z| Vec3::new(x, y, z))).map(|v| pt(m.transform_point3(v))).collect();
                let handle = pt(m.transform_point3(Vec3::new(2.5 / 16.0 - 0.5, 2.5 / 16.0 - 0.5, 0.0)));
                text.push_str(&format!(",\"grip\":\"{grip:?}\",\"quad\":[{}],\"cube\":[{}],\"handle\":{handle},\"fist\":{}", quad.join(","), cube.join(","), pt(fist)));
            }
            text.push_str("},");
        }
        text.pop();
        text.push('}');
        std::fs::write(out, text).unwrap();
    }

    #[test]
    fn a_smaller_arm_keeps_its_fist_in_place() {
        let fist = RIGHT + FOREARM;
        let big = punshi(&style(), false, None, 0.0, 0.0, 0.75, RIGHT).arm.transform_point3(fist);
        let small = punshi(&style(), false, None, 0.0, 0.0, 0.30, RIGHT).arm.transform_point3(fist);
        assert!(big.abs_diff_eq(small, 1e-5), "{big} {small}");
        let elbow = punshi(&style(), false, None, 0.0, 0.0, 0.30, RIGHT).arm.transform_point3(RIGHT);
        let rest = punshi(&style(), false, None, 0.0, 0.0, 0.75, RIGHT).arm.transform_point3(RIGHT);
        assert!((elbow - small).length() < (rest - big).length() * 0.5);
    }

    #[test]
    fn the_left_offset_mirrors_the_right_one() {
        let r = offset(false, [0.1, 0.2, -0.3]).transform_point3(Vec3::ZERO);
        let l = offset(true, [0.1, 0.2, -0.3]).transform_point3(Vec3::ZERO);
        assert_eq!(r, Vec3::new(0.1, 0.2, -0.3));
        assert_eq!(l, Vec3::new(-0.1, 0.2, -0.3));
    }

    #[test]
    fn the_item_stands_upright_in_the_fist() {
        let held = punshi(&style(), false, Some("minecraft:stone"), 0.0, 0.0, 0.75, RIGHT);
        let up = held.item.transform_vector3(Vec3::Y).normalize();
        assert!(up.y > 0.95, "{up}");
    }

    #[test]
    fn a_chop_strikes_inwards_and_a_punch_reaches_out() {
        let rest = punshi(&style(), false, Some("minecraft:iron_pickaxe"), 0.0, 0.0, 0.75, RIGHT);
        let hit = punshi(&style(), false, Some("minecraft:iron_pickaxe"), 0.5, 0.0, 0.75, RIGHT);
        let up = punshi(&style(), false, Some("minecraft:iron_pickaxe"), 0.22, 0.0, 0.75, RIGHT);
        let (rx, ry) = screen(fist(&rest, RIGHT));
        let (hx, _) = screen(fist(&hit, RIGHT));
        let (_, uy) = screen(fist(&up, RIGHT));
        assert!(hx < rx - 100.0, "{hx} {rx}");
        assert!(uy < ry - 40.0, "{uy} {ry}");
        let punch = punshi(&style(), false, None, 0.5, 0.0, 0.75, RIGHT);
        assert!(fist(&punch, RIGHT).z < fist(&rest, RIGHT).z - 0.15);
        let calm = HandStyle { swing: 0.0, ..style() };
        assert_eq!(punshi(&calm, false, None, 0.5, 0.0, 0.75, RIGHT), punshi(&calm, false, None, 0.0, 0.0, 0.75, RIGHT));
    }

    #[test]
    fn a_tool_and_a_spear_are_held_by_their_handle_in_the_palm() {
        let vanilla = Mat4::from_translation(Vec3::new(0.56, -0.52, -0.72)) * Mat4::from_rotation_y(-0.5);
        let palm = Vec3::new(0.55, -0.30, -0.80);
        for item in ["minecraft:iron_pickaxe", "minecraft:iron_spear", "minecraft:stick"] {
            let handle = handle_of(item).unwrap();
            let m = on_handle(palm, handle, vanilla);
            assert!(m.transform_point3(handle).abs_diff_eq(palm, 1e-5), "{item}");
        }
        assert!(handle_of("minecraft:iron_spear").unwrap().x > handle_of("minecraft:iron_sword").unwrap().x);
        assert_eq!(handle_of("minecraft:stone"), None);
        assert_eq!(handle_of("minecraft:shield"), None);
    }

    #[test]
    fn the_palm_is_inside_the_hand() {
        let pivot = Vec3::new(-5.0, 2.0, 0.0);
        let arm = held_root(0.0) * Mat4::from_translation(pivot / 16.0) * Mat4::from_rotation_x(HELD_ARM_PITCH);
        let palm = arm.inverse().transform_point3((held_root(0.0) * held_hand(false, pivot)).transform_point3(PALM)) * 16.0;
        eprintln!("palm in the arm: {palm}");
        assert!((-3.0..1.0).contains(&palm.x) && (6.0..10.0).contains(&palm.y) && (-2.0..2.0).contains(&palm.z), "{palm}");
    }

    #[test]
    fn turning_the_arms_opens_them_outwards_and_mirrors_the_left() {
        let rest = punshi(&style(), false, None, 0.0, 0.0, 0.75, RIGHT);
        let open = punshi_turned(&style(), false, None, 0.0, 0.0, 0.75, RIGHT, [0.0, 20.0, 0.0]);
        assert!(fist(&open, RIGHT).x > fist(&rest, RIGHT).x + 0.05);
        let left = RIGHT * Vec3::new(-1.0, 1.0, 1.0);
        let open_left = punshi_turned(&style(), true, None, 0.0, 0.0, 0.75, left, [0.0, 20.0, 0.0]);
        assert!((fist(&open_left, left).x + fist(&open, RIGHT).x).abs() < 1e-4);
        let up = punshi_turned(&style(), false, None, 0.0, 0.0, 0.75, RIGHT, [20.0, 0.0, 0.0]);
        assert!(fist(&up, RIGHT).y > fist(&rest, RIGHT).y + 0.05);
        let v = turn(false, [0.0, 20.0, 0.0]).transform_point3(Vec3::new(0.56, -0.52, -0.72));
        let vl = turn(true, [0.0, 20.0, 0.0]).transform_point3(Vec3::new(-0.56, -0.52, -0.72));
        assert!(v.x > 0.56 && (v.x + vl.x).abs() < 1e-5);
        assert_eq!(turn(false, [0.0; 3]), Mat4::IDENTITY);
    }

    #[test]
    fn a_held_item_sits_on_the_fist() {
        let vanilla = Mat4::from_translation(Vec3::new(0.56, -0.52, -0.72)) * Mat4::from_rotation_y(-0.5);
        let fist = Vec3::new(0.59, -0.22, -0.94);
        let tool = in_fist(Grip::Tool, false, fist, vanilla);
        assert!(tool.transform_point3(Vec3::ZERO).abs_diff_eq(fist, 1e-5));
        assert!((tool.transform_vector3(Vec3::X).length() - 0.62).abs() < 1e-5);
        let block = in_fist(Grip::Block, false, fist, vanilla).transform_point3(Vec3::ZERO);
        assert!(block.z < fist.z && block.x > fist.x);
        let left = in_fist(Grip::Block, true, fist * Vec3::new(-1.0, 1.0, 1.0), vanilla).transform_point3(Vec3::ZERO);
        assert!(left.x < -fist.x);
    }

    #[test]
    fn grips_by_item() {
        assert_eq!(grip_of("minecraft:shield", false), Grip::Strapped);
        assert_eq!(grip_of("minecraft:netherite_sword", false), Grip::Tool);
        assert_eq!(grip_of("minecraft:stick", false), Grip::Tool);
        assert_eq!(grip_of("minecraft:grass_block", true), Grip::Block);
        assert_eq!(grip_of("minecraft:emerald", false), Grip::Flat);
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
