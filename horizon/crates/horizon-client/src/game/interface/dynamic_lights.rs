//! Horizon Extras' dynamic lights (`horizon_client::dynamic_light`): the light sources near the
//! camera this frame. Nothing is gathered while the extra is off.
use super::{Game, shield};
use glam::DVec3;
use horizon_client::dynamic_light::{self, BURNING, Luminance, Source};
use std::time::{Duration, Instant};

/// The brightest item (the last wins ties), or fire if it outshines both. Item names
/// borrow the entity's stack; even sources outside the selected MAX need no allocation.
fn brighter<'a>(
    lum: &Luminance,
    items: [Option<&'a str>; 3],
    on_fire: bool,
) -> (u8, Option<&'a str>) {
    let (level, item) = items
        .into_iter()
        .flatten()
        .map(|i| (lum.of(i), Some(i)))
        .max_by_key(|(level, _)| *level)
        .unwrap_or((0, None));
    if on_fire && BURNING > level {
        (BURNING, None)
    } else {
        (level, item.filter(|_| level > 0))
    }
}

/// Pojarush: what glows by itself, by its entity type, as bright as a block that looks like it.
fn own_glow(kind: &str) -> u8 {
    match kind {
        "minecraft:blaze" => 12,
        "minecraft:magma_cube" => 10,
        "minecraft:glow_squid" => 9,
        "minecraft:allay" | "minecraft:vex" => 6,
        _ => 0,
    }
}

/// Which lights there are, how bright, and how often they are looked for: a mod's
/// (`render.set-dynamic-lights`), or all of them with the game's own setting.
#[derive(Clone, Copy)]
struct Rules {
    every: Duration,
    most: usize,
    strength: f32,
    underwater: bool,
    own: bool,
    entities: bool,
    items: bool,
    fire: bool,
}
impl Rules {
    const ALL: Self = Self {
        every: Duration::ZERO,
        most: dynamic_light::MAX,
        strength: 1.0,
        underwater: true,
        own: true,
        entities: true,
        items: true,
        fire: true,
    };
    #[cfg(feature = "mods")]
    fn of_mod() -> Option<Self> {
        let l = (*horizon_mods::DYNAMIC_LIGHTS.lock().ok()?)?;
        Some(Self {
            every: l.every,
            most: l.most,
            strength: l.strength,
            underwater: l.underwater,
            own: l.own,
            entities: l.entities,
            items: l.items,
            fire: l.fire,
        })
    }
    #[cfg(not(feature = "mods"))]
    fn of_mod() -> Option<Self> {
        None
    }
    fn level(&self, level: u8) -> u8 {
        (f32::from(level) * self.strength).round().clamp(0.0, 15.0) as u8
    }
}

/// The lights found at the last look, for the frames until the next one.
#[derive(Default)]
pub(super) struct Found {
    at: Option<Instant>,
    sources: Vec<Source>,
}

