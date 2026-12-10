//! OptiFine Custom Entity Models: `assets/minecraft/optifine/cem/<entity>.jem` in a resource
//! pack replaces or extends a mob's model parts (`.jpm` part files included) and animates them
//! with expressions, as `cem_model.txt`, `cem_part.txt` and `cem_animation.txt` define.
//!
//! As OptiFine does, a replaced part keeps its vanilla pivot and animation and loses its own
//! cubes; the pack's model hangs under it as a child whose rotation point is the inverted
//! `translate`, and whose boxes are given in the inverted axes (`invertAxis`, usually `xy`).
use super::{Part, Polygon, anim::Poses};
use serde_json::Value;
use std::{
    collections::HashMap,
    path::{Path, PathBuf},
    sync::{Arc, Mutex, PoisonError, RwLock},
    time::Instant,
};

/// A jem read keeping the order of every animation block's entries (a block is evaluated top to
/// bottom, and serde_json's maps sort their keys): each block becomes an array of `[key, value]`.
pub fn parse_jem(bytes: &[u8]) -> Option<Value> {
    use serde::de::{DeserializeSeed, Deserializer, MapAccess, SeqAccess, Visitor};
    struct Tree;
    struct Blocks;
    struct Block;
    impl<'de> DeserializeSeed<'de> for Tree {
        type Value = Value;
        fn deserialize<D: Deserializer<'de>>(self, d: D) -> Result<Value, D::Error> {
            d.deserialize_any(Tree)
        }
    }
    impl<'de> Visitor<'de> for Tree {
        type Value = Value;
        fn expecting(&self, f: &mut std::fmt::Formatter) -> std::fmt::Result {
            f.write_str("any JSON value")
        }
        fn visit_bool<E>(self, v: bool) -> Result<Value, E> {
            Ok(Value::Bool(v))
        }
        fn visit_i64<E>(self, v: i64) -> Result<Value, E> {
            Ok(v.into())
        }
        fn visit_u64<E>(self, v: u64) -> Result<Value, E> {
            Ok(v.into())
        }
        fn visit_f64<E>(self, v: f64) -> Result<Value, E> {
            Ok(serde_json::Number::from_f64(v).map_or(Value::Null, Value::Number))
        }
        fn visit_str<E>(self, v: &str) -> Result<Value, E> {
            Ok(Value::String(v.to_owned()))
        }
        fn visit_unit<E>(self) -> Result<Value, E> {
            Ok(Value::Null)
        }
        fn visit_none<E>(self) -> Result<Value, E> {
            Ok(Value::Null)
        }
        fn visit_seq<A: SeqAccess<'de>>(self, mut seq: A) -> Result<Value, A::Error> {
            let mut out = Vec::new();
            while let Some(v) = seq.next_element_seed(Tree)? {
                out.push(v);
            }
            Ok(Value::Array(out))
        }
        fn visit_map<A: MapAccess<'de>>(self, mut map: A) -> Result<Value, A::Error> {
            let mut out = serde_json::Map::new();
            while let Some(k) = map.next_key::<String>()? {
                let v = if k == "animations" { map.next_value_seed(Blocks)? } else { map.next_value_seed(Tree)? };
                out.insert(k, v);
            }
            Ok(Value::Object(out))
        }
    }
    impl<'de> DeserializeSeed<'de> for Blocks {
        type Value = Value;
        fn deserialize<D: Deserializer<'de>>(self, d: D) -> Result<Value, D::Error> {
            d.deserialize_any(self)
        }
    }
    impl<'de> Visitor<'de> for Blocks {
        type Value = Value;
        fn expecting(&self, f: &mut std::fmt::Formatter) -> std::fmt::Result {
            f.write_str("a list of animation blocks")
        }
        fn visit_seq<A: SeqAccess<'de>>(self, mut seq: A) -> Result<Value, A::Error> {
            let mut out = Vec::new();
            while let Some(v) = seq.next_element_seed(Block)? {
                out.push(v);
            }
            Ok(Value::Array(out))
        }
    }
    impl<'de> DeserializeSeed<'de> for Block {
        type Value = Value;
        fn deserialize<D: Deserializer<'de>>(self, d: D) -> Result<Value, D::Error> {
            d.deserialize_any(self)
        }
    }
    impl<'de> Visitor<'de> for Block {
        type Value = Value;
        fn expecting(&self, f: &mut std::fmt::Formatter) -> std::fmt::Result {
            f.write_str("an animation block")
        }
        fn visit_map<A: MapAccess<'de>>(self, mut map: A) -> Result<Value, A::Error> {
            let mut out = Vec::new();
            while let Some((k, v)) = map.next_entry::<String, Value>()? {
                out.push(Value::Array(vec![Value::String(k), v]));
            }
            Ok(Value::Array(out))
        }
    }
    let mut de = serde_json::Deserializer::from_slice(bytes);
    let v = Tree.deserialize(&mut de).ok()?;
    de.end().ok()?;
    Some(v)
}

/// The entries of one animation block of a [`parse_jem`] value, in the file's order.
fn block_entries(block: &Value) -> Vec<(String, &Value)> {
    if let Some(map) = block.as_object() {
        return map.iter().map(|(k, v)| (k.clone(), v)).collect();
    }
    block
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|e| {
            let pair = e.as_array()?;
            Some((pair.first()?.as_str()?.to_owned(), pair.get(1)?))
        })
        .collect()
}

/// A mob type's custom model: its texture and its animations, the parts being in the model.
pub struct Cem {
    /// The atlas sprite of the jem's texture (`entity/...`), when it names one there.
    pub texture: Option<String>,
    pub animations: Vec<(Target, Expr)>,
    /// The `var.*`, `varb.*`, `global_var.*` and `global_varb.*` names the animations use, by
    /// index: each one's slot in the process-wide table (`intern`), where the mob's models share
    /// it, as OptiFine's entity variables are.
    vars: Vec<usize>,
    /// Whether an expression reads `fluid_depth*` or `height_above_ground`, which the game
    /// measures only for mobs whose model needs them.
    pub reads_surroundings: bool,
}

/// Each mob type's custom model and animations, with the address of the vanilla model they
/// replace: the server thread loads the mob types again without the resource packs, and a pack
/// reload swaps them without reloading the mob types.
type Entry = (usize, Arc<Part>, Arc<Cem>);
/// Several models can share a jem name (the salmon's three sizes): each has its entry.
static TYPES: RwLock<Option<HashMap<String, Vec<Entry>>>> = RwLock::new(None);

/// The entity variables of the mobs being drawn. A variable is named (`var.pre_frame_counter`),
/// and every model of one mob (its body, its wool layer, its saddle) reads and writes the same
/// slot, so a pack that animates the layer with the body's expressions (Fresh Animations' `root`
/// part, which every layer repeats) sees the values the body just left, and its guard against a
/// second evaluation within a frame (`frame_counter == var.pre_frame_counter`) works.
struct Store {
    names: HashMap<String, usize>,
    global: Vec<bool>,
    mobs: HashMap<(u32, Context), Mob>,
    shared: Vec<f32>,
}

struct Mob {
    vars: Vec<f32>,
    seen: u64,
}

static VARS: Mutex<Option<Store>> = Mutex::new(None);

fn store(vars: &mut Option<Store>) -> &mut Store {
    vars.get_or_insert_with(|| Store {
        names: HashMap::new(),
        global: Vec::new(),
        mobs: HashMap::new(),
        shared: Vec::new(),
    })
}

/// The slot of a variable named `key` (`var.x`, `varb.x`: they are different variables).
fn intern(key: &str) -> usize {
    let mut v = VARS.lock().unwrap_or_else(PoisonError::into_inner);
    let s = store(&mut v);
    if let Some(i) = s.names.get(key) {
        return *i;
    }
    let i = s.global.len();
    s.global.push(key.starts_with("global_"));
    s.names.insert(key.to_owned(), i);
    i
}

/// Where an entity is drawn: in the world, in a screen (the inventory's player) or as the arm
/// of the first-person view. EMF keeps one set of variables for each, the other two starting
/// as a copy of the world's, so an animation running in the inventory does not disturb the one
/// in the world.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Hash)]
pub enum Context {
    #[default]
    World,
    Gui,
    FirstPersonHand,
}

thread_local! {
    static CONTEXT: std::cell::Cell<Context> = const { std::cell::Cell::new(Context::World) };
}

/// Restores the context that was drawn in before [`enter`].
pub struct ContextGuard(Context);

impl Drop for ContextGuard {
    fn drop(&mut self) {
        CONTEXT.with(|c| c.set(self.0));
    }
}

/// Draws in `context` until the guard is dropped.
pub fn enter(context: Context) -> ContextGuard {
    ContextGuard(CONTEXT.with(|c| c.replace(context)))
}

fn context() -> Context {
    CONTEXT.with(std::cell::Cell::get)
}

/// What the game measured around one mob: the fluid column at its feet and the height above
/// the ground, as EMF reads them.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Surroundings {
    pub fluid_depth: f32,
    pub fluid_down: f32,
    pub fluid_up: f32,
    pub ground: f32,
}

static SURROUNDINGS: Mutex<Option<HashMap<u32, Surroundings>>> = Mutex::new(None);
static WANTS_SURROUNDINGS: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);

pub fn set_surroundings(mob: u32, value: Surroundings) {
    if let Ok(mut m) = SURROUNDINGS.lock() {
        let m = m.get_or_insert_with(HashMap::new);
        if m.len() > 4096 {
            m.clear();
        }
        m.insert(mob, value);
    }
}

pub fn surroundings(mob: u32) -> Surroundings {
    SURROUNDINGS
        .lock()
        .ok()
        .and_then(|m| m.as_ref().and_then(|m| m.get(&mob).copied()))
        .unwrap_or_default()
}

/// Whether a loaded model reads the surroundings: the game measures them only then.
pub fn wants_surroundings() -> bool {
    WANTS_SURROUNDINGS.load(std::sync::atomic::Ordering::Relaxed)
}

static VEHICLES: Mutex<Option<HashMap<u32, u32>>> = Mutex::new(None);
static VEHICLES_USED: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);

/// The kind of entity (`minecraft:oak_boat`) mob `mob` rides, or none, for `nbt(RootVehicle.Entity.id)`.
pub fn set_vehicle(mob: u32, vehicle: Option<&str>) {
    let key = item_key(vehicle);
    if key == 0 && !VEHICLES_USED.load(std::sync::atomic::Ordering::Relaxed) {
        return;
    }
    if let Ok(mut v) = VEHICLES.lock() {
        let v = v.get_or_insert_with(HashMap::new);
        if key == 0 {
            v.remove(&mob);
        } else {
            VEHICLES_USED.store(true, std::sync::atomic::Ordering::Relaxed);
            v.insert(mob, key);
        }
    }
}

fn vehicle_of(mob: u32) -> u32 {
    if !VEHICLES_USED.load(std::sync::atomic::Ordering::Relaxed) {
        return 0;
    }
    VEHICLES.lock().ok().and_then(|v| v.as_ref().and_then(|v| v.get(&mob).copied())).unwrap_or(0)
}

/// Whether a model of mob type `id` reads the surroundings.
pub fn type_wants_surroundings(id: &str) -> bool {
    wants_surroundings()
        && TYPES
            .read()
            .ok()
            .and_then(|t| t.as_ref().map(|t| t.get(id).is_some_and(|e| e.iter().any(|(_, _, cem)| cem.reads_surroundings))))
            .unwrap_or(false)
}

/// EMF's `move_forward` and `move_strafing` for a mob moving by `velocity` (x, z) while facing
/// `yaw` degrees: the unit direction of the movement along and across the look direction, 0
/// when still.
pub fn movement(velocity: [f32; 2], yaw: f32) -> [f32; 2] {
    let [vx, vz] = velocity.map(f64::from);
    let len = (vx * vx + vz * vz).sqrt();
    if len == 0.0 {
        return [0.0, 0.0];
    }
    let a = (90.0 - f64::from(yaw)).to_radians();
    [(-(vx * a.cos() - vz * a.sin()) / len) as f32, (-(vx * a.sin() + vz * a.cos()) / len) as f32]
}

/// EMF's `is_swinging_right_arm` and `is_swinging_left_arm`: while the mob swings or uses an
/// item, the arm of the hand in use, the main hand's being the right one for a right-handed mob.
pub fn swinging_arms(swinging: bool, using_item: bool, right_handed: bool, using_off_hand: bool) -> (bool, bool) {
    if !swinging && !using_item {
        return (false, false);
    }
    let main_hand_in_use = !(using_item && using_off_hand);
    (right_handed == main_hand_in_use, right_handed != main_hand_in_use)
}

/// EMF's `fluid_depth`, `fluid_depth_down` and `fluid_depth_up` for the block at `feet_y`: the
/// fluid blocks counted down and up from it (itself included) until a block without fluid or the
/// world's limit, and their sum without the block counted twice. 0 where there is no fluid.
pub fn fluid_depths(has_fluid: impl Fn(i32) -> bool, feet_y: i32, min_y: i32, max_y: i32) -> [f32; 3] {
    if !has_fluid(feet_y) {
        return [0.0; 3];
    }
    let mut y = feet_y;
    while has_fluid(y) && y > min_y {
        y -= 1;
    }
    let down = feet_y - y;
    let mut y = feet_y;
    while has_fluid(y) && y < max_y {
        y += 1;
    }
    let up = y - feet_y;
    [(down + up - 1) as f32, down as f32, up as f32]
}

/// EMF's `height_above_ground`: the mob's height over the first block under its feet (the one
/// at `feet_y` included) that it can stand on, or over the world's bottom.
pub fn height_above_ground(entity_y: f32, feet_y: i32, min_y: i32, can_stand_on: impl Fn(i32) -> bool) -> f32 {
    let mut y = feet_y;
    while !can_stand_on(y) && y > min_y {
        y -= 1;
    }
    entity_y - y as f32
}

/// EMF's `frame_time`: the seconds since the last frame, a billionth of one while the game is
/// paused so that the animations hold still.
pub fn frame_seconds(paused: bool, seconds: f32) -> f32 {
    if paused { 1.0e-9 } else { seconds.clamp(0.0, 1.0) }
}

fn forget_variables() {
    if let Ok(mut v) = VARS.lock()
        && let Some(s) = v.as_mut()
    {
        s.mobs.clear();
        s.shared.clear();
    }
}

/// What every mob of a frame shares: set once a frame by the game (`begin_frame`).
#[derive(Clone, Copy, Debug)]
pub struct Frame {
    /// Seconds since the previous frame.
    pub frame_time: f32,
    /// The frame's index, 0 to 27719 and then 0 again.
    pub frame_counter: f32,
    /// The game time in ticks (0 to 27719, then 0 again), the time of day in ticks (0 to 23999)
    /// and the day.
    pub time: f32,
    pub day_time: f32,
    pub day_count: f32,
    /// Overworld 0, the Nether -1, the End 1.
    pub dimension: f32,
    pub player_pos: [f32; 3],
    /// The player's pitch and yaw in degrees.
    pub player_rot: [f32; 2],
    /// The camera: 0 first person, 1 third person behind, 2 third person in front.
    pub camera: u8,
    /// A single-player game paused by a screen.
    pub paused: bool,
}

impl Frame {
    const START: Self = Self {
        frame_time: 1.0 / 60.0,
        frame_counter: 0.0,
        time: 0.0,
        day_time: 0.0,
        day_count: 0.0,
        dimension: 0.0,
        player_pos: [0.0; 3],
        player_rot: [0.0; 2],
        camera: 0,
        paused: false,
    };
}

struct Clock {
    frame: Frame,
    last: Option<Instant>,
    frames: u64,
}

static CLOCK: Mutex<Clock> = Mutex::new(Clock { frame: Frame::START, last: None, frames: 0 });

