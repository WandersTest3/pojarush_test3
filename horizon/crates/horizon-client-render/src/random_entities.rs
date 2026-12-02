//! OptiFine Random Entities (`random_entities.properties`): a mob's texture `entity/x/y` drawn as
//! one of `entity/x/y2`, `y3`... that the packs add, chosen by the mob, either evenly or by the
//! rules of `optifine/random/entity/x/y.properties` (`textures.N`/`skins.N`, `weights.N`, with the
//! `name`, `heights`, `baby`, `health` (points or `%`), `biomes`, `blocks`, `weather`, `dayTime`
//! and `moonPhase` tests; a rule with another test is skipped). The
//! variants live in `optifine/random/entity/...` (or `mcpatcher/mob/...`) or beside the texture,
//! and the entity atlas takes them under their texture's folder.
//!
//! Written from OptiFine's public documentation; no mod's source was read.

use horizon_optifine::{BlockMatch, IdList, Name, Properties, RangeList};
use std::collections::HashMap;
use std::path::Path;
use std::sync::RwLock;

#[derive(Debug)]
struct Rule {
    /// Its position among the file's numbered rules, skipped ones counted.
    index: usize,
    textures: Vec<u32>,
    weights: Vec<u32>,
    name: Option<Name>,
    heights: Option<RangeList>,
    baby: Option<bool>,
    health: Option<RangeList>,
    /// `health` given in percent of the maximum.
    health_percent: bool,
    biomes: Option<IdList>,
    blocks: Vec<BlockMatch>,
    /// `weather`: clear (0), rain (1), thunder (2).
    weather: Vec<u8>,
    day_time: Option<RangeList>,
    moon_phase: Option<RangeList>,
}

static WANTS_BIOMES: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);

/// Whether a rule of the packs tests the biome, so the game looks the mobs' biomes up.
pub fn wants_biomes() -> bool {
    WANTS_BIOMES.load(std::sync::atomic::Ordering::Relaxed)
}

/// The world's state the rules read, set once a frame by the game.
#[derive(Clone, Copy, Debug, Default)]
pub struct Environment {
    /// Clear (0), rain (1), thunder (2).
    pub weather: u8,
    /// The time of day in ticks, 0 to 23999.
    pub day_time: i32,
    /// 0 (full moon) to 7.
    pub moon_phase: i32,
}

static ENVIRONMENT: RwLock<Environment> = RwLock::new(Environment { weather: 0, day_time: 0, moon_phase: 0 });

/// Sets the weather and the time the rules read this frame.
pub fn set_environment(env: Environment) {
    if let Ok(mut e) = ENVIRONMENT.write() {
        *e = env;
    }
}

/// Each texture's rules (`entity/creeper/creeper`), from the enabled packs.
static RULES: RwLock<Option<HashMap<String, Vec<Rule>>>> = RwLock::new(None);

/// Reads the rules of the packs under `root` again (a pack reload).
pub fn reload(root: &Path) {
    let mut out = HashMap::new();
    for top in ["optifine/random/entity", "mcpatcher/mob"] {
        let dir = root.join("assets/minecraft").join(top);
        let mut files = Vec::new();
        walk(&dir, &mut files, 0);
        for file in files {
            let Ok(rel) = file.strip_prefix(&dir) else { continue };
            let rel = rel.with_extension("").to_string_lossy().replace('\\', "/");
            let Ok(text) = std::fs::read_to_string(&file) else { continue };
            let rules = parse(&Properties::parse(&text));
            if !rules.is_empty() {
                out.insert(format!("entity/{rel}"), rules);
            }
        }
    }
    let biomes = out.values().flatten().any(|r| r.biomes.is_some());
    WANTS_BIOMES.store(biomes, std::sync::atomic::Ordering::Relaxed);
    if let Ok(mut r) = RULES.write() {
        *r = (!out.is_empty()).then_some(out);
    }
}

