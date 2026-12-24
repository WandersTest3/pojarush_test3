//! Loading and calling mods with wasmtime's component model.
use crate::manifest::{Manifest, Package, Side};
use server_bindings::{
    HorizonServerMod,
    exports::horizon::mods::server_events::Registration as ServerRegistration,
    horizon::mods::{
        entities as mod_entities, items as mod_items, menus as mod_menus, players,
        server_commands, world as mod_world,
    },
};
use std::{
    collections::BTreeMap,
    path::{Path, PathBuf},
    sync::{Arc, Mutex},
    time::{Duration, Instant, SystemTime},
};
use wasmtime::{
    Config, Engine, Store, StoreLimits, StoreLimitsBuilder, Trap,
    component::{Component, HasSelf, Linker},
};

mod bindings {
    wasmtime::component::bindgen!({
        path: "../horizon-mod-sdk/wit",
        world: "horizon-mod",
    });
}
/// The server mods' world: `log` and `storage` are the client world's.
mod server_bindings {
    wasmtime::component::bindgen!({
        path: "../horizon-mod-sdk/wit",
        world: "horizon-server-mod",
        additional_derives: [PartialEq],
        with: {
            "horizon:mods/log": super::bindings::horizon::mods::log,
            "horizon:mods/storage": super::bindings::horizon::mods::storage,
        },
    });
}
/// The hooks that came after `server-events` (API level 21): a second
/// world, so server mods built before it still instantiate and hear none.
mod server_v2_bindings {
    wasmtime::component::bindgen!({
        path: "../horizon-mod-sdk/wit",
        world: "server-host-v2",
    });
}
/// Capability `ui`'s world beyond `horizon-mod` (docs/mods.md): a second
/// world, so mods built before it (no `ui-events` export) still instantiate
/// as `horizon-mod` and simply hear nothing of their widgets.
mod ui_bindings {
    wasmtime::component::bindgen!({
        path: "../horizon-mod-sdk/wit",
        world: "ui-host",
    });
}
pub use bindings::horizon::mods::{
    game::{
        CameraView as ModCamera, Clock, Effect as ModEffect, Entity as ModEntity, GameMode as ModGameMode,
        Hit, Perspective as ModPerspective, Player, Stack as ModStack, PlayerStatus as ModStatus,
        TabEntry as ModTabEntry, WorldState as ModWorldInfo,
    },
    hud::{Corner, Line},
};
use bindings::{
    HorizonMod,
    exports::horizon::mods::events::Registration,
    horizon::mods::{chat, command, game, hud, log as mod_log, storage},
};
pub use server_bindings::{
    exports::horizon::mods::server_events::{
        Argument, ArgumentKind, ArgumentValue, BlockPos, ServerCommand,
    },
    horizon::mods::entities::Entity as ServerEntity,
    horizon::mods::menus::Stack as MenuStack,
    horizon::mods::players::{GameMode, Player as ServerPlayer},
    horizon::mods::world::BlockChange,
};
use server_v2_bindings::ServerHostV2;
use server_v2_bindings::horizon::mods::{players as v2_players, server_events as v2_events};

/// A player as `server-events-v2` has the type (the same record as the
/// first world's: each world's bindings hold their own copy).
fn v2_player(p: &ServerPlayer) -> v2_players::Player {
    v2_players::Player {
        id: p.id.clone(),
        name: p.name.clone(),
        x: p.x,
        y: p.y,
        z: p.z,
        dimension: p.dimension.clone(),
        game_mode: match p.game_mode {
            GameMode::Survival => v2_players::GameMode::Survival,
            GameMode::Creative => v2_players::GameMode::Creative,
            GameMode::Adventure => v2_players::GameMode::Adventure,
            GameMode::Spectator => v2_players::GameMode::Spectator,
        },
        health: p.health,
    }
}
type ClientEvents = bindings::exports::horizon::mods::events::Guest;
type ServerEvents = server_bindings::exports::horizon::mods::server_events::Guest;
/// The widget model a `ui` screen or settings page shows (WIT `interface
/// ui`), for the game to draw with its menus' own widgets.
pub use ui_bindings::horizon::mods::ui::{
    ButtonWidget, EntityWidget, ItemWidget, ListWidget, SliderWidget, TextWidget,
    WidgetV3 as UiWidget,
};
use ui_bindings::horizon::mods::ui::{
    Screen as ScreenV1, ScreenV3, Widget as WidgetV1, WidgetV2,
};
/// `ui-events::select`'s row for a Shift + click on a widget `ui.set-resets` named.
pub const RESET_ROW: u32 = u32::MAX;
/// A mod as `ui.mods` lists it (WIT `ui.mod-info`).
pub use ui_bindings::horizon::mods::ui::ModInfo as UiModInfo;

/// What `ui.mods` and the shader calls read: the game fills it each frame.
#[derive(Default)]
pub struct Directory {
    pub mods: Vec<UiModInfo>,
    pub shader_packs: Vec<String>,
    pub shader_pack: String,
}

/// The `ui-events.select` id of a click on a mod's title-screen button.
pub const TITLE_BUTTON: u32 = 0xFFFF_FF00;
/// The `ui-events.select` id of a click on a mod's Video Settings button.
pub const VIDEO_BUTTON: u32 = 0xFFFF_FF01;

/// What mods asked of the game's menus during their hooks, for it to act on.
#[derive(Clone, Debug, PartialEq)]
pub enum UiRequest {
    ModSettings(String),
    ShaderPack(String),
    ShaderOptions,
    ShaderPacks,
    ReloadShaderPack,
    ModList,
    /// `settings.set-option`: an `options.txt` key and its new value.
    SetOption(String, String),
    /// `sound.play` (`at` none) and `sound.play-at`.
    Sound {
        event: String,
        at: Option<[f64; 3]>,
        volume: f32,
        pitch: f32,
    },
}

static DIRECTORY: Mutex<Directory> = Mutex::new(Directory {
    mods: Vec::new(),
    shader_packs: Vec::new(),
    shader_pack: String::new(),
});
static REQUESTS: Mutex<Vec<UiRequest>> = Mutex::new(Vec::new());

/// The shader packs the game has and the one in use, for `ui.shader-*`.
pub fn set_shader_directory(packs: Vec<String>, current: String) {
    if let Ok(mut d) = DIRECTORY.lock() {
        d.shader_packs = packs;
        d.shader_pack = current;
    }
}

/// The requests mods made since the last call.
pub fn take_ui_requests() -> Vec<UiRequest> {
    REQUESTS.lock().map(|mut r| std::mem::take(&mut *r)).unwrap_or_default()
}

/// Whether a mod made a request not yet taken.
pub fn ui_request_pending() -> bool {
    REQUESTS.lock().is_ok_and(|r| !r.is_empty())
}

fn request(r: UiRequest) -> bool {
    match REQUESTS.lock() {
        Ok(q) if q.contains(&r) => true,
        Ok(mut q) if q.len() < 256 => {
            q.push(r);
            true
        }
        _ => false,
    }
}

/// Changes and sounds one mod may queue in one hook.
const QUEUED_PER_HOOK: u32 = 64;
use ui_bindings::{UiHost, horizon::mods::ui};

/// A mod's screen as the game stores it: `ui.open-screen`'s `screen`, its
/// widgets upgraded to the newest widget kind.
pub struct UiScreen {
    pub title: String,
    pub widgets: Vec<UiWidget>,
    /// `ui.open-canvas`: the game draws nothing, the mod hears the pointer.
    pub canvas: bool,
}

fn widget_v2(w: WidgetV1) -> UiWidget {
    match w {
        WidgetV1::Text(t) => UiWidget::Text(t),
        WidgetV1::Button(b) => UiWidget::Button(b),
        WidgetV1::Item(i) => UiWidget::Item(i),
        WidgetV1::List(l) => UiWidget::List(l),
    }
}
fn widget_v3(w: WidgetV2) -> UiWidget {
    match w {
        WidgetV2::Text(t) => UiWidget::Text(t),
        WidgetV2::Button(b) => UiWidget::Button(b),
        WidgetV2::Item(i) => UiWidget::Item(i),
        WidgetV2::List(l) => UiWidget::List(l),
        WidgetV2::Slider(sl) => UiWidget::Slider(sl),
    }
}
/// Capability `render`'s imports (docs/mods.md): the game draws the shapes.
mod render_bindings {
    wasmtime::component::bindgen!({
        path: "../horizon-mod-sdk/wit",
        world: "render-host",
    });
}
use render_bindings::horizon::mods::{input, settings as mod_settings, sound as mod_sound};
/// Capability `input`'s records (WIT `interface input`).
pub use render_bindings::horizon::mods::input::{
    Event as InputEvent, HeldItem, ItemUse, PointerEvent,
};
/// What capability `render` asks the game to draw (WIT `interface render`).
pub use render_bindings::horizon::mods::render::{
    Corner as RenderCorner, FarTerrain as ModFarTerrain, FillShape, FrameRate, ItemShape,
    Minimap as ModMinimap, Point as RenderPoint, QuadShape, Rect as RenderRect, Shape, SpriteShape,
    HudDrag, ModelPlace, TextShape, Upscaler as ModUpscaler, WorldBox, WorldLine, WorldPoint,
    WorldPos, WorldShape, Zoom as ModZoom, CameraOffset as ModCameraOffset,
    Perspective as RenderPerspective,
};
use render_bindings::horizon::mods::render::DynamicLights as DynamicLightsWit;
use render_bindings::horizon::mods::render::HandAnimations as HandAnimationsWit;
/// Shapes in the world one mod may draw per list (`render.set-world-shapes`).
pub const MAX_WORLD_SHAPES: usize = 8192;
/// How far `game.entities` reaches.
pub const ENTITIES_MAX: f32 = 256.0;

/// A model a mod placed in the world (`render.spawn-model`).
#[derive(Clone, Debug)]
pub struct ModModel {
    pub geometry: String,
    pub texture: String,
    pub place: ModelPlace,
    /// (file, animation, looping, serial): the serial changes each time one starts.
    pub animation: Option<(String, String, bool, u64)>,
    /// Bone turns (degrees, Bedrock axes) and visibility set by the mod.
    pub bones: BTreeMap<String, ([f32; 3], bool)>,
    /// Geometry the mod built (`render.spawn-model-json`), in place of a file.
    pub json: Option<Arc<str>>,
    /// The local player's part it hangs on.
    pub attach: Option<String>,
}

/// The local player's model as mods see and change it: the parts they hide
/// (`render.hide-player-parts`), whether its skin is slim and the skin's pixels.
pub struct PlayerSkin {
    pub hidden: Vec<String>,
    pub slim: bool,
    pub pixels: Option<Arc<[u8]>>,
    /// The body is drawn in first person without its head (`render.set-first-person-body`).
    pub first_person_body: bool,
    /// The vanilla first-person arm is left out (`render.set-first-person-hand-hidden`).
    pub first_person_hand_hidden: bool,
}
pub static PLAYER_SKIN: Mutex<PlayerSkin> = Mutex::new(PlayerSkin {
    hidden: Vec::new(),
    slim: false,
    pixels: None,
    first_person_body: false,
    first_person_hand_hidden: false,
});

/// First-person hand animations a mod asked for (`render.set-hand-animations`).
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct HandAnimations {
    pub enabled: bool,
    pub arm_holds_items: bool,
    pub sway: f32,
    pub bob: f32,
    pub breathe: f32,
    pub swing: f32,
    pub equip: f32,
}
/// How much of the Night Vision effect a mod asked for (`render.set-night-vision`), 0 to 1.
pub static NIGHT_VISION: Mutex<f32> = Mutex::new(0.0);
/// The dynamic lights a mod asked for (`render.set-dynamic-lights`).
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct DynamicLights {
    /// The time between two looks for lights; zero is every frame.
    pub every: std::time::Duration,
    pub most: usize,
    pub strength: f32,
    pub underwater: bool,
    pub own: bool,
    pub entities: bool,
    pub items: bool,
    pub fire: bool,
}
/// None leaves the dynamic lights to the game's own setting.
pub static DYNAMIC_LIGHTS: Mutex<Option<DynamicLights>> = Mutex::new(None);
/// The first-person arms' size a mod asked for (`render.set-hand-size`), 0.75 (the unchanged size) by default.
pub static HAND_SIZE: Mutex<f32> = Mutex::new(0.75);
/// `render.set-hand-offset`: where the first-person arms are moved, in blocks.
pub static HAND_OFFSET: Mutex<[f32; 3]> = Mutex::new([0.0; 3]);
/// `render.set-hand-rotation`: how the first-person arms are turned (pitch, yaw, roll), in degrees.
pub static HAND_ROTATION: Mutex<[f32; 3]> = Mutex::new([0.0; 3]);
pub static HAND_ANIMATIONS: Mutex<HandAnimations> = Mutex::new(HandAnimations {
    enabled: false,
    arm_holds_items: false,
    sway: 0.0,
    bob: 0.0,
    breathe: 0.0,
    swing: 0.0,
    equip: 0.0,
});

/// Models one mod may have at once.
pub const MAX_MODELS: usize = 64;
static ANIMATION_SERIAL: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(1);

fn model_file(name: &str) -> bool {
    !name.is_empty()
        && name.len() <= 128
        && name.chars().all(|c| c.is_ascii_alphanumeric() || matches!(c, '_' | '-' | '.' | '/'))
        && !name.contains("..")
        && !name.starts_with('/')
}
use render_bindings::{RenderHost, horizon::mods::render};
/// A world shape with finite corners and its width in 0.5 to 16 pixels;
/// none when a coordinate is not finite or lies past 30 million blocks.
fn world_shape_ok(shape: WorldShape) -> Option<WorldShape> {
    let ok = |p: &WorldPos| [p.x, p.y, p.z].iter().all(|v| v.is_finite() && v.abs() <= 3.0e7);
    let width = |w: f32| if w.is_finite() { w.clamp(0.5, 16.0) } else { 1.0 };
    Some(match shape {
        WorldShape::Line(l) if ok(&l.start) && ok(&l.end) => WorldShape::Line(WorldLine { width: width(l.width), ..l }),
        WorldShape::Arrow(l) if ok(&l.start) && ok(&l.end) => WorldShape::Arrow(WorldLine { width: width(l.width), ..l }),
        WorldShape::Cuboid(b) if ok(&b.min) && ok(&b.max) => WorldShape::Cuboid(WorldBox { width: width(b.width), ..b }),
        WorldShape::Point(p) if ok(&p.at) => WorldShape::Point(WorldPoint { size: width(p.size), ..p }),
        _ => return None,
    })
}
/// Capability `recipes`'s imports (docs/mods.md): the game's recipes and items.
mod recipes_bindings {
    wasmtime::component::bindgen!({
        path: "../horizon-mod-sdk/wit",
        world: "recipes-host",
    });
}
/// Capability `ui`'s recipe viewer panel (WIT `interface browser`).
pub use recipes_bindings::horizon::mods::browser::{
    Click as BrowserClick, Event as BrowserEvent, ItemKey as BrowserItemKey,
    Layout as BrowserLayout, RecipeView as BrowserRecipe, SlotClick as BrowserSlotClick,
    Stack as BrowserStack,
};
/// What capability `recipes` reads (WIT `interface recipes`).
pub use recipes_bindings::horizon::mods::recipes::{
    Item as RecipeItem, Kind as RecipeKind, Recipe, Stack as RecipeStack,
};
use recipes_bindings::{RecipesHost, horizon::mods::browser, horizon::mods::recipes};

/// A mod's linear memory cap.
const MEMORY: usize = 64 << 20;
/// Fuel (about one unit per WebAssembly instruction) per call: a bound on
/// runaway loops, far above the hooks' time budgets.
const FUEL_INIT: u64 = 2_000_000_000;
const FUEL_TICK: u64 = 50_000_000;
const FUEL_FRAME: u64 = 10_000_000;
const FUEL_EVENT: u64 = 100_000_000;
/// Blocks a mod may set per `world.set-blocks` call.
pub const BLOCKS_PER_CALL: usize = 4096;
/// Chat lines a mod may show per call, HUD lines and their length.
const CHAT_PER_CALL: usize = 8;
/// `command.run-quiet` lines one call of a mod may queue (a quiet payload's
/// cap, `horizon_protocol::quiet::MAX_LINES`).
const QUIET_PER_CALL: usize = 256;
/// How far `game.raycast` sees, in blocks.
pub const RAYCAST_MAX: f32 = 1024.0;
const HUD_LINES: usize = 16;
const LINE_CHARS: usize = 256;
/// Total bytes a mod's `storage` may hold on disk, across all its keys.
const STORAGE_QUOTA: u64 = 4 << 20;
/// Distinct keys a mod's `storage` may hold: `STORAGE_QUOTA` alone doesn't
/// bound a flood of zero- or near-zero-byte files (each still a file name,
/// a directory entry and an inode).
const STORAGE_MAX_KEYS: usize = 64;
/// Bytes `storage::set` may write across one hook call: fuel bounds a
/// mod's CPU time per call, not the time a synchronous disk write takes, so
/// a cheap-in-fuel loop replacing one key with large payloads needs its own
/// cap, separate from the on-disk quota it would otherwise stay under.
const STORAGE_WRITE_BUDGET: u64 = 1 << 20;

