//! A finger's scroll on Android: a list scrolls under it and an option under
//! the cursor keeps its value.

thread_local! {
    static TOUCH_WHEEL: std::cell::Cell<bool> = const { std::cell::Cell::new(false) };
}

/// Runs `f` with the wheel it sends marked as a finger's scroll.
#[cfg_attr(not(target_os = "android"), allow(dead_code))]
pub(in crate::game) fn with_touch_wheel<R>(f: impl FnOnce() -> R) -> R {
    TOUCH_WHEEL.set(true);
    let r = f();
    TOUCH_WHEEL.set(false);
    r
}

/// A finger's scroll, not a mouse wheel.
pub(in crate::game) fn touch_wheel() -> bool {
    TOUCH_WHEEL.get()
}
