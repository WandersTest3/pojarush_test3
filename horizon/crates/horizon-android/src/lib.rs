//! Pojarush_Test3's Android library: HorizonActivity (a GameActivity) loads it, android-activity
//! starts [`android_main`] on the game's thread, and the touch overlay talks to the game
//! through `HorizonBridge`'s natives (`horizon_client::android` keeps their state).
#![allow(unsafe_code)]
use android_activity::AndroidApp;
use horizon_client::android::*;
use jni::{
    JNIEnv,
    objects::{JClass, JString},
    sys::{JNI_FALSE, JNI_TRUE, jboolean, jfloat, jint, jstring},
};
use std::sync::atomic::Ordering;

mod refused;
mod tls;

/// The mod API level this game serves, kept in the library for the launcher to read without
/// running it (`horizon_mods::api_level::MARK`).
#[used]
static MOD_API_LEVEL: [u8; horizon_mods::api_level::MARK.len()] = horizon_mods::api_level::MARK;
/// The game's identity mark, as the desktop executable keeps it.
#[used]
static GAME_IDENTITY: [u8; horizon_game::GAME_IDENTITY.len()] = horizon_game::GAME_IDENTITY;

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_wanderstest3_pojarush_horizon_HorizonBridge_nativeHudDragStart<
    'local,
>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    x: jfloat,
    y: jfloat,
) -> jboolean {
    if hud_drag_start(f64::from(x), f64::from(y)) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_wanderstest3_pojarush_horizon_HorizonBridge_nativeHudDragMove<
    'local,
>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    x: jfloat,
    y: jfloat,
    done: jboolean,
) {
    hud_drag_move(f64::from(x), f64::from(y), done != 0);
}

#[unsafe(no_mangle)]
/// Ends the process without running static destructors (the driver's threads still hold their
/// mutexes then): the launcher already has the exit code.
fn exit_now(code: i32) -> ! {
    unsafe extern "C" {
        fn _exit(code: i32) -> !;
    }
    unsafe { _exit(code) }
}

#[unsafe(no_mangle)]
fn android_main(app: AndroidApp) {
    refused::answer_refused_calls();
    let _ = EXIT.set(exit_now);
    let _ = APP.set(app);
    if let Some(dir) = std::env::var_os("POJARUSH_GAME_DIR").filter(|d| !d.is_empty()) {
        let _ = std::fs::create_dir_all(&dir);
        let _ = std::env::set_current_dir(&dir);
    }
    std::hint::black_box(&MOD_API_LEVEL);
    std::hint::black_box(&GAME_IDENTITY);
    if horizon_platform::hooks::register(&horizon_friends::game::HOOKS).is_err() {
        log::warn!("Horizon: invite codes can't be joined");
    }
    horizon_game::run_main(|| horizon_game::main());
    horizon_client::android::finished(0);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_wanderstest3_pojarush_horizon_HorizonBridge_nativeCommand<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    line: JString<'local>,
) {
    if let Ok(line) = env.get_string(&line) {
        let line: String = line.into();
        if !line.trim().is_empty() {
            push(Input::Command(line));
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_wanderstest3_pojarush_horizon_HorizonBridge_nativeLook<
    'local,
>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    dx: jfloat,
    dy: jfloat,
) {
    push(Input::Look(f64::from(dx), f64::from(dy)));
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_wanderstest3_pojarush_horizon_HorizonBridge_nativeWheel<
    'local,
>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    lines: jfloat,
) {
    push(Input::Wheel(lines));
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_wanderstest3_pojarush_horizon_HorizonBridge_nativeCursor<
    'local,
>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    x: jfloat,
    y: jfloat,
) {
    push(Input::Cursor(f64::from(x), f64::from(y)));
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_wanderstest3_pojarush_horizon_HorizonBridge_nativeButton<
    'local,
>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    button: jint,
    down: jboolean,
) {
    push(Input::Button(button.clamp(0, 2) as u8, down != JNI_FALSE));
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_wanderstest3_pojarush_horizon_HorizonBridge_nativeSetScale<
    'local,
>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    x: jfloat,
    y: jfloat,
) {
    set_scale(f64::from(x), f64::from(y));
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_wanderstest3_pojarush_horizon_HorizonBridge_nativeHotbarSlot<
    'local,
>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    x: jfloat,
    y: jfloat,
) -> jint {
    hotbar_slot(f64::from(x), f64::from(y))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_wanderstest3_pojarush_horizon_HorizonBridge_nativeIsCaptured<
    'local,
>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jboolean {
    if CAPTURED.load(Ordering::Relaxed) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_wanderstest3_pojarush_horizon_HorizonBridge_nativeIsReady<
    'local,
>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jboolean {
    if READY.load(Ordering::Relaxed) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

/// The id of the mod being compiled, or null (the loading screen's text).
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_wanderstest3_pojarush_horizon_HorizonBridge_nativeCompilingMod<
    'local,
>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    horizon_mod_wasm::compiling()
        .and_then(|id| env.new_string(id).ok())
        .map_or(std::ptr::null_mut(), JString::into_raw)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_wanderstest3_pojarush_horizon_HorizonBridge_nativeSetBackground<
    'local,
>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    background: jboolean,
) {
    BACKGROUND.store(background != 0, Ordering::Relaxed);
}

/// The activity is ending: the game saves its world and ends as after Quit.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_wanderstest3_pojarush_horizon_HorizonBridge_nativeQuit<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
) {
    quit();
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_wanderstest3_pojarush_horizon_HorizonBridge_nativeFieldTop<
    'local,
>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jni::sys::jfloat {
    f32::from_bits(FIELD_TOP.load(Ordering::Relaxed))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_wanderstest3_pojarush_horizon_HorizonBridge_nativeFieldBottom<
    'local,
>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jni::sys::jfloat {
    f32::from_bits(FIELD.load(Ordering::Relaxed))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_wanderstest3_pojarush_horizon_HorizonBridge_nativeIsTyping<
    'local,
>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jboolean {
    if TYPING.load(Ordering::Relaxed) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}
