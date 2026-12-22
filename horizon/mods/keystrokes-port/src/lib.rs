//! Keystrokes: the movement keys, the mouse buttons and the space bar in a corner, lit while they
//! are held, with the clicks per second. A port of Horizon's official Keystrokes (MIT).
use mod_api::{
    ClientHost, DrawContext, Flow, GuiLayerPostEvent, Hooks, InteractionAttempt, InteractionKey,
    InteractionKeyMappingTriggeredEvent, Registrar, RegistrationContext,
};
use pojarush_lib::Page;
use std::sync::Mutex;

const BACKGROUND: u32 = 0x7800_0000;
const HELD: u32 = 0xB0FF_FFFF;
const INK: u32 = 0xFFFF_FFFF;
const INK_HELD: u32 = 0xFF14_1414;
const KEY: f32 = 22.0;
const GAP: f32 = 2.0;
const STEP: f32 = KEY + GAP;
const SIZE: [f32; 2] = [3.0 * KEY + 2.0 * GAP, 3.0 * KEY + 3.0 * GAP + 10.0];
const MARGIN: f32 = 4.0;

/// When the attack and use buttons were clicked in the last second, in milliseconds.
#[derive(Default)]
pub struct Keystrokes {
    clicks: Mutex<[Vec<u64>; 2]>,
}

fn key_box(draw: &mut dyn DrawContext, [x, y, w, h]: [f32; 4], held: bool, lines: &[&str]) {
    let (fill, ink) = if held { (HELD, INK_HELD) } else { (BACKGROUND, INK) };
    draw.fill([x, y, w, h], fill);
    let top = y + ((h - (lines.len() as f32 * 9.0 - 1.0)) / 2.0).round();
    for (i, line) in lines.iter().enumerate() {
        let left = x + ((w - draw.text_width(line)) / 2.0).round();
        draw.text(line, [left, top + i as f32 * 9.0], ink, !held);
    }
}

/// Whether a mapping is held, and the name of its key.
fn mapping(host: &dyn ClientHost, name: &str) -> (bool, String) {
    match host.mapping(name) {
        Ok(Some(key)) => (key.down, key.label.plain()),
        _ => (false, String::new()),
    }
}

#[mod_api::horizon_mod]
impl Hooks for Keystrokes {
    fn register(&self, registrar: &mut dyn Registrar, _: &RegistrationContext) {
        Page { id: "keystrokes_port", registrar }
            .choice("corner", &["top_left", "top_right", "bottom_left", "bottom_right"], 0)
            .toggle("cps", true);
    }

    fn interaction_key_mapping_triggered(
        &self,
        host: &mut dyn ClientHost,
        event: &mut InteractionKeyMappingTriggeredEvent,
    ) -> Flow {
        let button = match event.key {
            InteractionKey::Attack => 0,
            // Asked again for the other hand: one click all the same.
            InteractionKey::Use if event.hand == mod_api::Hand::Main => 1,
            _ => return Flow::Continue,
        };
        if event.attempt == InteractionAttempt::Press {
            self.clicks.lock().unwrap()[button].push(host.millis());
        }
        Flow::Continue
    }

    fn gui_layer_post(&self, host: &dyn ClientHost, event: &mut GuiLayerPostEvent<'_>) {
        if event.layer != "minecraft:hotbar" {
            return;
        }
        let now = host.millis();
        let rates = self.clicks.lock().unwrap().each_mut().map(|times| {
            times.retain(|t| now.saturating_sub(*t) < 1000);
            format!("{} CPS", times.len())
        });
        let draw = &mut *event.draw;
        let [width, height] = draw.size();
        let corner = host.setting_choice("corner").unwrap_or(0);
        let x = if corner % 2 == 0 { MARGIN } else { width - SIZE[0] - MARGIN };
        let y = if corner < 2 { MARGIN } else { height - SIZE[1] - MARGIN };

        let (held, name) = mapping(host, "key.forward");
        key_box(draw, [x + STEP, y, KEY, KEY], held, &[&name]);
        for (i, key) in ["key.left", "key.back", "key.right"].into_iter().enumerate() {
            let (held, name) = mapping(host, key);
            key_box(draw, [x + i as f32 * STEP, y + STEP, KEY, KEY], held, &[&name]);
        }
        let wide = (SIZE[0] - GAP) / 2.0;
        let cps = host.setting_bool("cps").unwrap_or(true);
        for (i, (key, name)) in [("key.attack", "LMB"), ("key.use", "RMB")].into_iter().enumerate() {
            let lines = [name, &rates[i]];
            let shown = if cps { &lines[..] } else { &lines[..1] };
            let at = [x + i as f32 * (wide + GAP), y + 2.0 * STEP, wide, KEY];
            key_box(draw, at, mapping(host, key).0, shown);
        }
        let jump = mapping(host, "key.jump").0;
        let space = y + 3.0 * STEP;
        key_box(draw, [x, space, SIZE[0], 10.0], jump, &[]);
        let bar = if jump { INK_HELD } else { INK };
        draw.fill([x + SIZE[0] / 2.0 - 12.0, space + 4.0, 24.0, 2.0], bar);
    }
}