/// A new frame is about to draw mobs: advances `frame_counter`, measures `frame_time`, and sets
/// the game's clock and the player's place. `frame` carries what the game knows (its
/// `frame_time` and `frame_counter` are replaced here); the variables of mobs not drawn for
/// some seconds are dropped.
pub fn begin_frame(mut frame: Frame) {
    let now = Instant::now();
    let frames = {
        let mut c = CLOCK.lock().unwrap_or_else(PoisonError::into_inner);
        let dt = c.last.map_or(1.0 / 60.0, |t| now.duration_since(t).as_secs_f32());
        c.last = Some(now);
        c.frames += 1;
        frame.frame_time = frame_seconds(frame.paused, dt);
        frame.frame_counter = (c.frames % 27720) as f32;
        frame.time = frame.time.rem_euclid(27720.0);
        c.frame = frame;
        c.frames
    };
    if frames % 256 == 0
        && let Ok(mut v) = VARS.lock()
        && let Some(s) = v.as_mut()
    {
        s.mobs.retain(|_, m| m.seen + 600 >= frames);
    }
}

fn frame() -> (Frame, u64) {
    let c = CLOCK.lock().unwrap_or_else(PoisonError::into_inner);
    (c.frame, c.frames)
}

/// The custom model of mob type `id` (`minecraft:creeper`) whose vanilla model is `model`, if a
/// pack has one: the model to draw and its animations.
pub fn get(id: &str, model: &Arc<Part>) -> Option<(Arc<Part>, Arc<Cem>)> {
    let t = TYPES.read().ok()?;
    let at = Arc::as_ptr(model) as usize;
    let (_, custom, cem) = t.as_ref()?.get(id)?.iter().find(|(p, ..)| *p == at)?;
    Some((custom.clone(), cem.clone()))
}

/// A rule of a custom model's `<name>.properties` (random models): its number, which
/// animations read as `rule_index`, and the tests Horizon makes (a rule with another test never
/// matches).
struct ModelRule {
    index: usize,
    blocks: Vec<horizon_optifine::BlockMatch>,
    name: Option<horizon_optifine::Name>,
    heights: Option<horizon_optifine::RangeList>,
    baby: Option<bool>,
}

static MODEL_RULES: RwLock<Option<HashMap<String, Vec<ModelRule>>>> = RwLock::new(None);
/// The block each mob stands on this frame (`blocks.N`), by mob id.
static GROUND: Mutex<Option<HashMap<u32, Arc<str>>>> = Mutex::new(None);

fn model_rules(text: &str) -> Vec<ModelRule> {
    let props = horizon_optifine::Properties::parse(text);
    let mut numbers: Vec<usize> = props
        .entries
        .iter()
        .filter_map(|(k, _)| k.strip_prefix("models.")?.parse().ok())
        .collect();
    numbers.sort_unstable();
    numbers.dedup();
    let known = ["models", "blocks", "name", "heights", "minHeight", "maxHeight", "baby", "weights"];
    numbers
        .into_iter()
        .filter(|n| {
            !props.entries.iter().any(|(k, _)| {
                let mut parts = k.split('.');
                let (key, i) = (parts.next(), parts.next());
                i == Some(n.to_string().as_str()) && !key.is_some_and(|k| known.contains(&k))
            })
        })
        .map(|n| {
            let get = |k: &str| props.get(&format!("{k}.{n}"));
            let heights = get("heights").and_then(horizon_optifine::RangeList::parse).or_else(|| {
                let min = get("minHeight").and_then(|v| v.trim().parse::<i32>().ok());
                let max = get("maxHeight").and_then(|v| v.trim().parse::<i32>().ok());
                (min.is_some() || max.is_some())
                    .then(|| horizon_optifine::RangeList(vec![(min.unwrap_or(i32::MIN), max.unwrap_or(i32::MAX))]))
            });
            ModelRule {
                index: n,
                blocks: get("blocks").map(horizon_optifine::BlockMatch::parse_list).unwrap_or_default(),
                name: get("name").and_then(horizon_optifine::Name::parse),
                heights,
                baby: get("baby").map(|b| b.trim() == "true"),
            }
        })
        .collect()
}

/// Records the block mob `mob` stands on this frame, for `blocks.N` of random models.
pub fn set_ground(mob: u32, block: Option<Arc<str>>) {
    if let Ok(mut g) = GROUND.lock() {
        let map = g.get_or_insert_with(HashMap::new);
        match block {
            Some(b) => {
                map.insert(mob, b);
            }
            None => {
                map.remove(&mob);
            }
        }
    }
}

/// The biome each mob stands in this frame, by mob id (random entities' `biomes`).
static BIOME: Mutex<Option<HashMap<u32, Arc<str>>>> = Mutex::new(None);

/// Records the biome mob `mob` stands in this frame.
pub fn set_biome(mob: u32, biome: Option<Arc<str>>) {
    if let Ok(mut g) = BIOME.lock() {
        let map = g.get_or_insert_with(HashMap::new);
        match biome {
            Some(b) => {
                map.insert(mob, b);
            }
            None => {
                map.remove(&mob);
            }
        }
    }
}

/// The block mob `mob` stands on and the biome it is in, as the game last recorded them.
pub fn place(mob: u32) -> (Option<Arc<str>>, Option<Arc<str>>) {
    let ground = GROUND.lock().ok().and_then(|g| g.as_ref().and_then(|m| m.get(&mob).cloned()));
    let biome = BIOME.lock().ok().and_then(|g| g.as_ref().and_then(|m| m.get(&mob).cloned()));
    (ground, biome)
}

/// `rule_index`: the number of the first rule of `id`'s `<name>.properties` the mob matches, 0
/// for none.
pub fn rule_index(id: &str, mob: u32, y: i32, baby: bool, name: Option<&str>) -> usize {
    let Ok(rules) = MODEL_RULES.read() else { return 0 };
    let Some(list) = rules.as_ref().and_then(|r| r.get(id)) else { return 0 };
    let ground = GROUND.lock().ok().and_then(|g| g.as_ref().and_then(|m| m.get(&mob).cloned()));
    list.iter()
        .find(|r| {
            (r.blocks.is_empty()
                || ground.as_deref().is_some_and(|g| r.blocks.iter().any(|b| b.matches(g, |_| None))))
                && r.name.as_ref().is_none_or(|n| name.is_some_and(|x| n.matches(x)))
                && r.heights.as_ref().is_none_or(|h| h.contains(y))
                && r.baby.is_none_or(|b| b == baby)
        })
        .map_or(0, |r| r.index)
}

/// Where packs keep their models: Entity Model Features' folder first, as EMF reads it, then
/// OptiFine's.
const CEM_DIRS: [&str; 2] = ["assets/minecraft/emf/cem", "assets/minecraft/optifine/cem"];

/// Applies `<root>/assets/minecraft/{emf,optifine}/cem/<name>.jem` to `model`, registering the new
/// model and its animations for it; true when the pack has one for `id`.
pub fn apply(root: &Path, id: &str, model: &Arc<Part>) -> bool {
    let name = id.rsplit(':').next().unwrap_or(id);
    let Some((dir, found, jem)) = CEM_DIRS.iter().find_map(|d| {
        let dir = root.join(d);
        jem_names(name).into_iter().find_map(|n| {
            let jem =
                std::fs::read(dir.join(format!("{n}.jem"))).ok().and_then(|t| parse_jem(&t))?;
            Some((dir.clone(), n, jem))
        })
    }) else {
        return false;
    };
    if let Ok(text) = std::fs::read_to_string(dir.join(format!("{found}.properties")))
        && let Ok(mut r) = MODEL_RULES.write()
    {
        let rules = model_rules(&text);
        if !rules.is_empty() {
            r.get_or_insert_with(HashMap::new).insert(id.to_owned(), rules);
        }
    }
    let mut custom = Part::clone(model);
    let (cem, ok) = build(root, &dir, &jem, &mut custom, name);
    if !ok {
        return false;
    }
    if let Ok(mut t) = TYPES.write() {
        let at = Arc::as_ptr(model) as usize;
        let entries = t.get_or_insert_with(HashMap::new).entry(id.to_owned()).or_default();
        entries.retain(|(p, ..)| *p != at);
        entries.push((at, Arc::new(custom), Arc::new(cem)));
    }
    forget_variables();
    true
}

/// Forgets every custom model and applies the packs under `root` again to `types` (each mob
/// type's id and vanilla model): `Minecraft.reloadResourcePacks` for the entity models.
pub fn reload<'a>(root: &Path, types: impl IntoIterator<Item = (&'a String, &'a super::MobType)>) -> usize {
    if let Ok(mut t) = TYPES.write() {
        *t = None;
    }
    if let Ok(mut r) = MODEL_RULES.write() {
        *r = None;
    }
    forget_variables();
    types.into_iter().map(|(id, t)| apply_type(root, id, t)).sum()
}

/// Applies the packs to a mob type's model and to its model layers that have a jem of their own
/// (`zombie_baby.jem` for the `zombie_baby#main` layer); how many models a pack replaced.
pub fn apply_type(root: &Path, id: &str, t: &super::MobType) -> usize {
    let mut n = usize::from(apply(root, id, &t.model));
    for (key, model) in &t.layers {
        if let Some(layer) = layer_id(id, key) {
            n += usize::from(apply(root, &layer, model));
        }
    }
    n
}

/// The jem names that can hold the model `name` (`minecraft:`-less), the first found being used:
/// a layer model whose pack has no jem of its own follows the one it is cut from (the sheep's
/// undercoat is the wool's shape).
fn jem_names(name: &str) -> Vec<String> {
    let mut v = vec![name.to_owned()];
    match name {
        "sheep_wool_undercoat" => v.push("sheep_wool".into()),
        "sheep_baby_wool_undercoat" => v.push("sheep_baby_wool".into()),
        "pufferfish" => v.push("puffer_fish_medium".into()),
        _ => {}
    }
    v
}

/// The jem name of a model layer of mob type `mob` (`minecraft:cow`): `cow_baby#main` is
/// `minecraft:cow_baby`, and another layer is its model and layer joined, as OptiFine names them
/// (`sheep#wool` is `sheep_wool`, `sheep_baby#wool` is `sheep_baby_wool`). Where Mojang's model
/// names differ from OptiFine's, OptiFine's are used (`creeper#armor` is `creeper_charge`, the
/// tropical fish's two bodies are `a` and `b`).
pub fn layer_id(mob: &str, key: &str) -> Option<String> {
    let (name, layer) = key.split_once('#')?;
    if name.is_empty() || layer.is_empty() || layer.contains('#') {
        return None;
    }
    let joined = if layer == "main" { name.to_owned() } else { format!("{name}_{layer}") };
    let mob = mob.rsplit(':').next().unwrap_or(mob);
    let named = match joined.as_str() {
        "creeper_armor" => "creeper_charge".to_owned(),
        "pufferfish_small" => "puffer_fish_small".to_owned(),
        "pufferfish_medium" => "puffer_fish_medium".to_owned(),
        "pufferfish_big" => "puffer_fish_big".to_owned(),
        "tropical_fish_small" => "tropical_fish_a".to_owned(),
        "tropical_fish_large" => "tropical_fish_b".to_owned(),
        "tropical_fish_small_pattern" => "tropical_fish_pattern_a".to_owned(),
        "tropical_fish_large_pattern" => "tropical_fish_pattern_b".to_owned(),
        "salmon_small" | "salmon_medium" | "salmon_large" => "salmon".to_owned(),
        "undead_horse_armor" => format!("{mob}_armor"),
        _ => joined,
    };
    Some(format!("minecraft:{named}"))
}

fn floats<const N: usize>(v: &Value, default: [f32; N]) -> [f32; N] {
    let mut out = default;
    if let Some(a) = v.as_array() {
        for (i, x) in a.iter().take(N).enumerate() {
            out[i] = x.as_f64().unwrap_or(f64::from(default[i])) as f32;
        }
    }
    out
}

/// OptiFine's names for vanilla parts that Mojang names differently.
fn vanilla_name(part: &str) -> &str {
    match part {
        "headwear" => "hat",
        "headwear2" => "hat_rim",
        "bodywear" => "jacket",
        "leg1" => "right_hind_leg",
        "leg2" => "left_hind_leg",
        "leg3" => "right_front_leg",
        "leg4" => "left_front_leg",
        "bill" => "beak",
        "chin" => "red_thing",
        "jaw" => "jaw",
        other => other,
    }
}

fn names(part: &Part, out: &mut Vec<String>) {
    if !part.name.starts_with("cem#") {
        out.push(part.name.clone());
    }
    for c in &part.children {
        names(c, out);
    }
}

/// A part's name as a bag of words, so `left_hind_leg` and `hind_left_leg` compare equal.
fn bag(name: &str) -> String {
    let mut words: Vec<String> = name
        .to_ascii_lowercase()
        .split(|c: char| !c.is_ascii_alphanumeric())
        .filter(|w| !w.is_empty())
        .map(str::to_owned)
        .collect();
    words.sort();
    words.concat()
}

/// The vanilla part a jem part names: OptiFine's name for it, its own name, or one with the
/// same words in another order or case. Resource packs name parts after OptiFine's table for
/// each mob, which Mojang's names rarely match exactly.
fn resolve(model: &Part, part: &str) -> Option<String> {
    resolve_for("", model, part)
}

/// OptiFine's part names for `entity` (`cem_model.txt`) that differ from Mojang's in a way the
/// generic table cannot tell: numbering from 1 against Mojang's 0, and parts renamed for one mob.
fn entity_part(entity: &str, part: &str) -> Option<String> {
    let e = entity.trim_end_matches("_baby");
    let num = |prefix: &str| part.strip_prefix(prefix).and_then(|n| n.parse::<u32>().ok()).filter(|n| *n > 0);
    let shifted = |from: &str, to: &str| num(from).map(|n| format!("{to}{}", n - 1));
    let fixed = |pairs: &[(&str, &str)]| pairs.iter().find(|(a, _)| *a == part).map(|(_, b)| (*b).to_owned());
    let family = |names: &[&str]| names.iter().any(|n| e.contains(n));
    if family(&["horse", "donkey", "mule"]) {
        if let Some(v) = fixed(&[("neck", "head_parts"), ("mouth", "upper_mouth")]) {
            return Some(v);
        }
    }
    let specific = match e {
        "snow_golem" => fixed(&[
            ("body", "upper_body"),
            ("body_bottom", "lower_body"),
            ("left_hand", "left_arm"),
            ("right_hand", "right_arm"),
        ]),
        "spider" | "cave_spider" => fixed(&[
            ("neck", "body0"),
            ("body", "body1"),
            ("leg1", "right_hind_leg"),
            ("leg2", "left_hind_leg"),
            ("leg3", "right_middle_hind_leg"),
            ("leg4", "left_middle_hind_leg"),
            ("leg5", "right_middle_front_leg"),
            ("leg6", "left_middle_front_leg"),
            ("leg7", "right_front_leg"),
            ("leg8", "left_front_leg"),
        ]),
        "bat" => fixed(&[("outer_left_wing", "left_wing_tip"), ("outer_right_wing", "right_wing_tip")]),
        "bee" => fixed(&[("body", "bone"), ("torso", "body")]),
        "blaze" => shifted("stick", "part"),
        "cat" | "ocelot" => fixed(&[("tail", "tail1")]),
        "cod" => fixed(&[("fin_back", "top_fin"), ("tail", "tail_fin"), ("fin_right", "right_fin"), ("fin_left", "left_fin")]),
        "guardian" | "elder_guardian" => fixed(&[("body", "head")]).or_else(|| shifted("tail", "tail")).or_else(|| shifted("spine", "spike")),
        "endermite" => shifted("body", "segment"),
        "ghast" | "happy_ghast" | "happy_ghast_ropes" | "happy_ghast_baby_ropes" | "squid" | "glow_squid" => {
            shifted("tentacle", "tentacle")
        }
        "happy_ghast_harness" | "happy_ghast_baby_harness" => fixed(&[("body", "harness")]),
        "magma_cube" => fixed(&[("core", "inside_cube")]).or_else(|| shifted("segment", "cube")),
        "phantom" => fixed(&[
            ("right_wing", "right_wing_base"),
            ("left_wing", "left_wing_base"),
            ("tail", "tail_base"),
            ("tail2", "tail_tip"),
        ]),
        "ravager" => fixed(&[("jaw", "mouth")]),
        "salmon" | "salmon_large" | "salmon_small" => fixed(&[
            ("fin_back_1", "top_front_fin"),
            ("fin_back_2", "top_back_fin"),
            ("tail", "back_fin"),
            ("fin_right", "right_fin"),
            ("fin_left", "left_fin"),
        ]),
        "silverfish" => shifted("body", "segment").or_else(|| shifted("wing", "layer")),
        "slime" => fixed(&[("body", "cube")]),
        "turtle" => fixed(&[("body2", "egg_belly")]),
        "wolf" | "wolf_armor" => fixed(&[("mane", "upper_body")]),
        _ => None,
    };
    if specific.is_some() {
        return specific;
    }
    if let Some(rest) = part.strip_prefix("hair_") {
        let mut w = rest.split('_');
        if let (Some(side), Some(level)) = (w.next(), w.next()) {
            return Some(format!("{side}_{level}_bristle"));
        }
    }
    for (from, to) in [("back_", "_hind_leg"), ("front_", "_front_leg"), ("middle_", "_mid_leg")] {
        if let Some(side) = part.strip_prefix(from).and_then(|r| r.strip_suffix("_leg")) {
            return Some(format!("{side}{to}"));
        }
    }
    None
}

