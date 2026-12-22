//! Android gives a process 128 thread-local keys, the driver's and the system's included. Rust
//! takes one for every `thread_local!` a run touches, and the game has more of them than that:
//! opening a world with mods ended in "out of TLS keys". This library's `pthread_key_*` calls come
//! here instead (`build.rs` links them with `--wrap`), and all share one of the system's keys,
//! which holds the thread's table of values.
//!
//! Nothing here may use a `thread_local!` itself, or what does (a `Mutex`, the global allocator).
use core::{
    ffi::{c_int, c_void},
    mem::transmute,
    ptr::null_mut,
    sync::atomic::{AtomicI32, AtomicPtr, AtomicUsize, Ordering},
};

type Destructor = unsafe extern "C" fn(*mut c_void);
type Table = *mut *mut c_void;

unsafe extern "C" {
    fn __real_pthread_key_create(key: *mut c_int, destructor: Option<Destructor>) -> c_int;
    fn __real_pthread_key_delete(key: c_int) -> c_int;
    fn __real_pthread_getspecific(key: c_int) -> *mut c_void;
    fn __real_pthread_setspecific(key: c_int, value: *const c_void) -> c_int;
    fn calloc(count: usize, size: usize) -> *mut c_void;
    fn free(memory: *mut c_void);
}

const KEYS: usize = 1024;
/// `PTHREAD_DESTRUCTOR_ITERATIONS`: a destructor may set values again.
const ROUNDS: usize = 4;
const EAGAIN: c_int = 11;
const ENOMEM: c_int = 12;
const EINVAL: c_int = 22;
const NONE: c_int = -1;

/// The system's key every thread's table is under.
static SHARED: AtomicI32 = AtomicI32::new(NONE);
static TAKEN: AtomicUsize = AtomicUsize::new(0);
static DESTRUCTORS: [AtomicPtr<c_void>; KEYS] = [const { AtomicPtr::new(null_mut()) }; KEYS];

/// The index of one of this library's keys, which start at 1 (Rust takes 0 for no key).
fn index(key: c_int) -> Option<usize> {
    usize::try_from(key).ok()?.checked_sub(1).filter(|i| *i < KEYS)
}

fn shared() -> Result<c_int, c_int> {
    let made = SHARED.load(Ordering::Acquire);
    if made != NONE {
        return Ok(made);
    }
    let mut key = NONE;
    // SAFETY: `key` outlives the call.
    let failed = unsafe { __real_pthread_key_create(&mut key, Some(thread_ended)) };
    if failed != 0 {
        return Err(failed);
    }
    match SHARED.compare_exchange(NONE, key, Ordering::AcqRel, Ordering::Acquire) {
        Ok(_) => Ok(key),
        Err(other) => {
            // SAFETY: made above, and nobody else has seen it.
            unsafe { __real_pthread_key_delete(key) };
            Ok(other)
        }
    }
}

/// Runs a thread's destructors, in rounds as the system does, then frees its table.
unsafe extern "C" fn thread_ended(table: *mut c_void) {
    let key = SHARED.load(Ordering::Acquire);
    let values: Table = table.cast();
    // SAFETY: the system hands over the table `__wrap_pthread_setspecific` made for this thread,
    // which has `KEYS` values. Destructors read and set values, so it stays in place meanwhile.
    unsafe {
        __real_pthread_setspecific(key, table);
        for _ in 0..ROUNDS {
            let mut ran = false;
            for (i, destructor) in DESTRUCTORS.iter().enumerate().take(TAKEN.load(Ordering::Acquire)) {
                let value = *values.add(i);
                let destructor = destructor.load(Ordering::Acquire);
                if value.is_null() || destructor.is_null() {
                    continue;
                }
                *values.add(i) = null_mut();
                transmute::<*mut c_void, Destructor>(destructor)(value);
                ran = true;
            }
            if !ran {
                break;
            }
        }
        __real_pthread_setspecific(key, null_mut());
        free(table);
    }
}

#[unsafe(no_mangle)]
unsafe extern "C" fn __wrap_pthread_key_create(key: *mut c_int, destructor: Option<Destructor>) -> c_int {
    if let Err(failed) = shared() {
        return failed;
    }
    let taken = TAKEN.try_update(Ordering::AcqRel, Ordering::Acquire, |n| (n < KEYS).then_some(n + 1));
    let Ok(i) = taken else {
        return EAGAIN;
    };
    if let Some(destructor) = destructor {
        DESTRUCTORS[i].store(destructor as *mut c_void, Ordering::Release);
    }
    // SAFETY: the caller's, as for the system's call. `i` is under `KEYS`.
    unsafe { *key = i as c_int + 1 };
    0
}

/// A deleted key isn't given out again: the game makes each once.
#[unsafe(no_mangle)]
unsafe extern "C" fn __wrap_pthread_key_delete(key: c_int) -> c_int {
    let Some(i) = index(key) else {
        return EINVAL;
    };
    DESTRUCTORS[i].store(null_mut(), Ordering::Release);
    0
}

#[unsafe(no_mangle)]
unsafe extern "C" fn __wrap_pthread_getspecific(key: c_int) -> *mut c_void {
    let Some(i) = index(key) else {
        return null_mut();
    };
    // SAFETY: a table has `KEYS` values and only its own thread uses it.
    unsafe {
        let values: Table = __real_pthread_getspecific(SHARED.load(Ordering::Acquire)).cast();
        if values.is_null() { null_mut() } else { *values.add(i) }
    }
}

#[unsafe(no_mangle)]
unsafe extern "C" fn __wrap_pthread_setspecific(key: c_int, value: *const c_void) -> c_int {
    let Some(i) = index(key) else {
        return EINVAL;
    };
    let shared = SHARED.load(Ordering::Acquire);
    // SAFETY: as in `__wrap_pthread_getspecific`; `calloc` gives `KEYS` null pointers.
    unsafe {
        let mut values: Table = __real_pthread_getspecific(shared).cast();
        if values.is_null() {
            if value.is_null() {
                return 0;
            }
            values = calloc(KEYS, size_of::<*mut c_void>()).cast();
            if values.is_null() {
                return ENOMEM;
            }
            let failed = __real_pthread_setspecific(shared, values.cast());
            if failed != 0 {
                free(values.cast());
                return failed;
            }
        }
        *values.add(i) = value.cast_mut();
    }
    0
}
