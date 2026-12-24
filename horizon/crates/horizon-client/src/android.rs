//! Android: Pojarush_Test3's HorizonActivity (a GameActivity) loads this library and
//! android-activity starts `android_main` on the game's thread. The command line comes in
//! `HORIZON_ANDROID_ARGS` (fields split by U+001F), the working directory in
//! `POJARUSH_GAME_DIR`. The touch overlay talks to the game through `HorizonBridge`'s natives:
//! agent-control command lines (docs/horizon-ctl-commands.md) and look deltas, run on the game
//! thread once per frame (`game/android_bridge.rs`).

use android_activity::AndroidApp;
use std::{
    collections::VecDeque,
    sync::{
        Mutex, OnceLock,
        atomic::{AtomicBool, AtomicU64, Ordering},
    },
};

pub static APP: OnceLock<AndroidApp> = OnceLock::new();
pub static INPUT: Mutex<VecDeque<Input>> = Mutex::new(VecDeque::new());
pub static CAPTURED: AtomicBool = AtomicBool::new(false);
pub static READY: AtomicBool = AtomicBool::new(false);
/// The activity is not on screen: no sound, and few turns of the loop.
pub static BACKGROUND: AtomicBool = AtomicBool::new(false);
pub static TYPING: AtomicBool = AtomicBool::new(false);

/// Whether a text field of the game has keyboard focus: the overlay's buttons stop typing.
pub fn set_typing(on: bool) {
    TYPING.store(on, Ordering::Relaxed);
}

pub static FIELD: std::sync::atomic::AtomicU32 = std::sync::atomic::AtomicU32::new(0);

/// Where the focused field ends, as a fraction of the window's height from
/// its top: the launcher lifts the game just enough to show it.
pub fn set_field(fraction: f32) {
    FIELD.store(fraction.clamp(0.0, 1.0).to_bits(), Ordering::Relaxed);
}

pub static FIELD_TOP: std::sync::atomic::AtomicU32 = std::sync::atomic::AtomicU32::new(0);

/// Where the focused field starts, as [`set_field`] says where it ends: a tap between them opens
/// the phone's keyboard.
pub fn set_field_top(fraction: f32) {
    FIELD_TOP.store(fraction.clamp(0.0, 1.0).to_bits(), Ordering::Relaxed);
}

pub fn in_background() -> bool {
    BACKGROUND.load(Ordering::Relaxed)
}

/// Whether Android has taken the game's window away, or is about to: a window whose screen is gone
/// has no size.
pub fn window_gone() -> bool {
    APP.get()
        .and_then(AndroidApp::native_window)
        .is_none_or(|window| window.width() <= 0)
}

pub fn ready() -> bool {
    READY.load(Ordering::Relaxed)
}

pub fn set_ready() {
    READY.store(true, Ordering::Relaxed);
}

/// What the overlay sent since the last frame.
pub enum Input {
    /// An agent-control command line (`key w down`, `mouse left click`, `hotbar 3`...).
    Command(String),
    /// A drag on the game surface, in pixels, as a grabbed mouse's motion.
    Look(f64, f64),
    /// Mouse wheel lines (the hotbar while playing, scrolling in menus).
    Wheel(f32),
    /// The overlay's virtual mouse moved to this point of the view, in pixels.
    Cursor(f64, f64),
    /// A virtual mouse button (0 left, 1 right, 2 middle) at the cursor.
    Button(u8, bool),
}

pub static SCALE_X: AtomicU64 = AtomicU64::new(0);
pub static SCALE_Y: AtomicU64 = AtomicU64::new(0);
pub static SURFACE: AtomicU64 = AtomicU64::new(0);

/// The GUI scale the game draws at (`guiScale`, and the Unicode font), for touches turned into
/// GUI points: `requested << 1 | unicode`.
pub static GUI_SCALE: AtomicU64 = AtomicU64::new(0);