/// `resolve` for a model of `entity` (OptiFine's name without `minecraft:`).
fn resolve_for(entity: &str, model: &Part, part: &str) -> Option<String> {
    if let Some(name) = entity_part(entity, part)
        && find(model, &name)
    {
        return Some(name);
    }
    let vanilla = vanilla_name(part);
    if find(model, vanilla) {
        return Some(vanilla.to_owned());
    }
    if find(model, part) {
        return Some(part.to_owned());
    }
    let (want, alias) = (bag(part), bag(vanilla));
    let mut all = Vec::new();
    names(model, &mut all);
    all.into_iter().find(|n| {
        let b = bag(n);
        b == want || b == alias
    })
}

fn find_mut<'a>(part: &'a mut Part, name: &str) -> Option<&'a mut Part> {
    if part.name == name {
        return Some(part);
    }
    part.children.iter_mut().find_map(|c| find_mut(c, name))
}

fn find(part: &Part, name: &str) -> bool {
    part.name == name || part.children.iter().any(|c| find(c, name))
}

/// Resolves a jem texture path to an atlas sprite (`entity/...`), as cem_part.txt resolves it.
fn texture_sprite(dir: &Path, root: &Path, t: &str) -> Option<String> {
    let t = t.strip_suffix(".png").unwrap_or(t);
    let rel: PathBuf = if let Some(rest) = t.strip_prefix("./") {
        dir.join(rest)
    } else if let Some(rest) = t.strip_prefix("~/") {
        root.join("assets/minecraft/optifine").join(rest)
    } else if let Some((ns, rest)) = t.split_once(':') {
        root.join("assets").join(ns).join(rest)
    } else if t.contains('/') {
        root.join("assets/minecraft").join(t)
    } else {
        dir.join(t)
    };
    let rel = rel.strip_prefix(root.join("assets/minecraft/textures")).ok()?;
    let s = rel.to_string_lossy().replace('\\', "/");
    s.starts_with("entity/").then_some(s)
}

struct Builder<'a> {
    root: &'a Path,
    dir: &'a Path,
    count: usize,
    /// Custom part ids to their names in the model.
    ids: Vec<(String, String)>,
    tex: [f32; 2],
}

impl Builder<'_> {
    /// One jem/jpm part model: its own rotation point, rotation, boxes and submodels.
    fn part(&mut self, v: &Value, tex: [f32; 2]) -> Part {
        let v = &self.resolved(v);
        let tex = floats(&v["textureSize"], tex);
        let axes = v["invertAxis"].as_str().unwrap_or("");
        let inv = [axes.contains('x'), axes.contains('y'), axes.contains('z')];
        let mut t = floats(&v["translate"], [0.0; 3]);
        let mut r = floats(&v["rotate"], [0.0; 3]).map(f32::to_radians);
        for i in 0..3 {
            if inv[i] {
                t[i] = -t[i];
                r[i] = -r[i];
            }
        }
        let s = v["scale"].as_f64().unwrap_or(1.0) as f32;
        self.count += 1;
        let id = v["id"].as_str().unwrap_or("");
        let name = format!("cem#{}#{id}", self.count);
        if !id.is_empty() {
            self.ids.push((id.to_owned(), name.clone()));
        }
        let mirror = v["mirrorTexture"].as_str().unwrap_or("").contains('u');
        let mut polygons = Vec::new();
        for b in v["boxes"].as_array().into_iter().flatten() {
            let c = floats(&b["coordinates"], [0.0; 6]);
            let (mut x, mut y, mut z) = (c[0], c[1], c[2]);
            let (w, h, d) = (c[3], c[4], c[5]);
            if inv[0] {
                x = -x - w;
            }
            if inv[1] {
                y = -y - h;
            }
            if inv[2] {
                z = -z - d;
            }
            let add = b["sizeAdd"].as_f64().unwrap_or(0.0) as f32;
            let grow = floats(&b["sizesAdd"], [add; 3]);
            let faces = [
                ("uvDown", "uvDown"),
                ("uvUp", "uvUp"),
                ("uvWest", "uvLeft"),
                ("uvNorth", "uvFront"),
                ("uvEast", "uvRight"),
                ("uvSouth", "uvBack"),
            ]
            .map(|(a, alias)| {
                let f = if b[a].is_array() { &b[a] } else { &b[alias] };
                f.is_array().then(|| floats(f, [0.0; 4]))
            });
            let offset = floats(&b["textureOffset"], [0.0; 2]);
            polygons.extend(cube_polygons(offset, [x, y, z], [w, h, d], grow, mirror, tex, &faces));
        }
        let mut children = Vec::new();
        if v["submodel"].is_object() {
            children.push(self.part(&v["submodel"], tex));
        }
        for sub in v["submodels"].as_array().into_iter().flatten() {
            children.push(self.part(sub, tex));
        }
        Part {
            name,
            pose: [t[0], t[1], t[2], r[0], r[1], r[2], s, s, s],
            polygons,
            children,
        }
    }

    /// A part with `"model": "x.jpm"` merged: the jpm's fields under the entry's own.
    fn resolved(&self, v: &Value) -> Value {
        let Some(file) = v["model"].as_str() else { return v.clone() };
        let path = if file.contains('/') {
            self.root.join("assets/minecraft").join(file)
        } else {
            self.dir.join(file)
        };
        let Some(Value::Object(mut base)) = std::fs::read(path)
            .ok()
            .and_then(|b| serde_json::from_slice::<Value>(&b).ok())
        else {
            return v.clone();
        };
        if let Value::Object(own) = v {
            for (k, x) in own {
                if k != "model" {
                    base.insert(k.clone(), x.clone());
                }
            }
        }
        Value::Object(base)
    }
}

/// `ModelPart.Cube`: six faces of a box in pixels, UV from `textureOffset` (box layout) or the
/// faces' own rectangles, scaled by the texture size.
pub fn cube_polygons(
    uv: [f32; 2],
    from: [f32; 3],
    size: [f32; 3],
    grow: [f32; 3],
    mirror: bool,
    tex: [f32; 2],
    faces: &[Option<[f32; 4]>; 6],
) -> Vec<Polygon> {
    if faces.iter().any(Option::is_some) {
        return face_polygons(from, size, grow, tex, faces);
    }
    box_polygons(uv, from, size, grow, mirror, tex, faces)
}

/// Like [`cube_polygons`], with the faces' own rectangles laid on the faces vanilla's box layout
/// gives them (Bedrock geometry).
pub fn box_polygons(
    uv: [f32; 2],
    from: [f32; 3],
    size: [f32; 3],
    grow: [f32; 3],
    mirror: bool,
    tex: [f32; 2],
    faces: &[Option<[f32; 4]>; 6],
) -> Vec<Polygon> {
    let [w, h, d] = size;
    let (mut x0, y0, z0) = (from[0] - grow[0], from[1] - grow[1], from[2] - grow[2]);
    let (mut x1, y1, z1) = (from[0] + w + grow[0], from[1] + h + grow[1], from[2] + d + grow[2]);
    if mirror {
        std::mem::swap(&mut x0, &mut x1);
    }
    let p = [
        [x0, y0, z0],
        [x1, y0, z0],
        [x1, y1, z0],
        [x0, y1, z0],
        [x0, y0, z1],
        [x1, y0, z1],
        [x1, y1, z1],
        [x0, y1, z1],
    ];
    let (u, v) = (uv[0], uv[1]);
    let ua = u;
    let ub = u + d;
    let uc = u + d + w;
    let ud = u + d + w + w;
    let ue = u + d + w + d;
    let uf = u + d + w + d + w;
    let va = v;
    let vb = v + d;
    let vc = v + d + h;
    let boxed: [([usize; 4], [f32; 4], [f32; 3]); 6] = [
        ([5, 4, 0, 1], [ub, va, uc, vb], [0.0, -1.0, 0.0]),
        ([2, 3, 7, 6], [uc, vb, ud, va], [0.0, 1.0, 0.0]),
        ([0, 4, 7, 3], [ua, vb, ub, vc], [-1.0, 0.0, 0.0]),
        ([1, 0, 3, 2], [ub, vb, uc, vc], [0.0, 0.0, -1.0]),
        ([5, 1, 2, 6], [uc, vb, ue, vc], [1.0, 0.0, 0.0]),
        ([4, 5, 6, 7], [ue, vb, uf, vc], [0.0, 0.0, 1.0]),
    ];
    let mut out = Vec::with_capacity(6);
    let explicit = faces.iter().any(Option::is_some);
    for (i, (idx, rect, normal)) in boxed.iter().enumerate() {
        let [u1, v1, u2, v2] = match faces[i] {
            Some(r) => r,
            None if explicit => continue,
            None => *rect,
        };
        let corners = [[u2, v1], [u1, v1], [u1, v2], [u2, v2]];
        let mut vertices: [[f32; 5]; 4] = std::array::from_fn(|k| {
            let q = p[idx[k]];
            [q[0], q[1], q[2], corners[k][0] / tex[0], corners[k][1] / tex[1]]
        });
        let mut normal = *normal;
        if mirror {
            vertices.reverse();
            normal[0] = -normal[0];
        }
        out.push(Polygon { normal, vertices });
    }
    out
}

/// A box with its faces' own rectangles (`uvUp`, `uvNorth`...), as EMF's `EMFCube` lays them:
/// `uvUp` on the face at the lowest y (the top, y pointing down), `uvDown` on the highest,
/// `uvWest` on the highest x and `uvEast` on the lowest, never mirrored. `faces` is in
/// [`cube_polygons`]' order: down, up, west, north, east, south.
fn face_polygons(from: [f32; 3], size: [f32; 3], grow: [f32; 3], tex: [f32; 2], faces: &[Option<[f32; 4]>; 6]) -> Vec<Polygon> {
    let [w, h, d] = size;
    let (x0, y0, z0) = (from[0] - grow[0], from[1] - grow[1], from[2] - grow[2]);
    let (x1, y1, z1) = (from[0] + w + grow[0], from[1] + h + grow[1], from[2] + d + grow[2]);
    let p = [
        [x0, y0, z0],
        [x1, y0, z0],
        [x1, y1, z0],
        [x0, y1, z0],
        [x0, y0, z1],
        [x1, y0, z1],
        [x1, y1, z1],
        [x0, y1, z1],
    ];
    let layout: [([usize; 4], [f32; 3]); 6] = [
        ([7, 6, 2, 3], [0.0, 1.0, 0.0]),
        ([0, 1, 5, 4], [0.0, -1.0, 0.0]),
        ([5, 1, 2, 6], [1.0, 0.0, 0.0]),
        ([1, 0, 3, 2], [0.0, 0.0, -1.0]),
        ([0, 4, 7, 3], [-1.0, 0.0, 0.0]),
        ([4, 5, 6, 7], [0.0, 0.0, 1.0]),
    ];
    let mut out = Vec::with_capacity(6);
    for (face, (idx, normal)) in faces.iter().zip(layout) {
        let Some([u1, v1, u2, v2]) = *face else { continue };
        let corners = [[u2, v1], [u1, v1], [u1, v2], [u2, v2]];
        let vertices: [[f32; 5]; 4] = std::array::from_fn(|k| {
            let q = p[idx[k]];
            [q[0], q[1], q[2], corners[k][0] / tex[0], corners[k][1] / tex[1]]
        });
        out.push(Polygon { normal, vertices });
    }
    out
}

/// Builds the model and animations of a jem; false when nothing in it applies to `model`.
/// Vanilla children a replaced part keeps when the jem does not name them: parts OptiFine lists
/// on their own (a witch's nose), which a pack may leave as they are.
const KEPT_CHILDREN: [&str; 17] = [
    "nose", "mole", "hat", "hat_rim", "jacket", "right_ear", "left_ear", "real_head", "real_tail", "mouth",
    "upper_mouth", "jaw", "eye", "eyes", "tongue", "left_horn", "right_horn",
];

/// A jem part the model has no counterpart for keeps its animations (a pack hangs its whole
/// animation program on one, Detailed Animations on `cloak`) but is not drawn.
fn hide_boxes(part: &mut Part) {
    part.polygons.clear();
    for c in &mut part.children {
        hide_boxes(c);
    }
}

fn build(root: &Path, dir: &Path, jem: &Value, model: &mut Part, entity: &str) -> (Cem, bool) {
    let tex = floats(&jem["textureSize"], [64.0, 32.0]);
    let mut b = Builder { root, dir, count: 0, ids: Vec::new(), tex };
    let mut applied = false;
    let mut blocks: Vec<(String, String, Value)> = Vec::new();
    let named: Vec<String> = jem["models"]
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|e| e["part"].as_str())
        .filter_map(|p| resolve_for(entity, model, p))
        .collect();
    let jem_parts: Vec<String> =
        jem["models"].as_array().into_iter().flatten().filter_map(|e| e["part"].as_str().map(str::to_owned)).collect();
    for entry in jem["models"].as_array().into_iter().flatten() {
        let Some(part) = entry["part"].as_str() else { continue };
        let Some(target) = resolve_for(entity, model, part) else {
            log::debug!("Horizon: CEM part `{part}` matches no part of the model: only its animations run");
            let mut custom = b.part(entry, b.tex);
            hide_boxes(&mut custom);
            let custom_name = custom.name.clone();
            model.children.push(custom);
            if let Some(Value::Array(anims)) = b.resolved(entry).get("animations") {
                for a in anims {
                    blocks.push((custom_name.clone(), model.name.clone(), a.clone()));
                }
            }
            continue;
        };
        let target = target.as_str();
        let attach = entry["attach"].as_bool().unwrap_or(false);
        let custom = b.part(entry, b.tex);
        let custom_name = custom.name.clone();
        if let Some(p) = find_mut(model, target) {
            if !attach {
                p.polygons.clear();
                p.children.retain(|c| {
                    c.name.starts_with("cem#")
                        || named.contains(&c.name)
                        || KEPT_CHILDREN.contains(&c.name.as_str())
                });
            }
            p.children.push(custom);
            applied = true;
        }
        if let Some(Value::Array(anims)) = b.resolved(entry).get("animations") {
            for a in anims {
                blocks.push((custom_name.clone(), target.to_owned(), a.clone()));
            }
        }
    }
    let texture = jem["texture"].as_str().and_then(|t| texture_sprite(dir, root, t));
    let mut animations = Vec::new();
    let mut vars = Vec::new();
    for (this, part, block) in blocks {
        let map = block_entries(&block);
        let mut scope =
            Scope { this: &this, part: &part, model, ids: &b.ids, vars: &mut vars, entity, jem_parts: &jem_parts };
        for (k, e) in map {
            let Some(text) = e.as_str().map(str::to_owned).or_else(|| e.as_f64().map(|f| f.to_string())) else {
                continue;
            };
            let (Some(target), Ok(expr)) = (scope.target(&k), parse(&text, &mut scope)) else {
                #[cfg(test)]
                eprintln!("DROPPED {k} = {}", text.chars().take(120).collect::<String>());
                continue;
            };
            animations.push((target, expr));
        }
    }
    let vars = vars.iter().map(|v| intern(v)).collect();
    let reads_surroundings = animations.iter().any(|(_, e)| reads(e, &|p| {
        matches!(p, Param::FluidDepth | Param::FluidDepthUp | Param::FluidDepthDown | Param::HeightAboveGround)
    }));
    if reads_surroundings {
        WANTS_SURROUNDINGS.store(true, std::sync::atomic::Ordering::Relaxed);
    }
    (Cem { texture, animations, vars, reads_surroundings }, applied)
}

