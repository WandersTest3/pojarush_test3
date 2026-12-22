//! `cargo pojarush-mod`: the tool of Pojarush's own mods (`lib.rs`).
use std::process::ExitCode;

fn main() -> ExitCode {
    // Cargo runs `cargo-pojarush-mod pojarush-mod <args>`.
    let mut args: Vec<String> = std::env::args().skip(1).collect();
    if args.first().is_some_and(|a| a == "pojarush-mod" || a == "horizon-mod") {
        args.remove(0);
    }
    cargo_pojarush_mod::run_command(&args)
}