fn walk(dir: &Path, out: &mut Vec<std::path::PathBuf>, depth: usize) {
    if depth > 8 {
        return;
    }
    let Ok(entries) = std::fs::read_dir(dir) else { return };
    for e in entries.flatten() {
        let p = e.path();
        if p.is_dir() {
            walk(&p, out, depth + 1);
        } else if p.extension().is_some_and(|x| x == "properties") {
            out.push(p);
        }
    }
}

fn parse(props: &Properties) -> Vec<Rule> {
    let mut indices: Vec<u32> = props
        .entries
        .iter()
        .filter_map(|(k, _)| {
            let (key, n) = k.rsplit_once('.')?;
            matches!(key, "textures" | "skins").then(|| n.parse().ok()).flatten()
        })
        .collect();
    indices.sort_unstable();
    indices.dedup();
    let known = [
        "textures", "skins", "weights", "name", "names", "heights", "minHeight", "maxHeight", "baby", "health",
        "biomes", "blocks", "weather", "dayTime", "moonPhase",
    ];
    let mut out = Vec::new();
    for (position, n) in indices.into_iter().enumerate() {
        let get = |k: &str| props.get(&format!("{k}.{n}"));
        if props.entries.iter().any(|(k, _)| {
            k.rsplit_once('.').is_some_and(|(key, i)| i == n.to_string() && !known.contains(&key))
        }) {
            continue;
        }
        let Some(list) = get("textures").or_else(|| get("skins")) else { continue };
        let textures: Vec<u32> = RangeList::parse(list)
            .map(|r| r.0.iter().flat_map(|&(a, b)| a.max(1)..=b.min(a.max(1) + 256)).map(|x| x as u32).collect())
            .unwrap_or_default();
        if textures.is_empty() {
            continue;
        }
        let heights = get("heights").and_then(RangeList::parse).or_else(|| {
            let min = get("minHeight").and_then(|v| v.trim().parse::<i32>().ok());
            let max = get("maxHeight").and_then(|v| v.trim().parse::<i32>().ok());
            (min.is_some() || max.is_some()).then(|| RangeList(vec![(min.unwrap_or(i32::MIN), max.unwrap_or(i32::MAX))]))
        });
        out.push(Rule {
            index: position,
            textures,
            weights: get("weights").map(|w| w.split_whitespace().filter_map(|x| x.parse().ok()).collect()).unwrap_or_default(),
            name: get("name").or_else(|| get("names")).and_then(Name::parse),
            heights,
            baby: get("baby").map(|b| b.trim() == "true"),
            health: get("health").and_then(|h| RangeList::parse(&h.replace('%', ""))),
            health_percent: get("health").is_some_and(|h| h.contains('%')),
            biomes: get("biomes").map(IdList::parse),
            blocks: get("blocks").map(BlockMatch::parse_list).unwrap_or_default(),
            weather: get("weather")
                .map(|w| {
                    w.split_whitespace()
                        .filter_map(|x| match x {
                            "clear" => Some(0),
                            "rain" => Some(1),
                            "thunder" => Some(2),
                            _ => None,
                        })
                        .collect()
                })
                .unwrap_or_default(),
            day_time: get("dayTime").and_then(RangeList::parse),
            moon_phase: get("moonPhase").and_then(RangeList::parse),
        });
    }
    out
}

/// What the rules test about a mob.
pub struct Subject<'a> {
    /// A number fixed for the mob (its UUID's or its id's bits).
    pub seed: u64,
    pub y: i32,
    pub name: Option<&'a str>,
    pub baby: bool,
    pub health: f32,
    pub max_health: f32,
    /// The biome the mob stands in (`minecraft:plains`).
    pub biome: Option<&'a str>,
    /// The block the mob stands on.
    pub ground: Option<&'a str>,
}

fn mix(mut x: u64) -> u64 {
    x ^= x >> 33;
    x = x.wrapping_mul(0xFF51_AFD7_ED55_8CCD);
    x ^= x >> 33;
    x = x.wrapping_mul(0xC4CE_B9FE_1A85_EC53);
    x ^ (x >> 33)
}