/// Whether `e` reads a parameter `wanted` accepts.
fn reads(e: &Expr, wanted: &dyn Fn(Param) -> bool) -> bool {
    match e {
        Expr::Param(p) => wanted(*p),
        Expr::Neg(x) | Expr::Not(x) => reads(x, wanted),
        Expr::Bin(_, l, r) => reads(l, wanted) || reads(r, wanted),
        Expr::Call(_, a) => a.iter().any(|x| reads(x, wanted)),
        Expr::Num(_) | Expr::Read(..) | Expr::Var(_) | Expr::Nbt(_) => false,
    }
}

/// `var.x`, `varb.x` (a mob's own), `global_var.x` and `global_varb.x` (every mob's).
fn is_variable(name: &str) -> bool {
    ["var.", "varb.", "global_var.", "global_varb."].iter().any(|p| name.starts_with(p))
}

struct Scope<'a> {
    this: &'a str,
    part: &'a str,
    model: &'a Part,
    ids: &'a [(String, String)],
    vars: &'a mut Vec<String>,
    entity: &'a str,
    /// The part names this jem replaces: a name in an expression is a part only when it is one
    /// of them or no custom model has it as its id (OptiFine looks names up among its own parts
    /// for the mob, then among ids).
    jem_parts: &'a [String],
}

impl Scope<'_> {
    fn model_name(&self, spec: &str) -> Option<String> {
        let mut segs = spec.split(':');
        let first = segs.next()?;
        let mut name = match first {
            "this" => self.this.to_owned(),
            "part" => self.part.to_owned(),
            other => {
                let id = self.ids.iter().find(|(id, _)| id == other).map(|(_, n)| n.clone());
                let part_name = self.jem_parts.iter().any(|p| p == other);
                match (part_name, id) {
                    (false, Some(n)) => n,
                    _ => match resolve_for(self.entity, self.model, other) {
                        Some(v) => v,
                        None => self.ids.iter().find(|(id, _)| id == other)?.1.clone(),
                    },
                }
            }
        };
        for seg in segs {
            let base = sub(self.model, &name)?;
            name = deep_id(base, seg)?;
        }
        Some(name)
    }

    fn var(&mut self, name: &str) -> usize {
        if let Some(i) = self.vars.iter().position(|v| v == name) {
            return i;
        }
        self.vars.push(name.to_owned());
        self.vars.len() - 1
    }

    fn target(&mut self, key: &str) -> Option<Target> {
        if is_variable(key) {
            return Some(Target::Var(self.var(key)));
        }
        let (model, field) = key.rsplit_once('.')?;
        let field = Field::parse(field)?;
        Some(Target::Part(self.model_name(model)?, field))
    }
}

fn sub<'a>(p: &'a Part, name: &str) -> Option<&'a Part> {
    if p.name == name {
        return Some(p);
    }
    p.children.iter().find_map(|c| sub(c, name))
}

fn deep_id(p: &Part, id: &str) -> Option<String> {
    for c in &p.children {
        if c.name.rsplit('#').next() == Some(id) {
            return Some(c.name.clone());
        }
        if let Some(n) = deep_id(c, id) {
            return Some(n);
        }
    }
    None
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Field {
    Pose(usize),
    Visible,
    VisibleBoxes,
}
impl Field {
    fn parse(f: &str) -> Option<Self> {
        Some(match f {
            "tx" => Self::Pose(0),
            "ty" => Self::Pose(1),
            "tz" => Self::Pose(2),
            "rx" => Self::Pose(3),
            "ry" => Self::Pose(4),
            "rz" => Self::Pose(5),
            "sx" => Self::Pose(6),
            "sy" => Self::Pose(7),
            "sz" => Self::Pose(8),
            "visible" => Self::Visible,
            "visible_boxes" => Self::VisibleBoxes,
            _ => return None,
        })
    }
}

#[derive(Clone, Debug, PartialEq)]
pub enum Target {
    Part(String, Field),
    Var(usize),
}

macro_rules! params {
    ($($name:literal $(| $alias:literal)* => $p:ident),* $(,)?) => {
        /// What the expressions read about the mob being drawn and the frame.
        #[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
        #[repr(u8)]
        pub enum Param {
            #[default]
            Zero,
            $($p),*
        }
        /// Every parameter's slot in `Inputs::values`.
        pub const PARAM_COUNT: usize = [$(Param::$p),*].len() + 1;
        fn param(name: &str) -> Option<Param> {
            Some(match name {
                $($name $(| $alias)* => Param::$p,)*
                _ => return None,
            })
        }
    };
}
params! {
    "limb_swing" => LimbSwing, "limb_speed" => LimbSpeed, "age" => Age,
    "head_pitch" => HeadPitch, "head_yaw" => HeadYaw, "health" => Health,
    "max_health" => MaxHealth, "hurt_time" => HurtTime, "death_time" => DeathTime,
    "anger_time" => AngerTime, "anger_time_start" => AngerTimeStart,
    "swing_progress" => SwingProgress, "pos_x" => PosX, "pos_y" => PosY, "pos_z" => PosZ,
    "rot_x" => RotX, "rot_y" => RotY, "id" => Id,
    "player_pos_x" => PlayerPosX, "player_pos_y" => PlayerPosY, "player_pos_z" => PlayerPosZ,
    "player_rot_x" => PlayerRotX, "player_rot_y" => PlayerRotY,
    "frame_time" => FrameTime, "frame_counter" | "frame_count" => FrameCounter, "time" => Time,
    "day_time" => DayTime, "day_count" => DayCount, "dimension" => Dimension,
    "rule_index" => RuleIndex, "move_forward" => MoveForward, "move_strafing" => MoveStrafing,
    "is_child" => IsChild, "is_on_ground" => IsOnGround, "is_alive" => IsAlive,
    "is_hurt" => IsHurt, "is_in_water" => IsInWater, "is_wet" => IsWet,
    "is_invisible" => IsInvisible, "is_burning" => IsBurning, "is_riding" => IsRiding,
    "is_ridden" | "is_riden" => IsRidden, "is_sitting" => IsSitting, "is_tamed" => IsTamed,
    "is_aggressive" | "is_aggresive" | "is_agressive" | "is_agresive" => IsAggressive, "is_in_lava" => IsInLava, "is_on_shoulder" => IsOnShoulder,
    "is_glowing" => IsGlowing, "is_sneaking" => IsSneaking, "is_sprinting" => IsSprinting,
    "is_in_gui" => IsInGui, "is_in_hand" => IsInHand, "is_in_item_frame" => IsInItemFrame,
    "is_in_ground" => IsInGround, "is_on_head" => IsOnHead,
    "is_blocking" => IsBlocking, "is_climbing" => IsClimbing, "is_crawling" => IsCrawling,
    "is_gliding" => IsGliding, "is_swimming" => IsSwimming, "is_jumping" => IsJumping,
    "is_using_item" => IsUsingItem, "is_right_handed" => IsRightHanded,
    "is_holding_item_right" => IsHoldingItemRight, "is_holding_item_left" => IsHoldingItemLeft,
    "is_swinging_right_arm" => IsSwingingRightArm, "is_swinging_left_arm" => IsSwingingLeftArm,
    "is_player_first_person" => IsPlayerFirstPerson, "is_player_third_person" => IsPlayerThirdPerson,
    "is_player_third_person_reversed" => IsPlayerThirdPersonReversed,
    "is_first_person_hand" => IsFirstPersonHand, "is_paused" => IsPaused, "is_hovered" => IsHovered,
    "distance" => Distance, "fluid_depth" => FluidDepth, "fluid_depth_up" => FluidDepthUp,
    "fluid_depth_down" => FluidDepthDown, "height_above_ground" => HeightAboveGround,
}

fn func(name: &str) -> Option<Func> {
    use Func::*;
    Some(match name {
        "sin" => Sin,
        "cos" => Cos,
        "tan" => Tan,
        "asin" => Asin,
        "acos" => Acos,
        "atan" => Atan,
        "atan2" => Atan2,
        "torad" => Torad,
        "todeg" => Todeg,
        "min" => Min,
        "max" => Max,
        "clamp" => Clamp,
        "abs" => Abs,
        "floor" => Floor,
        "ceil" => Ceil,
        "exp" => Exp,
        "frac" | "fract" => Frac,
        "log" => Log,
        "pow" => Pow,
        "random" => Random,
        "round" => Round,
        "signum" => Signum,
        "sqrt" => Sqrt,
        "fmod" => Fmod,
        "lerp" => Lerp,
        "if" | "ifb" => If,
        "between" => Between,
        "equals" => Equals,
        "in" => In,
        "print" | "printb" => Print,
        "wrapdeg" => WrapDeg,
        "wraprad" => WrapRad,
        "degdiff" => DegDiff,
        "raddiff" => RadDiff,
        "randomb" => RandomB,
        "catmullrom" => CatmullRom,
        "hermite" => Hermite,
        "quadbezier" => QuadBezier,
        "cubicbezier" => CubicBezier,
        "keyframe" => Keyframe,
        "keyframeloop" => KeyframeLoop,
        other => return ease(other).map(|(curve, mode)| Ease(curve, mode)),
    })
}

/// The easing functions (`easeinoutcubic`...): the curve and whether it eases in (1), out (2)
/// or both (3).
fn ease(name: &str) -> Option<(Curve, u8)> {
    let rest = name.strip_prefix("ease")?;
    let (mode, curve) = if let Some(c) = rest.strip_prefix("inout") {
        (3, c)
    } else if let Some(c) = rest.strip_prefix("in") {
        (1, c)
    } else if let Some(c) = rest.strip_prefix("out") {
        (2, c)
    } else {
        return None;
    };
    let curve = match curve {
        "" | "cubic" => Curve::Cubic,
        "quad" => Curve::Quad,
        "quart" => Curve::Quart,
        "quint" => Curve::Quint,
        "sine" => Curve::Sine,
        "expo" => Curve::Expo,
        "circ" => Curve::Circ,
        "back" => Curve::Back,
        "elastic" => Curve::Elastic,
        "bounce" => Curve::Bounce,
        _ => return None,
    };
    Some((curve, mode))
}

#[derive(Clone, Copy, Debug)]
pub enum Curve {
    Quad,
    Cubic,
    Quart,
    Quint,
    Sine,
    Expo,
    Circ,
    Back,
    Elastic,
    Bounce,
}

fn ease_in(c: Curve, t: f32) -> f32 {
    use std::f32::consts::PI;
    match c {
        Curve::Quad => t * t,
        Curve::Cubic => t * t * t,
        Curve::Quart => t.powi(4),
        Curve::Quint => t.powi(5),
        Curve::Sine => 1.0 - (t * PI / 2.0).cos(),
        Curve::Expo => {
            if t <= 0.0 {
                0.0
            } else {
                2f32.powf(10.0 * t - 10.0)
            }
        }
        Curve::Circ => 1.0 - (1.0 - t * t).max(0.0).sqrt(),
        Curve::Back => 2.701_58 * t * t * t - 1.701_58 * t * t,
        Curve::Elastic => {
            if t <= 0.0 || t >= 1.0 {
                t.clamp(0.0, 1.0)
            } else {
                -(2f32.powf(10.0 * t - 10.0)) * ((t * 10.0 - 10.75) * (2.0 * PI / 3.0)).sin()
            }
        }
        Curve::Bounce => 1.0 - bounce_out(1.0 - t),
    }
}

fn bounce_out(t: f32) -> f32 {
    let (n, d) = (7.5625, 2.75);
    if t < 1.0 / d {
        n * t * t
    } else if t < 2.0 / d {
        let t = t - 1.5 / d;
        n * t * t + 0.75
    } else if t < 2.5 / d {
        let t = t - 2.25 / d;
        n * t * t + 0.9375
    } else {
        let t = t - 2.625 / d;
        n * t * t + 0.984_375
    }
}

fn eased(c: Curve, mode: u8, t: f32) -> f32 {
    let t = t.clamp(0.0, 1.0);
    match mode {
        1 => ease_in(c, t),
        2 => 1.0 - ease_in(c, 1.0 - t),
        _ => {
            if t < 0.5 {
                ease_in(c, t * 2.0) / 2.0
            } else {
                1.0 - ease_in(c, (1.0 - t) * 2.0) / 2.0
            }
        }
    }
}

fn wrap_period(x: f32, half: f32) -> f32 {
    (x + half).rem_euclid(half * 2.0) - half
}

/// `keyframe(t, v0, v1, ...)`: the values joined by straight lines, `t` counting keyframes.
fn keyframe(t: f32, values: &[f32], looping: bool) -> f32 {
    match values.len() {
        0 => 0.0,
        1 => values[0],
        n => {
            let t = if looping { t.rem_euclid(n as f32) } else { t.clamp(0.0, (n - 1) as f32) };
            let i = (t.floor() as usize).min(n - 1);
            let j = if looping { (i + 1) % n } else { (i + 1).min(n - 1) };
            let f = t - i as f32;
            values[i] + (values[j] - values[i]) * f
        }
    }
}

#[derive(Clone, Debug)]
pub enum Expr {
    Num(f32),
    Param(Param),
    Read(String, Field),
    Var(usize),
    Neg(Box<Expr>),
    Not(Box<Expr>),
    Bin(Op, Box<Expr>, Box<Expr>),
    Call(Func, Vec<Expr>),
    Nbt(Box<Nbt>),
}

/// EMF's `nbt(path, test)` over the few entity tags the game knows here: the held items
/// (`SelectedItem`, `equipment.mainhand`, `equipment.offhand`, with `.id`), sleeping
/// (`sleeping_pos`, `SleepingX`...), `abilities.flying` and the vehicle (`RootVehicle`). Other
/// paths do not exist.
#[derive(Clone, Debug)]
pub struct Nbt {
    source: NbtSource,
    test: NbtTest,
}

#[derive(Clone, Copy, Debug, PartialEq)]
enum NbtSource {
    MainHand { id: bool },
    OffHand { id: bool },
    Inventory,
    Vehicle,
    Sleeping,
    Flying,
    Missing,
}

#[derive(Clone, Debug)]
enum NbtTest {
    Exists(bool),
    Number(f32),
    Name(horizon_optifine::Name),
}

impl Nbt {
    fn parse(path: &str, test: &str) -> Self {
        let source = match path.trim() {
            "SelectedItem" | "equipment.mainhand" => NbtSource::MainHand { id: false },
            "SelectedItem.id" | "equipment.mainhand.id" => NbtSource::MainHand { id: true },
            "equipment.offhand" => NbtSource::OffHand { id: false },
            "equipment.offhand.id" => NbtSource::OffHand { id: true },
            "Inventory" => NbtSource::Inventory,
            "RootVehicle.Entity.id" => NbtSource::Vehicle,
            "sleeping_pos" | "SleepingX" | "SleepingY" | "SleepingZ" => NbtSource::Sleeping,
            "abilities.flying" => NbtSource::Flying,
            _ => NbtSource::Missing,
        };
        let test = test.trim();
        let test = if let Some(v) = test.strip_prefix("exists:") {
            NbtTest::Exists(v.trim() != "false")
        } else if let Ok(n) = test.parse::<f32>() {
            NbtTest::Number(n)
        } else {
            let raw = test.strip_prefix("raw:").unwrap_or(test);
            horizon_optifine::Name::parse(raw)
                .map(NbtTest::Name)
                .unwrap_or_else(|| NbtTest::Name(horizon_optifine::Name::Exact(raw.to_owned())))
        };
        Self { source, test }
    }

    fn eval(&self, inp: &Inputs) -> bool {
        let item = |key: u32, id: bool| {
            item_name(key).map(|name| if id { name.to_string() } else { format!("{{count:1,id:\"{name}\"}}") })
        };
        let (value, number) = match self.source {
            NbtSource::MainHand { id } => (item(inp.main_hand, id), None),
            NbtSource::OffHand { id } => (item(inp.off_hand, id), None),
            NbtSource::Inventory => {
                let slot = |key: u32, slot: &str| item_name(key).map(|n| format!("{{Slot:{slot},count:1,id:\"{n}\"}}"));
                let stacks: Vec<String> = [slot(inp.main_hand, "0b"), slot(inp.off_hand, "-106b")].into_iter().flatten().collect();
                ((!stacks.is_empty()).then(|| format!("[{}]", stacks.join(","))), None)
            }
            NbtSource::Vehicle => (item_name(inp.vehicle).map(|n| n.to_string()), None),
            NbtSource::Sleeping => (inp.sleeping.then(|| "0".to_owned()), None),
            NbtSource::Flying => (Some(u8::from(inp.flying).to_string()), Some(f32::from(u8::from(inp.flying)))),
            NbtSource::Missing => (None, None),
        };
        match &self.test {
            NbtTest::Exists(want) => value.is_some() == *want,
            NbtTest::Number(n) => number.or_else(|| value.as_deref().and_then(|v| v.parse().ok())) == Some(*n),
            NbtTest::Name(name) => value.is_some_and(|v| name.matches(&v) || name.matches(&format!("\"{v}\""))),
        }
    }
}

static ITEM_NAMES: std::sync::RwLock<Vec<Arc<str>>> = std::sync::RwLock::new(Vec::new());

/// A held item's id as a key for [`Inputs`] (0: nothing or air).
pub fn item_key(id: Option<&str>) -> u32 {
    let Some(id) = id.filter(|i| *i != "minecraft:air") else { return 0 };
    if let Ok(names) = ITEM_NAMES.read()
        && let Some(i) = names.iter().position(|n| &**n == id)
    {
        return i as u32 + 1;
    }
    let Ok(mut names) = ITEM_NAMES.write() else { return 0 };
    if let Some(i) = names.iter().position(|n| &**n == id) {
        return i as u32 + 1;
    }
    names.push(Arc::from(id));
    names.len() as u32
}

fn item_name(key: u32) -> Option<Arc<str>> {
    let i = key.checked_sub(1)? as usize;
    ITEM_NAMES.read().ok()?.get(i).cloned()
}

#[derive(Clone, Copy, Debug)]
pub enum Op {
    Add,
    Sub,
    Mul,
    Div,
    Rem,
    And,
    Or,
    Lt,
    Le,
    Gt,
    Ge,
    Eq,
    Ne,
}

#[derive(Clone, Copy, Debug)]
pub enum Func {
    Sin,
    Cos,
    Tan,
    Asin,
    Acos,
    Atan,
    Atan2,
    Torad,
    Todeg,
    Min,
    Max,
    Clamp,
    Abs,
    Floor,
    Ceil,
    Exp,
    Frac,
    Log,
    Pow,
    Random,
    Round,
    Signum,
    Sqrt,
    Fmod,
    Lerp,
    If,
    Between,
    Equals,
    In,
    Print,
    WrapDeg,
    WrapRad,
    DegDiff,
    RadDiff,
    RandomB,
    CatmullRom,
    Hermite,
    QuadBezier,
    CubicBezier,
    Keyframe,
    KeyframeLoop,
    Ease(Curve, u8),
}

struct Parser<'a, 'b> {
    s: &'a [u8],
    i: usize,
    scope: &'a mut Scope<'b>,
}

/// Parses an animation expression; names the scope cannot resolve read as 0, as OptiFine's
/// unknown parameters do.
fn parse(text: &str, scope: &mut Scope<'_>) -> Result<Expr, String> {
    let mut p = Parser { s: text.as_bytes(), i: 0, scope };
    let e = p.or()?;
    p.ws();
    if p.i < p.s.len() {
        return Err(format!("unexpected {:?} at {}", p.s[p.i] as char, p.i));
    }
    Ok(e)
}

impl Parser<'_, '_> {
    fn ws(&mut self) {
        while self.i < self.s.len() && self.s[self.i].is_ascii_whitespace() {
            self.i += 1;
        }
    }
    fn eat(&mut self, t: &str) -> bool {
        self.ws();
        if self.s[self.i..].starts_with(t.as_bytes()) {
            self.i += t.len();
            true
        } else {
            false
        }
    }
    fn bin(&mut self, ops: &[(&str, Op)], next: fn(&mut Self) -> Result<Expr, String>) -> Result<Expr, String> {
        let mut l = next(self)?;
        'outer: loop {
            for (t, op) in ops {
                if self.eat(t) {
                    let r = next(self)?;
                    l = Expr::Bin(*op, Box::new(l), Box::new(r));
                    continue 'outer;
                }
            }
            return Ok(l);
        }
    }
    fn or(&mut self) -> Result<Expr, String> {
        self.bin(&[("||", Op::Or)], Self::and)
    }
    fn and(&mut self) -> Result<Expr, String> {
        self.bin(&[("&&", Op::And)], Self::eq)
    }
    fn eq(&mut self) -> Result<Expr, String> {
        self.bin(&[("==", Op::Eq), ("!=", Op::Ne)], Self::cmp)
    }
    fn cmp(&mut self) -> Result<Expr, String> {
        self.bin(&[("<=", Op::Le), (">=", Op::Ge), ("<", Op::Lt), (">", Op::Gt)], Self::add)
    }
    fn add(&mut self) -> Result<Expr, String> {
        self.bin(&[("+", Op::Add), ("-", Op::Sub)], Self::mul)
    }
    fn mul(&mut self) -> Result<Expr, String> {
        self.bin(&[("*", Op::Mul), ("/", Op::Div), ("%", Op::Rem)], Self::unary)
    }
    fn unary(&mut self) -> Result<Expr, String> {
        if self.eat("!") {
            return Ok(Expr::Not(Box::new(self.unary()?)));
        }
        if self.eat("-") {
            return Ok(Expr::Neg(Box::new(self.unary()?)));
        }
        if self.eat("+") {
            return self.unary();
        }
        self.primary()
    }
    fn primary(&mut self) -> Result<Expr, String> {
        self.ws();
        if self.eat("(") {
            let e = self.or()?;
            if !self.eat(")") {
                return Err("missing )".into());
            }
            return Ok(e);
        }
        let start = self.i;
        let c = *self.s.get(self.i).ok_or("unexpected end")?;
        if c.is_ascii_digit() || c == b'.' {
            while self.i < self.s.len() && (self.s[self.i].is_ascii_digit() || self.s[self.i] == b'.') {
                self.i += 1;
            }
            let t = std::str::from_utf8(&self.s[start..self.i]).unwrap_or("0");
            return Ok(Expr::Num(t.parse().unwrap_or(0.0)));
        }
        while self.i < self.s.len()
            && (self.s[self.i].is_ascii_alphanumeric() || matches!(self.s[self.i], b'_' | b'.' | b':' | b'[' | b']'))
        {
            self.i += 1;
        }
        if self.i == start {
            return Err(format!("unexpected {:?}", c as char));
        }
        let name = std::str::from_utf8(&self.s[start..self.i]).unwrap_or("").to_owned();
        if name == "nbt" && self.eat("(") {
            let (mut depth, from) = (0, self.i);
            let mut comma = None;
            while self.i < self.s.len() {
                match self.s[self.i] {
                    b'(' => depth += 1,
                    b')' if depth == 0 => break,
                    b')' => depth -= 1,
                    b',' if depth == 0 && comma.is_none() => comma = Some(self.i),
                    _ => {}
                }
                self.i += 1;
            }
            if self.i >= self.s.len() {
                return Err("missing )".into());
            }
            let comma = comma.ok_or("nbt needs a path and a test")?;
            let path = std::str::from_utf8(&self.s[from..comma]).unwrap_or("");
            let test = std::str::from_utf8(&self.s[comma + 1..self.i]).unwrap_or("");
            self.i += 1;
            return Ok(Expr::Nbt(Box::new(Nbt::parse(path, test))));
        }
        if self.eat("(") {
            let f = func(&name).ok_or_else(|| format!("unknown function {name}"))?;
            let mut args = Vec::new();
            if !self.eat(")") {
                loop {
                    args.push(self.or()?);
                    if self.eat(")") {
                        break;
                    }
                    if !self.eat(",") {
                        return Err("expected , or )".into());
                    }
                }
            }
            return Ok(Expr::Call(f, args));
        }
        Ok(match name.as_str() {
            "pi" => Expr::Num(std::f32::consts::PI),
            "true" => Expr::Num(1.0),
            "false" => Expr::Num(0.0),
            _ => {
                if is_variable(&name) {
                    Expr::Var(self.scope.var(&name))
                } else if let Some((model, field)) = name.rsplit_once('.')
                    && let Some(field) = Field::parse(field)
                {
                    match self.scope.model_name(model) {
                        Some(part) => Expr::Read(part, field),
                        None => Expr::Num(0.0),
                    }
                } else {
                    Expr::Param(param(&name).unwrap_or_default())
                }
            }
        })
    }
}

