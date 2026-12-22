//! Links this library's thread-local keys to `src/tls.rs`.
fn main() {
    println!("cargo::rerun-if-changed=build.rs");
    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() != Ok("android") {
        return;
    }
    for function in ["key_create", "key_delete", "getspecific", "setspecific"] {
        println!("cargo::rustc-link-arg-cdylib=-Wl,--wrap=pthread_{function}");
    }
}
