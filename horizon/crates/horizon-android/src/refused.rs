//! Android 9 and older end a process at the first system call their list lacks, where newer ones
//! answer that there is no such call: wasmtime's `membarrier`, which compiled mods need, closed
//! the game at its start. Here the call comes back with that answer instead.
use core::ffi::{c_int, c_void};

/// Where the signal's context keeps the register a call answers in: `x0`, `r0` or `rax`.
#[cfg(target_arch = "aarch64")]
const ANSWER: usize = 184;
#[cfg(target_arch = "arm")]
const ANSWER: usize = 32;
#[cfg(target_arch = "x86_64")]
const ANSWER: usize = 144;

/// Where `siginfo_t` has the refused call's number.
#[cfg(target_pointer_width = "64")]
const CALL: usize = 24;
#[cfg(target_pointer_width = "32")]
const CALL: usize = 16;

/// `membarrier` makes the other cores forget code they read before. Code that was never run has
/// nothing to forget, and wasmtime compiles nothing without this answer.
#[cfg(target_arch = "aarch64")]
const ANSWERED_DONE: c_int = 283;
#[cfg(target_arch = "arm")]
const ANSWERED_DONE: c_int = 389;
#[cfg(target_arch = "x86_64")]
const ANSWERED_DONE: c_int = 324;

/// Answers every system call the system refuses from here on.
pub fn answer_refused_calls() {
    // SAFETY: a zeroed `sigaction` is an empty mask without flags; the handler only reads and
    // writes the context it is given.
    unsafe {
        let mut action: libc::sigaction = core::mem::zeroed();
        action.sa_sigaction = refused as extern "C" fn(c_int, *mut c_void, *mut c_void) as usize;
        action.sa_flags = libc::SA_SIGINFO | libc::SA_ONSTACK;
        libc::sigaction(libc::SIGSYS, &action, core::ptr::null_mut());
    }
}

extern "C" fn refused(_: c_int, info: *mut c_void, context: *mut c_void) {
    // SAFETY: the kernel gives both, laid out as above, and reads the register when this returns.
    unsafe {
        let call = info.cast::<u8>().add(CALL).cast::<c_int>().read();
        let answer = if call == ANSWERED_DONE { 0 } else { -(libc::ENOSYS as isize) };
        context.cast::<u8>().add(ANSWER).cast::<isize>().write(answer);
    }
}