/// The values of the parameters for one mob in one frame (the frame's own, from
/// `begin_frame`, are filled in by `Cem::animate`).
#[derive(Clone, Copy)]
pub struct Inputs {
    pub values: [f32; PARAM_COUNT],
    pub id: u32,
    /// [`item_key`]s of the held items, for `nbt()`.
    pub main_hand: u32,
    pub off_hand: u32,
    /// The [`item_key`] of the entity ridden, for `RootVehicle.Entity.id`.
    pub vehicle: u32,
    pub sleeping: bool,
    pub flying: bool,
}

impl Inputs {
    pub fn new(id: u32) -> Self {
        Self { values: [0.0; PARAM_COUNT], id, main_hand: 0, off_hand: 0, vehicle: 0, sleeping: false, flying: false }
    }

    pub fn set(&mut self, p: Param, v: f32) {
        self.values[p as usize] = v;
    }

    pub fn flag(&mut self, p: Param, v: bool) {
        self.set(p, if v { 1.0 } else { 0.0 });
    }
}

fn truth(x: f32) -> bool {
    x != 0.0
}

impl Cem {
    /// Runs the animations on `poses` after vanilla's, in the jem's order.
    pub fn animate(&self, inputs: &Inputs, poses: &mut Poses) {
        if self.animations.is_empty() {
            return;
        }
        let (frame, frames) = frame();
        let context = context();
        let mut inputs = *inputs;
        if inputs.vehicle == 0 {
            inputs.vehicle = vehicle_of(inputs.id);
        }
        inputs.set(Param::FrameTime, frame.frame_time);
        inputs.flag(Param::IsPaused, frame.paused);
        inputs.set(Param::FrameCounter, frame.frame_counter);
        inputs.set(Param::Time, frame.time);
        inputs.set(Param::DayTime, frame.day_time);
        inputs.set(Param::DayCount, frame.day_count);
        inputs.set(Param::Dimension, frame.dimension);
        inputs.set(Param::PlayerPosX, frame.player_pos[0]);
        inputs.set(Param::PlayerPosY, frame.player_pos[1]);
        inputs.set(Param::PlayerPosZ, frame.player_pos[2]);
        inputs.set(Param::PlayerRotX, frame.player_rot[0]);
        inputs.set(Param::PlayerRotY, frame.player_rot[1]);
        inputs.flag(Param::IsPlayerFirstPerson, frame.camera == 0);
        inputs.flag(Param::IsPlayerThirdPerson, frame.camera == 1);
        inputs.flag(Param::IsPlayerThirdPersonReversed, frame.camera == 2);
        let d = [
            inputs.values[Param::PosX as usize] - frame.player_pos[0],
            inputs.values[Param::PosY as usize] - frame.player_pos[1],
            inputs.values[Param::PosZ as usize] - frame.player_pos[2],
        ];
        inputs.set(Param::Distance, (d[0] * d[0] + d[1] * d[1] + d[2] * d[2]).sqrt());
        if self.reads_surroundings
            && let Some(around) = SURROUNDINGS.lock().ok().and_then(|m| m.as_ref().and_then(|m| m.get(&inputs.id).copied()))
        {
            inputs.set(Param::FluidDepth, around.fluid_depth);
            inputs.set(Param::FluidDepthDown, around.fluid_down);
            inputs.set(Param::FluidDepthUp, around.fluid_up);
            inputs.set(Param::HeightAboveGround, around.ground);
        }
        match context {
            Context::World => {}
            Context::Gui => {
                inputs.flag(Param::IsInGui, true);
                inputs.set(Param::SwingProgress, 0.0);
                inputs.set(Param::MoveForward, 0.0);
                inputs.set(Param::MoveStrafing, 0.0);
            }
            Context::FirstPersonHand => {
                inputs.flag(Param::IsFirstPersonHand, true);
                inputs.flag(Param::IsInHand, true);
            }
        }
        let mut vars = vec![0.0; self.vars.len()];
        if !self.vars.is_empty()
            && let Ok(mut v) = VARS.lock()
        {
            let s = store(&mut v);
            let key = (inputs.id, context);
            if context != Context::World && !s.mobs.contains_key(&key) {
                let world = s.mobs.get(&(inputs.id, Context::World)).map(|m| m.vars.clone()).unwrap_or_default();
                s.mobs.insert(key, Mob { vars: world, seen: frames });
            }
            let mob = s.mobs.get(&key);
            for (local, slot) in self.vars.iter().enumerate() {
                let own = mob.and_then(|m| m.vars.get(*slot));
                let shared = s.shared.get(*slot);
                let global = s.global.get(*slot).copied().unwrap_or(false);
                vars[local] = *if global { shared } else { own }.unwrap_or(&0.0);
            }
        }
        for (target, expr) in &self.animations {
            let x = eval(expr, &inputs, poses, &vars);
            if !x.is_finite() {
                #[cfg(test)]
                if std::env::var("HORIZON_CEM_NAN").is_ok() {
                    eprintln!("NONFINITE {x} -> {target:?}");
                }
                continue;
            }
            match target {
                Target::Var(i) => vars[*i] = x,
                Target::Part(name, Field::Pose(i)) => poses.get(name)[*i] = x,
                Target::Part(name, Field::Visible) => poses.visible(name, truth(x)),
                Target::Part(name, Field::VisibleBoxes) => {
                    if !truth(x) {
                        poses.skip_draw(name);
                    }
                }
            }
        }
        if !self.vars.is_empty()
            && let Ok(mut v) = VARS.lock()
        {
            let s = store(&mut v);
            let Store { global, mobs, shared, .. } = s;
            let mob = mobs.entry((inputs.id, context)).or_insert_with(|| Mob { vars: Vec::new(), seen: frames });
            mob.seen = frames;
            for (local, slot) in self.vars.iter().enumerate() {
                let to = if global.get(*slot).copied().unwrap_or(false) {
                    &mut *shared
                } else {
                    &mut mob.vars
                };
                if to.len() <= *slot {
                    to.resize(*slot + 1, 0.0);
                }
                to[*slot] = vars[local];
            }
        }
    }
}