/// The game's GUI scale changed (each frame).
pub fn set_gui_scale(requested: u32, unicode: bool) {
    GUI_SCALE.store(u64::from(requested) << 1 | u64::from(unicode), Ordering::Relaxed);
}

fn gui_scale() -> horizon_client::hud::GuiScale {
    let packed = GUI_SCALE.load(Ordering::Relaxed);
    horizon_client::hud::GuiScale {
        requested: (packed >> 1) as u32,
        unicode: packed & 1 != 0,
    }
}

pub fn set_surface(width: u32, height: u32) {
    SURFACE.store(u64::from(width) << 32 | u64::from(height), Ordering::Relaxed);
}

pub static HUD_DRAG_AREAS: std::sync::Mutex<Vec<(usize, [f32; 4])>> = std::sync::Mutex::new(Vec::new());
pub static HUD_DRAG: std::sync::Mutex<Option<(usize, f64, f64)>> = std::sync::Mutex::new(None);
pub static HUD_DRAG_MOVES: std::sync::Mutex<Vec<(usize, f32, f32, bool)>> = std::sync::Mutex::new(Vec::new());

pub fn set_hud_drag_areas(areas: Vec<(usize, [f32; 4])>) {
    if let Ok(mut a) = HUD_DRAG_AREAS.lock() {
        *a = areas;
    }
}

pub fn take_hud_drag_moves() -> Vec<(usize, f32, f32, bool)> {
    HUD_DRAG_MOVES.lock().map(|mut m| std::mem::take(&mut *m)).unwrap_or_default()
}

pub fn gui_point(x: f64, y: f64) -> Option<(f64, f64)> {
    let packed = SURFACE.load(Ordering::Relaxed);
    let (w, h) = ((packed >> 32) as u32, packed as u32);
    if w == 0 || h == 0 {
        return None;
    }
    let k = f64::from(horizon_client::hud::HudBatch::new([w, h], gui_scale()).scale);
    let (sx, sy) = scale();
    Some((x * sx / k, y * sy / k))
}

pub fn hud_drag_start(x: f64, y: f64) -> bool {
    let Some((gx, gy)) = gui_point(x, y) else { return false };
    let hit = HUD_DRAG_AREAS.lock().ok().and_then(|a| {
        a.iter().rev().find(|(_, r)| {
            let (rx, ry, rw, rh) = (f64::from(r[0]), f64::from(r[1]), f64::from(r[2]), f64::from(r[3]));
            gx >= rx - 4.0 && gx <= rx + rw + 4.0 && gy >= ry - 4.0 && gy <= ry + rh + 4.0
        }).map(|(i, _)| *i)
    });
    let Some(i) = hit else { return false };
    if let Ok(mut d) = HUD_DRAG.lock() {
        *d = Some((i, gx, gy));
    }
    true
}

pub fn hud_drag_move(x: f64, y: f64, done: bool) {
    let Ok(mut d) = HUD_DRAG.lock() else { return };
    let Some((i, lx, ly)) = *d else { return };
    let (gx, gy) = gui_point(x, y).unwrap_or((lx, ly));
    *d = if done { None } else { Some((i, gx, gy)) };
    if let Ok(mut m) = HUD_DRAG_MOVES.lock() {
        m.push((i, (gx - lx) as f32, (gy - ly) as f32, done));
    }
}

/// The hotbar slot (0-8) under a point of the view, as the HUD lays it out.
pub fn hotbar_slot(x: f64, y: f64) -> i32 {
    let packed = SURFACE.load(Ordering::Relaxed);
    let (w, h) = ((packed >> 32) as u32, packed as u32);
    if w == 0 || h == 0 {
        return -1;
    }
    let batch = horizon_client::hud::HudBatch::new([w, h], gui_scale());
    let k = f64::from(batch.scale);
    let (sx, sy) = scale();
    let (gx, gy) = (x * sx / k, y * sy / k);
    let left = (f64::from(batch.width) / 2.0).floor() - 91.0;
    let top = f64::from(batch.height) - 22.0;
    if gy < top || gx < left || gx >= left + 182.0 {
        return -1;
    }
    (((gx - left - 1.0) / 20.0).floor() as i32).clamp(0, 8)
}