/// What mods may read of the game, copied once per tick by the game.
#[derive(Clone, Debug, Default)]
pub struct Snapshot {
    pub player: Option<Player>,
    pub clock: Option<Clock>,
    /// The screen in GUI pixels (capability `render`'s `gui-size`).
    pub gui_size: (f32, f32),
    /// The main hand's stack (capability `input`'s `held`).
    pub held: Option<HeldItem>,
    /// The player's stacks: slot, item id, count (`input.inventory`).
    pub inventory: Arc<[(u32, String, u32)]>,
    /// The game's frame counter: fps, min, 1% low (`render.frame-stats`).
    pub frame: (u32, u32, u32),
    /// Pictures shown per drawn frame by frame generation, 0 when off
    /// (`render.frame-generation-pictures`).
    pub pictures: u32,
    /// The movement and click mappings `input.mapping` answers for:
    /// (mapping, the bound key's label, held).
    pub mappings: Vec<(&'static str, String, bool)>,
    /// Attack and use clicks in the last second.
    pub cps: (u32, u32),
    /// The HUD font's advance per character from U+0000
    /// (`render.text-width`); empty: 6 each.
    pub font_widths: Arc<[f32]>,
    /// The players on the server, for server mods.
    pub players: Vec<ServerPlayer>,
    /// The first block along the player's view within [`RAYCAST_MAX`] and
    /// its distance from the eye, for `game.raycast`; the game works it out
    /// only while a mod calls it ([`Mods::wants_raycast`]).
    pub view_hit: Option<(f32, Hit)>,
    /// The entities around the player as this frame draws them, nearest
    /// first, for `game.entities`; gathered only while a mod calls it
    /// ([`Mods::wants_entities`]).
    pub entities: Arc<[ModEntity]>,
    /// F3+B is on (`game.hitboxes-shown`).
    pub hitboxes_shown: bool,
    /// Every item and recipe, for capability `recipes`; the game makes them
    /// once, and only while a mod reads them ([`Mods::wants_recipes`]).
    pub recipes: Option<Arc<Recipes>>,
    /// The `book-id`s of the recipes the player's book holds.
    pub known_recipes: Arc<[i32]>,
    /// The open screen takes recipes (`recipes.place`).
    pub placing: bool,
    /// The player is in creative mode (`recipes.give`).
    pub creative: bool,
    /// What the game shows (`input.current-screen`): 0 playing, 1 the player's
    /// inventory, 2 another screen.
    pub screen: u8,
    /// The player's status effects (`game.effects`).
    pub effects: Arc<[ModEffect]>,
    /// The player's stacks with their wear (`game.stacks`).
    pub stacks: Arc<[ModStack]>,
    /// The selected hotbar slot (`game.selected-slot`).
    pub selected: u32,
    /// The player's bars and movement (`game.status`).
    pub status: Option<ModStatus>,
    /// The camera (`game.camera`).
    pub camera: Option<ModCamera>,
    /// The world (`game.world-info`).
    pub world: Option<ModWorldInfo>,
    /// The player list (`game.tab-list`); filled only while a running mod
    /// calls it ([`Mods::wants_tab_list`]).
    pub tab_list: Arc<[ModTabEntry]>,
    /// What the game would paste (`input.clipboard`); read only while a
    /// running mod calls it ([`Mods::wants_clipboard`]).
    pub clipboard: Arc<str>,
    /// The game's options as `options.txt` writes them (`settings`); the game
    /// fills them only while a running mod has capability `settings`
    /// ([`Mods::wants_settings`]).
    pub options: Arc<[(String, String)]>,
    /// The cursor in GUI pixels while a screen is open (`input.cursor`).
    pub cursor: Option<(f32, f32)>,
    /// The mobs near the players (`entities.nearby`); the server fills them
    /// only while a running server mod has capability `entities`
    /// ([`Mods::wants_mobs`]).
    pub mobs: Arc<[ServerEntity]>,
    /// What each player carries (`items`); filled while a running server mod
    /// has capability `items` ([`Mods::wants_carried`]).
    pub carried: Arc<[Carried]>,
    /// Stack sizes other than 64, by item (`items.give`'s room).
    pub stack_sizes: Arc<std::collections::HashMap<String, u32>>,
}

/// The plain items one player carries, as `items` reads them.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Carried {
    /// The player's UUID.
    pub player: String,
    /// Items in plain stacks and how many of each in all.
    pub counts: Vec<(String, u32)>,
    /// How many more of an item the stacks it already fills have room for.
    pub room: Vec<(String, u32)>,
    /// Empty slots among the 36.
    pub empty: u32,
}

/// Capability `recipes`'s tables: `items` in the registry's order, which
/// each [`RecipeStack::item`] indexes.
#[derive(Clone, Debug, Default)]
pub struct Recipes {
    pub items: Vec<RecipeItem>,
    pub recipes: Vec<Recipe>,
}

/// Which mods a game starts: the window's game the client mods, the game
/// simulating the world the server mods, single player in the frame both.
#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Runs {
    Client,
    Server,
    Both,
}
impl Runs {
    fn starts(self, side: Side) -> bool {
        match self {
            Runs::Both => true,
            Runs::Client => side != Side::Server,
            Runs::Server => side == Side::Server,
        }
    }
}

/// What mods asked the game to show since the last [`Mods::drain`].
#[derive(Clone, Debug, PartialEq)]
pub enum Output {
    /// `chat.show`: a line after the mod's name.
    Chat { name: String, text: String },
    /// A mod command's feedback, red when `error`.
    Feedback { text: String, error: bool },
    /// `command.run`: a vanilla command line, without its slash, to run as
    /// the player.
    Command { line: String },
    /// `command.run-quiet`: vanilla command lines to run as the player with
    /// nothing in the chat (`horizon_protocol::quiet` on a server).
    QuietCommands { mod_id: String, lines: Vec<String> },
    /// The mod was turned off: it trapped, overran or failed to start.
    Stopped { name: String, reason: String },
    /// `players.tell`: a line after the mod's name, to the player with this id.
    Tell {
        name: String,
        player: String,
        text: String,
    },
    /// `players.broadcast`: a line after the mod's name, to every player.
    Broadcast { name: String, text: String },
    /// A server mod command's feedback, to the player who typed it.
    Reply {
        player: String,
        text: String,
        error: bool,
    },
    /// `world.set-blocks`: changes to make in `dimension`, in order, each
    /// state checked by the [`WorldView`] lent for the call.
    SetBlocks {
        name: String,
        dimension: String,
        blocks: Vec<BlockChange>,
    },
    /// `server-commands.run`: a vanilla command for the server to run, quietly,
    /// as the player with this UUID and operator `level`.
    ServerCommand {
        mod_id: String,
        player: String,
        level: u8,
        line: String,
    },
    /// `items.take`: up to `count` of `item` from the player with this UUID.
    TakeItems {
        mod_id: String,
        player: String,
        item: String,
        count: u32,
    },
    /// `items.give`: up to `count` of `item` to the player with this UUID.
    GiveItems {
        mod_id: String,
        player: String,
        item: String,
        count: u32,
    },
    /// `menus.open`: a chest menu for the player with this UUID.
    MenuOpen {
        mod_id: String,
        player: String,
        title: String,
        rows: u8,
        slots: Vec<Option<MenuStack>>,
    },
    /// `menus.set-items`: what the player's open menu of the mod shows.
    MenuSet {
        mod_id: String,
        player: String,
        slots: Vec<Option<MenuStack>>,
    },
    /// `menus.close`: the player's menu of the mod.
    MenuClose { mod_id: String, player: String },
    /// `ui.open-screen`: the mod's entry in `entries()`; what it shows is
    /// [`Mods::screen`].
    OpenScreen { owner: usize },
    /// `ui.close-screen`: the mod closed its own screen (no `closed` back).
    CloseScreen { owner: usize },
    /// `render.shake`: strength 0 to 1, fading out over `seconds` (≤ 10).
    Shake { strength: f32, seconds: f32 },
    /// `render.set-perspective`: the camera's view, as F5 cycles it.
    Perspective(RenderPerspective),
    /// `recipes.place`: the recipe book's click on this display id, all of
    /// it when `all`.
    PlaceRecipe { book_id: i32, all: bool },
    /// `recipes.give`: a stack for a creative player.
    Give {
        item: String,
        count: u32,
        components: String,
    },
    /// `input.swap-offhand`: inventory slot 0 to 35 with the off hand.
    SwapOffhand { slot: u32 },
    /// `input.open-inventory`: the player's inventory screen.
    OpenInventory,
    /// `input.close-inventory`: closes the player's inventory screen.
    CloseInventory,
    /// `input.select-hotbar`: hotbar slot 0 to 8.
    SelectHotbar { slot: u32 },
    /// `input.swap-hands`: the swap-hands key (F).
    SwapHands,
    /// `input.aim`: the view's yaw and pitch in degrees.
    Aim { yaw: f32, pitch: f32 },
    /// `input.attack`: one click of the attack button.
    Attack,
    /// `chat.send`: what the player says, as typed.
    Say(String),
    /// `input.press`: a movement mapping held or let go.
    Press { mapping: &'static str, down: bool },
    /// `input.use-item`: one click of the use button.
    UseItem,
    /// `input.drop-item`: Q, or Ctrl+Q with `all`.
    DropItem { all: bool },
    /// `input.set-clipboard`.
    Copy(String),
    /// `input.screenshot`: F2.
    Screenshot,
}

/// The movement mappings `input.press` holds.
pub const PRESSABLE: [&str; 7] = [
    "key.forward",
    "key.left",
    "key.back",
    "key.right",
    "key.jump",
    "key.sneak",
    "key.sprint",
];

/// The game's world as capability `world` reads it during a call: the
/// game lends one with [`Mods::lend_world`] and takes it back after.
pub trait WorldView: std::any::Any + Send {
    /// The block state at a position, `minecraft:oak_log[axis=y]`; `None`
    /// where no chunk of that dimension is loaded.
    fn block(&self, dimension: &str, x: i32, y: i32, z: i32) -> Option<String>;
    /// The biome at a position, `minecraft:plains`; `None` as for blocks.
    fn biome(&self, dimension: &str, x: i32, y: i32, z: i32) -> Option<String>;
    /// Whether `dimension` is one the server has.
    fn has_dimension(&self, dimension: &str) -> bool;
    /// `Err` (why) for a state string that names no block state.
    fn check_state(&self, state: &str) -> Result<(), String>;
}

/// The view lent for the current calls, shared by every mod's store.
type WorldSlot = Arc<Mutex<Option<Box<dyn WorldView>>>>;

/// A mod's text panel, drawn every frame until it changes.
#[derive(Clone, Debug)]
pub struct Panel {
    pub corner: Corner,
    pub lines: Vec<Line>,
}

#[derive(Clone, Debug, PartialEq)]
pub enum Status {
    /// Installed and turned off by the player.
    Off,
    Running,
    /// Turned on, and run by another game: a server mod in the window while
    /// the world runs on its server thread.
    Elsewhere,
    /// Could not load or start, or stopped while running.
    Failed(String),
}

/// One installed mod, for the Mods page.
pub struct Entry {
    pub path: PathBuf,
    /// None when the manifest could not be read (`status` says why).
    pub manifest: Option<Manifest>,
    pub status: Status,
    /// The mod's average time per call of its busiest hook.
    pub cost: Duration,
    run: Option<Running>,
    modified: Option<SystemTime>,
}
impl Entry {
    /// The running mod has a settings page (capability `ui` set widgets
    /// with `ui.set-settings`, or `input` registered keys the player may
    /// bind there): its row in Options > Mods gains a button.
    pub fn has_ui_settings(&self) -> bool {
        self.run.as_ref().is_some_and(|r| {
            let d = r.store.data();
            !d.ui.settings.is_empty()
        })
    }
}

struct Running {
    store: Store<State>,
    /// The mod's `ui-events` export; none for a mod built before `ui`, or a
    /// server mod.
    ui: Option<UiHost>,
    hooks: Hooks,
    /// A server mod's `server-events-v2` export; none for one built before
    /// it.
    v2: Option<ServerHostV2>,
    /// It imports `game.raycast`.
    raycasts: bool,
    /// It imports `game.entities`.
    entities: bool,
    /// It imports `game.tab-list`.
    tab_list: bool,
    /// It imports `input.clipboard`.
    clipboard: bool,
    /// It imports `game.block`.
    blocks: bool,
    /// It imports capability `recipes`.
    reads_recipes: bool,
    /// It imports `entities.nearby`.
    mobs: bool,
    /// It imports capability `items`.
    items: bool,
}

/// A running mod's exports and the hooks its `init` asked for.
enum Hooks {
    Client(HorizonMod, Registration),
    Server(HorizonServerMod, ServerRegistration),
}
impl Hooks {
    fn client(&self) -> Option<&Registration> {
        match self {
            Hooks::Client(_, r) => Some(r),
            Hooks::Server(..) => None,
        }
    }
    fn server(&self) -> Option<&ServerRegistration> {
        match self {
            Hooks::Server(_, r) => Some(r),
            Hooks::Client(..) => None,
        }
    }
    fn commands(&self) -> Vec<&str> {
        match self {
            Hooks::Client(_, r) => r.commands.iter().map(String::as_str).collect(),
            Hooks::Server(_, r) => r.commands.iter().map(|c| c.name.as_str()).collect(),
        }
    }
}

/// What capability `ui` pushed since the hooks last ran.
#[derive(Default)]
struct UiState {
    /// The screen `ui.open-screen` last pushed, until `ui.close-screen`.
    screen: Option<UiScreen>,
    /// The widgets `ui.set-settings` last pushed (the mod's page in
    /// Options > Mods).
    settings: Vec<UiWidget>,
    /// The widgets Shift + click resets (`ui.set-resets`).
    resets: Vec<u32>,
    /// `ui.set-settings-see-through`: the settings page shows the world as it is.
    see_through: bool,
    /// The calls since the last hook ended, for [`Output`].
    open: bool,
    close: bool,
}

/// Capability `ui`'s panel beside container screens (`browser`).
#[derive(Default)]
struct BrowserState {
    items: Vec<BrowserStack>,
    /// Which `set-items` or `set-recipes` call the panel is from, unique
    /// across mods and reloads, so the game converts them once.
    version: u64,
    /// `set-recipes`' title and recipes, shown instead of the items.
    recipes: Option<RecipePage>,
    events: std::collections::VecDeque<BrowserEvent>,
}
/// What `browser.set-recipes` shows: a title, tabs (`tab` the selected
/// one) and the recipes.
#[derive(Clone, Debug)]
pub struct RecipePage {
    pub title: String,
    pub tabs: Vec<BrowserStack>,
    pub tab: u32,
    pub recipes: Vec<BrowserRecipe>,
}
static BROWSER_VERSION: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(1);
/// Items a panel may hold, and events kept for `browser.poll`.
const BROWSER_ITEMS: usize = 8192;
/// `recipes.place` and `give` calls a hook call may make.
const RECIPE_ACTIONS: usize = 36;
/// Recipes `set-recipes` may show, slots in one, and stacks a slot cycles.
const BROWSER_RECIPES: usize = 256;
const RECIPE_SLOTS: usize = 9;
const RECIPE_TABS: usize = 16;
const SLOT_STACKS: usize = 64;
const BROWSER_EVENTS: usize = 256;
impl BrowserState {
    fn push(&mut self, event: BrowserEvent) {
        if self.events.len() == BROWSER_EVENTS {
            self.events.pop_front();
        }
        self.events.push_back(event);
    }
}

struct State {
    name: String,
    id: String,
    snapshot: Arc<Snapshot>,
    out: Vec<Output>,
    panel: Option<Panel>,
    ui: UiState,
    /// Capability `render`'s HUD shapes, drawn until replaced.
    shapes: Vec<Shape>,
    hud_scale: f32,
    hud_always: bool,
    hud_drag: Option<RenderRect>,
    /// `render.set-world-shapes`: (depth-tested, on top).
    world_shapes: (Vec<WorldShape>, Vec<WorldShape>),
    /// `render.hide-hitboxes`.
    hide_hitboxes: bool,
    title_button: Option<String>,
    video_button: Option<String>,
    cape: Option<String>,
    models: BTreeMap<u32, ModModel>,
    next_model: u32,
    drag: Option<(f32, f32, bool)>,
    /// Capability `render`'s corner panel.
    corner: Option<CornerPanel>,
    /// Capability `render`'s zoom, when the mod zooms.
    zoom: Option<ModZoom>,
    /// Capability `render`'s third-person camera offset, when the mod sets one.
    camera_offset: Option<ModCameraOffset>,
    /// Capability `render`'s minimap, when the mod shows one.
    minimap: Option<ModMinimap>,
    /// Capability `render`'s far terrain, when the mod draws one.
    far_terrain: Option<ModFarTerrain>,
    /// Capability `render`'s upscaler, when the mod runs one.
    upscaler: Option<ModUpscaler>,
    input: InputState,
    browser: BrowserState,
    /// Capability `storage`'s folder; made on first `set`.
    data_dir: PathBuf,
    /// Bytes `storage::set` may still write before this hook call ends
    /// (reset per call in [`Mods::call`]): fuel bounds a mod's CPU time but
    /// not disk I/O time, so a loop of small-fuel, large-payload `set`s
    /// needs its own budget.
    storage_budget: u64,
    /// Option changes and sounds queued in this hook call (`settings`, `sound`),
    /// and a server mod's commands, items and menus.
    queued: u32,
    /// What `items` has taken and given in this hook call, by player: the
    /// next calls see it.
    pantry: Vec<Carried>,
    limits: StoreLimits,
    world: WorldSlot,
}

/// The installed mods and the engine running them. `Mods::default()` is
/// the state with none: no engine, and every hook a no-op.
#[derive(Default)]
pub struct Mods {
    engine: Option<(Engine, Linker<State>)>,
    entries: Vec<Entry>,
    snapshot: Arc<Snapshot>,
    out: Vec<Output>,
    world: WorldSlot,
    /// Moves on whenever a mod starts or stops: the game resends the server
    /// mods' commands to players when it changes.
    generation: u64,
}

impl Mods {
    /// Changes whenever the running mods (so their commands) change.
    pub fn generation(&self) -> u64 {
        self.generation
    }
    /// Whether a running mod may use capability `world`: only then is a
    /// view worth lending.
    pub fn wants_world(&self) -> bool {
        self.entries.iter().any(|e| {
            e.status == Status::Running
                && e.manifest
                    .as_ref()
                    .is_some_and(|m| m.capabilities.contains(&crate::Capability::World))
        })
    }
    /// Lends the game's world to capability `world` for the calls until
    /// [`Mods::take_world`]; with none lent, `get-block` finds nothing and
    /// `set-blocks` checks only its count.
    pub fn lend_world(&mut self, view: Box<dyn WorldView>) {
        if let Ok(mut slot) = self.world.lock() {
            *slot = Some(view);
        }
    }
    /// The view [`Mods::lend_world`] lent, back to the game.
    pub fn take_world(&mut self) -> Option<Box<dyn WorldView>> {
        self.world.lock().ok()?.take()
    }