fn eval(e: &Expr, inp: &Inputs, poses: &mut Poses, vars: &[f32]) -> f32 {
    let b = |x: bool| if x { 1.0 } else { 0.0 };
    match e {
        Expr::Num(n) => *n,
        Expr::Param(p) => inp.values[*p as usize],
        Expr::Var(i) => vars.get(*i).copied().unwrap_or(0.0),
        Expr::Read(name, Field::Pose(i)) => poses.get(name)[*i],
        Expr::Read(name, Field::Visible | Field::VisibleBoxes) => b(!poses.hidden(name)),
        Expr::Nbt(n) => b(n.eval(inp)),
        Expr::Neg(x) => -eval(x, inp, poses, vars),
        Expr::Not(x) => b(!truth(eval(x, inp, poses, vars))),
        Expr::Bin(op, l, r) => {
            let l = eval(l, inp, poses, vars);
            match op {
                Op::And if !truth(l) => return 0.0,
                Op::Or if truth(l) => return 1.0,
                _ => {}
            }
            let r = eval(r, inp, poses, vars);
            match op {
                Op::Add => l + r,
                Op::Sub => l - r,
                Op::Mul => l * r,
                Op::Div => l / r,
                Op::Rem => l % r,
                Op::And | Op::Or => b(truth(r)),
                Op::Lt => b(l < r),
                Op::Le => b(l <= r),
                Op::Gt => b(l > r),
                Op::Ge => b(l >= r),
                Op::Eq => b(l == r),
                Op::Ne => b(l != r),
            }
        }
        Expr::Call(Func::If, a) => {
            let mut i = 0;
            while i + 1 < a.len() {
                if truth(eval(&a[i], inp, poses, vars)) {
                    return eval(&a[i + 1], inp, poses, vars);
                }
                i += 2;
            }
            a.get(i).map_or(0.0, |x| eval(x, inp, poses, vars))
        }
        Expr::Call(f, a) => {
            let v: Vec<f32> = a.iter().map(|x| eval(x, inp, poses, vars)).collect();
            let g = |i: usize| v.get(i).copied().unwrap_or(0.0);
            match f {
                Func::Sin => g(0).sin(),
                Func::Cos => g(0).cos(),
                Func::Tan => g(0).tan(),
                Func::Asin => g(0).asin(),
                Func::Acos => g(0).acos(),
                Func::Atan => g(0).atan(),
                Func::Atan2 => g(0).atan2(g(1)),
                Func::Torad => g(0).to_radians(),
                Func::Todeg => g(0).to_degrees(),
                Func::Min => v.iter().copied().fold(f32::INFINITY, f32::min),
                Func::Max => v.iter().copied().fold(f32::NEG_INFINITY, f32::max),
                Func::Clamp => {
                    if g(0) < g(1) {
                        g(1)
                    } else {
                        g(0).min(g(2))
                    }
                }
                Func::Abs => g(0).abs(),
                Func::Floor => g(0).floor(),
                Func::Ceil => g(0).ceil(),
                Func::Exp => g(0).exp(),
                Func::Frac => g(0) - g(0).floor(),
                Func::Log => g(0).ln(),
                Func::Pow => g(0).powf(g(1)),
                Func::Random => {
                    let seed = if v.is_empty() { inp.values[Param::Time as usize] } else { g(0) };
                    let x = (seed * 12.989_8 + inp.id as f32 * 78.233).sin() * 43_758.547;
                    x - x.floor()
                }
                Func::Round => (g(0) + 0.5).floor(),
                Func::Signum => g(0).signum() * b(g(0) != 0.0),
                Func::Sqrt => g(0).sqrt(),
                Func::Fmod => g(0) - g(1) * (g(0) / g(1)).floor(),
                Func::Lerp => g(1) + (g(2) - g(1)) * g(0),
                Func::Between => b(g(0) >= g(1) && g(0) <= g(2)),
                Func::Equals => b((g(0) - g(1)).abs() <= g(2)),
                Func::In => b(v.iter().skip(1).any(|x| *x == g(0))),
                Func::Print => g(2),
                Func::If => 0.0,
                Func::WrapDeg => wrap_period(g(0), 180.0),
                Func::WrapRad => wrap_period(g(0), std::f32::consts::PI),
                Func::DegDiff => wrap_period(g(1) - g(0), 180.0),
                Func::RadDiff => wrap_period(g(1) - g(0), std::f32::consts::PI),
                Func::RandomB => {
                    let seed = if v.is_empty() { inp.values[Param::Time as usize] } else { g(0) };
                    let x = (seed * 12.989_8 + inp.id as f32 * 78.233).sin() * 43_758.547;
                    b(x - x.floor() >= 0.5)
                }
                Func::CatmullRom => {
                    let (t, p0, p1, p2, p3) = (g(0), g(1), g(2), g(3), g(4));
                    let (t2, t3) = (t * t, t * t * t);
                    0.5 * (2.0 * p1 + (p2 - p0) * t + (2.0 * p0 - 5.0 * p1 + 4.0 * p2 - p3) * t2
                        + (3.0 * p1 - p0 - 3.0 * p2 + p3) * t3)
                }
                Func::Hermite => {
                    let (t, p0, p1, m0, m1) = (g(0), g(1), g(2), g(3), g(4));
                    let (t2, t3) = (t * t, t * t * t);
                    (2.0 * t3 - 3.0 * t2 + 1.0) * p0
                        + (t3 - 2.0 * t2 + t) * m0
                        + (-2.0 * t3 + 3.0 * t2) * p1
                        + (t3 - t2) * m1
                }
                Func::QuadBezier => {
                    let (t, p0, p1, p2) = (g(0), g(1), g(2), g(3));
                    let u = 1.0 - t;
                    u * u * p0 + 2.0 * u * t * p1 + t * t * p2
                }
                Func::CubicBezier => {
                    let (t, p0, p1, p2, p3) = (g(0), g(1), g(2), g(3), g(4));
                    let u = 1.0 - t;
                    u * u * u * p0 + 3.0 * u * u * t * p1 + 3.0 * u * t * t * p2 + t * t * t * p3
                }
                Func::Keyframe => keyframe(g(0), v.get(1..).unwrap_or(&[]), false),
                Func::KeyframeLoop => keyframe(g(0), v.get(1..).unwrap_or(&[]), true),
                Func::Ease(curve, mode) => {
                    let (t, from, to) = (g(0), g(1), g(2));
                    from + (to - from) * eased(*curve, *mode, t)
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn part(name: &str, children: Vec<Part>) -> Part {
        Part { name: name.into(), pose: [0.0; 9], polygons: Vec::new(), children }
    }

    #[test]
    fn emf_functions_and_variables() {
        assert!(matches!(func("easeinoutcubic"), Some(Func::Ease(Curve::Cubic, 3))));
        assert!(matches!(func("easeoutbounce"), Some(Func::Ease(Curve::Bounce, 2))));
        assert!(func("easeinwhat").is_none());
        assert!((eased(Curve::Quad, 1, 0.5) - 0.25).abs() < 1e-6);
        assert!((eased(Curve::Sine, 3, 1.0) - 1.0).abs() < 1e-6);
        assert!((wrap_period(190.0, 180.0) + 170.0).abs() < 1e-4);
        assert!((keyframe(1.5, &[0.0, 10.0, 20.0], false) - 15.0).abs() < 1e-6);
        assert!((keyframe(2.5, &[0.0, 10.0, 20.0], true) - 10.0).abs() < 1e-6);
        assert_eq!(param("is_crawling"), Some(Param::IsCrawling));
        assert_eq!(param("is_riden"), Some(Param::IsRidden));
        assert_eq!(param("frame_count"), Some(Param::FrameCounter));
    }

    #[test]
    fn parts_resolve_by_alias_case_and_word_order() {
        let model = part(
            "root",
            vec![part("head", Vec::new()), part("left_hind_leg", Vec::new()), part("hat", Vec::new())],
        );
        assert_eq!(resolve(&model, "head").as_deref(), Some("head"));
        assert_eq!(resolve(&model, "headwear").as_deref(), Some("hat"));
        assert_eq!(resolve(&model, "hind_left_leg").as_deref(), Some("left_hind_leg"));
        assert_eq!(resolve(&model, "Left_Hind_Leg").as_deref(), Some("left_hind_leg"));
        assert_eq!(resolve(&model, "tail"), None);
    }

    /// Parses every jem of a real pack (`HORIZON_CEM_PACK=<pack root>`) and prints what fails.
    #[test]
    #[ignore]
    fn real_pack_parses() {
        let Ok(root) = std::env::var("HORIZON_CEM_PACK") else { return };
        let root = PathBuf::from(root);
        let dir = CEM_DIRS.iter().map(|d| root.join(d)).find(|d| d.is_dir()).unwrap();
        let mut failed = 0;
        let mut total = 0;
        for e in std::fs::read_dir(&dir).unwrap().flatten() {
            let p = e.path();
            if p.extension().and_then(|x| x.to_str()) != Some("jem") {
                continue;
            }
            let jem: Value = parse_jem(&std::fs::read(&p).unwrap()).unwrap();
            let mut b = Builder { root: &root, dir: &dir, count: 0, ids: Vec::new(), tex: [64.0, 32.0] };
            let mut model = head();
            let mut names = Vec::new();
            for entry in jem["models"].as_array().into_iter().flatten() {
                let part = b.part(entry, [64.0, 64.0]);
                names.push(part.name.clone());
                model.children.push(part);
            }
            let mut vars = Vec::new();
            for entry in jem["models"].as_array().into_iter().flatten() {
                let resolved = b.resolved(entry);
                for block in resolved["animations"].as_array().into_iter().flatten() {
                    for (k, e) in block_entries(block) {
                        total += 1;
                        let text = e.as_str().map(str::to_owned).unwrap_or_else(|| e.to_string());
                        let mut scope = Scope { this: &names[0], part: &names[0], model: &model, ids: &b.ids, vars: &mut vars, entity: "", jem_parts: &[] };
                        if let Err(err) = parse(&text, &mut scope) {
                            failed += 1;
                            if failed < 40 {
                                println!("{}: {k} = {text}: {err}", p.file_name().unwrap().to_string_lossy());
                            }
                        }
                        if scope.target(&k).is_none() && failed < 40 {
                            println!("{}: target {k} unresolved", p.file_name().unwrap().to_string_lossy());
                        }
                    }
                }
            }
        }
        println!("{failed} of {total} expressions failed");
    }

    fn sheep_model() -> Part {
        let leg = |n: &str, x: f32, z: f32| Part {
            name: n.into(),
            pose: [x, 12.0, z, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0],
            polygons: Vec::new(),
            children: Vec::new(),
        };
        Part {
            name: "root".into(),
            pose: [0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0],
            polygons: Vec::new(),
            children: vec![
                leg("head", 0.0, -8.0),
                leg("body", 0.0, 5.0),
                leg("right_hind_leg", -3.0, 7.0),
                leg("left_hind_leg", 3.0, 7.0),
                leg("right_front_leg", -3.0, -5.0),
                leg("left_front_leg", 3.0, -5.0),
            ],
        }
    }

    fn load_cem(root: &Path, name: &str) -> (Part, Cem) {
        let dir = root.join("assets/minecraft/optifine/cem");
        let jem: Value = parse_jem(&std::fs::read(dir.join(format!("{name}.jem"))).unwrap()).unwrap();
        let mut model = sheep_model();
        let (cem, ok) = build(root, &dir, &jem, &mut model, name);
        assert!(ok, "{name} applies");
        (model, cem)
    }

    fn by_id(model: &Part, poses: &mut Poses, id: &str) -> Option<[f32; 9]> {
        fn find(p: &Part, id: &str) -> Option<String> {
            if p.name.rsplit('#').next() == Some(id) && p.name.starts_with("cem#") {
                return Some(p.name.clone());
            }
            p.children.iter().find_map(|c| find(c, id))
        }
        find(model, id).map(|n| *poses.get(&n))
    }

    /// Fresh Animations' sheep and its wool layer, animated in the same frame of the same mob,
    /// must pose the same parts the same way (`HORIZON_CEM_PACK=<pack root>`).
    #[test]
    #[ignore]
    fn sheep_wool_follows_the_body() {
        let Ok(root) = std::env::var("HORIZON_CEM_PACK") else { return };
        let root = PathBuf::from(root);
        let (body_model, body) = load_cem(&root, "sheep");
        let (wool_model, wool) = load_cem(&root, "sheep_wool");
        for frame in 0..30u32 {
            begin_frame(Frame::START);
            let mut inputs = Inputs::new(42);
            inputs.set(Param::LimbSwing, frame as f32 * 0.6);
            inputs.set(Param::LimbSpeed, 0.8);
            inputs.set(Param::Age, frame as f32 * 1.3);
            inputs.flag(Param::IsOnGround, true);
            let mut a = Poses::new(&body_model);
            let mut b = Poses::new(&wool_model);
            body.animate(&inputs, &mut a);
            wool.animate(&inputs, &mut b);
            // Expressions read variables a later expression sets, so the second model of a
            // frame sees this frame's values where the first saw the last frame's: after the
            // first frames, the two agree to a fraction of a degree.
            if frame >= 10 {
                for part in ["right_hind_leg", "body", "head"] {
                    let (x, y) = (*a.get(part), *b.get(part));
                    for k in 0..9 {
                        assert!((x[k] - y[k]).abs() < 0.2, "frame {frame} {part}[{k}]: {x:?} vs {y:?}");
                    }
                }
                for part in ["leg1", "leg2", "leg3", "leg4", "body", "head2"] {
                    let x = by_id(&body_model, &mut a, part).expect(part);
                    let y = by_id(&wool_model, &mut b, part).expect(part);
                    for k in 0..9 {
                        assert!((x[k] - y[k]).abs() < 0.2, "frame {frame} {part}[{k}]: {x:?} vs {y:?}");
                    }
                }
            }
        }
    }

    fn humanoid() -> Part {
        let part = |n: &str, at: [f32; 3], from: [f32; 3], size: [f32; 3], children: Vec<Part>| Part {
            name: n.into(),
            pose: [at[0], at[1], at[2], 0.0, 0.0, 0.0, 1.0, 1.0, 1.0],
            polygons: cube_polygons([0.0, 0.0], from, size, [0.0; 3], false, [64.0, 64.0], &[None; 6]),
            children,
        };
        let layer = |n: &str, from: [f32; 3], size: [f32; 3]| part(n, [0.0; 3], from, size, Vec::new());
        Part {
            name: "root".into(),
            pose: [0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0],
            polygons: Vec::new(),
            children: vec![
                part("head", [0.0, 0.0, 0.0], [-4.0, -8.0, -4.0], [8.0; 3], vec![layer("hat", [-4.0, -8.0, -4.0], [8.0; 3])]),
                part("body", [0.0, 0.0, 0.0], [-4.0, 0.0, -2.0], [8.0, 12.0, 4.0], vec![layer("jacket", [-4.0, 0.0, -2.0], [8.0, 12.0, 4.0])]),
                part("right_arm", [-5.0, 2.0, 0.0], [-3.0, -2.0, -2.0], [4.0, 12.0, 4.0], vec![layer("right_sleeve", [-3.0, -2.0, -2.0], [4.0, 12.0, 4.0])]),
                part("left_arm", [5.0, 2.0, 0.0], [-1.0, -2.0, -2.0], [4.0, 12.0, 4.0], vec![layer("left_sleeve", [-1.0, -2.0, -2.0], [4.0, 12.0, 4.0])]),
                part("right_leg", [-1.9, 12.0, 0.0], [-2.0, 0.0, -2.0], [4.0, 12.0, 4.0], vec![layer("right_pants", [-2.0, 0.0, -2.0], [4.0, 12.0, 4.0])]),
                part("left_leg", [1.9, 12.0, 0.0], [-2.0, 0.0, -2.0], [4.0, 12.0, 4.0], vec![layer("left_pants", [-2.0, 0.0, -2.0], [4.0, 12.0, 4.0])]),
            ],
        }
    }

    fn names(p: &Part, out: &mut Vec<String>) {
        out.push(p.name.clone());
        for c in &p.children {
            names(c, out);
        }
    }

    /// Animates a real pack's `player.jem` on a humanoid while walking and prints how its parts
    /// move (`HORIZON_CEM_PACK=<pack root>`).
    #[test]
    #[ignore]
    fn real_player_pack_animates() {
        let Ok(root) = std::env::var("HORIZON_CEM_PACK") else { return };
        let root = PathBuf::from(root);
        let dir = CEM_DIRS.iter().map(|d| root.join(d)).find(|d| d.join("player.jem").is_file()).unwrap();
        let jem: Value = parse_jem(&std::fs::read(dir.join("player.jem")).unwrap()).unwrap();
        let mut model = humanoid();
        let (cem, ok) = build(&root, &dir, &jem, &mut model, "player");
        println!("applied {ok}, {} animation blocks", cem.animations.len());
        let mut all = Vec::new();
        names(&model, &mut all);
        let mut first: Option<Vec<[f32; 9]>> = None;
        let mut moved = std::collections::BTreeSet::new();
        for frame in 0..120u32 {
            begin_frame(Frame { time: frame as f32 * 0.5, ..Frame::START });
            let mut inputs = Inputs::new(7);
            inputs.set(Param::LimbSwing, frame as f32 * 0.6);
            inputs.set(Param::LimbSpeed, if frame < 60 { 0.8 } else { 0.0 });
            inputs.set(Param::Age, frame as f32 * 0.5);
            inputs.flag(Param::IsOnGround, true);
            let mut poses = Poses::new(&model);
            cem.animate(&inputs, &mut poses);
            let now: Vec<[f32; 9]> = all.iter().map(|n| *poses.get(n)).collect();
            if let Some(f) = &first {
                for (i, (a, b)) in f.iter().zip(&now).enumerate() {
                    if (0..9).any(|k| (a[k] - b[k]).abs() > 1e-3) {
                        moved.insert(all[i].clone());
                    }
                }
            } else {
                first = Some(now);
            }
        }
        println!("{} parts, moved: {moved:?}", all.len());
    }

    #[test]
    #[ignore]
    fn real_player_pack_dump() {
        let Ok(root) = std::env::var("HORIZON_CEM_PACK") else { return };
        let root = PathBuf::from(root);
        let dir = CEM_DIRS.iter().map(|d| root.join(d)).find(|d| d.join("player.jem").is_file()).unwrap();
        let jem: Value = parse_jem(&std::fs::read(dir.join("player.jem")).unwrap()).unwrap();
        let mut model = humanoid();
        let (cem, _) = build(&root, &dir, &jem, &mut model, "player");
        println!("LOADED {} animations", cem.animations.len());
        for (label, speed, ground) in [("standing", 0.0f32, true), ("walking", 0.8, true)] {
            for frame in [1u32, 2, 3, 10, 11, 12, 13] {
                begin_frame(Frame { time: frame as f32 * 0.05, frame_time: 0.05, frame_counter: frame as f32, ..Frame::START });
                let mut inputs = Inputs::new(7);
                inputs.set(Param::LimbSwing, frame as f32 * 0.6);
                inputs.set(Param::LimbSpeed, speed);
                inputs.set(Param::Age, frame as f32 * 0.5);
                inputs.flag(Param::IsOnGround, ground);
                inputs.flag(Param::IsAlive, true);
                let mut poses = Poses::new(&model);
                cem.animate(&inputs, &mut poses);
                let mut show = |n: &str| {
                    let p = *poses.get(n);
                    format!("{n}: t=({:.1},{:.1},{:.1}) r=({:.0},{:.0},{:.0}) s=({:.2},{:.2},{:.2})", p[0], p[1], p[2], p[3].to_degrees(), p[4].to_degrees(), p[5].to_degrees(), p[6], p[7], p[8])
                };
                if let Ok(v) = VARS.lock() && let Some(st) = v.as_ref() {
                    let get = |n: &str| st.names.get(n).and_then(|slot| st.mobs.get(&(7, Context::World)).and_then(|m| m.vars.get(*slot))).copied().unwrap_or(f32::NAN);
                    let names = std::env::var("HORIZON_CEM_VARS").unwrap_or_default();
                    let out: Vec<String> = names.split(',').filter(|n| !n.is_empty()).map(|n| format!("{n}={:.3}", get(n))).collect();
                    println!("VARS {label} f{frame}: {}", out.join(" "));
                }
                println!("{label} f{frame}\n  {}\n  {}\n  {}\n  {}\n  {}", show("head"), show("body"), show("right_arm"), show("right_leg"), show("root"));
            }
        }
    }

    #[test]
    fn a_faces_up_rectangle_goes_on_the_top_as_emf_lays_it() {
        let mut faces = [None; 6];
        faces[1] = Some([8.0, 0.0, 16.0, 8.0]);
        faces[0] = Some([16.0, 0.0, 24.0, 8.0]);
        let polys = cube_polygons([0.0; 2], [-4.0, -8.0, -4.0], [8.0, 8.0, 8.0], [0.0; 3], false, [64.0, 64.0], &faces);
        assert_eq!(polys.len(), 2);
        let top = polys.iter().find(|p| p.vertices.iter().all(|v| v[1] == -8.0)).unwrap();
        assert!(top.vertices.iter().all(|v| v[3] >= 8.0 / 64.0 && v[3] <= 16.0 / 64.0));
        assert_eq!(&top.vertices[0][..5], &[-4.0, -8.0, -4.0, 16.0 / 64.0, 0.0]);
        let bottom = polys.iter().find(|p| p.vertices.iter().all(|v| v[1] == 0.0)).unwrap();
        assert!(bottom.vertices.iter().all(|v| v[3] >= 16.0 / 64.0));
    }

    #[test]
    fn a_jem_keeps_the_order_of_each_animation_blocks_entries() {
        let jem = parse_jem(br#"{"models":[{"part":"head","animations":[{"var.z":"1","var.a":"2","var.m":"3"}]}]}"#).unwrap();
        let block = &jem["models"][0]["animations"][0];
        let keys: Vec<String> = block_entries(block).into_iter().map(|(k, _)| k).collect();
        assert_eq!(keys, ["var.z", "var.a", "var.m"]);
    }

    #[test]
    #[ignore]
    fn real_player_pack_quads() {
        let Ok(root) = std::env::var("HORIZON_CEM_PACK") else { return };
        let out_path = std::env::var("HORIZON_CEM_QUADS").unwrap_or_else(|_| "/tmp/quads.txt".into());
        let root = PathBuf::from(root);
        let dir = CEM_DIRS.iter().map(|d| root.join(d)).find(|d| d.join("player.jem").is_file()).unwrap();
        let jem: Value = parse_jem(&std::fs::read(dir.join("player.jem")).unwrap()).unwrap();
        let mut model = humanoid();
        let (cem, _) = build(&root, &dir, &jem, &mut model, "player");
        let mut text = String::new();
        for frame in 0..40u32 {
            begin_frame(Frame { time: frame as f32 * 0.05, frame_time: 0.05, frame_counter: frame as f32, ..Frame::START });
            let mut inputs = Inputs::new(7);
            inputs.set(Param::Age, frame as f32 * 0.5);
            inputs.flag(Param::IsOnGround, true);
            inputs.flag(Param::IsAlive, true);
            let mut poses = Poses::new(&model);
            cem.animate(&inputs, &mut poses);
            if frame != 39 {
                continue;
            }
            let mut verts = Vec::new();
            crate::mobs::render::draw(&model, glam::Mat4::IDENTITY, &poses, [0.0, 0.0, 1.0, 1.0], 0xFFFF_FFFF, 0, 0, &mut verts);
            for q in verts.chunks(4) {
                if q.len() < 4 {
                    continue;
                }
                let v: Vec<String> = q.iter().map(|v| format!("{:.4},{:.4},{:.4},{:.5},{:.5}", v.pos[0], v.pos[1], v.pos[2], v.uv[0], v.uv[1])).collect();
                text.push_str(&format!("Q {}\n", v.join(" ")));
            }
        }
        std::fs::write(out_path, text).unwrap();
    }

    #[test]
    #[ignore]
    fn real_player_pack_walk_renders() {
        let Ok(root) = std::env::var("HORIZON_CEM_PACK") else { return };
        let root = PathBuf::from(root);
        let dir = CEM_DIRS.iter().map(|d| root.join(d)).find(|d| d.join("player.jem").is_file()).unwrap();
        let jem: Value = parse_jem(&std::fs::read(dir.join("player.jem")).unwrap()).unwrap();
        let mut model = humanoid();
        let (cem, _) = build(&root, &dir, &jem, &mut model, "player");
        for (name, forward, strafe) in [("walk_forward", 1.0, 0.0), ("walk_left", 0.0, 1.0)] {
            begin_frame(Frame { time: 20.0 * 0.05, frame_time: 0.05, frame_counter: 20.0, ..Frame::START });
            let mut inputs = Inputs::new(21);
            inputs.set(Param::Age, 10.0);
            inputs.set(Param::LimbSwing, 4.0);
            inputs.set(Param::LimbSpeed, 0.6);
            inputs.set(Param::MoveForward, forward);
            inputs.set(Param::MoveStrafing, strafe);
            inputs.flag(Param::IsOnGround, true);
            inputs.flag(Param::IsAlive, true);
            let mut poses = Poses::new(&model);
            cem.animate(&inputs, &mut poses);
            let mut verts = Vec::new();
            crate::mobs::render::draw(&model, glam::Mat4::IDENTITY, &poses, [0.0, 0.0, 1.0, 1.0], 0xFFFF_FFFF, 0, 0, &mut verts);
            let mut text = String::new();
            for q in verts.chunks(4).filter(|q| q.len() == 4) {
                let v: Vec<String> = q.iter().map(|v| format!("{:.4},{:.4},{:.4}", v.pos[0], v.pos[1], v.pos[2])).collect();
                text.push_str(&format!("Q {}\n", v.join(" ")));
            }
            std::fs::write(format!("/tmp/cmp/{name}.txt"), text).unwrap();
        }
    }

    #[test]
    #[ignore]
    fn real_player_pack_contexts() {
        let Ok(root) = std::env::var("HORIZON_CEM_PACK") else { return };
        let root = PathBuf::from(root);
        let dir = CEM_DIRS.iter().map(|d| root.join(d)).find(|d| d.join("player.jem").is_file()).unwrap();
        let jem: Value = parse_jem(&std::fs::read(dir.join("player.jem")).unwrap()).unwrap();
        let mut model = humanoid();
        let (cem, _) = build(&root, &dir, &jem, &mut model, "player");
        let show = |label: &str, poses: &mut Poses| {
            for arm in ["right_arm", "left_arm"] {
                let p = *poses.get(arm);
                eprintln!(
                    "{label:>6} {arm:>9} t=({:.3},{:.3},{:.3}) r=({:.3},{:.3},{:.3}) visible={}",
                    p[0], p[1], p[2], p[3], p[4], p[5], !poses.hidden(arm)
                );
            }
        };
        for frame in 0..90u32 {
            begin_frame(Frame { time: frame as f32 * 0.05, frame_time: 0.05, frame_counter: frame as f32, ..Frame::START });
            let mut inputs = Inputs::new(11);
            inputs.set(Param::Age, frame as f32 * 0.5);
            inputs.set(Param::LimbSwing, frame as f32 * 0.3);
            inputs.set(Param::LimbSpeed, 0.6);
            inputs.set(Param::MoveForward, 1.0);
            inputs.flag(Param::IsOnGround, true);
            inputs.flag(Param::IsAlive, true);
            let mut world = Poses::new(&model);
            cem.animate(&inputs, &mut world);
            let mut hand = Poses::new(&model);
            hand.get("right_arm")[3] = 0.0;
            hand.get("right_arm")[5] = 0.1;
            hand.get("left_arm")[5] = -0.1;
            {
                let _hand = enter(Context::FirstPersonHand);
                cem.animate(&inputs, &mut hand);
            }
            let mut gui = Poses::new(&model);
            {
                let _gui = enter(Context::Gui);
                cem.animate(&inputs, &mut gui);
            }
            if frame == 89 {
                show("world", &mut world);
                show("hand", &mut hand);
                show("gui", &mut gui);
            }
        }
    }

    fn head() -> Part {
        Part {
            name: "root".into(),
            pose: [0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0],
            polygons: Vec::new(),
            children: vec![Part {
                name: "head".into(),
                pose: [0.0, 6.0, 0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0],
                polygons: cube_polygons([0.0, 0.0], [-4.0, -8.0, -4.0], [8.0; 3], [0.0; 3], false, [64.0, 32.0], &[None; 6]),
                children: Vec::new(),
            }],
        }
    }

    fn extent(p: &Part, base: [f32; 3]) -> (f32, f32) {
        let mut lo = f32::MAX;
        let mut hi = f32::MIN;
        let at = [base[0] + p.pose[0], base[1] + p.pose[1], base[2] + p.pose[2]];
        for poly in &p.polygons {
            for v in poly.vertices {
                lo = lo.min(at[1] + v[1]);
                hi = hi.max(at[1] + v[1]);
            }
        }
        for c in &p.children {
            let (l, h) = extent(c, at);
            lo = lo.min(l);
            hi = hi.max(h);
        }
        (lo, hi)
    }

    /// A Blockbench creeper head (translate -18, box at 18 in inverted y) lands where vanilla's is.
    #[test]
    fn replaced_head_keeps_vanilla_place() {
        let jem: Value = serde_json::from_str(
            r#"{"textureSize":[64,32],"models":[{"part":"head","id":"head","invertAxis":"xy","translate":[0,-18,0],
               "boxes":[{"coordinates":[-4,18,-4,8,8,8],"textureOffset":[0,0]}],
               "animations":[{"this.rx":"torad(head_pitch) * 2","var.t":"var.t + 1","head.ry":"if(is_on_ground, 1, 2)"}]}]}"#,
        )
        .unwrap();
        let mut model = head();
        let vanilla = extent(&model, [0.0; 3]);
        let (cem, ok) = build(Path::new("/nonexistent"), Path::new("/nonexistent"), &jem, &mut model, "");
        assert!(ok);
        assert_eq!(extent(&model, [0.0; 3]), vanilla);
        assert_eq!(cem.animations.len(), 3);
        let mut poses = Poses::new(&model);
        let mut inputs = Inputs::new(7);
        inputs.set(Param::HeadPitch, 45.0);
        inputs.flag(Param::IsOnGround, true);
        cem.animate(&inputs, &mut poses);
        let this = &model.children[0].children[0].name;
        assert!((poses.get(this)[3] - std::f32::consts::FRAC_PI_2).abs() < 1e-5);
        assert_eq!(poses.get("head")[4], 1.0);
    }

    #[test]
    fn expressions_follow_optifine_precedence() {
        let model = head();
        let mut vars = Vec::new();
        let mut scope = Scope { this: "head", part: "head", model: &model, ids: &[], vars: &mut vars, entity: "", jem_parts: &[] };
        let e = parse("1 + 2 * 3 - -1 > 7 && !false || clamp(5, 0, 2) == 9", &mut scope).unwrap();
        let mut poses = Poses::new(&model);
        let inp = Inputs::new(0);
        assert_eq!(eval(&e, &inp, &mut poses, &[]), 1.0);
        let e = parse("if(0, 1, 0, 2, 3) + min(4, 2, 8) + fmod(-1, 3)", &mut scope).unwrap();
        assert_eq!(eval(&e, &inp, &mut poses, &[]), 3.0 + 2.0 + 2.0);
    }

    #[test]
    fn variables_survive_another_model_loading() {
        let jem: Value = serde_json::from_str(
            r#"{"textureSize":[64,32],"models":[{"part":"head","id":"head",
               "boxes":[{"coordinates":[-4,18,-4,8,8,8],"textureOffset":[0,0]}],
               "animations":[{"var.reload_probe":"var.reload_probe + 1","global_var.reload_probe":"1","head.ry":"var.reload_probe"}]}]}"#,
        )
        .unwrap();
        let mut model = head();
        let (cem, ok) = build(Path::new("/nonexistent"), Path::new("/nonexistent"), &jem, &mut model, "");
        assert!(ok);
        forget_variables();
        *VARS.lock().unwrap() = None;
        let mut poses = Poses::new(&model);
        let inputs = Inputs::new(91);
        cem.animate(&inputs, &mut poses);
        forget_variables();
        cem.animate(&inputs, &mut poses);
    }

    #[test]
    fn random_model_rules_number_rule_index() {
        let rules = model_rules("models.2=1\nblocks.2=grass_block wheat\nmodels.1=1\nnbt.1.Pumpkin=raw:1b\n");
        assert_eq!(rules.len(), 1);
        assert_eq!(rules[0].index, 2);
        if let Ok(mut r) = MODEL_RULES.write() {
            r.get_or_insert_with(HashMap::new).insert("test:cow".into(), rules);
        }
        set_ground(7, Some("minecraft:grass_block".into()));
        assert_eq!(rule_index("test:cow", 7, 64, false, None), 2);
        set_ground(7, Some("minecraft:stone".into()));
        assert_eq!(rule_index("test:cow", 7, 64, false, None), 0);
    }

    #[test]
    fn optifine_names_per_mob() {
        assert_eq!(entity_part("snow_golem", "body").as_deref(), Some("upper_body"));
        assert_eq!(entity_part("snow_golem", "left_hand").as_deref(), Some("left_arm"));
        assert_eq!(entity_part("ghast", "tentacle1").as_deref(), Some("tentacle0"));
        assert_eq!(entity_part("spider", "leg3").as_deref(), Some("right_middle_hind_leg"));
        assert_eq!(entity_part("horse", "back_left_leg").as_deref(), Some("left_hind_leg"));
        assert_eq!(entity_part("horse", "neck").as_deref(), Some("head_parts"));
        assert_eq!(entity_part("sniffer", "middle_left_leg").as_deref(), Some("left_mid_leg"));
        assert_eq!(entity_part("strider", "hair_left_top").as_deref(), Some("left_top_bristle"));
        assert_eq!(entity_part("cat_baby", "tail").as_deref(), Some("tail1"));
        assert_eq!(entity_part("sheep", "head"), None);
    }

    #[test]
    fn ids_win_over_vanilla_names_the_jem_does_not_replace() {
        let jem: Value = serde_json::from_str(
            r#"{"textureSize":[64,32],"models":[
               {"part":"body","id":"body","submodels":[{"id":"left_arm","boxes":[{"coordinates":[0,0,0,1,1,1],"textureOffset":[0,0]}]}],
                "boxes":[{"coordinates":[-4,0,-4,8,8,8],"textureOffset":[0,0]}],
                "animations":[{"left_arm.rx":"1"}]},
               {"part":"left_hand","id":"left_hand"}]}"#,
        )
        .unwrap();
        let leaf = |n: &str| Part {
            name: n.into(),
            pose: [0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0],
            polygons: Vec::new(),
            children: Vec::new(),
        };
        let mut model = Part {
            name: "root".into(),
            pose: [0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0],
            polygons: Vec::new(),
            children: vec![leaf("upper_body"), leaf("left_arm"), leaf("head")],
        };
        let (cem, ok) = build(Path::new("/nonexistent"), Path::new("/nonexistent"), &jem, &mut model, "snow_golem");
        assert!(ok);
        let Target::Part(name, _) = &cem.animations[0].0 else { panic!("a part target") };
        assert!(name.starts_with("cem#"), "{name}");
    }
}