/// Surface pixels per view pixel on each axis: the launcher's resolution, which may
/// stretch the picture to the screen.
pub fn scale() -> (f64, f64) {
    let read = |a: &AtomicU64| {
        let bits = a.load(Ordering::Relaxed);
        (bits != 0).then(|| f64::from_bits(bits))
    };
    if let (Some(x), Some(y)) = (read(&SCALE_X), read(&SCALE_Y)) {
        return (x, y);
    }
    let s = std::env::var("POJARUSH_RENDER_SCALE")
        .ok()
        .and_then(|v| v.parse::<f64>().ok())
        .filter(|v| (0.05..=4.00).contains(v))
        .unwrap_or(1.00);
    (s, s)
}

pub fn set_scale(x: f64, y: f64) {
    if x.is_finite() && y.is_finite() && x > 0.0 && y > 0.0 {
        SCALE_X.store(x.to_bits(), Ordering::Relaxed);
        SCALE_Y.store(y.to_bits(), Ordering::Relaxed);
    }
}

/// The activity android-activity handed to `android_main`.
pub fn app() -> AndroidApp {
    APP.get().expect("android_main sets the app first").clone()
}

pub fn args() -> Vec<String> {
    std::env::var("HORIZON_ANDROID_ARGS")
        .map(|line| {
            line.split('\u{1f}')
                .filter(|a| !a.is_empty())
                .map(str::to_owned)
                .collect()
        })
        .unwrap_or_default()
}

pub fn take_input() -> Vec<Input> {
    INPUT
        .lock()
        .unwrap_or_else(std::sync::PoisonError::into_inner)
        .drain(..)
        .collect()
}

/// Whether the game holds the pointer (playing, no screen open): the overlay shows its
/// controls and turns drags into looking.
pub fn set_captured(on: bool) {
    CAPTURED.store(on, Ordering::Relaxed);
}

/// The exit code for the launcher, in `POJARUSH_EXIT_FILE`.
pub fn finished(code: i32) -> ! {
    if let Some(path) = std::env::var_os("POJARUSH_EXIT_FILE") {
        let _ = std::fs::write(path, code.to_string());
    }
    // Leaving through `exit` runs the static destructors while the driver's threads still lock
    // their mutexes ("pthread_mutex_lock called on a destroyed mutex", SIGABRT): the launcher
    // has the exit code, so the process ends here.
    match EXIT.get() {
        Some(exit) => exit(code),
        None => std::process::exit(code),
    }
}

/// Asks the game to save and end (its activity is being destroyed).
pub fn quit() {
    horizon_threads::request_stop();
}

/// Why the game could not start, for the launcher to show: beside `POJARUSH_EXIT_FILE`.
pub fn refused(reason: &str) {
    if let Some(path) = std::env::var_os("POJARUSH_EXIT_FILE") {
        let path = std::path::Path::new(&path).with_file_name("exit-reason");
        let _ = std::fs::write(path, reason);
    }
}

/// How the process ends without running static destructors (`_exit`), set by the library
/// crate (this one forbids unsafe code).
pub static EXIT: std::sync::OnceLock<fn(i32) -> !> = std::sync::OnceLock::new();

pub fn push(input: Input) {
    let mut queue = INPUT
        .lock()
        .unwrap_or_else(std::sync::PoisonError::into_inner);
    match (&input, queue.back_mut()) {
        (Input::Look(x, y), Some(Input::Look(px, py))) => {
            *px += x;
            *py += y;
            return;
        }
        (Input::Cursor(x, y), Some(Input::Cursor(px, py))) => {
            *px = *x;
            *py = *y;
            return;
        }
        _ => {}
    }
    queue.push_back(input);
}
