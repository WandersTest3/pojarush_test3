//! CPU sidebar-layout benchmark. Uses the real layout functions and a
//! synthetic metrics font, not the game renderer or a GPU/FPS measurement.
//! cargo run --release -p horizon-client-render --example sidebar_layout_bench
use horizon_assets::resource_source::{Resource, ResourceSource};
use horizon_client_render::{
    font::Font,
    hud_overlays::{SidebarLayoutCache, SidebarLine, sidebar_draws},
    text::Text,
};
use std::{collections::BTreeMap, hint::black_box, time::Instant};

const FRAMES: usize = 12_000;
const REPS: usize = 5;
fn synthetic_font() -> Font {
    let advances: serde_json::Map<String, serde_json::Value> = (32u8..=126)
        .map(|c| {
            (
                (c as char).to_string(),
                serde_json::json!(4.0 + f64::from(c % 7)),
            )
        })
        .collect();
    let def = format!(
        r#"{{"providers":[{{"type":"space","advances":{}}}]}}"#,
        serde_json::Value::Object(advances)
    );
    let mut files = BTreeMap::new();
    files.insert(
        "assets/minecraft/font/default.json".to_owned(),
        Resource::bytes(def.into_bytes()),
    );
    Font::metrics(&ResourceSource::indexed(files))
}
fn contents(update: usize) -> (Text, Vec<SidebarLine>) {
    let names = [
        "Location: Village",
        "Purse",
        "Bits",
        "Mining",
        "Garden",
        "Commissions",
        "Pet",
        "Mana",
        "Health",
        "Day",
        "Objective",
        "Collection",
        "Level",
        "Events",
        "Server",
    ];
    let lines = names
        .iter()
        .enumerate()
        .map(|(i, name)| SidebarLine {
            name: Text::legacy(&format!(
                "§a{name} §f{}",
                if i == 1 { update } else { i * 17 }
            )),
            score: Text::literal(""),
            value: 15 - i as i32,
        })
        .collect();
    (Text::legacy("§6§lSKYBLOCK"), lines)
}
fn run(font: &Font, frames: &[(Text, Vec<SidebarLine>)], cached: bool) -> f64 {
    let mut cache = SidebarLayoutCache::default();
    let start = Instant::now();
    for input in frames {
        if cached {
            black_box(cache.draws(
                427,
                240,
                black_box(input.clone()),
                font,
                0x44000000,
                0x66000000,
            ));
        } else {
            black_box(sidebar_draws(
                427,
                240,
                black_box(input.clone()),
                font,
                0x44000000,
                0x66000000,
            ));
        }
    }
    start.elapsed().as_secs_f64() * 1e6 / frames.len() as f64
}
fn main() {
    let font = synthetic_font();
    // Compare equal input/output first, then time repeated layout operations.
    for interval in [60, 1] {
        let frames: Vec<_> = (0..FRAMES).map(|i| contents(i / interval)).collect();
        let mut cache = SidebarLayoutCache::default();
        for input in &frames[..240] {
            let expected = sidebar_draws(427, 240, input.clone(), &font, 0x44000000, 0x66000000);
            assert_eq!(
                cache
                    .draws(427, 240, input.clone(), &font, 0x44000000, 0x66000000)
                    .as_ref(),
                expected.as_slice()
            );
        }
        let mut before = Vec::new();
        let mut after = Vec::new();
        for i in 0..REPS {
            if i % 2 == 0 {
                before.push(run(&font, &frames, false));
                after.push(run(&font, &frames, true));
            } else {
                after.push(run(&font, &frames, true));
                before.push(run(&font, &frames, false));
            }
        }
        before.sort_by(f64::total_cmp);
        after.sort_by(f64::total_cmp);
        println!(
            "updates every {interval:2} frames: baseline {:.3} us/frame, cache {:.3} us/frame, {:.2}x",
            before[REPS / 2],
            after[REPS / 2],
            before[REPS / 2] / after[REPS / 2]
        );
    }
}
