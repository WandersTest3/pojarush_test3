//! Pojarush: EMF's `nbt(key, test)` in a model's animations. A client's entities have no saved
//! data to look in, so the keys that packs ask for are answered from what the client knows of the
//! entity: what it holds and wears, a player's abilities and chosen slot, its sleep and what it
//! rides. A key that isn't one of those is one the entity doesn't have.
use super::Mob;
use horizon_items::{equipment, items::ItemStack};
use horizon_optifine::matchers::{Name, RangeList};
use std::{borrow::Cow, sync::Arc};

/// What the player at this device has that the entities of others don't tell.
#[derive(Clone, Debug, Default)]
pub struct OwnFacts {
    pub flying: bool,
    pub may_fly: bool,
    pub selected_slot: u8,
    /// The entity type it rides.
    pub vehicle: Option<Arc<str>>,
    /// The jump key.
    pub jumping: bool,
    /// The feet's height a tick ago and now.
    pub feet: [f64; 2],
    /// Blocks from the feet down to the ground.
    pub above_ground: f32,
    /// Fluid blocks from the feet up to the surface, and down to the bottom.
    pub fluid_up: f32,
    pub fluid_down: f32,
}

/// A parsed call.
#[derive(Debug)]
pub struct NbtTest {
    path: Vec<String>,
    invert: bool,
    kind: Kind,
}
#[derive(Debug)]
enum Kind {
    Exists(bool),
    /// The tag's text as it is written (`1b`), or without a number's letter.
    Text { name: Name, raw: bool },
    Range(RangeList),
}

enum Tag<'a> {
    Text(&'a str),
    Compound(String),
    Byte(bool),
    Int(i32),
    Float(f32),
}
impl Tag<'_> {
    fn text(&self, raw: bool) -> Cow<'_, str> {
        match self {
            Tag::Text(t) => Cow::Borrowed(t),
            Tag::Compound(t) => Cow::Borrowed(t),
            Tag::Byte(b) if raw => Cow::Borrowed(if *b { "1b" } else { "0b" }),
            Tag::Byte(b) => Cow::Borrowed(if *b { "1" } else { "0" }),
            Tag::Int(i) => Cow::Owned(i.to_string()),
            Tag::Float(f) if raw => Cow::Owned(format!("{f:?}f")),
            Tag::Float(f) => Cow::Owned(format!("{f:?}")),
        }
    }
    fn number(&self) -> Option<i32> {
        match self {
            Tag::Byte(b) => Some(i32::from(*b)),
            Tag::Int(i) => Some(*i),
            Tag::Float(f) => Some(*f as i32),
            _ => None,
        }
    }
}

impl NbtTest {
    /// `None` when the key is empty or the test can't be read.
    pub fn parse(key: &str, test: &str) -> Option<Self> {
        let test = test.trim();
        let test = test.strip_prefix("print_all:").unwrap_or(test);
        let test = test.strip_prefix("print:").unwrap_or(test);
        let (invert, test) = match test.strip_prefix('!') {
            Some(rest) => (true, rest),
            None => (false, test),
        };
        let kind = if let Some(exists) = test.strip_prefix("exists:") {
            Kind::Exists(exists.trim() == "true")
        } else if let Some(range) = test.strip_prefix("range:") {
            Kind::Range(RangeList::parse(range)?)
        } else {
            let (raw, name) = match test.strip_prefix("raw:") {
                Some(name) => (true, name),
                None => (false, test),
            };
            Kind::Text { name: Name::parse(name)?, raw }
        };
        let path: Vec<String> = key.trim().split('.').map(str::to_owned).collect();
        path.iter().all(|p| !p.is_empty()).then_some(Self { path, invert, kind })
    }
    pub fn holds(&self, m: &Mob) -> bool {
        let tag = find(m, &self.path);
        let found = match (&self.kind, &tag) {
            (Kind::Exists(wanted), _) => tag.is_some() == *wanted,
            (_, None) => false,
            (Kind::Text { name, raw }, Some(tag)) => name.matches(&tag.text(*raw)),
            (Kind::Range(range), Some(tag)) => tag.number().is_some_and(|n| range.contains(n)),
        };
        found != self.invert
    }
}

fn find<'a>(m: &'a Mob, path: &[String]) -> Option<Tag<'a>> {
    let player = matches!(&*m.kind.id, "minecraft:player" | "minecraft:mannequin");
    let own = m.extra.own.as_deref();
    let (first, rest) = path.split_first()?;
    let rest: Vec<&str> = rest.iter().map(String::as_str).collect();
    let one = |tag: Tag<'a>| rest.is_empty().then_some(tag);
    match first.as_str() {
        "SelectedItem" if player => item(m.extra.equipment.get(equipment::MAINHAND)?, &rest),
        // A player's saved equipment leaves out the main hand, which is a slot of its inventory.
        "equipment" => {
            let mut slots = (0..equipment::SLOT_NAMES.len()).filter(|&i| !(player && i == equipment::MAINHAND));
            match rest.split_first() {
                None => {
                    let worn: Vec<String> = slots
                        .filter_map(|i| Some(format!("{}:{}", equipment::SLOT_NAMES[i], text(m.extra.equipment.get(i)?))))
                        .collect();
                    (!worn.is_empty()).then(|| Tag::Compound(format!("{{{}}}", worn.join(","))))
                }
                Some((slot, rest)) => {
                    let i = slots.find(|&i| equipment::SLOT_NAMES[i] == *slot)?;
                    item(m.extra.equipment.get(i)?, rest)
                }
            }
        }
        "abilities" if player => match rest[..] {
            ["flying"] => Some(Tag::Byte(own.is_some_and(|o| o.flying))),
            ["mayfly"] => Some(Tag::Byte(own.is_some_and(|o| o.may_fly))),
            _ => None,
        },
        "SelectedItemSlot" if player => one(Tag::Int(i32::from(own?.selected_slot))),
        "RootVehicle" if player && rest[..] == ["Entity", "id"] => Some(Tag::Text(own?.vehicle.as_deref()?)),
        key @ ("SleepingX" | "SleepingY" | "SleepingZ" | "sleeping_pos") => {
            let asleep = m.extra.avatar_pose == crate::pose::Pose::Sleeping
                || (m.species() == super::Species::Villager && super::villager::sleeping(m));
            if !asleep {
                return None;
            }
            one(Tag::Int(match key {
                "SleepingX" => m.position.x.floor() as i32,
                "SleepingY" => m.position.y.floor() as i32,
                "SleepingZ" => m.position.z.floor() as i32,
                _ => 0,
            }))
        }
        "OnGround" => one(Tag::Byte(m.on_ground)),
        "FallFlying" => one(Tag::Byte(m.extra.fall_flying)),
        "Health" => one(Tag::Float(m.health)),
        "HurtTime" => one(Tag::Int(m.hurt_time.max(0) as i32)),
        "DeathTime" => one(Tag::Int(m.death_time.max(0) as i32)),
        _ => None,
    }
}

fn item<'a>(stack: &'a ItemStack, rest: &[&str]) -> Option<Tag<'a>> {
    match rest {
        [] => Some(Tag::Compound(text(stack))),
        ["id"] => Some(Tag::Text(&stack.item)),
        ["count"] => Some(Tag::Int(stack.count as i32)),
        _ => None,
    }
}
fn text(stack: &ItemStack) -> String {
    format!("{{count:{},id:\"{}\"}}", stack.count, stack.item)
}
