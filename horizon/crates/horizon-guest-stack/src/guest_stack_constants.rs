/// At the reporter's measured ceiling of about 1.8 KB per frame, 128 MiB
/// covers about 70k plain frames, including Java's deepest reported 59k case.
///
/// Pojarush: a 32-bit phone runs no wasm or native guests, and its whole address space is 4 GiB:
/// 128 MiB for each worker thread would use it up.
pub const GUEST_STACK_BYTES: usize = if cfg!(all(target_os = "android", target_pointer_width = "32")) {
    12 * 1024 * 1024
} else {
    128 * 1024 * 1024
};
/// Room for Rust host frames below the guest and synchronous host imports above it.
pub const HOST_HEADROOM: usize = if cfg!(all(target_os = "android", target_pointer_width = "32")) {
    4 * 1024 * 1024
} else {
    8 * 1024 * 1024
};
