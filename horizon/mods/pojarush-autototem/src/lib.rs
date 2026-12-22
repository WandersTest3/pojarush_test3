//! Auto Totem: a Totem of Undying from the inventory goes to the off hand as soon as the one there
//! is used, with a counter of the totems left over the experience level.
use mod_api::{
    ClientHost, ClientTickPostEvent, GuiLayerPostEvent, Hand, Hooks, ItemKey, MenuClick, Registrar,
    RegistrationContext, SwapWith, Text,
};
use pojarush_lib::Page;
use std::sync::{Mutex, OnceLock};

const ID: &str = "pojarush_autototem";
/// How long the inventory may take to open, and the pause after a swap, in milliseconds.
const OPENING: u64 = 1000;
const COOLDOWN: u64 = 300;
const RED: u32 = 0xFFFF_5555;
const YELLOW: u32 = 0xFFFF_FF55;

/// What it is doing, each since a time in milliseconds.
#[derive(Clone, Copy, Default)]
enum Step {
    #[default]
    Idle,
    /// A totem is needed: the delay before it moves.
    Waiting(u64),
    Opening(u64),
    /// Swapped in the inventory it opened itself.
    Closing(u64),
    Cooldown(u64),
}

#[derive(Default)]
struct State {
    step: Step,
    /// The off hand had a totem: its absence now means it was used.
    had_totem: bool,
}

#[derive(Default)]
pub struct AutoTotem {
    totem: OnceLock<ItemKey>,
    state: Mutex<State>,
}

fn say(host: &mut dyn ClientHost, line: Text) {
    let _ = host.chat_line(line);
}
fn text(key: &str) -> Text {
    Text::translate(format!("{ID}.{key}"), vec![])
}
fn labelled(key: &str, value: Text) -> Text {
    Text::translate("options.generic_value", vec![text(key), value])
}
fn on(host: &dyn ClientHost, setting: &str) -> bool {
    host.setting_bool(setting).unwrap_or(false)
}
fn millis(host: &dyn ClientHost, setting: &str) -> u64 {
    host.setting_f64(setting).unwrap_or(0.0) as u64
}

impl AutoTotem {
    fn is_totem(&self, item: ItemKey) -> bool {
        self.totem.get() == Some(&item)
    }
    fn in_offhand(&self, host: &dyn ClientHost) -> bool {
        host.local_held_stack(Hand::Off).is_some_and(|s| self.is_totem(s.item()))
    }
    /// The main inventory's slots with a totem and how many each has, the hotbar's last.
    fn slots(&self, host: &dyn ClientHost) -> Vec<(usize, u32)> {
        let stacks = host.local_inventory().unwrap_or_default();
        let mut found: Vec<_> = (stacks.iter().enumerate())
            .filter_map(|(i, s)| s.as_ref().filter(|s| self.is_totem(s.item())).map(|s| (i, s.count())))
            .collect();
        found.sort_by_key(|(i, _)| (*i < 9, *i));
        found
    }
    /// The slot a totem comes from; none when the off hand needs nothing or none is left.
    fn source(&self, host: &mut dyn ClientHost, state: &mut State) -> Option<usize> {
        if self.in_offhand(host) {
            state.had_totem = true;
            return None;
        }
        if host.local_held_stack(Hand::Off).is_some() && !on(host, "replace") {
            return None;
        }
        let hotbar = on(host, "hotbar");
        let source = self.slots(host).into_iter().map(|(slot, _)| slot).find(|slot| hotbar || *slot >= 9);
        if source.is_none() && std::mem::take(&mut state.had_totem) && on(host, "notify") {
            say(host, text("none_left"));
        }
        source
    }
    /// The stack of `slot` with the off hand's, as F over it in the inventory.
    fn swap(&self, host: &mut dyn ClientHost, state: &mut State, slot: usize) -> bool {
        let menu = host.local_player().and_then(|player| player.container_menu(host));
        // The menu's order: the hotbar comes after the rest.
        let click = MenuClick::Swap {
            slot: if slot < 9 { 36 + slot } else { slot },
            with: SwapWith::Offhand,
        };
        if !menu.is_some_and(|menu| menu.click(host, &[click])) {
            return false;
        }
        if state.had_totem && on(host, "notify") {
            let left: u32 = self.slots(host).iter().map(|(_, count)| count).sum();
            say(host, labelled("left", Text::literal(left.to_string())));
        }
        state.had_totem = true;
        true
    }
    fn next(&self, host: &mut dyn ClientHost, state: &mut State, now: u64) -> Step {
        let playing = host.playing();
        let inventory = host.screen_menu().is_some();
        match state.step {
            Step::Idle => match self.source(host, state) {
                Some(_) => Step::Waiting(now),
                None => Step::Idle,
            },
            Step::Waiting(since) if now - since < millis(host, "delay") => state.step,
            Step::Waiting(_) => match self.source(host, state) {
                None => Step::Idle,
                Some(_) if playing && on(host, "open") => {
                    host.open_inventory();
                    Step::Opening(now)
                }
                Some(slot) if playing || inventory => {
                    self.swap(host, state, slot);
                    Step::Cooldown(now)
                }
                // Another screen is up: as soon as it is gone.
                Some(_) => state.step,
            },
            Step::Opening(since) if inventory => {
                if let Some(slot) = self.source(host, state) {
                    self.swap(host, state, slot);
                }
                Step::Closing(since.max(now))
            }
            Step::Opening(since) if now - since < OPENING => state.step,
            Step::Opening(_) => Step::Idle,
            Step::Closing(_) if !inventory => Step::Cooldown(now),
            Step::Closing(since) if now - since < millis(host, "close") => state.step,
            Step::Closing(_) => {
                host.close_screen();
                Step::Cooldown(now)
            }
            Step::Cooldown(since) if now - since < COOLDOWN => state.step,
            Step::Cooldown(_) => Step::Idle,
        }
    }
}