/// The texture `texture` is drawn with for `m`: a variant the atlas holds (`has`), or `None` to
/// keep `texture`.
pub fn pick(texture: &str, m: &Subject<'_>, has: &dyn Fn(&str) -> bool) -> Option<String> {
    pick_rule(texture, m, has).0
}

/// `pick`, and the index of the rule that matched (`rule_index` in custom entity models'
/// animations; 0 when no rule did).
pub fn pick_rule(
    texture: &str,
    m: &Subject<'_>,
    has: &dyn Fn(&str) -> bool,
) -> (Option<String>, usize) {
    let variant = |n: u32| (n > 1).then(|| format!("{texture}{n}")).filter(|t| has(t));
    let r = mix(m.seed);
    if let Ok(rules) = RULES.read()
        && let Some(rules) = rules.as_ref().and_then(|r| r.get(texture))
    {
        let env = ENVIRONMENT.read().map(|e| *e).unwrap_or_default();
        let Some(rule) = rules.iter().find(|rule| {
            let health = if rule.health_percent && m.max_health > 0.0 {
                (m.health / m.max_health * 100.0) as i32
            } else {
                m.health as i32
            };
            rule.name.as_ref().is_none_or(|n| m.name.is_some_and(|name| n.matches(name)))
                && rule.heights.as_ref().is_none_or(|h| h.contains(m.y))
                && rule.baby.is_none_or(|b| b == m.baby)
                && rule.health.as_ref().is_none_or(|h| h.contains(health))
                && rule.biomes.as_ref().is_none_or(|b| m.biome.is_some_and(|x| b.matches(x)))
                && (rule.blocks.is_empty() || m.ground.is_some_and(|g| rule.blocks.iter().any(|b| b.matches(g, |_| None))))
                && (rule.weather.is_empty() || rule.weather.contains(&env.weather))
                && rule.day_time.as_ref().is_none_or(|d| d.contains(env.day_time))
                && rule.moon_phase.as_ref().is_none_or(|p| p.contains(env.moon_phase))
        }) else {
            return (None, 0);
        };
        let n = rule.textures.len();
        let i = if rule.weights.len() == n && rule.weights.iter().any(|w| *w > 0) {
            let total: u64 = rule.weights.iter().map(|w| u64::from(*w)).sum();
            let mut x = r % total;
            rule.weights
                .iter()
                .position(|w| {
                    let w = u64::from(*w);
                    if x < w {
                        true
                    } else {
                        x -= w;
                        false
                    }
                })
                .unwrap_or(0)
        } else {
            (r % n as u64) as usize
        };
        return (variant(rule.textures[i]), rule.index);
    }
    // Without rules: the texture and every numbered variant from 2 up, evenly.
    if !has(&format!("{texture}2")) {
        return (None, 0);
    }
    let mut count = 2;
    while count < 64 && has(&format!("{texture}{}", count + 1)) {
        count += 1;
    }
    (variant((r % count as u64) as u32 + 1), 0)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rules_and_plain_variants() {
        let props = Properties::parse("textures.1=2-3\nweights.1=1 0\nsizes.2=1\ntextures.2=4\ntextures.3=1\n");
        let rules = parse(&props);
        assert_eq!(rules.len(), 2);
        assert_eq!(rules[0].textures, vec![2, 3]);
        let has = |t: &str| matches!(t, "entity/cow/cow2" | "entity/cow/cow3");
        let m = Subject { seed: 7, y: 64, name: None, baby: false, health: 10.0, max_health: 10.0, biome: None, ground: None };
        let got = pick("entity/cow/cow", &m, &has);
        assert!(matches!(got.as_deref(), None | Some("entity/cow/cow2") | Some("entity/cow/cow3")));
        assert_eq!(pick("entity/pig/pig", &m, &has), None);
    }
}
