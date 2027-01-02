//! Pojarush: what the launchers told of the other players (`backend/worker`, `Players`): the skin
//! and the cape of who has none from an account, and who plays with Pojarush. Who plays with
//! Cryogenic Launcher marks it in the byte of the skin's parts.
//!
//! The launcher gives the backend's address (`POJARUSH_PLAYERS`) and draws the icons as letters of
//! the game's font (`POJARUSH_PLAYER_ICONS` says that they are there). Nothing here waits for an
//! answer: what isn't known yet is asked for, many at once, and is there some frames later.
use crate::{skins::Textures, text::Text};
use std::{
    collections::HashMap,
    sync::{Mutex, MutexGuard, OnceLock, PoisonError},
    time::{Duration, Instant},
};

/// Letters nobody uses, which the launcher's font has the icons for (java-agent, `Hooks`).
const POJARUSH: char = '\u{E9A1}';
const PHONE: char = '\u{E9A2}';
const PC: char = '\u{E9A3}';
/// Of the byte of the skin's parts: the bit Cryogenic Launcher marks its players with, and the cape's.
const MARK: u8 = 0x80;
const CAPE: u8 = 1;

const KEPT: Duration = Duration::from_secs(5 * 60);
const GATHER: Duration = Duration::from_millis(250);
const REST: Duration = Duration::from_secs(60);
const AT_ONCE: usize = 100;
const MOST: usize = 2000;

#[derive(Clone, Debug, Default, PartialEq)]
struct Look {
    playing: bool,
    skin: String,
    cape: String,
    slim: bool,
}

#[derive(Default)]
struct State {
    known: HashMap<String, (Instant, Look)>,
    wanted: HashMap<String, (String, u128)>,
    asking: bool,
    quiet_until: Option<Instant>,
    /// The skin's parts of the players seen, by their profile.
    parts: HashMap<u128, u8>,
}

fn state() -> MutexGuard<'static, State> {
    static STATE: OnceLock<Mutex<State>> = OnceLock::new();
    STATE.get_or_init(Mutex::default).lock().unwrap_or_else(PoisonError::into_inner)
}

fn api() -> Option<&'static str> {
    static API: OnceLock<Option<String>> = OnceLock::new();
    API.get_or_init(|| std::env::var("POJARUSH_PLAYERS").ok().filter(|a| a.starts_with("https://"))).as_deref()
}

fn icons() -> bool {
    static ICONS: OnceLock<bool> = OnceLock::new();
    *ICONS.get_or_init(|| std::env::var_os("POJARUSH_PLAYER_ICONS").is_some())
}

/// A player's name, and not what a server calls its characters.
fn is_name(name: &str) -> bool {
    (2..=16).contains(&name.len()) && name.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_')
}

fn version(uuid: u128) -> u128 {
    uuid >> 76 & 15
}

/// Who signed in at Mojang or at a server's own service is that account, anyone else is their name.
fn key(name: &str, uuid: u128) -> String {
    if version(uuid) == 4 { format!("{name}:{uuid:032x}") } else { name.to_owned() }
}

/// What is known of a player; what isn't, or is old, is asked for meanwhile.
fn look(name: &str, uuid: u128) -> Option<Look> {
    let api = api()?;
    if !is_name(name) || version(uuid) == 2 {
        return None;
    }
    let key = key(name, uuid);
    let mut s = state();
    let found = s.known.get(&key).map(|(at, look)| (at.elapsed() > KEPT, look.clone()));
    if found.as_ref().is_none_or(|(old, _)| *old)
        && s.quiet_until.is_none_or(|until| Instant::now() >= until)
        && s.wanted.len() < MOST
    {
        s.wanted.insert(key, (name.to_owned(), uuid));
        if !s.asking {
            s.asking = std::thread::Builder::new().name("Pojarush players".into()).spawn(move || ask(api)).is_ok();
        }
    }
    found.map(|(_, look)| look)
}

fn ask(api: &str) {
    loop {
        std::thread::sleep(GATHER);
        let now: Vec<(String, (String, u128))> = {
            let mut s = state();
            if s.wanted.is_empty() {
                s.asking = false;
                return;
            }
            s.wanted.iter().take(AT_ONCE).map(|(k, v)| (k.clone(), v.clone())).collect()
        };
        let answer = fetch(api, &now);
        let mut s = state();
        match answer {
            Ok(mut found) => {
                if s.known.len() > MOST {
                    s.known.retain(|_, (at, _)| at.elapsed() < KEPT);
                }
                for (key, (name, _)) in now {
                    s.wanted.remove(&key);
                    let look = found.remove(&name).unwrap_or_default();
                    s.known.insert(key, (Instant::now(), look));
                }
            }
            Err(e) => {
                log::info!("Pojarush: the other players: {e}");
                s.wanted.clear();
                s.quiet_until = Some(Instant::now() + REST);
            }
        }
    }
}