    /// Reads every mod at `paths` and starts those `enabled` says are on,
    /// client and server mods alike. A command that `reserved` (vanilla's
    /// commands) or an earlier mod already uses is refused.
    pub fn load(
        paths: &[PathBuf],
        enabled: impl Fn(&str) -> bool,
        reserved: impl Fn(&str) -> bool,
    ) -> Mods {
        Mods::load_for(Runs::Both, paths, enabled, reserved)
    }
    /// [`Mods::load`], starting only the mods `runs` says this game runs; the
    /// others that are on are [`Status::Elsewhere`].
    pub fn load_for(
        runs: Runs,
        paths: &[PathBuf],
        enabled: impl Fn(&str) -> bool,
        reserved: impl Fn(&str) -> bool,
    ) -> Mods {
        let mut mods = Mods::default();
        for path in paths {
            let modified = modified(path);
            let mut entry = Entry {
                path: path.clone(),
                manifest: None,
                status: Status::Off,
                cost: Duration::ZERO,
                run: None,
                modified,
            };
            match Package::read(path) {
                Err(e) => entry.status = Status::Failed(e),
                Ok(package) if package.wasm.is_none() => {
                    entry.status = Status::Failed(crate::manifest::UPSTREAM.to_owned());
                }
                Ok(package) => {
                    let on = enabled(&package.manifest.id);
                    entry.manifest = Some(package.manifest.clone());
                    if on && !runs.starts(package.manifest.side) {
                        entry.status = Status::Elsewhere;
                    } else if on {
                        // Content is read before the world loads; a mod whose
                        // content is refused stays off, with the reason.
                        let content = crate::Content::read(path, &package.manifest);
                        entry.status =
                            match content.and_then(|_| mods.start(path, &package, &reserved)) {
                                Ok(run) => {
                                    entry.run = run;
                                    Status::Running
                                }
                                Err(e) => Status::Failed(e),
                            };
                    }
                }
            }
            if let (Status::Failed(reason), Some(m)) = (&entry.status, &entry.manifest) {
                log::warn!("Horizon: mod {} did not start: {reason}", m.id);
            }
            mods.entries.push(entry);
        }
        mods
    }

    fn engine(&mut self) -> Result<&(Engine, Linker<State>), String> {
        if self.engine.is_none() {
            let mut config = Config::new();
            config.wasm_component_model(true).consume_fuel(true);
            let engine = Engine::new(&config).map_err(|e| e.to_string())?;
            let mut linker = Linker::new(&engine);
            HorizonMod::add_to_linker::<State, HasSelf<State>>(&mut linker, |s| s)
                .map_err(|e| e.to_string())?;
            players::add_to_linker::<State, HasSelf<State>>(&mut linker, |s| s)
                .map_err(|e| e.to_string())?;
            mod_world::add_to_linker::<State, HasSelf<State>>(&mut linker, |s| s)
                .map_err(|e| e.to_string())?;
            server_commands::add_to_linker::<State, HasSelf<State>>(&mut linker, |s| s)
                .map_err(|e| e.to_string())?;
            mod_entities::add_to_linker::<State, HasSelf<State>>(&mut linker, |s| s)
                .map_err(|e| e.to_string())?;
            mod_items::add_to_linker::<State, HasSelf<State>>(&mut linker, |s| s)
                .map_err(|e| e.to_string())?;
            mod_menus::add_to_linker::<State, HasSelf<State>>(&mut linker, |s| s)
                .map_err(|e| e.to_string())?;
            UiHost::add_to_linker::<State, HasSelf<State>>(&mut linker, |s| s)
                .map_err(|e| e.to_string())?;
            RenderHost::add_to_linker::<State, HasSelf<State>>(&mut linker, |s| s)
                .map_err(|e| e.to_string())?;
            RecipesHost::add_to_linker::<State, HasSelf<State>>(&mut linker, |s| s)
                .map_err(|e| e.to_string())?;
            self.engine = Some((engine, linker));
        }
        Ok(self.engine.as_ref().expect("made above"))
    }

    /// Starts a mod's code; `Ok(None)` for a content-only mod, which has
    /// nothing to run (the game reads its content before the world loads).
    /// `path` is the mod's own `.hmod` or folder, for capability `storage`'s
    /// per-mod directory.
    fn start(
        &mut self,
        path: &Path,
        package: &Package,
        reserved: &dyn Fn(&str) -> bool,
    ) -> Result<Option<Running>, String> {
        let m = &package.manifest;
        let Some(wasm) = &package.wasm else {
            return Ok(None);
        };
        // Two running mods with the same id would share one `data_dir`
        // (capability `storage`): the first loaded keeps the id.
        if self
            .entries
            .iter()
            .any(|e| e.run.is_some() && e.manifest.as_ref().is_some_and(|other| other.id == m.id))
        {
            return Err(format!("another running mod already uses id {}", m.id));
        }
        let server = m.side == Side::Server;
        let taken: Vec<String> = self
            .entries
            .iter()
            .filter_map(|e| e.run.as_ref())
            .filter(|r| r.hooks.server().is_some() == server)
            .flat_map(|r| r.hooks.commands())
            .map(str::to_owned)
            .collect();
        let snapshot = self.snapshot.clone();
        let world = self.world.clone();
        let (engine, linker) = self.engine()?;
        let component =
            Component::new(engine, wasm).map_err(|e| format!("not a component: {e}"))?;
        let ty = component.component_type();
        let imports: Vec<String> = ty
            .imports(engine)
            .map(|(name, _)| name.to_string())
            .collect();
        m.check_imports(imports.iter().map(String::as_str))?;
        // A function this Horizon doesn't have: say so, not wasmtime's linking error.
        let functions = crate::api_level::imports(wasm)?;
        let (level, function) = crate::api_level::needed(functions.iter().map(String::as_str));
        if let Some(why) = crate::api_level::too_new(level, function) {
            return Err(why);
        }
        // A launcher's own mod (in a folder named `.builtin`) keeps its data with the others:
        // in `POJARUSH_MODS_DIR` when the launcher says where, else beside that folder.
        let folder = path.parent().unwrap_or(Path::new("."));
        let folder: PathBuf = match folder.file_name() {
            Some(n) if n == ".builtin" => std::env::var_os("POJARUSH_MODS_DIR")
                .filter(|v| !v.is_empty())
                .map_or_else(
                    || folder.parent().unwrap_or(folder).to_path_buf(),
                    PathBuf::from,
                ),
            _ => folder.to_path_buf(),
        };
        // Pojarush keeps every mod's data in its private storage, out of the game folder.
        let data_dir = std::env::var_os("POJARUSH_MOD_DATA_DIR")
            .filter(|v| !v.is_empty())
            .map_or_else(|| folder.join(crate::manifest::STORAGE_DIR), PathBuf::from)
            .join(&m.id);
        let state = State {
            name: m.name.clone(),
            id: m.id.clone(),
            snapshot,
            out: Vec::new(),
            panel: None,
            ui: UiState::default(),
            shapes: Vec::new(),
            hud_scale: 1.0,
            hud_always: false,
            hud_drag: None,
            world_shapes: (Vec::new(), Vec::new()),
            hide_hitboxes: false,
            title_button: None,
            video_button: None,
            models: BTreeMap::new(),
            cape: None,
            next_model: 1,
            drag: None,
            corner: None,
            zoom: None,
            camera_offset: None,
            minimap: None,
            far_terrain: None,
            upscaler: None,
            input: InputState::default(),
            browser: BrowserState::default(),
            data_dir,
            storage_budget: STORAGE_WRITE_BUDGET,
            queued: 0,
            pantry: Vec::new(),
            limits: StoreLimitsBuilder::new()
                .memory_size(MEMORY)
                .instances(16)
                .build(),
            world,
        };
        let mut store = Store::new(engine, state);
        store.limiter(|s| &mut s.limits);
        store.set_fuel(FUEL_INIT).map_err(|e| e.to_string())?;
        let instance = linker
            .instantiate(&mut store, &component)
            .map_err(|e| reason(&e))?;
        let (mut hooks, ui) = if server {
            let exports = HorizonServerMod::new(&mut store, &instance).map_err(|e| reason(&e))?;
            let r = exports
                .horizon_mods_server_events()
                .call_init(&mut store)
                .map_err(|e| reason(&e))??;
            (Hooks::Server(exports, r), None)
        } else {
            let exports = HorizonMod::new(&mut store, &instance).map_err(|e| reason(&e))?;
            // `ui-events` is a mod built since `ui`'s; older mods have no export
            // and stay callable through `events` alone.
            let ui = UiHost::new(&mut store, &instance).ok();
            let r = exports
                .horizon_mods_events()
                .call_init(&mut store)
                .map_err(|e| reason(&e))??;
            (Hooks::Client(exports, r), ui)
        };
        let free = |c: &str| {
            let free = !reserved(c) && !taken.iter().any(|t| t == c);
            if !free {
                log::warn!("Horizon: mod {} cannot take /{c}: already a command", m.id);
            }
            free
        };
        match &mut hooks {
            Hooks::Client(_, r) => r.commands.retain(|c| free(c)),
            Hooks::Server(_, r) => {
                r.commands.retain(|c| free(&c.name));
                for c in &mut r.commands {
                    if let Err(e) = check_arguments(&c.arguments) {
                        log::warn!(
                            "Horizon: mod {}'s /{}: {e}; it takes free text",
                            m.id,
                            c.name
                        );
                        c.arguments.clear();
                    }
                }
            }
        }
        self.generation += 1;
        self.out.append(&mut store.data_mut().out);
        let v2 = if server {
            ServerHostV2::new(&mut store, &instance).ok()
        } else {
            None
        };
        let mods_mobs = functions.iter().any(|f| f == "entities.nearby");
        let mods_items = functions.iter().any(|f| f.starts_with("items."));
        Ok(Some(Running {
            store,
            ui,
            hooks,
            v2,
            mobs: mods_mobs,
            items: mods_items,
            raycasts: functions.iter().any(|f| f == "game.raycast"),
            entities: functions.iter().any(|f| f == "game.entities"),
            tab_list: functions.iter().any(|f| f == "game.tab-list"),
            clipboard: functions.iter().any(|f| f == "input.clipboard"),
            blocks: functions.iter().any(|f| f == "game.block"),
            reads_recipes: functions.iter().any(|f| f.starts_with("recipes.")),
        }))
    }

    /// True when at least one mod runs: the game skips its mod work otherwise.
    pub fn is_running(&self) -> bool {
        self.entries.iter().any(|e| e.run.is_some())
    }
    /// True when a server mod runs: the server skips its mod work otherwise.
    pub fn runs_server(&self) -> bool {
        self.entries
            .iter()
            .any(|e| e.run.as_ref().is_some_and(|r| r.hooks.server().is_some()))
    }
    pub fn entries(&self) -> &[Entry] {
        &self.entries
    }
    /// Shares the installed mods with `ui.mods`.
    pub fn publish_directory(&self) {
        let mods = self
            .entries
            .iter()
            .filter_map(|e| {
                let m = e.manifest.as_ref()?;
                Some(UiModInfo {
                    id: m.id.clone(),
                    name: m.name.clone(),
                    version: m.version.clone(),
                    description: m.description.clone(),
                    authors: m.authors.clone(),
                    minecraft: m.minecraft.clone(),
                    api: m.api.clone(),
                    license: m.license.clone(),
                    homepage: m.contact.homepage.clone(),
                    sources: m.contact.sources.clone(),
                    issues: m.contact.issues.clone(),
                    icon: m.icon.clone(),
                    running: e.run.is_some(),
                    has_settings: e.has_ui_settings(),
                })
            })
            .collect();
        if let Ok(mut d) = DIRECTORY.lock() {
            d.mods = mods;
        }
    }
    /// What mods read until the next snapshot.
    pub fn set_snapshot(&mut self, snapshot: Snapshot) {
        self.snapshot = Arc::new(snapshot);
    }

    /// Calls `f` on every running mod whose hooks `wants`, with `fuel`.
    fn each(
        &mut self,
        fuel: u64,
        wants: impl Fn(&Hooks) -> bool,
        mut f: impl FnMut(&mut Running) -> wasmtime::Result<()>,
    ) {
        for i in 0..self.entries.len() {
            if self.entries[i]
                .run
                .as_ref()
                .is_some_and(|r| wants(&r.hooks))
            {
                self.call(i, fuel, &mut f);
            }
        }
    }
    /// [`Mods::each`] over the client mods.
    fn each_client(
        &mut self,
        fuel: u64,
        wants: impl Fn(&Registration) -> bool,
        mut f: impl FnMut(&ClientEvents, &mut Store<State>) -> wasmtime::Result<()>,
    ) {
        self.each(
            fuel,
            |h| h.client().is_some_and(&wants),
            |run| match &run.hooks {
                Hooks::Client(m, _) => f(m.horizon_mods_events(), &mut run.store),
                Hooks::Server(..) => Ok(()),
            },
        );
    }
    /// [`Mods::each`] over the server mods.
    fn each_server(
        &mut self,
        fuel: u64,
        wants: impl Fn(&ServerRegistration) -> bool,
        mut f: impl FnMut(&ServerEvents, &mut Store<State>) -> wasmtime::Result<()>,
    ) {
        self.each(
            fuel,
            |h| h.server().is_some_and(&wants),
            |run| match &run.hooks {
                Hooks::Server(m, _) => f(m.horizon_mods_server_events(), &mut run.store),
                Hooks::Client(..) => Ok(()),
            },
        );
    }