impl Game<'_> {
    /// How brightly each item glows, built on first use.
    pub(super) fn luminance(&self) -> &Luminance {
        self.luminance
            .get_or_init(|| Luminance::new(self.res.facts(), self.pack.assets.registry))
    }
    fn light_rules(&self) -> Option<Rules> {
        Rules::of_mod().or_else(|| self.settings.extras.dynamic_lights.then_some(Rules::ALL))
    }
    /// The player's, mobs', stands', falling blocks', framed and dropped items' sources in that
    /// order, with borrowed item names (none for fire and what glows by itself). Nothing,
    /// including luminance, is visited while disabled.
    pub(super) fn dynamic_light_sources(
        &self,
        alpha: f64,
    ) -> impl Iterator<Item = (Source, Option<&str>)> {
        let rules = self.light_rules();
        rules.into_iter().flat_map(move |rules| {
            let lum = self.luminance();
            let source = move |at: DVec3, (level, item)| {
                let level = rules.level(level);
                let lit = level > 0 && (rules.underwater || !self.under_water(at));
                lit.then_some((Source { at, level }, item))
            };
            let player = self.player.as_ref().filter(|p| !p.spectator).and_then(move |p| {
                let feet = self
                    .previous_position
                    .lerp(p.position, self.clock.camera_fraction());
                let of = |slot: usize| self.stack_in(slot).map(|s| &*s.item).filter(|_| rules.own);
                let worn = self.player_model.as_ref().and_then(|m| m.extra.head_id()).filter(|_| rules.own);
                let items = [of(self.selected), of(shield::OFFHAND_SLOT), worn];
                source(
                    DVec3::new(feet.x, feet.y + 1.2, feet.z),
                    brighter(lum, items, rules.fire && p.fire_ticks > 0),
                )
            });
            let mobs = self
                .mobs
                .iter()
                .filter(|m| !m.removed)
                .filter_map(move |m| {
                    let items = [m.extra.main_hand_id(), m.extra.off_hand_id(), m.extra.head_id()];
                    let held = brighter(
                        lum,
                        items.map(|i| i.filter(|_| rules.entities)),
                        rules.fire && m.fire_ticks > 0,
                    );
                    let glow = if rules.entities { own_glow(&m.kind.id) } else { 0 };
                    let light = if glow > held.0 { (glow, None) } else { held };
                    if light.0 == 0 {
                        return None;
                    }
                    let at = m.previous.lerp(m.position, alpha);
                    source(DVec3::new(at.x, at.y + f64::from(m.height()) * 0.6, at.z), light)
                });
            let stands = self.armor_stands.iter().filter_map(move |stand| {
                use horizon_items::equipment::{HEAD, MAINHAND, OFFHAND};
                let of = |slot| stand.equipment.get(slot).map(|s| &*s.item).filter(|_| rules.entities);
                let light = brighter(
                    lum,
                    [of(MAINHAND), of(OFFHAND), of(HEAD)],
                    rules.fire && stand.fire_ticks > 0,
                );
                if light.0 == 0 {
                    return None;
                }
                let at = stand.previous.lerp(stand.position, alpha);
                source(DVec3::new(at.x, at.y + 1.2, at.z), light)
            });
            let falling = self.falling.iter().filter(move |_| rules.items).filter_map(move |block| {
                let level = self.res.facts().get(block.state).emission;
                if level == 0 {
                    return None;
                }
                let at = block.previous.lerp(block.position, alpha);
                source(DVec3::new(at.x, at.y + 0.5, at.z), (level, None))
            });
            let framed = self.item_frames.iter().filter(move |_| rules.items).filter_map(move |frame| {
                let item = frame.item.as_ref().map(|s| &*s.item);
                let light = brighter(lum, [item, None, None], false);
                if light.0 == 0 {
                    return None;
                }
                source(DVec3::from(frame.pos.map(|v| f64::from(v) + 0.5)), light)
            });
            let dropped = self.dropped.iter().filter_map(move |dropped| {
                let light = brighter(
                    lum,
                    [Some(&*dropped.stack.item).filter(|_| rules.items), None, None],
                    rules.fire && dropped.fire_ticks > 0,
                );
                if light.0 == 0 {
                    return None;
                }
                let at = dropped.previous.lerp(dropped.position, alpha);
                source(DVec3::new(at.x, at.y + 0.25, at.z), light)
            });
            let sources = player.into_iter().chain(mobs).chain(stands).chain(falling).chain(framed).chain(dropped);
            #[cfg(feature = "horizon-extras")]
            let sources = sources.chain(self.creatures.projectiles.iter().filter(move |_| rules.fire).filter_map(
                move |p| burning_arrow(p, alpha).and_then(|s| source(s.at, (s.level, None))),
            ));
            sources
        })
    }
    fn under_water(&self, at: DVec3) -> bool {
        let [x, y, z] = [at.x, at.y, at.z].map(|v| v.floor() as i32);
        self.res.facts().get(self.world.block(x, y, z)).fluid == horizon_client::blocks::Fluid::Water
    }
    /// The nearest sources. Between two looks for them, the ones found last stay where they were.
    pub(super) fn gather_dynamic_lights(&mut self, camera: DVec3, alpha: f64) {
        let Some(rules) = self.light_rules() else {
            self.dynamic_lights.clear();
            self.found_lights.sources.clear();
            return;
        };
        let _span = horizon_client::spans::guard("pr_light_gather");
        let mut out = std::mem::take(&mut self.dynamic_lights);
        if rules.every.is_zero() {
            dynamic_light::select_iter(
                self.dynamic_light_sources(alpha).map(|(s, _)| s),
                camera,
                &mut out,
            );
        } else {
            let mut found = std::mem::take(&mut self.found_lights);
            if found.at.is_none_or(|at| at.elapsed() >= rules.every) {
                found.at = Some(Instant::now());
                found.sources.clear();
                found.sources.extend(self.dynamic_light_sources(alpha).map(|(s, _)| s));
            }
            dynamic_light::select(&found.sources, camera, &mut out);
            self.found_lights = found;
        }
        out.truncate(rules.most);
        self.dynamic_lights = out;
    }
}

// ArrowState carries both local fire ticks and the server's synchronized fire flag.
#[cfg(feature = "horizon-extras")]
fn burning_arrow(p: &horizon_client::projectiles::Projectile, alpha: f64) -> Option<Source> {
    if !p.is_arrow() || !p.arrow.as_ref()?.on_fire() {
        return None;
    }
    let pos = p.previous.lerp(p.position, alpha);
    Some(Source {
        at: DVec3::new(pos.x, pos.y, pos.z),
        level: BURNING,
    })
}

#[cfg(feature = "horizon-extras")]
#[test]
fn burning_arrows_light_the_interpolated_position_until_extinguished() {
    use horizon_client::projectiles::{Projectile, ProjectileKind};
    use horizon_core::geometry::Vec3;

    let mut arrow = Projectile::new(
        ProjectileKind::Arrow {
            base_damage: 2.0,
            critical: false,
            effect: None,
        },
        Vec3::new(1.0, 64.0, 2.0),
        None,
    );
    arrow.previous = Vec3::new(1.0, 64.0, 0.0);
    assert!(burning_arrow(&arrow, 0.5).is_none());
    arrow.arrow.as_mut().unwrap().fire_ticks = 20;
    let light = burning_arrow(&arrow, 0.5).unwrap();
    assert_eq!(light.at, DVec3::new(1.0, 64.0, 1.0));
    assert_eq!(light.level, 15);
    arrow.arrow.as_mut().unwrap().clear_fire();
    assert!(burning_arrow(&arrow, 0.5).is_none());
    arrow.arrow.as_mut().unwrap().synced_fire = true;
    assert!(burning_arrow(&arrow, 0.5).is_some());
}
