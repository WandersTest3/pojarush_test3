use horizon_mods::{
    BlockPos, Carried, GameMode, Mods, Output, Package, ServerEntity, ServerPlayer, Snapshot,
    manifest::componentize,
};
use std::{
    path::{Path, PathBuf},
    process::Command,
    sync::OnceLock,
};

fn workshop() -> &'static Path {
    static HMOD: OnceLock<PathBuf> = OnceLock::new();
    HMOD.get_or_init(|| {
        let example = Path::new(env!("CARGO_MANIFEST_DIR")).join("../horizon-mod-sdk/examples/workshop");
        let target = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/workshop-test");
        let status = Command::new(env!("CARGO"))
            .args(["build", "--release", "--target", "wasm32-unknown-unknown"])
            .arg("--manifest-path")
            .arg(example.join("Cargo.toml"))
            .arg("--target-dir")
            .arg(&target)
            .status()
            .expect("cargo runs");
        assert!(
            status.success(),
            "building the example needs `rustup target add wasm32-unknown-unknown`"
        );
        let core = std::fs::read(target.join("wasm32-unknown-unknown/release/workshop.wasm")).unwrap();
        let manifest = std::fs::read_to_string(example.join("horizon-mod.toml")).unwrap();
        let hmod = Package::write(&manifest, &componentize(&core).unwrap()).unwrap();
        let path = target.join("workshop.hmod");
        std::fs::write(&path, hmod).unwrap();
        path
    })
}

fn steve() -> ServerPlayer {
    ServerPlayer {
        id: "00000000-0000-4000-8000-000000000001".into(),
        name: "Steve".into(),
        x: 0.5,
        y: 64.0,
        z: 0.5,
        dimension: "minecraft:overworld".into(),
        game_mode: GameMode::Survival,
        health: 20.0,
    }
}

fn sentinel(id: i32) -> ServerEntity {
    ServerEntity {
        id,
        uuid: "00000000-0000-4000-8000-0000000000aa".into(),
        kind: "minecraft:iron_golem".into(),
        dimension: "minecraft:overworld".into(),
        x: 4.0,
        y: 64.0,
        z: 0.5,
        yaw: 0.0,
        pitch: 0.0,
        vx: 0.0,
        vy: 0.0,
        vz: 0.0,
        health: 100.0,
        name: Some("Sentinel".into()),
        on_ground: true,
        no_ai: false,
    }
}

fn carrying(ingots: u32) -> Carried {
    Carried {
        player: steve().id,
        counts: vec![("minecraft:iron_ingot".into(), ingots)],
        room: Vec::new(),
        empty: 20,
    }
}

fn started(mobs: Vec<ServerEntity>, ingots: u32) -> Mods {
    let mut mods = Mods::load(&[workshop().to_path_buf()], |_| true, |_| false);
    assert!(
        matches!(mods.entries()[0].status, horizon_mods::Status::Running),
        "{:?}",
        mods.entries()[0].status
    );
    mods.set_snapshot(Snapshot {
        players: vec![steve()],
        mobs: mobs.into(),
        carried: vec![carrying(ingots)].into(),
        ..Snapshot::default()
    });
    mods.player_joined(&steve());
    mods.drain();
    mods
}

const HERE: BlockPos = BlockPos { x: 3, y: 64, z: 3 };

#[test]
fn the_runtime_asks_the_game_for_what_the_mod_reads() {
    let mods = started(Vec::new(), 0);
    assert!(mods.wants_mobs());
    assert!(mods.wants_carried());
    assert!(mods.wants_block_uses());
}

#[test]
fn a_mob_behaviour_runs_each_tick_through_commands() {
    let mut mods = started(vec![sentinel(7)], 0);
    mods.server_tick(19);
    assert!(mods.drain().is_empty());
    mods.server_tick(20);
    let out = mods.drain();
    assert!(
        out.iter().any(|o| matches!(o, Output::ServerCommand { player, level: 2, line, .. }
            if *player == steve().id && line == "effect give 00000000-0000-4000-8000-000000000001 minecraft:regeneration 3 0 true")),
        "{out:?}"
    );
    mods.set_snapshot(Snapshot {
        players: vec![steve()],
        mobs: Vec::new().into(),
        ..Snapshot::default()
    });
    mods.server_tick(40);
    assert!(mods.drain().is_empty());
}

#[test]
fn a_command_summons_the_mob_as_the_player() {
    let mut mods = started(Vec::new(), 0);
    assert!(mods.server_command(&steve(), "sentinel"));
    let out = mods.drain();
    assert!(
        out.iter().any(|o| matches!(o, Output::ServerCommand { player, line, .. }
            if *player == steve().id && line.starts_with("summon minecraft:iron_golem ~ ~ ~ {CustomName:\"Sentinel\""))),
        "{out:?}"
    );
}

#[test]
fn using_the_machine_opens_its_menu() {
    let mut mods = started(Vec::new(), 20);
    mods.block_used(&steve(), HERE, "up", "minecraft:stone", None);
    mods.block_used(&steve(), HERE, "up", "minecraft:lodestone", Some("minecraft:stick"));
    assert!(mods.drain().is_empty());
    mods.block_used(&steve(), HERE, "up", "minecraft:lodestone", None);
    let out = mods.drain();
    let Some(Output::MenuOpen {
        title, rows, slots, ..
    }) = out.into_iter().find(|o| matches!(o, Output::MenuOpen { .. }))
    else {
        panic!("no menu opened");
    };
    assert_eq!((title.as_str(), rows, slots.len()), ("Compactor", 3, 27));
    let button = slots[13].as_ref().unwrap();
    assert_eq!(button.item, "minecraft:emerald");
    assert_eq!(button.name.as_deref(), Some("Compact"));
    assert_eq!(slots[15].as_ref().unwrap().count, 2);
}

#[test]
fn clicking_the_button_trades_ingots_for_blocks() {
    let mut mods = started(Vec::new(), 20);
    mods.menu_clicked("workshop", &steve(), 4, None, 0, false);
    assert!(mods.drain().is_empty());
    mods.menu_clicked("workshop", &steve(), 13, None, 0, false);
    let out = mods.drain();
    assert!(
        out.iter().any(|o| matches!(o, Output::TakeItems { item, count: 18, .. } if item == "minecraft:iron_ingot")),
        "{out:?}"
    );
    assert!(
        out.iter().any(|o| matches!(o, Output::GiveItems { item, count: 2, .. } if item == "minecraft:iron_block")),
        "{out:?}"
    );
    assert!(out.iter().any(|o| matches!(o, Output::MenuSet { .. })), "{out:?}");
}

#[test]
fn the_button_does_nothing_without_nine_ingots() {
    let mut mods = started(Vec::new(), 8);
    mods.menu_clicked("workshop", &steve(), 13, None, 0, false);
    let out = mods.drain();
    assert!(!out.iter().any(|o| matches!(o, Output::TakeItems { .. } | Output::GiveItems { .. })), "{out:?}");
}

#[test]
fn another_mods_menu_is_not_heard() {
    let mut mods = started(Vec::new(), 20);
    mods.menu_clicked("other", &steve(), 13, None, 0, false);
    assert!(mods.drain().is_empty());
}