    /// One call into mod `i`; a trap or an overrun turns the mod off.
    fn call<R>(
        &mut self,
        i: usize,
        fuel: u64,
        f: impl FnOnce(&mut Running) -> wasmtime::Result<R>,
    ) -> Option<R> {
        let entry = &mut self.entries[i];
        let run = entry.run.as_mut()?;
        run.store.data_mut().snapshot = self.snapshot.clone();
        run.store.data_mut().storage_budget = STORAGE_WRITE_BUDGET;
        run.store.data_mut().queued = 0;
        run.store.data_mut().pantry.clear();
        let started = Instant::now();
        let result = run.store.set_fuel(fuel).and_then(|()| f(run));
        // An average over about the last 64 calls.
        entry.cost = (entry.cost * 63 + started.elapsed()) / 64;
        let data = run.store.data_mut();
        let (open, close) = (
            std::mem::take(&mut data.ui.open),
            std::mem::take(&mut data.ui.close),
        );
        self.out.append(&mut data.out);
        if open {
            self.out.push(Output::OpenScreen { owner: i });
        }
        if close {
            self.out.push(Output::CloseScreen { owner: i });
        }
        match result {
            Ok(r) => Some(r),
            Err(e) => {
                let reason = reason(&e);
                log::warn!("Horizon: mod {} stopped: {reason}", run.store.data().id);
                let name = run.store.data().name.clone();
                self.out.push(Output::Stopped {
                    name,
                    reason: reason.clone(),
                });
                entry.status = Status::Failed(reason);
                entry.run = None;
                self.generation += 1;
                None
            }
        }
    }

    /// A game tick.
    pub fn tick(&mut self, tick: u64) {
        self.each_client(FUEL_TICK, |h| h.tick, |m, s| m.call_tick(s, tick));
    }
    /// A rendered frame, `seconds` after the last.
    pub fn frame(&mut self, seconds: f32) {
        self.each_client(FUEL_FRAME, |h| h.frame, |m, s| m.call_frame(s, seconds));
    }
    /// A chat line the player received, as plain text.
    pub fn chat(&mut self, text: &str) {
        self.each_client(FUEL_EVENT, |h| h.chat, |m, s| m.call_chat(s, text));
    }
    /// Whether a running client mod owns `/name`.
    pub fn has_command(&self, name: &str) -> bool {
        self.command_owner(false, name).is_some()
    }
    fn command_owner(&self, server: bool, name: &str) -> Option<usize> {
        self.entries.iter().position(|e| {
            e.run.as_ref().is_some_and(|r| {
                r.hooks.server().is_some() == server && r.hooks.commands().contains(&name)
            })
        })
    }
    /// Runs `line` (without its slash) if a client mod owns its command;
    /// false when none does.
    pub fn command(&mut self, line: &str) -> bool {
        let (name, args) = line.split_once(' ').unwrap_or((line, ""));
        let Some(i) = self.command_owner(false, name) else {
            return false;
        };
        let result = self.call(i, FUEL_EVENT, |run| match &run.hooks {
            Hooks::Client(m, _) => m
                .horizon_mods_events()
                .call_command(&mut run.store, name, args),
            Hooks::Server(..) => Ok(Ok(None)),
        });
        match result {
            Some(Ok(Some(text))) => self.out.push(Output::Feedback { text, error: false }),
            Some(Err(text)) => self.out.push(Output::Feedback { text, error: true }),
            Some(Ok(None)) | None => {}
        }
        true
    }
    /// The commands running client mods own, for suggestions.
    pub fn commands(&self) -> impl Iterator<Item = &str> {
        self.owned_commands(false)
    }
    fn owned_commands(&self, server: bool) -> impl Iterator<Item = &str> {
        self.entries
            .iter()
            .filter_map(|e| e.run.as_ref())
            .filter(move |r| r.hooks.server().is_some() == server)
            .flat_map(|r| r.hooks.commands())
    }

