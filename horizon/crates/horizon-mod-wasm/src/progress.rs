//! Pojarush: the mod being compiled, for the launcher's loading screen. The first start with a mod
//! takes seconds for each on a phone; later ones map the cached result.
use std::sync::{Mutex, MutexGuard};

static MEMBER: Mutex<(String, bool)> = Mutex::new((String::new(), false));

fn state() -> MutexGuard<'static, (String, bool)> {
    MEMBER.lock().unwrap_or_else(|poisoned| poisoned.into_inner())
}

/// The member whose module is loaded next.
pub(crate) fn member(name: &str) {
    let name = name.strip_suffix(".so").unwrap_or(name);
    let name = name.strip_prefix("lib").unwrap_or(name);
    name.clone_into(&mut state().0);
}

/// Runs `compile` with [`compiling`] naming the member.
pub(crate) fn compile<T>(compile: impl FnOnce() -> T) -> T {
    state().1 = true;
    let result = compile();
    state().1 = false;
    result
}

/// The id of the mod whose code is being compiled right now.
pub fn compiling() -> Option<String> {
    let state = state();
    state.1.then(|| state.0.clone())
}