fn fetch(api: &str, players: &[(String, (String, u128))]) -> Result<HashMap<String, Look>, String> {
    let names: Vec<_> = players.iter().map(|(_, (name, uuid))| serde_json::json!([name, format!("{uuid:032x}")])).collect();
    let body = serde_json::json!({"text": true, "names": names}).to_string();
    let answer = ureq::AgentBuilder::new()
        .timeout(Duration::from_secs(10))
        .user_agent("Pojarush")
        .build()
        .post(&format!("{api}/players"))
        .set("Content-Type", "application/json")
        .send_string(&body)
        .map_err(|e| e.to_string())?
        .into_string()
        .map_err(|e| e.to_string())?;
    Ok(read(&answer))
}

fn read(answer: &str) -> HashMap<String, Look> {
    answer
        .lines()
        .filter_map(|line| {
            let mut parts = line.split('\t');
            let name = parts.next()?.to_owned();
            let playing = parts.next()? == "1";
            let mut hash = || parts.next().filter(|h| h.is_empty() || h.len() == 40 && h.bytes().all(|b| b.is_ascii_hexdigit())).map(str::to_owned);
            let (skin, cape) = (hash()?, hash()?);
            Some((name, Look { playing, skin, cape, slim: parts.next()? == "1" }))
        })
        .collect()
}

/// The skin and the cape of a player the server sent none of.
pub fn textures(name: &str, uuid: u128) -> Option<Textures> {
    let api = api()?;
    let look = look(name, uuid)?;
    let url = |hash: &str| (!hash.is_empty()).then(|| format!("{api}/textures/{hash}.png"));
    let (skin, cape) = (url(&look.skin), url(&look.cape));
    (skin.is_some() || cape.is_some()).then(|| Textures { slim: look.slim, skin, cape, elytra: None, signed: true })
}

/// The parts of the skin a player shows, as the server sent them.
pub fn set_parts(uuid: u128, parts: u8) {
    let mut s = state();
    if s.parts.len() > MOST {
        s.parts.clear();
    }
    s.parts.insert(uuid, parts);
}

fn icon(name: &str, uuid: u128) -> Option<char> {
    if !icons() || !is_name(name) {
        return None;
    }
    if crate::tab_list::is_own(uuid) || look(name, uuid).is_some_and(|l| l.playing) {
        return Some(POJARUSH);
    }
    let parts = *state().parts.get(&uuid)?;
    // A server's characters often show every part there could be.
    if parts & MARK == 0 || parts == 0xFF && !matches!(version(uuid), 3 | 4) {
        return None;
    }
    Some(if parts & CAPE == 0 { PC } else { PHONE })
}

/// A player's name as it is shown, with the icon of the launcher they play with in front.
pub fn decorated(name: &str, uuid: u128, shown: Text) -> Text {
    let Some(icon) = icon(name, uuid) else {
        return shown;
    };
    let mut text = Text::untrusted(format!("§f{icon} ")).resolve_legacy();
    text.push(shown);
    text
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_answers_lines() {
        let hash = "0123456789abcdef0123456789abcdef01234567";
        let found = read(&format!("Steve_1\t1\t{hash}\t\t1\nAlex\t0\t\t{hash}\t0\nbad\t1\t../x\t\t0\nshort\t1\n"));
        assert_eq!(found.len(), 2);
        assert_eq!(found["Steve_1"], Look { playing: true, skin: hash.into(), cape: String::new(), slim: true });
        assert_eq!(found["Alex"], Look { playing: false, skin: String::new(), cape: hash.into(), slim: false });
    }

    #[test]
    fn an_account_is_known_by_its_id() {
        assert_eq!(key("Steve", 0x0123_4567_89ab_4def_8123_4567_89ab_cdef), "Steve:0123456789ab4def8123456789abcdef");
        assert_eq!(key("Steve", 0x0123_4567_89ab_3def_8123_4567_89ab_cdef), "Steve");
        assert!(is_name("Steve_1") && !is_name("CIT-1234") && !is_name("x") && !is_name("§aShop"));
    }
}