    /// A server tick.
    pub fn server_tick(&mut self, tick: u64) {
        self.each_server(FUEL_TICK, |h| h.tick, |m, s| m.call_tick(s, tick));
    }
    /// `player` joined the server (they are in the snapshot's players).
    pub fn player_joined(&mut self, player: &ServerPlayer) {
        self.each_server(
            FUEL_EVENT,
            |h| h.joins,
            |m, s| m.call_player_joined(s, player),
        );
    }
    /// `player` left the server (they are no longer in the snapshot's players).
    pub fn player_left(&mut self, player: &ServerPlayer) {
        self.each_server(
            FUEL_EVENT,
            |h| h.joins,
            |m, s| m.call_player_left(s, player),
        );
    }
    /// A chat message `player` sent, as plain text.
    pub fn player_chat(&mut self, player: &ServerPlayer, text: &str) {
        self.each_server(FUEL_EVENT, |h| h.chat, |m, s| m.call_chat(s, player, text));
    }
    /// `player` broke `state` at `pos`.
    pub fn block_broken(&mut self, player: &ServerPlayer, pos: BlockPos, state: &str) {
        self.each_server(
            FUEL_EVENT,
            |h| h.blocks,
            |m, s| m.call_block_broken(s, player, pos, state),
        );
    }
    /// `player` placed `state` at `pos`.
    pub fn block_placed(&mut self, player: &ServerPlayer, pos: BlockPos, state: &str) {
        self.each_server(
            FUEL_EVENT,
            |h| h.blocks,
            |m, s| m.call_block_placed(s, player, pos, state),
        );
    }
    /// The commands running server mods own and their arguments, for the
    /// server's command tree.
    pub fn server_commands(&self) -> impl Iterator<Item = &ServerCommand> {
        self.entries
            .iter()
            .filter_map(|e| e.run.as_ref()?.hooks.server())
            .flat_map(|r| r.commands.iter())
    }
    /// Runs `line` (without its slash), typed by `player`, if a server mod
    /// owns its command; its feedback is an [`Output::Reply`]. False when
    /// none does.
    pub fn server_command(&mut self, player: &ServerPlayer, line: &str) -> bool {
        let (name, args) = line.split_once(' ').unwrap_or((line, ""));
        let Some(i) = self.command_owner(true, name) else {
            return false;
        };
        let reply = |text, error| Output::Reply {
            player: player.id.clone(),
            text,
            error,
        };
        let arguments = self.entries[i]
            .run
            .as_ref()
            .and_then(|r| r.hooks.server())
            .and_then(|r| r.commands.iter().find(|c| c.name == name))
            .map(|c| c.arguments.as_slice())
            .unwrap_or_default();
        let values = match crate::commands::parse(arguments, args, player, &self.snapshot.players) {
            Ok(values) => values,
            Err(e) => {
                self.out.push(reply(e, true));
                return true;
            }
        };
        let result = self.call(i, FUEL_EVENT, |run| match &run.hooks {
            Hooks::Server(m, _) => m.horizon_mods_server_events().call_command(
                &mut run.store,
                player,
                name,
                args,
                &values,
            ),
            Hooks::Client(..) => Ok(Ok(None)),
        });
        match result {
            Some(Ok(Some(text))) => self.out.push(reply(text, false)),
            Some(Err(text)) => self.out.push(reply(text, true)),
            Some(Ok(None)) | None => {}
        }
        true
    }
    /// The running mods' HUD panels.
    pub fn panels(&self) -> impl Iterator<Item = &Panel> {
        self.entries
            .iter()
            .filter_map(|e| e.run.as_ref()?.store.data().panel.as_ref())
    }
    /// The running mods' corner panels (capability `render`), in load order.
    pub fn corner_panels(&self) -> impl Iterator<Item = &CornerPanel> {
        self.entries
            .iter()
            .filter_map(|e| e.run.as_ref()?.store.data().corner.as_ref())
    }
    /// Some running mod calls `game.raycast`: the snapshot needs a
    /// [`Snapshot::view_hit`].
    pub fn wants_raycast(&self) -> bool {
        self.entries
            .iter()
            .any(|e| e.run.as_ref().is_some_and(|r| r.raycasts))
    }
    /// Some running mod calls `game.tab-list`: the snapshot needs
    /// [`Snapshot::tab_list`].
    pub fn wants_tab_list(&self) -> bool {
        self.entries.iter().any(|e| e.run.as_ref().is_some_and(|r| r.tab_list))
    }
    /// Some running mod calls `input.clipboard`: the snapshot needs
    /// [`Snapshot::clipboard`].
    pub fn wants_clipboard(&self) -> bool {
        self.entries.iter().any(|e| e.run.as_ref().is_some_and(|r| r.clipboard))
    }
    /// Some running mod calls `game.block`: its calls need the client's
    /// chunks lent ([`Mods::lend_world`]).
    pub fn wants_blocks(&self) -> bool {
        self.entries.iter().any(|e| e.run.as_ref().is_some_and(|r| r.blocks))
    }
    /// Some running mod calls `game.entities`: the snapshot needs
    /// [`Snapshot::entities`].
    pub fn wants_entities(&self) -> bool {
        self.entries
            .iter()
            .any(|e| e.run.as_ref().is_some_and(|r| r.entities))
    }
    /// The running mods' world shapes (`render.set-world-shapes`).
    pub fn world_shapes(&self) -> impl Iterator<Item = &(Vec<WorldShape>, Vec<WorldShape>)> {
        self.entries.iter().filter_map(|e| Some(&e.run.as_ref()?.store.data().world_shapes))
    }
    /// A running mod draws the hitboxes itself (`render.hide-hitboxes`).
    pub fn hides_hitboxes(&self) -> bool {
        self.entries
            .iter()
            .any(|e| e.run.as_ref().is_some_and(|r| r.store.data().hide_hitboxes))
    }
    /// The panel beside container screens (`browser.set-items`): the first
    /// running mod with items or recipes, its index, the panel's version and
    /// the items.
    pub fn browser_items(&self) -> Option<(usize, u64, &[BrowserStack])> {
        self.entries.iter().enumerate().find_map(|(i, e)| {
            let b = &e.run.as_ref()?.store.data().browser;
            (!b.items.is_empty() || b.recipes.is_some()).then_some((
                i,
                b.version,
                b.items.as_slice(),
            ))
        })
    }
    /// What mod `owner`'s panel shows instead of its items
    /// (`browser.set-recipes`).
    pub fn browser_recipes(&self, owner: usize) -> Option<&RecipePage> {
        let b = &self.entries.get(owner)?.run.as_ref()?.store.data().browser;
        b.recipes.as_ref()
    }
    /// The player did `event` on mod `owner`'s panel.
    pub fn browser_event(&mut self, owner: usize, event: BrowserEvent) {
        if let Some(run) = self.entries.get_mut(owner).and_then(|e| e.run.as_mut()) {
            run.store.data_mut().browser.push(event);
        }
    }
    /// The key `key` went down with the pointer on `stack` in a container
    /// screen: each mod with a key on it hears its own name for it.
    pub fn browser_key(&mut self, key: &str, stack: &BrowserStack) {
        for run in self.entries.iter_mut().filter_map(|e| e.run.as_mut()) {
            let data = run.store.data_mut();
            let names: Vec<String> = data
                .input
                .keys
                .iter()
                .filter(|k| k.key == key)
                .map(|k| k.name.clone())
                .collect();
            for key in names {
                data.browser.push(BrowserEvent::Key(BrowserItemKey {
                    key,
                    stack: stack.clone(),
                }));
            }
        }
    }
    /// Some running mod reads capability `recipes`: the snapshot needs
    /// [`Snapshot::recipes`] and [`Snapshot::known_recipes`].
    /// A mouse button on mod `i`'s canvas (`input.poll-pointer`).
    pub fn pointer(&mut self, i: usize, event: PointerEvent) {
        if let Some(run) = self.entries.get_mut(i).and_then(|e| e.run.as_mut()) {
            let queue = &mut run.store.data_mut().input.pointer;
            if queue.len() >= INPUT_EVENTS {
                queue.pop_front();
            }
            queue.push_back(event);
        }
    }
    /// Some running mod has capability `settings`: the game puts its options
    /// in the snapshot.
    pub fn wants_settings(&self) -> bool {
        self.entries.iter().any(|e| {
            e.run.is_some()
                && e.manifest
                    .as_ref()
                    .is_some_and(|m| m.capabilities.contains(&crate::Capability::Settings))
        })
    }
    /// Some running server mod reads the mobs (`entities.nearby`): the
    /// server gathers them for the snapshot only then.
    pub fn wants_mobs(&self) -> bool {
        self.entries
            .iter()
            .any(|e| e.run.as_ref().is_some_and(|r| r.mobs))
    }
    /// Some running server mod uses `items`: the server gathers what players
    /// carry only then.
    pub fn wants_carried(&self) -> bool {
        self.entries
            .iter()
            .any(|e| e.run.as_ref().is_some_and(|r| r.items))
    }
    /// A server mod with `server-events-v2` runs: `block-used` is worth
    /// telling.
    pub fn wants_block_uses(&self) -> bool {
        self.entries
            .iter()
            .any(|e| e.run.as_ref().is_some_and(|r| r.v2.is_some()))
    }
    /// The running server mod with this id, for the hooks only the mod that
    /// opened a menu hears.
    fn server_index(&self, mod_id: &str) -> Option<usize> {
        self.entries.iter().position(|e| {
            e.run
                .as_ref()
                .is_some_and(|r| r.hooks.server().is_some() && r.store.data().id == mod_id)
        })
    }
    /// Calls `f` on every running server mod's `server-events-v2`.
    fn each_v2(
        &mut self,
        only: Option<usize>,
        mut f: impl FnMut(
            &server_v2_bindings::exports::horizon::mods::server_events_v2::Guest,
            &mut Store<State>,
        ) -> wasmtime::Result<()>,
    ) {
        for i in 0..self.entries.len() {
            if only.is_some_and(|o| o != i) {
                continue;
            }
            if self.entries[i].run.as_ref().is_some_and(|r| r.v2.is_some()) {
                self.call(i, FUEL_EVENT, |run| match &run.v2 {
                    Some(v2) => f(v2.horizon_mods_server_events_v2(), &mut run.store),
                    None => Ok(()),
                });
            }
        }
    }
    /// `player` right-clicked the block `state` at `pos` (`face`: `up`, `down`,
    /// `north`, `south`, `west` or `east`) with the main hand holding `held`.
    pub fn block_used(
        &mut self,
        player: &ServerPlayer,
        pos: BlockPos,
        face: &str,
        state: &str,
        held: Option<&str>,
    ) {
        let (player, pos) = (
            v2_player(player),
            v2_events::BlockPos {
                x: pos.x,
                y: pos.y,
                z: pos.z,
            },
        );
        self.each_v2(None, |m, s| {
            m.call_block_used(s, &player, pos, face, state, held)
        });
    }
    /// A click on the menu `mod_id` opened for `player`.
    pub fn menu_clicked(
        &mut self,
        mod_id: &str,
        player: &ServerPlayer,
        slot: i32,
        inventory: Option<u32>,
        button: u8,
        shift: bool,
    ) {
        let only = self.server_index(mod_id);
        if only.is_some() {
            let player = v2_player(player);
            self.each_v2(only, |m, s| {
                m.call_menu_clicked(s, &player, slot, inventory, button, shift)
            });
        }
    }
    /// The menu `mod_id` opened for `player` closed.
    pub fn menu_closed(&mut self, mod_id: &str, player: &ServerPlayer) {
        let only = self.server_index(mod_id);
        if only.is_some() {
            let player = v2_player(player);
            self.each_v2(only, |m, s| m.call_menu_closed(s, &player));
        }
    }
    pub fn wants_recipes(&self) -> bool {
        self.entries
            .iter()
            .any(|e| e.run.as_ref().is_some_and(|r| r.reads_recipes))
    }
    /// Some running mod has a `frame` hook: the game refreshes the snapshot
    /// every frame for it.
    pub fn wants_frames(&self) -> bool {
        self.entries.iter().any(|e| {
            e.run
                .as_ref()
                .is_some_and(|r| r.hooks.client().is_some_and(|h| h.frame))
        })
    }
    /// Some running mod claimed items (capability `input`).
    pub fn claims_any(&self) -> bool {
        self.inputs().any(|i| !i.claimed.is_empty())
    }
    /// Some running mod claimed the item `id`.
    pub fn claims(&self, id: &str) -> bool {
        self.inputs().any(|i| i.claimed.iter().any(|c| c == id))
    }
    /// Some running mod registered a key.
    pub fn has_keys(&self) -> bool {
        self.inputs().any(|i| !i.keys.is_empty())
    }
    /// The mods' keys: (mod name, key name, label, key), for Controls.
    pub fn mod_keys(&self) -> impl Iterator<Item = (&str, &ModKey)> {
        self.entries
            .iter()
            .filter_map(|e| e.run.as_ref())
            .flat_map(|r| {
                let d = r.store.data();
                d.input.keys.iter().map(move |k| (d.name.as_str(), k))
            })
    }
    /// Mod `i`'s keys, as it registered them (with the player's choices).
    pub fn keys_of(&self, i: usize) -> &[ModKey] {
        self.entries
            .get(i)
            .and_then(|e| e.run.as_ref())
            .map_or(&[], |r| r.store.data().input.keys.as_slice())
    }
    /// The keys the player chose (`ui`'s key widget), by mod id: each
    /// running mod's `name → key`. They replace the defaults registered
    /// so far and later ones. Keys that aren't keys are skipped.
    pub fn set_bindings<'a>(&mut self, chosen: impl Fn(&str) -> Vec<(&'a str, &'a str)>) {
        for e in &mut self.entries {
            let (Some(m), Some(run)) = (&e.manifest, e.run.as_mut()) else {
                continue;
            };
            let input = &mut run.store.data_mut().input;
            input.bindings = chosen(&m.id)
                .into_iter()
                .filter(|(_, key)| key_ok(key))
                .map(|(n, k)| (n.to_owned(), k.to_owned()))
                .collect();
            let defaults: Vec<(String, String)> = input
                .keys
                .iter()
                .filter(|k| !input.bindings.iter().any(|(n, _)| *n == k.name) && k.key != k.default)
                .map(|k| (k.name.clone(), k.default.clone()))
                .collect();
            for (name, key) in input.bindings.clone().into_iter().chain(defaults) {
                input.rebind(&name, key);
            }
        }
    }
    /// The player binds mod `i`'s key `name` to `key` (`key.keyboard.x`,
    /// `key.mouse.4`, `key.keyboard.unknown` for none). False when the mod
    /// has no such key or `key` isn't one.
    pub fn rebind(&mut self, i: usize, name: &str, key: &str) -> bool {
        let Some(run) = self.entries.get_mut(i).and_then(|e| e.run.as_mut()) else {
            return false;
        };
        let input = &mut run.store.data_mut().input;
        if !key_ok(key) || !input.keys.iter().any(|k| k.name == name) {
            return false;
        }
        input.bindings.retain(|(n, _)| n != name);
        input.bindings.push((name.to_owned(), key.to_owned()));
        input.rebind(name, key.to_owned());
        true
    }
    /// The use button went down with `item`: `use-start` to each mod that
    /// claimed it.
    pub fn use_start(&mut self, item: &HeldItem) {
        let event = InputEvent::UseStart(ItemUse {
            item: item.clone(),
            ticks: 0,
        });
        self.push_input(|i| i.claimed.contains(&item.id), &event);
    }
    /// The claimed use ended after `ticks`.
    pub fn use_stop(&mut self, item: &HeldItem, ticks: u32) {
        let event = InputEvent::UseStop(ItemUse {
            item: item.clone(),
            ticks,
        });
        self.push_input(|i| i.claimed.contains(&item.id), &event);
    }
    /// The key `key` (`key.keyboard.r`) went down or up: each mod with a
    /// key on it hears its own name for it.
    pub fn key(&mut self, key: &str, down: bool) {
        for run in self.entries.iter_mut().filter_map(|e| e.run.as_mut()) {
            let input = &mut run.store.data_mut().input;
            let names: Vec<String> = input
                .keys
                .iter()
                .filter(|k| k.key == key)
                .map(|k| k.name.clone())
                .collect();
            for name in names {
                let held = input.down.iter().position(|n| *n == name);
                match (down, held) {
                    (true, None) => input.down.push(name.clone()),
                    (false, Some(i)) => {
                        input.down.swap_remove(i);
                    }
                    // Already let go when a screen opened.
                    (false, None) => continue,
                    (true, Some(_)) => {}
                }
                input.push(if down {
                    InputEvent::KeyDown(name)
                } else {
                    InputEvent::KeyUp(name)
                });
            }
        }
    }
    /// A screen opened, or the game stopped playing: every mod key held
    /// lets go (`key-up`), so a key needs a new press afterwards.
    pub fn release_keys(&mut self) {
        for run in self.entries.iter_mut().filter_map(|e| e.run.as_mut()) {
            let input = &mut run.store.data_mut().input;
            for name in std::mem::take(&mut input.down) {
                input.push(InputEvent::KeyUp(name));
            }
        }
    }
    /// Some running mod holds the mouse wheel.
    pub fn wheel_claimed(&self) -> bool {
        self.inputs().any(|i| i.wheel)
    }
    /// Wheel steps while playing: `wheel` to the mods holding it; false
    /// when none does (the hotbar takes them).
    pub fn wheel(&mut self, steps: f32) -> bool {
        let event = InputEvent::Wheel(steps);
        let claimed = self.wheel_claimed();
        self.push_input(|i| i.wheel, &event);
        claimed
    }
    /// The strongest zoom a running mod asks for (capability `render`).
    pub fn zoom(&self) -> Option<ModZoom> {
        self.entries
            .iter()
            .filter_map(|e| e.run.as_ref()?.store.data().zoom)
            .max_by(|a, b| a.factor.ln().abs().total_cmp(&b.factor.ln().abs()))
    }
    /// The third-person camera offset the first running mod asks for
    /// (capability `render`).
    pub fn camera_offset(&self) -> Option<ModCameraOffset> {
        self.entries
            .iter()
            .find_map(|e| e.run.as_ref()?.store.data().camera_offset)
    }
    /// The minimap the first running mod shows (capability `render`).
    pub fn minimap(&self) -> Option<ModMinimap> {
        self.entries
            .iter()
            .find_map(|e| e.run.as_ref()?.store.data().minimap)
    }
    /// The far terrain the first running mod draws (capability `render`).
    pub fn far_terrain(&self) -> Option<ModFarTerrain> {
        self.entries
            .iter()
            .find_map(|e| e.run.as_ref()?.store.data().far_terrain)
    }
    /// The upscaler the first running mod asks for (capability `render`).
    pub fn upscaler(&self) -> Option<ModUpscaler> {
        self.entries
            .iter()
            .find_map(|e| e.run.as_ref()?.store.data().upscaler)
    }
    fn inputs(&self) -> impl Iterator<Item = &InputState> {
        self.entries
            .iter()
            .filter_map(|e| Some(&e.run.as_ref()?.store.data().input))
    }
    fn push_input(&mut self, to: impl Fn(&InputState) -> bool, event: &InputEvent) {
        for run in self.entries.iter_mut().filter_map(|e| e.run.as_mut()) {
            let input = &mut run.store.data_mut().input;
            if to(input) {
                input.push(event.clone());
            }
        }
    }
    /// Each running mod's HUD: (scale, shapes, drawn over everything).
    pub fn hud_layers_always(&self) -> impl Iterator<Item = (f32, &[Shape], bool)> {
        self.entries.iter().filter_map(|e| e.run.as_ref()).map(|r| {
            let d = r.store.data();
            (d.hud_scale, d.shapes.as_slice(), d.hud_always)
        })
    }
    /// The draggable HUD areas in GUI pixels (after the mod's scale), by mod index.
    pub fn hud_drag_areas(&self) -> Vec<(usize, [f32; 4])> {
        self.entries
            .iter()
            .enumerate()
            .filter_map(|(i, e)| {
                let d = e.run.as_ref()?.store.data();
                let r = d.hud_drag?;
                let k = d.hud_scale;
                Some((i, [r.x * k, r.y * k, r.w * k, r.h * k]))
            })
            .collect()
    }
    /// The models running mods placed, with each mod's index and file.
    pub fn models(&self) -> impl Iterator<Item = (usize, &Path, &ModModel)> {
        self.entries.iter().enumerate().filter_map(|(i, e)| Some((i, e.path.as_path(), e.run.as_ref()?)))
            .flat_map(|(i, path, run)| run.store.data().models.values().map(move |m| (i, path, m)))
    }
    /// The cape a running mod gives the local player: its package and the PNG in `models/`.
    pub fn player_cape(&self) -> Option<(&Path, &str)> {
        self.entries.iter().find_map(|e| Some((e.path.as_path(), e.run.as_ref()?.store.data().cape.as_deref()?)))
    }
    /// The Video Settings button a running mod asked for: its index and label.
    pub fn video_button(&self) -> Option<(usize, String)> {
        self.video_buttons().into_iter().next()
    }
    /// Every running mod's Video Settings button, in load order: its index and label.
    pub fn video_buttons(&self) -> Vec<(usize, String)> {
        self.entries
            .iter()
            .enumerate()
            .filter_map(|(i, e)| Some((i, e.run.as_ref()?.store.data().video_button.clone()?)))
            .collect()
    }
    /// The title-screen button a running mod asked for: its index and label.
    pub fn title_button(&self) -> Option<(usize, String)> {
        self.entries.iter().enumerate().find_map(|(i, e)| {
            Some((i, e.run.as_ref()?.store.data().title_button.clone()?))
        })
    }
    /// Adds a drag (GUI pixels) to mod `i`'s draggable area.
    pub fn push_hud_drag(&mut self, i: usize, dx: f32, dy: f32, done: bool) {
        let Some(run) = self.entries.get_mut(i).and_then(|e| e.run.as_mut()) else { return };
        let d = run.store.data_mut();
        let k = d.hud_scale.max(0.01);
        let (ax, ay, _) = d.drag.unwrap_or((0.0, 0.0, false));
        d.drag = Some((ax + dx / k, ay + dy / k, done));
    }
    pub fn hud_shapes(&self) -> impl Iterator<Item = &Shape> {
        self.entries
            .iter()
            .filter_map(|e| e.run.as_ref())
            .flat_map(|r| &r.store.data().shapes)
    }
    /// The screen mod `i` last pushed with `ui.open-screen`, while it is up.
    pub fn screen(&self, i: usize) -> Option<&UiScreen> {
        self.entries
            .get(i)?
            .run
            .as_ref()?
            .store
            .data()
            .ui
            .screen
            .as_ref()
    }
    /// Whether mod `i`'s settings page lets the world show through (`ui.set-settings-see-through`).
    pub fn settings_see_through(&self, i: usize) -> bool {
        self.entries
            .get(i)
            .and_then(|e| e.run.as_ref())
            .is_some_and(|r| r.store.data().ui.see_through)
    }
    /// The widgets `ui.set-settings` pushed: mod `i`'s page in
    /// Options > Mods. Empty while it has none.
    pub fn settings_widgets(&self, i: usize) -> &[UiWidget] {
        self.entries
            .get(i)
            .and_then(|e| e.run.as_ref())
            .map_or(&[], |r| &r.store.data().ui.settings)
    }
    /// Whether Shift + click on widget `id` of mod `i` resets it (`ui.set-resets`).
    pub fn ui_resets(&self, i: usize, id: u32) -> bool {
        self.entries
            .get(i)
            .and_then(|e| e.run.as_ref())
            .is_some_and(|r| r.store.data().ui.resets.contains(&id))
    }
    /// A `list` widget's row was picked on a surface of mod `i`.
    pub fn ui_select(&mut self, i: usize, id: u32, row: u32) {
        self.ui_event(i, |ui, s| {
            ui.horizon_mods_ui_events().call_select(s, id, row)
        });
    }
    /// The player left mod `i`'s screen (Esc or Done).
    pub fn ui_closed(&mut self, i: usize) {
        self.ui_event(i, |ui, s| ui.horizon_mods_ui_events().call_closed(s));
    }
    /// The player opened mod `i`'s settings page.
    /// Whether mod `i` asked for its own screen in the last hook (as
    /// `settings-opened` may, to show it instead of a settings page); the
    /// request is taken.
    pub fn take_open_screen(&mut self, i: usize) -> bool {
        let before = self.out.len();
        self.out.retain(|o| !matches!(o, Output::OpenScreen { owner } if *owner == i));
        before != self.out.len()
    }
    pub fn ui_settings_opened(&mut self, i: usize) {
        self.ui_event(i, |ui, s| {
            ui.horizon_mods_ui_events().call_settings_opened(s)
        });
    }
    /// A `ui-events` call on mod `i`; no export, no call (mods built
    /// before `ui` have none).
    fn ui_event(
        &mut self,
        i: usize,
        f: impl FnOnce(&UiHost, &mut Store<State>) -> wasmtime::Result<()>,
    ) {
        let has_ui = self
            .entries
            .get(i)
            .and_then(|e| e.run.as_ref())
            .is_some_and(|r| r.ui.is_some());
        if has_ui {
            self.call(i, FUEL_EVENT, |run| {
                f(run.ui.as_ref().expect("checked above"), &mut run.store)
            });
        }
    }
    /// What mods asked to show since the last call.
    pub fn drain(&mut self) -> Vec<Output> {
        std::mem::take(&mut self.out)
    }

    /// Restarts the mods whose file changed since they loaded (mod
    /// development: rebuild, and the game picks it up). True when any did.
    pub fn reload_changed(&mut self, reserved: impl Fn(&str) -> bool) -> bool {
        let mut any = false;
        for i in 0..self.entries.len() {
            let entry = &self.entries[i];
            let now = modified(&entry.path);
            let was_on = !matches!(entry.status, Status::Off | Status::Elsewhere);
            if now == entry.modified || !was_on {
                continue;
            }
            any = true;
            self.generation += 1;
            self.entries[i].modified = now;
            self.entries[i].run = None;
            let path = self.entries[i].path.clone();
            let started = Package::read(&path).and_then(|p| {
                self.entries[i].manifest = Some(p.manifest.clone());
                self.start(&path, &p, &reserved)
            });
            let entry = &mut self.entries[i];
            let id = entry.manifest.as_ref().map_or("?", |m| m.id.as_str());
            match started {
                Ok(run) => {
                    log::info!("Horizon: mod {id} reloaded");
                    entry.run = run;
                    entry.status = Status::Running;
                }
                Err(e) => {
                    log::warn!("Horizon: mod {id} did not reload: {e}");
                    entry.status = Status::Failed(e);
                }
            }
        }
        any
    }
}

/// A command's arguments are well formed: names given and distinct,
/// optional ones last, free text only last.
fn check_arguments(arguments: &[Argument]) -> Result<(), String> {
    for (i, a) in arguments.iter().enumerate() {
        if a.name.is_empty()
            || !a
                .name
                .chars()
                .all(|c| c.is_ascii_alphanumeric() || c == '_')
        {
            return Err(format!("argument name '{}' isn't [A-Za-z0-9_]+", a.name));
        }
        if arguments[..i].iter().any(|b| b.name == a.name) {
            return Err(format!("two arguments are named {}", a.name));
        }
        if i > 0 && arguments[i - 1].optional && !a.optional {
            return Err(format!("{} is required after an optional argument", a.name));
        }
        if a.kind == ArgumentKind::Text && i + 1 < arguments.len() {
            return Err(format!(
                "{} takes the rest of the line, so it must be last",
                a.name
            ));
        }
    }
    Ok(())
}

fn modified(path: &Path) -> Option<SystemTime> {
    let meta = std::fs::metadata(path).ok()?;
    if meta.is_dir() {
        // A folder mod changes when its component does.
        return std::fs::metadata(path.join(crate::manifest::WASM))
            .ok()?
            .modified()
            .ok();
    }
    meta.modified().ok()
}

/// A trap or error, as the player reads it.
fn reason(e: &wasmtime::Error) -> String {
    match e.downcast_ref::<Trap>() {
        Some(Trap::OutOfFuel) => "it took too long (an endless loop?)".into(),
        Some(Trap::UnreachableCodeReached) => "it crashed (a panic)".into(),
        Some(trap) => format!("it crashed: {trap}"),
        None => format!("{e:#}"),
    }
}

fn clip(text: String) -> String {
    clip_to(text, LINE_CHARS)
}
fn clip_to(text: String, chars: usize) -> String {
    match text.char_indices().nth(chars) {
        Some((at, _)) => text[..at].to_string(),
        None => text,
    }
}

/// Widgets on a `ui` screen or settings page, and rows on one `list`.
const WIDGETS: usize = 64;
const LIST_ROWS: usize = 512;
const SLIDER_STEPS: u32 = 100_000;