#[cfg(test)]
mod nbt_tests {
    use super::*;

    #[test]
    fn nbt_reads_held_items_and_sleeping() {
        let mut i = Inputs::new(1);
        i.main_hand = item_key(Some("minecraft:shield"));
        i.off_hand = item_key(Some("minecraft:filled_map"));
        let t = |path: &str, test: &str, i: &Inputs| Nbt::parse(path, test).eval(i);
        assert!(t("SelectedItem.id", "raw:iregex:.*shield.*", &i));
        assert!(t("SelectedItem.id", "raw:minecraft:shield", &i));
        assert!(t("SelectedItem.id", " minecraft:shield", &i));
        assert!(!t("SelectedItem.id", "raw:iregex:.*\\_pickaxe", &i));
        assert!(t("equipment.offhand", "raw:iregex:.*filled_map.*", &i));
        assert!(!t("sleeping_pos", "exists:true", &i));
        i.sleeping = true;
        assert!(t("SleepingX", "exists:true", &i));
        assert!(t("abilities.flying", "0", &i));
        assert!(!t("abilities.flying", "1", &i));
        assert!(!t("RootVehicle.Entity.id", "raw:iregex:.*boat", &i));
    }
}

#[cfg(test)]
mod emf_compat_tests {
    use super::*;