#[mod_api::horizon_mod]
impl Hooks for AutoTotem {
    fn register(&self, registrar: &mut dyn Registrar, _: &RegistrationContext) {
        let _ = self.totem.set(registrar.item_key("minecraft:totem_of_undying"));
        Page { id: ID, registrar }
            .toggle("enabled", true)
            .range("delay", [0.0, 1000.0, 25.0], 0.0)
            .toggle("open", false)
            .range("close", [0.0, 1000.0, 25.0], 100.0)
            .toggle("hotbar", true)
            .toggle("replace", false)
            .toggle("notify", true)
            .toggle("counter", true)
            .key("toggle", "key.keyboard.unknown");
    }

    fn client_tick_post(&self, host: &mut dyn ClientHost, _: &mut ClientTickPostEvent) {
        while host.consume_click(ID, "toggle") {
            let turned_on = !on(host, "enabled");
            host.set_setting(ID, "enabled", if turned_on { "true" } else { "false" });
            let state = if turned_on { "options.on" } else { "options.off" };
            say(host, labelled("enabled", Text::translate(state, vec![])));
        }
        let mut state = self.state.lock().unwrap();
        // The inventory it opened is closed even if it was turned off meanwhile.
        if host.local_player().is_none() || !(on(host, "enabled") || matches!(state.step, Step::Closing(_))) {
            *state = State::default();
            return;
        }
        let now = host.millis();
        state.step = self.next(host, &mut state, now);
    }

    fn gui_layer_post(&self, host: &dyn ClientHost, event: &mut GuiLayerPostEvent<'_>) {
        if event.layer != "minecraft:hotbar" || !on(host, "enabled") || !on(host, "counter") {
            return;
        }
        let Some(&totem) = self.totem.get() else { return };
        let held = host.local_held_stack(Hand::Off).filter(|s| self.is_totem(s.item())).map_or(0, |s| s.count());
        let count = held + self.slots(host).iter().map(|(_, count)| count).sum::<u32>();
        // Where vanilla has the experience level, between the hearts and the food.
        let [width, height] = event.draw.size();
        let (x, y) = ((width / 2.0).floor(), height - 48.0);
        event.draw.item(totem, [x - 11.0, y - 1.0], 10.0);
        event.draw.text(&count.to_string(), [x + 1.0, y], if count == 0 { RED } else { YELLOW }, true);
    }
}