fn clip_widgets(widgets: Vec<UiWidget>) -> Vec<UiWidget> {
    widgets
        .into_iter()
        .take(WIDGETS)
        .map(|w| match w {
            UiWidget::Text(mut t) => {
                t.text = clip(t.text);
                UiWidget::Text(t)
            }
            UiWidget::Button(mut b) => {
                b.label = clip(b.label);
                UiWidget::Button(b)
            }
            UiWidget::Item(mut i) => {
                i.item = clip(i.item);
                i.name = clip(i.name);
                UiWidget::Item(i)
            }
            UiWidget::List(mut l) => {
                l.rows = l.rows.into_iter().take(LIST_ROWS).map(clip).collect();
                l.selected = l.selected.filter(|&s| (s as usize) < l.rows.len());
                UiWidget::List(l)
            }
            UiWidget::Slider(mut s) => {
                s.label = clip(s.label);
                s.steps = s.steps.clamp(1, SLIDER_STEPS);
                s.position = s.position.min(s.steps);
                UiWidget::Slider(s)
            }
            UiWidget::Entity(mut e) => {
                e.entity = clip(e.entity);
                e.height = e.height.clamp(24, 200);
                UiWidget::Entity(e)
            }
        })
        .collect()
}

impl mod_log::Host for State {
    fn write(&mut self, level: mod_log::Level, message: String) {
        let level = match level {
            mod_log::Level::Debug => log::Level::Debug,
            mod_log::Level::Info => log::Level::Info,
            mod_log::Level::Warn => log::Level::Warn,
            mod_log::Level::Error => log::Level::Error,
        };
        log::log!(level, "[mod {}] {}", self.id, clip(message));
    }
}
impl game::Host for State {
    fn get_player(&mut self) -> Option<Player> {
        self.snapshot.player.clone()
    }
    fn get_clock(&mut self) -> Option<Clock> {
        self.snapshot.clock
    }
    fn raycast(&mut self, distance: f32) -> Option<Hit> {
        let (at, hit) = self.snapshot.view_hit.as_ref()?;
        // NaN compares false: no hit.
        (*at <= distance.min(RAYCAST_MAX) && !distance.is_nan()).then(|| hit.clone())
    }
    fn entities(&mut self, distance: f32) -> Vec<ModEntity> {
        let Some(p) = &self.snapshot.player else {
            return Vec::new();
        };
        if distance.is_nan() {
            return Vec::new();
        }
        let r = f64::from(distance.clamp(0.0, ENTITIES_MAX));
        let r2 = r * r;
        self.snapshot
            .entities
            .iter()
            .filter(|e| (e.x - p.x).powi(2) + (e.y - p.y).powi(2) + (e.z - p.z).powi(2) <= r2)
            .cloned()
            .collect()
    }
    fn effects(&mut self) -> Vec<ModEffect> {
        self.snapshot.effects.to_vec()
    }
    fn stacks(&mut self) -> Vec<ModStack> {
        self.snapshot.stacks.to_vec()
    }
    fn selected_slot(&mut self) -> u32 {
        self.snapshot.selected
    }
    fn status(&mut self) -> Option<ModStatus> {
        self.snapshot.status
    }
    fn camera(&mut self) -> ModCamera {
        self.snapshot.camera.unwrap_or(ModCamera {
            perspective: ModPerspective::FirstPerson,
            fov: 70.0,
        })
    }
    fn world_info(&mut self) -> Option<ModWorldInfo> {
        self.snapshot.world.clone()
    }
    fn block(&mut self, x: i32, y: i32, z: i32) -> Option<String> {
        let dimension = self.snapshot.player.as_ref()?.dimension.clone();
        let view = self.world.lock().ok()?;
        view.as_ref()?.block(&dimension, x, y, z)
    }
    fn tab_list(&mut self) -> Vec<ModTabEntry> {
        self.snapshot.tab_list.to_vec()
    }
    fn hitboxes_shown(&mut self) -> bool {
        self.snapshot.hitboxes_shown
    }
}
impl browser::Host for State {
    fn set_items(&mut self, items: Vec<BrowserStack>) {
        self.browser.items = items
            .into_iter()
            .take(BROWSER_ITEMS)
            .map(|s| BrowserStack {
                item: clip(s.item),
                components: clip_to(s.components, 4096),
                ..s
            })
            .collect();
        self.browser.version = BROWSER_VERSION.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    }
    fn set_recipes(
        &mut self,
        title: String,
        tabs: Vec<BrowserStack>,
        tab: u32,
        recipes: Vec<BrowserRecipe>,
    ) {
        let stack = |s: BrowserStack| BrowserStack {
            item: clip(s.item),
            components: clip_to(s.components, 4096),
            ..s
        };
        let cycle = |list: Vec<BrowserStack>| -> Vec<BrowserStack> {
            list.into_iter().take(SLOT_STACKS).map(stack).collect()
        };
        self.browser.recipes = (!recipes.is_empty()).then(|| {
            let recipes = recipes
                .into_iter()
                .take(BROWSER_RECIPES)
                .map(|r| BrowserRecipe {
                    width: r.width.clamp(1, 3),
                    height: r.height.clamp(1, 3),
                    slots: r.slots.into_iter().take(RECIPE_SLOTS).map(cycle).collect(),
                    results: cycle(r.results),
                    note: clip(r.note),
                    ..r
                })
                .collect();
            RecipePage {
                title: clip(title),
                tabs: tabs.into_iter().take(RECIPE_TABS).map(stack).collect(),
                tab,
                recipes,
            }
        });
        self.browser.version = BROWSER_VERSION.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    }
    fn poll(&mut self) -> Vec<BrowserEvent> {
        self.browser.events.drain(..).collect()
    }
}
impl recipes::Host for State {
    fn items(&mut self) -> Vec<RecipeItem> {
        self.snapshot
            .recipes
            .as_ref()
            .map_or_else(Vec::new, |r| r.items.clone())
    }
    fn all(&mut self) -> Vec<Recipe> {
        self.snapshot
            .recipes
            .as_ref()
            .map_or_else(Vec::new, |r| r.recipes.clone())
    }
    fn known(&mut self) -> Vec<i32> {
        self.snapshot.known_recipes.to_vec()
    }
    fn place(&mut self, book_id: i32, all: bool) -> Result<(), String> {
        self.recipe_action()?;
        if !self.snapshot.placing {
            return Err("no screen that takes recipes is open".into());
        }
        if !self.snapshot.known_recipes.contains(&book_id) {
            return Err(format!(
                "recipe {book_id} is not in the player's recipe book"
            ));
        }
        self.out.push(Output::PlaceRecipe { book_id, all });
        Ok(())
    }
    fn give(&mut self, stack: RecipeStack) -> Result<(), String> {
        self.recipe_action()?;
        if !self.snapshot.creative {
            return Err("only in creative mode".into());
        }
        let item = self
            .snapshot
            .recipes
            .as_ref()
            .and_then(|r| r.items.get(stack.item as usize))
            .ok_or_else(|| format!("no item {}", stack.item))?
            .id
            .clone();
        self.out.push(Output::Give {
            item,
            count: stack.count.clamp(1, 99),
            components: clip_to(stack.components, 4096),
        });
        Ok(())
    }
}
impl State {
    /// `recipes.place` and `give` take at most [`RECIPE_ACTIONS`] a call.
    fn recipe_action(&self) -> Result<(), String> {
        let done = self
            .out
            .iter()
            .filter(|o| matches!(o, Output::PlaceRecipe { .. } | Output::Give { .. }))
            .count();
        if done < RECIPE_ACTIONS {
            Ok(())
        } else {
            Err(format!("at most {RECIPE_ACTIONS} places and gives a call"))
        }
    }
}
impl State {
    /// Queues a chat line unless the call already sent [`CHAT_PER_CALL`].
    fn say(&mut self, line: impl FnOnce(String) -> Output) -> bool {
        let shown = self
            .out
            .iter()
            .filter(|o| {
                matches!(
                    o,
                    Output::Chat { .. } | Output::Tell { .. } | Output::Broadcast { .. }
                )
            })
            .count();
        if shown < CHAT_PER_CALL {
            let name = self.name.clone();
            self.out.push(line(name));
        }
        shown < CHAT_PER_CALL
    }
}
impl chat::Host for State {
    fn show(&mut self, text: String) {
        self.say(|name| Output::Chat {
            name,
            text: clip(text),
        });
    }
    fn send(&mut self, text: String) {
        let text: String = text.chars().filter(|c| !c.is_control()).take(256).collect();
        let text = text.trim().to_owned();
        if text.is_empty() {
            return;
        }
        self.out.retain(|o| !matches!(o, Output::Say(_)));
        self.out.push(Output::Say(text));
    }
}
impl mod_world::Host for State {
    fn get_block(&mut self, dimension: String, x: i32, y: i32, z: i32) -> Option<String> {
        let view = self.world.lock().ok()?;
        view.as_ref()?.block(&dimension, x, y, z)
    }
    fn get_biome(&mut self, dimension: String, x: i32, y: i32, z: i32) -> Option<String> {
        let view = self.world.lock().ok()?;
        view.as_ref()?.biome(&dimension, x, y, z)
    }
    fn set_blocks(&mut self, dimension: String, blocks: Vec<BlockChange>) -> Result<(), String> {
        if blocks.len() > BLOCKS_PER_CALL {
            return Err(format!(
                "{} blocks: at most {BLOCKS_PER_CALL} per call",
                blocks.len()
            ));
        }
        if let Some(view) = self.world.lock().ok().as_ref().and_then(|v| v.as_ref()) {
            if !view.has_dimension(&dimension) {
                return Err(format!("no dimension {dimension}"));
            }
            for b in &blocks {
                view.check_state(&b.state)?;
            }
        }
        if !blocks.is_empty() {
            self.out.push(Output::SetBlocks {
                name: self.name.clone(),
                dimension,
                blocks,
            });
        }
        Ok(())
    }
}
/// A command line, the longest a server mod may queue.
const COMMAND_CHARS: usize = 2048;
/// Items a server mod's `items` call may name at most, characters.
const ID_CHARS: usize = 256;
/// Menu title characters and the largest stack a menu shows.
const MENU_TITLE_CHARS: usize = 256;
const MENU_STACK_MAX: u32 = 99;
/// How far and how many mobs `entities.nearby` gives.
const MOBS_RADIUS: f64 = 128.0;
const MOBS_MAX: usize = 256;

fn item_id_ok(id: &str) -> bool {
    id.len() <= ID_CHARS
        && id.split_once(':').is_some_and(|(namespace, path)| {
            let ok = |b: u8| b.is_ascii_lowercase() || b.is_ascii_digit() || b"_.-".contains(&b);
            !namespace.is_empty()
                && !path.is_empty()
                && namespace.bytes().all(ok)
                && path.bytes().all(|b| ok(b) || b == b'/')
        })
}

impl State {
    fn online_player(&self, id: &str) -> bool {
        self.snapshot.players.iter().any(|p| p.id == id)
    }
    /// The player's items as this call has them so far.
    fn pantry_of(&mut self, player: &str) -> Option<&mut Carried> {
        if !self.pantry.iter().any(|c| c.player == player) {
            let start = self.snapshot.carried.iter().find(|c| c.player == player)?;
            self.pantry.push(start.clone());
        }
        self.pantry.iter_mut().find(|c| c.player == player)
    }
    fn stack_size(&self, item: &str) -> u32 {
        self.snapshot.stack_sizes.get(item).copied().unwrap_or(64).max(1)
    }
    fn queue_ok(&mut self) -> Result<(), String> {
        if self.queued >= QUEUED_PER_HOOK {
            return Err(format!("more than {QUEUED_PER_HOOK} queued in one hook"));
        }
        self.queued += 1;
        Ok(())
    }
    fn menu_stacks(&self, slots: &[Option<MenuStack>], rows: u8) -> Result<(), String> {
        if slots.len() > usize::from(rows) * 9 {
            return Err(format!("{} slots do not fit {rows} rows", slots.len()));
        }
        for s in slots.iter().flatten() {
            if !item_id_ok(&s.item) {
                return Err(format!("{:?} is not an item id", s.item));
            }
            if s.count == 0 || s.count > MENU_STACK_MAX {
                return Err(format!("a stack of {} (1 to {MENU_STACK_MAX})", s.count));
            }
            if s.name.as_ref().is_some_and(|n| n.len() > LINE_CHARS) || s.lore.len() > 16 {
                return Err("a name over 256 characters or more than 16 lore lines".into());
            }
        }
        Ok(())
    }
}
impl server_commands::Host for State {
    fn run(&mut self, line: String, as_player: Option<String>, level: u8) -> Result<(), String> {
        let line = line.trim_start_matches('/').trim().to_owned();
        if line.is_empty() || line.len() > COMMAND_CHARS || line.contains(['\n', '\r']) {
            return Err(format!(
                "a command is one line of 1 to {COMMAND_CHARS} characters"
            ));
        }
        if level > 4 {
            return Err("the operator level is 0 to 4".into());
        }
        let player = match as_player {
            Some(p) if self.online_player(&p) => p,
            Some(p) => return Err(format!("{p} is not online")),
            None => match self.snapshot.players.first() {
                Some(p) => p.id.clone(),
                None => return Err("no player is online".into()),
            },
        };
        self.queue_ok()?;
        self.out.push(Output::ServerCommand {
            mod_id: self.id.clone(),
            player,
            level,
            line,
        });
        Ok(())
    }
}
impl mod_entities::Host for State {
    fn nearby(&mut self, dimension: String, x: f64, y: f64, z: f64, radius: f64) -> Vec<ServerEntity> {
        if ![x, y, z, radius].iter().all(|v| v.is_finite()) {
            return Vec::new();
        }
        let radius = radius.clamp(0.0, MOBS_RADIUS);
        let near = |e: &&ServerEntity| {
            let d = (e.x - x).powi(2) + (e.y - y).powi(2) + (e.z - z).powi(2);
            e.dimension == dimension && d <= radius * radius
        };
        let mut found: Vec<(f64, &ServerEntity)> = self
            .snapshot
            .mobs
            .iter()
            .filter(near)
            .map(|e| ((e.x - x).powi(2) + (e.y - y).powi(2) + (e.z - z).powi(2), e))
            .collect();
        found.sort_by(|a, b| a.0.total_cmp(&b.0));
        found.into_iter().take(MOBS_MAX).map(|(_, e)| e.clone()).collect()
    }
}
impl mod_items::Host for State {
    fn count(&mut self, player: String, item: String) -> u32 {
        self.pantry_of(&player)
            .and_then(|c| c.counts.iter().find(|(i, _)| *i == item).map(|(_, n)| *n))
            .unwrap_or(0)
    }
    fn take(&mut self, player: String, item: String, count: u32) -> u32 {
        if count == 0 || !item_id_ok(&item) || self.queued >= QUEUED_PER_HOOK {
            return 0;
        }
        let Some(have) = self.pantry_of(&player).and_then(|c| {
            c.counts
                .iter_mut()
                .find(|(i, _)| *i == item)
                .map(|(_, n)| n)
        }) else {
            return 0;
        };
        let n = count.min(*have);
        *have -= n;
        if n == 0 {
            return 0;
        }
        self.queued += 1;
        self.out.push(Output::TakeItems {
            mod_id: self.id.clone(),
            player,
            item,
            count: n,
        });
        n
    }
    fn give(&mut self, player: String, item: String, count: u32) -> u32 {
        if count == 0 || !item_id_ok(&item) || self.queued >= QUEUED_PER_HOOK {
            return 0;
        }
        let size = self.stack_size(&item);
        let Some(c) = self.pantry_of(&player) else {
            return 0;
        };
        let partial = c
            .room
            .iter()
            .find(|(i, _)| *i == item)
            .map_or(0, |(_, n)| *n);
        let fits = partial.saturating_add(c.empty.saturating_mul(size));
        let n = count.min(fits);
        if n == 0 {
            return 0;
        }
        let from_partial = n.min(partial);
        let from_empty = n - from_partial;
        match c.room.iter_mut().find(|(i, _)| *i == item) {
            Some((_, room)) => *room -= from_partial,
            None if from_partial > 0 => {}
            None => {}
        }
        c.empty -= from_empty.div_ceil(size).min(c.empty);
        if from_empty % size != 0 {
            let left = size - from_empty % size;
            match c.room.iter_mut().find(|(i, _)| *i == item) {
                Some((_, room)) => *room += left,
                None => c.room.push((item.clone(), left)),
            }
        }
        match c.counts.iter_mut().find(|(i, _)| *i == item) {
            Some((_, have)) => *have += n,
            None => c.counts.push((item.clone(), n)),
        }
        self.queued += 1;
        self.out.push(Output::GiveItems {
            mod_id: self.id.clone(),
            player,
            item,
            count: n,
        });
        n
    }
}
impl mod_menus::Host for State {
    fn open(
        &mut self,
        player: String,
        title: String,
        rows: u8,
        slots: Vec<Option<MenuStack>>,
    ) -> Result<(), String> {
        if !self.online_player(&player) {
            return Err(format!("{player} is not online"));
        }
        if !(1..=6).contains(&rows) {
            return Err("a menu has 1 to 6 rows".into());
        }
        if title.len() > MENU_TITLE_CHARS {
            return Err(format!("a title of {MENU_TITLE_CHARS} characters at most"));
        }
        self.menu_stacks(&slots, rows)?;
        self.queue_ok()?;
        self.out.push(Output::MenuOpen {
            mod_id: self.id.clone(),
            player,
            title,
            rows,
            slots,
        });
        Ok(())
    }
    fn set_items(&mut self, player: String, slots: Vec<Option<MenuStack>>) -> Result<(), String> {
        if !self.online_player(&player) {
            return Err(format!("{player} is not online"));
        }
        self.menu_stacks(&slots, 6)?;
        self.queue_ok()?;
        self.out.push(Output::MenuSet {
            mod_id: self.id.clone(),
            player,
            slots,
        });
        Ok(())
    }
    fn close(&mut self, player: String) {
        if self.online_player(&player) && self.queue_ok().is_ok() {
            self.out.push(Output::MenuClose {
                mod_id: self.id.clone(),
                player,
            });
        }
    }
}
impl players::Host for State {
    fn online(&mut self) -> Vec<ServerPlayer> {
        self.snapshot.players.clone()
    }
    fn tell(&mut self, player: String, text: String) -> bool {
        self.snapshot.players.iter().any(|p| p.id == player)
            && self.say(|name| Output::Tell {
                name,
                player,
                text: clip(text),
            })
    }
    fn broadcast(&mut self, text: String) {
        self.say(|name| Output::Broadcast {
            name,
            text: clip(text),
        });
    }
}
/// A key a mod registered (capability `input`).
#[derive(Clone, Debug, PartialEq)]
pub struct ModKey {
    /// The mod's own name for it, echoed in `key-down`.
    pub name: String,
    /// What it does, for Controls.
    pub label: String,
    /// `key.keyboard.r`.
    pub key: String,
    /// The key the mod registered, for Controls' reset.
    pub default: String,
}