    fn root() -> Part {
        Part { name: "root".into(), pose: [0.0; 9], polygons: Vec::new(), children: Vec::new() }
    }

    fn head() -> Part {
        Part {
            name: "root".into(),
            pose: [0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0],
            polygons: Vec::new(),
            children: vec![Part {
                name: "head".into(),
                pose: [0.0, 6.0, 0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0],
                polygons: cube_polygons([0.0, 0.0], [-4.0, -8.0, -4.0], [8.0; 3], [0.0; 3], false, [64.0, 32.0], &[None; 6]),
                children: Vec::new(),
            }],
        }
    }

    fn run(text: &str, inp: &Inputs) -> f32 {
        let model = root();
        let mut vars = Vec::new();
        let mut scope = Scope { this: "root", part: "root", model: &model, ids: &[], vars: &mut vars, entity: "", jem_parts: &[] };
        let e = parse(text, &mut scope).unwrap();
        let mut poses = Poses::new(&model);
        eval(&e, inp, &mut poses, &[])
    }

    fn near(a: f32, b: f32) -> bool {
        (a - b).abs() < 1e-5
    }

    #[test]
    fn movement_is_read_against_the_look_direction() {
        let [f, s] = movement([0.0, 0.2], 0.0);
        assert!(near(f, 1.0) && near(s, 0.0));
        let [f, s] = movement([0.0, -0.2], 0.0);
        assert!(near(f, -1.0) && near(s, 0.0));
        let [f, s] = movement([-0.2, 0.0], 0.0);
        assert!(near(f, 0.0) && near(s, 1.0));
        let [f, s] = movement([0.2, 0.0], 0.0);
        assert!(near(f, 0.0) && near(s, -1.0));
        let [f, s] = movement([-0.2, 0.0], 90.0);
        assert!(near(f, 1.0) && near(s, 0.0));
        let [f, s] = movement([0.1, 0.1], 0.0);
        assert!(near(f, 0.707_106_8) && near(s, -0.707_106_8));
        assert_eq!(movement([0.0, 0.0], 33.0), [0.0, 0.0]);
    }

    #[test]
    fn the_swinging_arm_follows_the_hand_in_use_as_emf_does() {
        assert_eq!(swinging_arms(false, false, true, false), (false, false));
        assert_eq!(swinging_arms(true, false, true, false), (true, false));
        assert_eq!(swinging_arms(true, false, false, false), (false, true));
        assert_eq!(swinging_arms(false, true, true, false), (true, false));
        assert_eq!(swinging_arms(false, true, true, true), (false, true));
        assert_eq!(swinging_arms(false, true, false, false), (false, true));
        assert_eq!(swinging_arms(false, true, false, true), (true, false));
        assert_eq!(swinging_arms(true, false, true, true), (true, false));
    }

    #[test]
    fn fluid_depths_count_the_blocks_of_the_column() {
        let water = |y: i32| (60..=63).contains(&y);
        assert_eq!(fluid_depths(water, 61, -64, 320), [4.0, 2.0, 3.0]);
        assert_eq!(fluid_depths(water, 63, -64, 320), [4.0, 4.0, 1.0]);
        assert_eq!(fluid_depths(water, 70, -64, 320), [0.0, 0.0, 0.0]);
        assert_eq!(fluid_depths(|_| true, 0, -3, 5), [7.0, 3.0, 5.0]);
    }

    #[test]
    fn height_above_ground_counts_from_the_feet_block() {
        let floor = |y: i32| y <= 63;
        assert!(near(height_above_ground(64.0, 64, -64, floor), 1.0));
        assert!(near(height_above_ground(65.3, 65, -64, floor), 2.3));
        assert!(near(height_above_ground(10.0, 10, 0, |_| false), 10.0));
    }

    #[test]
    fn the_new_parameters_are_known_and_readable() {
        assert_eq!(param("is_paused"), Some(Param::IsPaused));
        assert_eq!(param("is_hovered"), Some(Param::IsHovered));
        assert_eq!(param("height_above_ground"), Some(Param::HeightAboveGround));
        assert_eq!(param("fluid_depth_up"), Some(Param::FluidDepthUp));
        assert_eq!(param("fluid_depth_down"), Some(Param::FluidDepthDown));
        let mut i = Inputs::new(1);
        i.set(Param::FluidDepthUp, 3.0);
        i.set(Param::MoveForward, -1.0);
        i.flag(Param::IsPaused, true);
        assert_eq!(run("fluid_depth_up * 2 + move_forward + is_paused", &i), 6.0);
    }

    #[test]
    fn emf_math_rounds_half_up_keeps_frac_positive_and_clamps_as_emf_does() {
        let i = Inputs::new(1);
        assert_eq!(run("round(2.5)", &i), 3.0);
        assert_eq!(run("round(-2.5)", &i), -2.0);
        assert_eq!(run("round(-2.6)", &i), -3.0);
        assert!(near(run("frac(-0.25)", &i), 0.75));
        assert!(near(run("frac(1.25)", &i), 0.25));
        assert_eq!(run("clamp(0.5, 1, 0)", &i), 1.0);
        assert_eq!(run("clamp(5, 0, 2)", &i), 2.0);
        assert_eq!(run("clamp(-1, 0, 2)", &i), 0.0);
    }

    #[test]
    fn the_frame_time_of_a_paused_game_is_nearly_zero() {
        assert_eq!(frame_seconds(true, 0.016), 1.0e-9);
        assert_eq!(frame_seconds(false, 0.016), 0.016);
        assert_eq!(frame_seconds(false, 3.0), 1.0);
    }

    #[test]
    fn nbt_reads_the_off_hand_through_the_inventory_and_the_vehicle() {
        let t = |path: &str, test: &str, i: &Inputs| Nbt::parse(path, test).eval(i);
        let shield = "raw:iregex:.*Slot:-106b.*shield.*";
        let map = "raw:iregex:.*Slot:-106b.*filled_map.*";
        let mut i = Inputs::new(1);
        i.main_hand = item_key(Some("minecraft:diamond_sword"));
        i.off_hand = item_key(Some("minecraft:shield"));
        assert!(t("Inventory", shield, &i));
        assert!(!t("Inventory", map, &i));
        i.off_hand = item_key(Some("minecraft:filled_map"));
        assert!(!t("Inventory", shield, &i));
        assert!(t("Inventory", map, &i));
        i.main_hand = item_key(Some("minecraft:shield"));
        i.off_hand = 0;
        assert!(!t("Inventory", shield, &i));
        i.vehicle = item_key(Some("minecraft:oak_boat"));
        assert!(t("RootVehicle.Entity.id", "raw:iregex:.*\\_boat", &i));
        assert!(t("RootVehicle.Entity.id", "raw:minecraft:oak_boat", &i));
        i.vehicle = item_key(Some("minecraft:minecart"));
        assert!(!t("RootVehicle.Entity.id", "raw:iregex:.*\\_boat", &i));
        i.vehicle = 0;
        assert!(!t("RootVehicle.Entity.id", "raw:iregex:.*\\_boat", &i));
    }

    #[test]
    fn a_mob_riding_a_boat_is_seen_by_the_vehicle_nbt() {
        let jem = parse_jem(
            r#"{"textureSize":[64,32],"models":[{"part":"head","id":"head",
               "boxes":[{"coordinates":[-4,18,-4,8,8,8],"textureOffset":[0,0]}],
               "animations":[{"head.ry":"if(nbt(RootVehicle.Entity.id,raw:iregex:.*\\_boat), 1, 0)"}]}]}"#
                .as_bytes(),
        )
        .unwrap();
        let mut model = head();
        let (cem, _) = build(Path::new("/nonexistent"), Path::new("/nonexistent"), &jem, &mut model, "");
        let ry = |id: u32| {
            let mut poses = Poses::new(&model);
            cem.animate(&Inputs::new(id), &mut poses);
            poses.get("head")[4]
        };
        assert_eq!(ry(515_151), 0.0);
        set_vehicle(515_151, Some("minecraft:oak_boat"));
        assert_eq!(ry(515_151), 1.0);
        assert_eq!(ry(515_152), 0.0);
        set_vehicle(515_151, Some("minecraft:minecart"));
        assert_eq!(ry(515_151), 0.0);
        set_vehicle(515_151, None);
        assert_eq!(ry(515_151), 0.0);
    }

    #[test]
    fn the_inventory_and_the_first_person_hand_keep_variables_of_their_own() {
        let jem = parse_jem(
            r#"{"textureSize":[64,32],"models":[{"part":"head","id":"head",
               "boxes":[{"coordinates":[-4,18,-4,8,8,8],"textureOffset":[0,0]}],
               "animations":[{"var.n":"var.n + 1","head.rx":"var.n","head.ry":"if(is_in_gui, 1, 0) + if(is_first_person_hand, 2, 0) + if(is_in_hand, 4, 0)"}]}]}"#
                .as_bytes(),
        )
        .unwrap();
        let mut model = head();
        let (cem, ok) = build(Path::new("/nonexistent"), Path::new("/nonexistent"), &jem, &mut model, "");
        assert!(ok);
        let inputs = Inputs::new(424_242);
        let read = |context: Option<Context>| {
            let mut poses = Poses::new(&model);
            let _scope = context.map(enter);
            cem.animate(&inputs, &mut poses);
            (poses.get("head")[3], poses.get("head")[4])
        };
        assert_eq!(read(None), (1.0, 0.0));
        assert_eq!(read(None), (2.0, 0.0));
        assert_eq!(read(None), (3.0, 0.0));
        assert_eq!(read(Some(Context::Gui)), (4.0, 1.0));
        assert_eq!(read(Some(Context::Gui)), (5.0, 1.0));
        assert_eq!(read(None), (4.0, 0.0));
        assert_eq!(read(Some(Context::FirstPersonHand)), (5.0, 6.0));
        assert_eq!(read(Some(Context::FirstPersonHand)), (6.0, 6.0));
        assert_eq!(read(None), (5.0, 0.0));
    }

    #[test]
    fn the_gui_shows_no_swing_and_no_movement() {
        let jem: Value = serde_json::from_str(
            r#"{"textureSize":[64,32],"models":[{"part":"head","id":"head",
               "boxes":[{"coordinates":[-4,18,-4,8,8,8],"textureOffset":[0,0]}],
               "animations":[{"head.rx":"swing_progress","head.ry":"move_forward + move_strafing"}]}]}"#,
        )
        .unwrap();
        let mut model = head();
        let (cem, _) = build(Path::new("/nonexistent"), Path::new("/nonexistent"), &jem, &mut model, "");
        let mut inputs = Inputs::new(424_243);
        inputs.set(Param::SwingProgress, 0.5);
        inputs.set(Param::MoveForward, 1.0);
        inputs.set(Param::MoveStrafing, 1.0);
        let mut poses = Poses::new(&model);
        cem.animate(&inputs, &mut poses);
        assert_eq!((poses.get("head")[3], poses.get("head")[4]), (0.5, 2.0));
        let mut poses = Poses::new(&model);
        let _gui = enter(Context::Gui);
        cem.animate(&inputs, &mut poses);
        assert_eq!((poses.get("head")[3], poses.get("head")[4]), (0.0, 0.0));
    }

    #[test]
    fn the_surroundings_are_kept_per_mob_and_wanted_only_when_read() {
        set_surroundings(31_337, Surroundings { fluid_depth: 4.0, fluid_down: 2.0, fluid_up: 3.0, ground: 1.5 });
        assert_eq!(surroundings(31_337).fluid_up, 3.0);
        assert_eq!(surroundings(31_338).fluid_up, 0.0);
        let jem: Value = serde_json::from_str(
            r#"{"textureSize":[64,32],"models":[{"part":"head","id":"head",
               "boxes":[{"coordinates":[-4,18,-4,8,8,8],"textureOffset":[0,0]}],
               "animations":[{"head.rx":"fluid_depth_up + height_above_ground"}]}]}"#,
        )
        .unwrap();
        let mut model = head();
        let (cem, _) = build(Path::new("/nonexistent"), Path::new("/nonexistent"), &jem, &mut model, "");
        assert!(cem.reads_surroundings);
        let plain: Value = serde_json::from_str(
            r#"{"textureSize":[64,32],"models":[{"part":"head","id":"head",
               "boxes":[{"coordinates":[-4,18,-4,8,8,8],"textureOffset":[0,0]}],
               "animations":[{"head.rx":"limb_speed"}]}]}"#,
        )
        .unwrap();
        let mut model = head();
        let (cem, _) = build(Path::new("/nonexistent"), Path::new("/nonexistent"), &plain, &mut model, "");
        assert!(!cem.reads_surroundings);
    }
}