/// What capability `input` holds for one mod.
#[derive(Default)]
struct InputState {
    claimed: Vec<String>,
    keys: Vec<ModKey>,
    events: std::collections::VecDeque<InputEvent>,
    /// The mod's keys held now, by name.
    down: Vec<String>,
    /// It holds the mouse wheel.
    wheel: bool,
    /// The keys the player chose, `name → key`: they win over
    /// `register-key`'s.
    bindings: Vec<(String, String)>,
    /// Mouse buttons on the mod's canvas, for `poll-pointer`.
    pointer: std::collections::VecDeque<PointerEvent>,
}
/// Events kept for `poll`, items claimed and keys, per mod.
const INPUT_EVENTS: usize = 256;
const CLAIMS: usize = 64;
const KEYS: usize = 16;

/// `key.keyboard.<name>` or `key.mouse.<name>`, as options.txt writes keys;
/// the game knows which names exist and ignores a key it has none for.
fn key_ok(key: &str) -> bool {
    let rest = key
        .strip_prefix("key.keyboard.")
        .or_else(|| key.strip_prefix("key.mouse."));
    rest.is_some_and(|r| {
        (1..=32).contains(&r.len())
            && r.bytes()
                .all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'.')
    })
}

impl InputState {
    /// Key `name` is `key` now; held, it lets go first.
    fn rebind(&mut self, name: &str, key: String) {
        let Some(k) = self.keys.iter_mut().find(|k| k.name == name) else {
            return;
        };
        k.key = key;
        if let Some(i) = self.down.iter().position(|n| n == name) {
            let name = self.down.swap_remove(i);
            self.push(InputEvent::KeyUp(name));
        }
    }
    fn push(&mut self, event: InputEvent) {
        if self.events.len() == INPUT_EVENTS {
            self.events.pop_front();
        }
        self.events.push_back(event);
    }
}

impl input::Host for State {
    fn claim_items(&mut self, ids: Vec<String>) {
        self.input.claimed = ids.into_iter().take(CLAIMS).map(clip).collect();
    }
    fn register_key(&mut self, name: String, label: String, key: String) -> Result<(), String> {
        if !key_ok(&key) {
            return Err(format!(
                "{key:?} is not a key as options.txt writes them (key.keyboard.r)"
            ));
        }
        let (name, label) = (clip(name), clip(label));
        let default = key.clone();
        let key = match self.input.bindings.iter().find(|(n, _)| *n == name) {
            Some((_, chosen)) => chosen.clone(),
            None => key,
        };
        if let Some(k) = self.input.keys.iter_mut().find(|k| k.name == name) {
            (k.label, k.key, k.default) = (label, key, default);
            return Ok(());
        }
        if self.input.keys.len() == KEYS {
            return Err(format!("a mod may register {KEYS} keys"));
        }
        self.input.keys.push(ModKey { name, label, key, default });
        Ok(())
    }
    fn held(&mut self) -> Option<HeldItem> {
        self.snapshot.held.clone()
    }
    fn poll(&mut self) -> Vec<InputEvent> {
        self.input.events.drain(..).collect()
    }
    fn poll_pointer(&mut self) -> Vec<PointerEvent> {
        self.input.pointer.drain(..).collect()
    }
    fn cursor(&mut self) -> Option<(f32, f32)> {
        self.snapshot.cursor
    }
    fn mapping(&mut self, name: String) -> Option<input::MappingState> {
        let (_, label, down) = self.snapshot.mappings.iter().find(|m| m.0 == name)?;
        Some(input::MappingState {
            label: label.clone(),
            down: *down,
        })
    }
    fn clicks_per_second(&mut self) -> (u32, u32) {
        self.snapshot.cps
    }
    fn claim_wheel(&mut self, on: bool) {
        self.input.wheel = on;
    }
    fn inventory(&mut self) -> Vec<input::InventoryStack> {
        self.snapshot
            .inventory
            .iter()
            .map(|(slot, id, count)| input::InventoryStack {
                slot: *slot,
                id: id.clone(),
                count: *count,
            })
            .collect()
    }
    fn swap_offhand(&mut self, slot: u32) -> Result<(), String> {
        if slot > 35 {
            return Err(format!("slot {slot} is not 0 to 35"));
        }
        let queued = self.out.iter().filter(|o| matches!(o, Output::SwapOffhand { .. })).count();
        if queued >= 4 {
            return Err("at most 4 swaps a call".into());
        }
        self.out.push(Output::SwapOffhand { slot });
        Ok(())
    }
    fn current_screen(&mut self) -> input::ScreenKind {
        match self.snapshot.screen {
            0 => input::ScreenKind::Playing,
            1 => input::ScreenKind::Inventory,
            _ => input::ScreenKind::Other,
        }
    }
    fn open_inventory(&mut self) {
        if !self.out.iter().any(|o| matches!(o, Output::OpenInventory)) {
            self.out.push(Output::OpenInventory);
        }
    }
    fn close_inventory(&mut self) {
        if !self.out.iter().any(|o| matches!(o, Output::CloseInventory)) {
            self.out.push(Output::CloseInventory);
        }
    }
    fn select_hotbar(&mut self, slot: u32) -> Result<(), String> {
        if slot > 8 {
            return Err(format!("slot {slot} is not 0 to 8"));
        }
        self.out.retain(|o| !matches!(o, Output::SelectHotbar { .. }));
        self.out.push(Output::SelectHotbar { slot });
        Ok(())
    }
    fn swap_hands(&mut self) {
        if !self.out.iter().any(|o| matches!(o, Output::SwapHands)) {
            self.out.push(Output::SwapHands);
        }
    }
    fn aim(&mut self, yaw: f32, pitch: f32) {
        if !yaw.is_finite() || !pitch.is_finite() {
            return;
        }
        self.out.retain(|o| !matches!(o, Output::Aim { .. }));
        self.out.push(Output::Aim { yaw, pitch: pitch.clamp(-90.0, 90.0) });
    }
    fn attack(&mut self) {
        if !self.out.iter().any(|o| matches!(o, Output::Attack)) {
            self.out.push(Output::Attack);
        }
    }
    fn press(&mut self, mapping: String, down: bool) -> Result<(), String> {
        let Some(&mapping) = PRESSABLE.iter().find(|m| **m == mapping) else {
            return Err(format!("{mapping} is not one of {}", PRESSABLE.join(", ")));
        };
        self.out.retain(|o| !matches!(o, Output::Press { mapping: m, .. } if *m == mapping));
        self.out.push(Output::Press { mapping, down });
        Ok(())
    }
    fn use_item(&mut self) {
        if !self.out.iter().any(|o| matches!(o, Output::UseItem)) {
            self.out.push(Output::UseItem);
        }
    }
    fn drop_item(&mut self, all: bool) {
        if !self.out.iter().any(|o| matches!(o, Output::DropItem { .. })) {
            self.out.push(Output::DropItem { all });
        }
    }
    fn clipboard(&mut self) -> String {
        self.snapshot.clipboard.to_string()
    }
    fn set_clipboard(&mut self, text: String) {
        let text: String = text.chars().take(4096).collect();
        self.out.retain(|o| !matches!(o, Output::Copy(_)));
        self.out.push(Output::Copy(text));
    }
    fn screenshot(&mut self) {
        if !self.out.iter().any(|o| matches!(o, Output::Screenshot)) {
            self.out.push(Output::Screenshot);
        }
    }
}

/// HUD shapes one mod may keep (capability `render`).
const SHAPES: usize = 1024;
/// The longest jolt `render.shake` makes, in seconds.
const SHAKE_SECONDS: f32 = 10.0;
/// `render.set-zoom`'s limits: `Camera.tickFov` keeps the modifier at 0.1
/// or more, and turning never stops.
const ZOOM_MAX: f32 = 200.0;
const ZOOM_MIN: f32 = 0.25;
const TURN_MIN: f32 = 0.05;
/// `render.set-camera-offset`'s reach on each axis, in blocks: the camera
/// distance attribute's own maximum.
const CAMERA_OFFSET_MAX: f32 = 32.0;
/// `set-minimap`'s side in GUI pixels and its blocks per map pixel.
const MINIMAP_SIZE: (f32, f32) = (16.0, 256.0);
const MINIMAP_SCALE: (f32, f32) = (0.5, 4.0);
/// `set-upscaler`'s render scale in percent and its most pictures per frame.
const UPSCALER_SCALE: (u32, u32) = (25, 100);
const UPSCALER_FRAMES: u32 = 6;
/// `set-upscaler`'s frame generation flags: entities from the drawn frame (0x100), and
/// paused while the drawn frame rate is too low (0x200).
const UPSCALER_FLAGS: u32 = 0x300;
/// `set-far-terrain`'s distance in chunks, as the LOD Distance setting's.
const FAR_TERRAIN_DISTANCE: (u32, u32) = (64, 1024);

/// A mod's corner panel: shapes in a `width` × `height` box the game
/// places in `corner`, stacked with the other overlays.
#[derive(Clone, Debug)]
pub struct CornerPanel {
    pub corner: RenderCorner,
    pub width: f32,
    pub height: f32,
    pub shapes: Vec<Shape>,
}

fn clip_shapes(shapes: Vec<Shape>) -> Vec<Shape> {
    shapes
        .into_iter()
        .take(SHAPES)
        .map(|shape| match shape {
            Shape::Sprite(mut s) => {
                s.sprite = clip(s.sprite);
                Shape::Sprite(s)
            }
            Shape::Item(mut i) => {
                i.item = clip(i.item);
                i.scale = if i.scale.is_finite() {
                    i.scale.clamp(0.0, 16.0)
                } else {
                    1.0
                };
                Shape::Item(i)
            }
            Shape::Text(mut t) => {
                t.text = clip(t.text);
                t.color &= 0xFF_FFFF;
                Shape::Text(t)
            }
            other => other,
        })
        .collect()
}

impl render::Host for State {
    fn spawn_model(&mut self, geometry: String, texture: String, place: ModelPlace) -> Result<u32, String> {
        if !model_file(&geometry) || !model_file(&texture) {
            return Err("model files are names inside the mod's models/ folder".into());
        }
        if self.models.len() >= MAX_MODELS {
            return Err(format!("at most {MAX_MODELS} models per mod"));
        }
        let id = self.next_model;
        self.next_model = self.next_model.wrapping_add(1).max(1);
        self.models.insert(
            id,
            ModModel { geometry, texture, place, animation: None, bones: BTreeMap::new(), json: None, attach: None },
        );
        Ok(id)
    }
    fn place_model(&mut self, id: u32, place: ModelPlace) {
        if let Some(m) = self.models.get_mut(&id) {
            m.place = place;
        }
    }
    fn play_animation(&mut self, id: u32, file: String, name: String, looping: bool) {
        if !model_file(&file) || name.len() > 128 {
            return;
        }
        if let Some(m) = self.models.get_mut(&id) {
            let serial = ANIMATION_SERIAL.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
            m.animation = Some((file, name, looping, serial));
        }
    }
    fn stop_animation(&mut self, id: u32) {
        if let Some(m) = self.models.get_mut(&id) {
            m.animation = None;
        }
    }
    fn set_bone(&mut self, id: u32, bone: String, rotation: (f32, f32, f32), visible: bool) {
        if bone.len() > 128 {
            return;
        }
        if let Some(m) = self.models.get_mut(&id) {
            let r = [rotation.0, rotation.1, rotation.2].map(|v| if v.is_finite() { v } else { 0.0 });
            if m.bones.len() < 256 || m.bones.contains_key(&bone) {
                m.bones.insert(bone, (r, visible));
            }
        }
    }
    fn remove_model(&mut self, id: u32) {
        self.models.remove(&id);
    }
    fn spawn_model_json(&mut self, geometry: String, texture: String, place: ModelPlace) -> Result<u32, String> {
        if geometry.len() > 4 << 20 {
            return Err("geometry over 4 MiB".into());
        }
        if texture != "player:skin" && !model_file(&texture) {
            return Err("the texture is a file in models/ or player:skin".into());
        }
        let id = self.spawn_model("generated.geo.json".into(), "generated.png".into(), place)?;
        if let Some(m) = self.models.get_mut(&id) {
            m.texture = texture;
            m.json = Some(Arc::from(geometry));
        }
        Ok(id)
    }
    fn attach_model(&mut self, id: u32, part: String) {
        if let Some(m) = self.models.get_mut(&id) {
            m.attach = (!part.is_empty() && part.len() <= 64).then_some(part);
        }
    }
    fn hide_player_parts(&mut self, parts: Vec<String>) {
        if let Ok(mut p) = PLAYER_SKIN.lock() {
            p.hidden = parts.into_iter().filter(|s| s.len() <= 64).take(32).collect();
        }
    }
    fn set_first_person_body(&mut self, on: bool) {
        if let Ok(mut p) = PLAYER_SKIN.lock() {
            p.first_person_body = on;
        }
    }
    fn set_first_person_hand_hidden(&mut self, hidden: bool) {
        if let Ok(mut p) = PLAYER_SKIN.lock() {
            p.first_person_hand_hidden = hidden;
        }
    }
    fn set_hand_animations(&mut self, a: HandAnimationsWit) {
        let k = |v: f32| if v.is_finite() { v.clamp(0.0, 2.0) } else { 0.0 };
        if let Ok(mut h) = HAND_ANIMATIONS.lock() {
            *h = HandAnimations {
                enabled: a.enabled,
                arm_holds_items: a.arm_holds_items,
                sway: k(a.sway),
                bob: k(a.bob),
                breathe: k(a.breathe),
                swing: k(a.swing),
                equip: k(a.equip),
            };
        }
    }
    fn set_hand_size(&mut self, scale: f32) {
        if let Ok(mut h) = HAND_SIZE.lock() {
            *h = if scale.is_finite() { scale.clamp(0.05, 2.0) } else { 0.75 };
        }
    }
    fn set_hand_offset(&mut self, x: f32, y: f32, z: f32) {
        if let Ok(mut h) = HAND_OFFSET.lock() {
            let c = |v: f32| if v.is_finite() { v.clamp(-1.0, 1.0) } else { 0.0 };
            *h = [c(x), c(y), c(z)];
        }
    }
    fn set_hand_rotation(&mut self, pitch: f32, yaw: f32, roll: f32) {
        if let Ok(mut h) = HAND_ROTATION.lock() {
            let c = |v: f32| if v.is_finite() { v.clamp(-90.0, 90.0) } else { 0.0 };
            *h = [c(pitch), c(yaw), c(roll)];
        }
    }
    fn set_night_vision(&mut self, strength: f32) {
        if let Ok(mut n) = NIGHT_VISION.lock() {
            *n = if strength.is_finite() { strength.clamp(0.0, 1.0) } else { 0.0 };
        }
    }
    fn set_dynamic_lights(&mut self, l: DynamicLightsWit) {
        let every = match l.updates_per_second {
            0 => std::time::Duration::ZERO,
            n => std::time::Duration::from_secs(1) / n.min(60),
        };
        if let Ok(mut lights) = DYNAMIC_LIGHTS.lock() {
            *lights = l.enabled.then(|| DynamicLights {
                every,
                most: l.most.clamp(1, 16) as usize,
                strength: if l.strength.is_finite() { l.strength.clamp(0.1, 2.0) } else { 1.0 },
                underwater: l.underwater,
                own: l.player,
                entities: l.entities,
                items: l.items,
                fire: l.fire,
            });
        }
    }
    fn player_skin_slim(&mut self) -> bool {
        PLAYER_SKIN.lock().is_ok_and(|p| p.slim)
    }
    fn set_player_cape(&mut self, texture: String) -> Result<(), String> {
        if texture.is_empty() {
            self.cape = None;
            return Ok(());
        }
        if !model_file(&texture) {
            return Err("the cape is a PNG file in models/".into());
        }
        self.cape = Some(texture);
        Ok(())
    }
    fn player_skin(&mut self) -> Option<Vec<u8>> {
        PLAYER_SKIN.lock().ok()?.pixels.as_ref().map(|p| p.to_vec())
    }
    fn set_hud(&mut self, shapes: Vec<Shape>) {
        self.shapes = clip_shapes(shapes);
    }
    fn set_hud_scale(&mut self, scale: f32) {
        self.hud_scale = if scale.is_finite() { scale.clamp(0.25, 16.0) } else { 1.0 };
    }
    fn set_hud_always(&mut self, on: bool) {
        self.hud_always = on;
    }
    fn set_hud_drag(&mut self, area: Option<RenderRect>) {
        self.hud_drag = area.filter(|r| {
            [r.x, r.y, r.w, r.h].iter().all(|v| v.is_finite()) && r.w > 0.0 && r.h > 0.0
        });
        if self.hud_drag.is_none() {
            self.drag = None;
        }
    }
    fn set_world_shapes(&mut self, shapes: Vec<WorldShape>, on_top: Vec<WorldShape>) {
        let keep = |list: Vec<WorldShape>| -> Vec<WorldShape> {
            list.into_iter().filter_map(world_shape_ok).take(MAX_WORLD_SHAPES).collect()
        };
        self.world_shapes = (keep(shapes), keep(on_top));
    }
    fn hide_hitboxes(&mut self, hide: bool) {
        self.hide_hitboxes = hide;
    }
    fn take_hud_drag(&mut self) -> Option<HudDrag> {
        self.drag.take().map(|(dx, dy, done)| HudDrag { dx, dy, done })
    }
    fn set_corner(&mut self, corner: RenderCorner, width: f32, height: f32, shapes: Vec<Shape>) {
        let size = |v: f32| {
            if v.is_finite() {
                v.clamp(0.0, 1024.0)
            } else {
                0.0
            }
        };
        self.corner = Some(CornerPanel {
            corner,
            width: size(width),
            height: size(height),
            shapes: clip_shapes(shapes),
        });
    }
    fn clear_corner(&mut self) {
        self.corner = None;
    }
    fn text_width(&mut self, text: String) -> f32 {
        let widths = &self.snapshot.font_widths;
        text.chars()
            .map(|c| widths.get(c as usize).copied().unwrap_or(6.0))
            .sum::<f32>()
            .ceil()
    }
    fn set_zoom(&mut self, zoom: ModZoom) {
        let factor = if zoom.factor.is_finite() {
            zoom.factor.clamp(ZOOM_MIN, ZOOM_MAX)
        } else {
            1.0
        };
        self.zoom = (factor != 1.0).then(|| ModZoom {
            factor,
            smooth: zoom.smooth,
            turn: if zoom.turn.is_finite() {
                zoom.turn.clamp(TURN_MIN, 1.0)
            } else {
                1.0
            },
        });
    }
    fn set_perspective(&mut self, perspective: RenderPerspective) {
        self.out.retain(|o| !matches!(o, Output::Perspective(_)));
        self.out.push(Output::Perspective(perspective));
    }
    fn set_camera_offset(&mut self, offset: Option<ModCameraOffset>) {
        let part = |v: f32| {
            if v.is_finite() {
                v.clamp(-CAMERA_OFFSET_MAX, CAMERA_OFFSET_MAX)
            } else {
                0.0
            }
        };
        self.camera_offset = offset.map(|o| ModCameraOffset {
            right: part(o.right),
            up: part(o.up),
            back: part(o.back),
        });
    }
    fn set_minimap(&mut self, minimap: Option<ModMinimap>) {
        let finite = |v: f32, lo: f32, hi: f32| if v.is_finite() { v.clamp(lo, hi) } else { lo };
        self.minimap = minimap.map(|m| ModMinimap {
            size: finite(m.size, MINIMAP_SIZE.0, MINIMAP_SIZE.1),
            blocks_per_pixel: finite(m.blocks_per_pixel, MINIMAP_SCALE.0, MINIMAP_SCALE.1),
            ..m
        });
    }
    fn set_upscaler(&mut self, upscaler: Option<ModUpscaler>) {
        self.upscaler = upscaler.map(|u| ModUpscaler {
            render_scale: u.render_scale.clamp(UPSCALER_SCALE.0, UPSCALER_SCALE.1),
            temporal: u.temporal,
            sharpness: if u.sharpness.is_finite() { u.sharpness.clamp(0.0, 1.0) } else { 0.0 },
            frame_generation: (u.frame_generation & 0xFF).min(UPSCALER_FRAMES) | (u.frame_generation & UPSCALER_FLAGS),
        });
    }
    fn set_far_terrain(&mut self, far_terrain: Option<ModFarTerrain>) {
        self.far_terrain = far_terrain.map(|f| ModFarTerrain {
            distance: f
                .distance
                .clamp(FAR_TERRAIN_DISTANCE.0, FAR_TERRAIN_DISTANCE.1),
            ..f
        });
    }
    fn set_motion_blur(&mut self, _amount: f32) {}
    fn frame_generation_pictures(&mut self) -> u32 {
        self.snapshot.pictures.max(1)
    }
    fn frame_stats(&mut self) -> FrameRate {
        let (fps, min, low) = self.snapshot.frame;
        FrameRate { fps, min, low }
    }
    fn gui_size(&mut self) -> (f32, f32) {
        self.snapshot.gui_size
    }
    fn shake(&mut self, strength: f32, seconds: f32) {
        let ok = |v: f32, max: f32| {
            if v.is_finite() {
                v.clamp(0.0, max)
            } else {
                0.0
            }
        };
        let (strength, seconds) = (ok(strength, 1.0), ok(seconds, SHAKE_SECONDS));
        if strength > 0.0 && seconds > 0.0 {
            self.out.push(Output::Shake { strength, seconds });
        }
    }
}

impl mod_settings::Host for State {
    fn option_keys(&mut self) -> Vec<String> {
        self.snapshot.options.iter().map(|(k, _)| k.clone()).collect()
    }
    fn get_option(&mut self, key: String) -> Option<String> {
        self.snapshot
            .options
            .iter()
            .find(|(k, _)| *k == key)
            .map(|(_, v)| v.clone())
    }
    fn set_option(&mut self, key: String, value: String) -> Result<(), String> {
        if !self.snapshot.options.iter().any(|(k, _)| *k == key) {
            return Err(format!("unknown option {key}"));
        }
        if self.queued >= QUEUED_PER_HOOK || value.len() > 4096 {
            return Err("too many changes in one hook".into());
        }
        self.queued += 1;
        if !request(UiRequest::SetOption(key, value)) {
            return Err("too many changes queued".into());
        }
        Ok(())
    }
}
impl State {
    fn queue_sound(&mut self, event: String, at: Option<[f64; 3]>, volume: f32, pitch: f32) {
        let finite = |v: f32, lo: f32, hi: f32, or: f32| if v.is_finite() { v.clamp(lo, hi) } else { or };
        if self.queued >= QUEUED_PER_HOOK || event.is_empty() || event.len() > 256 {
            return;
        }
        if at.is_some_and(|p| p.iter().any(|v| !v.is_finite())) {
            return;
        }
        self.queued += 1;
        request(UiRequest::Sound {
            event,
            at,
            volume: finite(volume, 0.0, 4.0, 1.0),
            pitch: finite(pitch, 0.5, 2.0, 1.0),
        });
    }
}
impl mod_sound::Host for State {
    fn play(&mut self, event: String, volume: f32, pitch: f32) {
        self.queue_sound(event, None, volume, pitch);
    }
    fn play_at(&mut self, event: String, x: f64, y: f64, z: f64, volume: f32, pitch: f32) {
        self.queue_sound(event, Some([x, y, z]), volume, pitch);
    }
}
impl command::Host for State {
    fn run(&mut self, line: String) {
        let queued = self
            .out
            .iter()
            .filter(|o| matches!(o, Output::Command { .. }))
            .count();
        if queued < CHAT_PER_CALL {
            self.out.push(Output::Command { line: clip(line) });
        }
    }
    fn run_quiet(&mut self, lines: Vec<String>) {
        let queued: usize = self
            .out
            .iter()
            .map(|o| match o {
                Output::QuietCommands { lines, .. } => lines.len(),
                _ => 0,
            })
            .sum();
        let room = QUIET_PER_CALL.saturating_sub(queued);
        if room > 0 && !lines.is_empty() {
            self.out.push(Output::QuietCommands {
                mod_id: self.id.clone(),
                lines: lines.into_iter().take(room).map(clip).collect(),
            });
        }
    }
}
impl hud::Host for State {
    fn set_panel(&mut self, corner: Corner, lines: Vec<Line>) {
        let lines = lines
            .into_iter()
            .take(HUD_LINES)
            .map(|l| Line {
                text: clip(l.text),
                color: l.color & 0xFF_FFFF,
            })
            .collect();
        self.panel = Some(Panel { corner, lines });
    }
    fn clear(&mut self) {
        self.panel = None;
    }
}
impl ui::Host for State {
    fn open_screen(&mut self, screen: ScreenV1) {
        self.ui.screen = Some(UiScreen {
            title: clip(screen.title),
            widgets: clip_widgets(screen.widgets.into_iter().map(widget_v2).collect()),
            canvas: false,
        });
        self.ui.open = true;
    }
    fn close_screen(&mut self) {
        self.ui.screen = None;
        self.ui.close = true;
    }
    fn set_settings(&mut self, widgets: Vec<WidgetV1>) {
        self.ui.settings = clip_widgets(widgets.into_iter().map(widget_v2).collect());
    }
    fn set_settings_v2(&mut self, widgets: Vec<WidgetV2>) {
        self.ui.settings = clip_widgets(widgets.into_iter().map(widget_v3).collect());
    }
    fn open_screen_v3(&mut self, screen: ScreenV3) {
        self.ui.screen = Some(UiScreen {
            title: clip(screen.title),
            widgets: clip_widgets(screen.widgets),
            canvas: false,
        });
        self.ui.open = true;
    }
    fn open_canvas(&mut self, title: String) {
        self.ui.screen = Some(UiScreen {
            title: clip(title),
            widgets: Vec::new(),
            canvas: true,
        });
        self.ui.open = true;
    }
    fn set_settings_v3(&mut self, widgets: Vec<UiWidget>) {
        self.ui.settings = clip_widgets(widgets);
    }
    fn set_resets(&mut self, ids: Vec<u32>) {
        self.ui.resets = ids.into_iter().take(WIDGETS * 2).collect();
    }
    fn set_settings_see_through(&mut self, see_through: bool) {
        self.ui.see_through = see_through;
    }
    fn language(&mut self) -> String {
        horizon_client_core::lang::code()
    }
    fn mods(&mut self) -> Vec<UiModInfo> {
        DIRECTORY.lock().map(|d| d.mods.clone()).unwrap_or_default()
    }
    fn open_mod_settings(&mut self, id: String) -> bool {
        let has = DIRECTORY
            .lock()
            .is_ok_and(|d| d.mods.iter().any(|m| m.id == id && m.has_settings));
        if has {
            request(UiRequest::ModSettings(id));
        }
        has
    }
    fn shader_packs(&mut self) -> Vec<String> {
        DIRECTORY.lock().map(|d| d.shader_packs.clone()).unwrap_or_default()
    }
    fn shader_pack(&mut self) -> String {
        DIRECTORY.lock().map(|d| d.shader_pack.clone()).unwrap_or_default()
    }
    fn set_shader_pack(&mut self, name: String) {
        request(UiRequest::ShaderPack(clip(name)));
    }
    fn open_shader_options(&mut self) -> bool {
        let on = DIRECTORY.lock().is_ok_and(|d| !d.shader_pack.is_empty());
        if on {
            request(UiRequest::ShaderOptions);
        }
        on
    }
    fn open_shader_packs(&mut self) {
        request(UiRequest::ShaderPacks);
    }
    fn reload_shader_pack(&mut self) {
        request(UiRequest::ReloadShaderPack);
    }
    fn open_mod_list(&mut self) {
        request(UiRequest::ModList);
    }
    fn set_video_button(&mut self, label: String) {
        let label = clip(label);
        self.video_button = (!label.trim().is_empty()).then_some(label);
    }
    fn set_title_button(&mut self, label: String) {
        let label = clip(label);
        self.title_button = (!label.trim().is_empty()).then_some(label);
    }
    fn set_slider(&mut self, id: u32, position: u32, label: String) {
        let label = clip(label);
        let widgets = self
            .ui
            .settings
            .iter_mut()
            .chain(self.ui.screen.iter_mut().flat_map(|s| s.widgets.iter_mut()));
        for w in widgets {
            if let UiWidget::Slider(s) = w
                && s.id == id
            {
                s.position = position.min(s.steps);
                s.label = label.clone();
            }
        }
    }
}
impl storage::Host for State {
    fn get(&mut self, key: String) -> Option<Vec<u8>> {
        storage_key_ok(&key)
            .then(|| std::fs::read(self.data_dir.join(&key)).ok())
            .flatten()
    }
    fn set(&mut self, key: String, value: Vec<u8>) -> Result<(), String> {
        if !storage_key_ok(&key) {
            return Err(format!("{key:?} is not [a-z0-9_.-]{{1,64}}"));
        }
        let len = value.len() as u64;
        if len > self.storage_budget {
            return Err("too much storage traffic in one call".into());
        }
        // Everything already on disk but the file this call replaces.
        let existing: Vec<std::fs::DirEntry> = std::fs::read_dir(&self.data_dir)
            .into_iter()
            .flatten()
            .flatten()
            .filter(|e| e.file_name().to_string_lossy() != key)
            .collect();
        if existing.len() >= STORAGE_MAX_KEYS {
            return Err(format!("would hold over {STORAGE_MAX_KEYS} keys"));
        }
        let used: u64 = existing
            .iter()
            .filter_map(|e| e.metadata().ok())
            .map(|m| m.len())
            .sum();
        if used + len > STORAGE_QUOTA {
            return Err(format!(
                "would use over {} MiB of storage",
                STORAGE_QUOTA >> 20
            ));
        }
        std::fs::create_dir_all(&self.data_dir).map_err(|e| e.to_string())?;
        std::fs::write(self.data_dir.join(&key), value).map_err(|e| e.to_string())?;
        self.storage_budget -= len;
        Ok(())
    }
    fn delete(&mut self, key: String) {
        if storage_key_ok(&key) {
            let _ = std::fs::remove_file(self.data_dir.join(&key));
        }
    }
}

/// A storage key: one path segment of `[a-z0-9_.-]{1,64}`, not `.` or `..`.
/// No `/`, so a key can never leave the mod's own directory.
fn storage_key_ok(key: &str) -> bool {
    let chars_ok = (1..=64).contains(&key.len())
        && key
            .bytes()
            .all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b"_.-".contains(&b));
    chars_ok && key != "." && key != ".."
}
